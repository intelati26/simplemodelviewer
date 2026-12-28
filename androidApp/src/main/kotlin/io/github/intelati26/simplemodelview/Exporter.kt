package io.github.intelati26.simplemodelview

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import simplemodelview.Grid
import simplemodelview.Product
import simplemodelview.Style
import simplemodelview.VideoSize
import simplemodelview.View
import java.io.File
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale

/*
 * The one way out of every page: the extractor (GRIB, GeoTIFF, Zarr, ...) of a page gives a [PaneField] for each time step, and from there it is the same flow
 * for every model: draw the field on the area's window, add the page's extras, compose one picture or a compare, scale to the chosen size, write the PNG or
 * the frames of the video. A page only describes the export ([ExportJob]); it does not draw, compose or encode.
 */

/** One time step of an export: its header line (asked for once the panes' fields are extracted), and for a video how many base steps it is held. */
class ExportFrame(val header: () -> String, val hold: Int = 1)

/** A color key of its own under an exported picture, for a layer that is not the picture's product (an overlay, the surface fill). */
class ColorKey(val name: String, val style: Style, val marks: List<Float> = emptyList())     // [marks]: the range of what is drawn (the surface fill's coldest and warmest), as on the screen's bar

/** What is drawn on a field apart from the field itself. */
class RenderExtras(
    val overlays: List<Overlay> = emptyList(), val alerts: List<AlertDraw> = emptyList(), val underlay: Overlay? = null,
    val fieldLines: List<FieldLines> = emptyList(), val stations: List<StationPlot> = emptyList(), val halo: Boolean = false, val surfaceWind: SurfaceWind? = null,
    val keys: List<ColorKey> = emptyList(),
    /** Entries for the line key that are not contours (what the warning outlines mean). */
    val lineKeys: List<LineKeyItem> = emptyList(),
)

/** What an extractor gives for one pane at one time step: the field on its grid, the product (for the legend), and the page's extras for the window it is drawn on. */
class PaneField(
    val grid: Grid, val values: FloatArray, val product: Product, val style: Style = product.style,
    val members: List<String> = emptyList(), val extras: suspend (View) -> RenderExtras = { RenderExtras() },
    /** For a pane that is not drawn like the others: its own window of the grid / drawing choices. */
    val window: ((Grid) -> View)? = null, val drawing: Drawing? = null,
    /** For a globe picture (its extras are drawn by the page): the color keys and line key of what is on it. */
    val keys: List<ColorKey> = emptyList(), val globeLines: List<FieldLines> = emptyList(), val globeKeys: List<LineKeyItem> = emptyList(),
)

/** A pane of the export (a compare has two). [field] extracts the pane's field for the frame at an index; null when it has none near. */
class ExportPane(val title: String, val field: suspend (frame: Int) -> PaneField?)

/** The difference pane of an export, [a] minus [b] (null when they cannot be subtracted: other grids or units, a wind stack, a member paintball). */
fun differencePane(a: PaneField, b: PaneField): PaneField? {
    if (a.grid != b.grid || !simplemodelview.ModelDifference.comparable(a.style, b.style) || simplemodelview.WindProducts.planeLevel(a.product.id) != null || simplemodelview.WindProducts.planeLevel(b.product.id) != null) return null
    val dv = simplemodelview.ModelDifference.values(a.values, b.values, simplemodelview.ModelDifference.echoFloor(a.style)) ?: return null
    val dp = b.product.copy(id = "difference", title = simplemodelview.ModelDifference.title(a.product, b.product), hasMembers = false, style = simplemodelview.ModelDifference.style(a.style, dv))
    return PaneField(b.grid, dv, dp, dp.style, emptyList(), b.extras)
}

/** [differencePane] for an export that says it is a difference: null when a pane has nothing at this time, an error said to the user when the two cannot be subtracted (never the plain field under a difference's name). */
fun differenceOf(a: PaneField?, b: PaneField?): PaneField? =
    if (a == null || b == null) null else differencePane(a, b) ?: throw NoSecondPane("the difference needs two plain fields on one grid and in the same units")

/** The page's drawing choices for an export. */
class Drawing(val contours: Boolean, val counties: Int, val barbDensity: Int)

/**
 * Everything an export needs, taken from the page when it was asked for. [window] gives the area's window of a grid; [globe] (the page's own drawing of
 * its globe at a pixel size) is used when the area is the globe.
 */
class ExportJob(
    val frames: List<ExportFrame>, val panes: List<ExportPane>, val window: (Grid) -> View, val drawing: Drawing,
    val fileName: (extension: String) -> String, val frameMillis: Int = 250,
    val globe: (suspend (frame: Int, side: Int) -> Pair<Bitmap, PaneField>)? = null,
)

internal class Exporter(private val renderer: MapRenderer, private val gpu: () -> GpuMapEngine? = { null }, private val notice: (String) -> Unit = {}, private val videoDir: () -> File, private val dir: () -> File) {
    /**
     * One picture of the first frame (with both panes in a compare), as a PNG no wider than [size], or null when it cannot be made. When a compare's second pane has nothing at this
     * time, the first alone, and a notice says so.
     */
    suspend fun picture(job: ExportJob, size: VideoSize? = null): File? = withContext(Dispatchers.Default) {
        val both = frameImage(job, 0, GLOBE_EXPORT_SIDE, size?.width ?: 0)
        val single = if (both == null && job.panes.size > 1) ExportJob(job.frames, job.panes.take(1), job.window, job.drawing, job.fileName, job.frameMillis, job.globe) else null
        val image = both ?: single?.let { frameImage(it, 0, GLOBE_EXPORT_SIDE, size?.width ?: 0) }?.also { notice("Only the upper map is shared: the lower one has nothing at this time.") }
            ?: return@withContext null
        val compare = both != null && job.panes.size > 1 && job.globe == null
        image.savePng(File(dir(), (if (compare) "compare_" else "") + job.fileName("png")))
    }

