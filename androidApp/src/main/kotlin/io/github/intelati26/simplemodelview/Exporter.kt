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

internal class Exporter(private val renderer: MapRenderer, private val gpu: () -> GpuMapEngine? = { null }, private val dir: () -> File) {
    /** One picture of the first frame (with both panes in a compare), as a PNG no wider than [size], or null when it cannot be made. */
    suspend fun picture(job: ExportJob, size: VideoSize? = null): File? = withContext(Dispatchers.Default) {
        val image = frameImage(job, 0, GLOBE_EXPORT_SIDE, size?.width ?: 0, HashMap()) ?: return@withContext null
        val compare = job.panes.size > 1 && job.globe == null
        image.savePng(File(dir(), (if (compare) "compare_" else "") + job.fileName("png")))
    }

    /** Every frame as a video of the chosen size; [onProgress] gets (done, total). A frame whose second pane has nothing keeps the last one it had. */
    suspend fun loop(job: ExportJob, size: VideoSize, onProgress: (Int, Int) -> Unit): File? = withContext(Dispatchers.Default) {
        val n = job.frames.size
        if (n < 2) return@withContext null
        val out = File(dir(), job.fileName("mp4"))
        var exporter: LoopExporter? = null
        var videoSize: Pair<Int, Int>? = null          // the first picture's: the video's own
        val last = HashMap<Int, PaneField>()
        try {
            for (i in 0 until n) {
                var picture = frameImage(job, i, GLOBE_LOOP_SIDE, size.width, last)
                if (picture == null) { onProgress(i + 1, n); continue }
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
            if (exporter == null) null else out
        } catch (e: Exception) {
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

    /** The wind stack's level key ("850 mb  700 mb  500 mb", each in its barbs' color) along the bottom left, as the old picture draws it. */
    private fun stackKeyText(view: View): List<GpuTextLayer> {
        val w = view.pixelWidth.toFloat(); val h = view.pixelHeight.toFloat()
        val size = maxOf(14f, w / 70f)
        val paint = android.graphics.Paint().apply { textSize = size; isFakeBoldText = true }
        val inks = listOf(0xFF157A3A.toInt(), 0xFF1F5FBF.toInt(), 0xFFC62828.toInt())
        var x = w / 60f
        val y = h - w / 60f - size * 0.35f
        return simplemodelview.WindProducts.stackLevels.indices.map { i ->
            val label = "${simplemodelview.WindProducts.stackLevels[i]} mb"
            val layer = GpuTextLayer(listOf(GpuLabel(label, x / w, y / h, 0f, 0f, -1)), size, inks[i], 0xE6FFFFFF.toInt(), dots = false)
            x += paint.measureText("$label   ")
            layer
        }
    }

    /**
     * A flat pane drawn by the GPU as the screen draws it: the field, the borders, the contour lines and their labels, the warning and outlook outlines and the location marks.
     * Null for what the GPU does not draw yet (member paintballs, an underlay or overlays, station plots and surface-wind barbs, wind stacks, halos), which the old picture draws.
     */
    private suspend fun gpuFlat(pf: PaneField, view: View, extras: RenderExtras, d: Drawing): Bitmap? {
        fun no(why: String): Bitmap? { android.util.Log.d("GpuExport", "flat export drawn by the CPU: $why"); return null }
        val eng = gpu() ?: return no("no engine")
        if (eng.off || eng.mode() != 4) return no("engine off")
        if (extras.overlays.any { it.source == null && !it.marker } || extras.underlay?.source == null && extras.underlay != null || extras.fieldLines.any { it.dashed } || false) return no("extras: underlay ${extras.underlay != null} overlays ${extras.overlays.count { it.source == null }} lines ${extras.fieldLines.size} stations ${extras.stations.size} halo ${extras.halo} wind ${extras.surfaceWind != null}")
        if (simplemodelview.PaintballLines.isPaintballLines(pf.product.id)) return no("paintball lines")
        val level = simplemodelview.WindProducts.planeLevel(pf.product.id)
        val cells = pf.product.grid.cells
        val windPlanes = level != null && simplemodelview.WindProducts.hasPlanes(pf.values, cells)
        if (level != null && (!windPlanes || WindDraw.streamlines)) return no("wind product without planes, or streamlines")
        if (WindDraw.vorticity && pf.product.grid == simplemodelview.Grid.REFS) return no("vorticity")
        val field = (if (windPlanes) eng.field(pf.style, pf.values.copyOfRange(0, cells), view) else if (pf.members.isNotEmpty()) eng.field(pf.style, pf.values, view, pf.members) else eng.fieldOn(pf.style, pf.values, pf.grid, view, null, if (extras.halo) 1 else 0, smooth = false)) ?: return no("no GPU field")
        fun overlayField(o: Overlay): GpuField? { val src = o.source ?: return null; return eng.fieldOn(src.style, src.values, src.grid ?: view.grid, view, if (src.grid != null && src.grid.id != view.grid.id) o.dst else null, if (o.halo) 1 else if (o.bold) 2 else 0, src.smooth) }
        val underField = extras.underlay?.let { overlayField(it) ?: return no("no GPU field for the underlay") }
        val overlayFields = extras.overlays.filter { it.source != null }.map { overlayField(it) ?: return no("no GPU field for an overlay") }
        val markLayers = extras.overlays.filter { it.source == null && it.marker }.flatMap { eng.markerLayers(it.bitmap, it.markerScale, it.markerColor) ?: return no("too many marker colors") }
        val lines = eng.layers(view, false, false, d.counties) ?: return no("no GPU lines")
        val k = (view.pixelWidth / android.content.res.Resources.getSystem().displayMetrics.widthPixels.toFloat()).coerceAtLeast(1f)
        val stackKey = if (windPlanes && level == simplemodelview.WindProducts.STACK && simplemodelview.WindProducts.isStackFrame(pf.values, cells)) stackKeyText(view) else emptyList()
        val (contours, labels) = withContext(Dispatchers.Default) {
            if (d.contours) eng.traceContours(pf.product, pf.style, pf.values, view, dark = false).let { it?.layers.orEmpty() to it?.labels } else emptyList<GpuLayer>() to null
        }
        val text = labels?.let { listOf(GpuTextLayer(it.labels, it.sizePx * k * 0.6f, it.ink, it.halo, it.dots, it.dotScale)) }.orEmpty() + stackKey
        val windBarbs = if (windPlanes) eng.windBarbs(pf.product, pf.values, view, false, d.barbDensity) ?: return no("wind barbs") else emptyList()
        val barbs = windBarbs + extras.surfaceWind?.let { eng.surfaceWindBarbs(it, view, false, d.barbDensity) ?: return no("surface wind barbs") }.orEmpty()
        // contour lines of other fields (the surface dewpoint, REFS guidance), solid ones: a layer pair and labels each
        val fieldLineLayers = ArrayList<GpuLayer>()
        val fieldLineText = ArrayList<GpuTextLayer>()
        withContext(Dispatchers.Default) {
            for (f in extras.fieldLines) {
                val traced = renderer.fieldLinesFor(f, view)
                fieldLineLayers += GpuExport.widened(eng.contourLayers(traced, view, f.spec.color, false), f.widthScale)
                if (f.labeled) eng.contourLabels(traced, view, f.spec.color, false)?.let { l -> fieldLineText += GpuTextLayer(l.labels, l.sizePx * k * 0.6f, l.ink, l.halo, l.dots, l.dotScale) }
            }
        }
        // station plots: made in this picture's own pixels, so they are not scaled again
        val plotParts = if (extras.stations.isEmpty()) null else eng.plotGraphics(extras.stations, view.pixelWidth.toFloat(), view.pixelHeight.toFloat(), stationTextSize(view.pixelWidth), 1f, false)
        val layers = lines + markLayers + contours + fieldLineLayers + barbs + eng.alertLayers(extras.alerts, view) + eng.markLayers(LocationMarks.forExport(), view, false)
        return GpuExport.flat(view.pixelWidth, view.pixelHeight, 0xFFEDEFF2.toInt(), null, GpuExport.widened(layers, k) + plotParts?.second.orEmpty(), listOfNotNull(underField) + field + overlayFields, text + fieldLineText + plotParts?.first.orEmpty())
    }

    /** One finished picture of frame [i]: header, the pane(s), the color key(s). [maxWidth] limits a compare's width. */
    private suspend fun frameImage(job: ExportJob, i: Int, globeSide: Int, maxWidth: Int, last: HashMap<Int, PaneField>): Bitmap? {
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
        for ((k, pane) in job.panes.withIndex()) {
            val pf = pane.field(i)?.also { last[k] = it } ?: last[k] ?: return null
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
        return renderer.shareCompareImage(a, b, ta, tb, pa.product, pa.style, pb.product, pb.style, frame.header(), maxWidth, colorKeys, lineKey)
    }
}