    /** Every frame as a video of the chosen size; [onProgress] gets (done, total). A time one of the panes has nothing for is left out, and a notice says how many (an older picture under a later time would mislead). */
    suspend fun loop(job: ExportJob, size: VideoSize, onProgress: (Int, Int) -> Unit): File? = withContext(Dispatchers.Default) {
        val n = job.frames.size
        if (n < 2) return@withContext null
        val out = File(videoDir(), job.fileName("mp4"))
        var exporter: LoopExporter? = null
        var videoSize: Pair<Int, Int>? = null          // the first picture's: the video's own
        var left = 0
        try {
            for (i in 0 until n) {
                var picture = frameImage(job, i, GLOBE_LOOP_SIDE, size.width)
                if (picture == null) { left++; onProgress(i + 1, n); continue }
                val first = videoSize
                if (first == null) {
                    val (sw, sh) = size.scaled(picture.width, picture.height)
                    if (sw != picture.width) picture = picture.scale(sw, sh)
                    videoSize = picture.width to picture.height
                } else if (picture.width != first.first || picture.height != first.second) picture = fitted(picture, first.first, first.second)
                if (exporter == null) exporter = LoopExporter(out, picture.width, picture.height, size.bitrate(picture.width, picture.height, (1000 / job.frameMillis)), frameMillis = job.frameMillis)
                exporter.add(picture, last = i == n - 1, hold = job.frames[i].hold)
                onProgress(i + 1, n)
            }
            exporter?.finish()
            if (left in 1 until n) notice("$left of $n times are left out of the loop: a map has nothing for them.")
            if (exporter == null) null else out
        } catch (e: Throwable) {          // (out of memory too: an encoder left open would keep the next one from starting)
            exporter?.abort()
            throw e
        }
    }

    /** [picture] whole inside [w] x [h] on white: a frame laid out differently from the first (a line more, a key less) would else be cut off in the video. */
    private fun fitted(picture: Bitmap, w: Int, h: Int): Bitmap {
        val s = minOf(w.toFloat() / picture.width, h.toFloat() / picture.height)
        val out = createBitmap(w, h)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        val dw = picture.width * s
        val left = (w - dw) / 2f
        canvas.drawBitmap(picture, null, android.graphics.RectF(left, 0f, left + dw, picture.height * s), android.graphics.Paint().apply { isFilterBitmap = true })
        return out
    }

    private suspend fun gpuFlat(pf: PaneField, view: View, extras: RenderExtras, d: Drawing): Bitmap? {
        val eng = gpu() ?: run { android.util.Log.d("GpuExport", "flat export drawn by the CPU: no engine"); return null }
        return gpuPicture(eng, renderer, pf, view, extras, d)
    }

    /** One finished picture of frame [i]: header, the pane(s), the color key(s). [maxWidth] limits a compare's width. */
    private suspend fun frameImage(job: ExportJob, i: Int, globeSide: Int, maxWidth: Int): Bitmap? {
        val frame = job.frames[i]
        job.globe?.let { drawGlobe ->
            val (map, pf) = drawGlobe(i, globeSide)
            val lineKey = LineKey.of(pf.product, pf.style, (pf.drawing ?: job.drawing).contours, pf.globeLines, dark = false) + pf.globeKeys
            return renderer.shareImage(map, pf.product, pf.style, frame.header(), pf.members, lineKey, pf.keys)
        }
        val maps = ArrayList<Triple<Bitmap, PaneField, String>>()
        // the keys of every pane: the composer combines what they share
        val lines = ArrayList<simplemodelview.LineDesc>()
        val colorKeys = ArrayList<ColorKey>()
        val marks = ArrayList<LineKeyItem>()
        for (pane in job.panes) {
            val pf = pane.field(i) ?: return null
            val view = (pf.window ?: job.window)(pf.grid)
            val extras = pf.extras(view)
            val d = pf.drawing ?: job.drawing
            val map = gpuFlat(pf, view, extras, d) ?: withContext(Dispatchers.Default) {
                renderer.render(pf.product, pf.style, pf.values, pf.members, view, dark = false, extras.overlays, extras.alerts, d.contours, extras.halo, d.barbDensity, d.counties,
                    underlay = extras.underlay, fieldLines = extras.fieldLines, stations = extras.stations, surfaceWind = extras.surfaceWind, marks = LocationMarks.forExport())
            }
            lines += LineKey.lines(pf.product, pf.style, d.contours, extras.fieldLines, dark = false)
            colorKeys += extras.keys
            marks += extras.lineKeys
            maps += Triple(map, pf, pane.title)
        }
        val (a, pa, ta) = maps[0]
        val lineKey = LineKey.items(lines) + marks.distinctBy { it.text }
        if (maps.size == 1) return renderer.shareImage(a, pa.product, pa.style, frame.header(), pa.members, lineKey, colorKeys)
        val (b, pb, tb) = maps[1]
        return renderer.shareCompareImage(a, b, ta, tb, pa.product, pa.style, pb.product, pb.style, frame.header(), maxWidth, colorKeys, lineKey, pa.members, pb.members)
    }
}
