package io.github.intelati26.simplemodelview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import simplemodelview.combineKeys
import simplemodelview.KeyBar
import simplemodelview.WinterRadar
import simplemodelview.ContourLine
import simplemodelview.ContourSpec
import simplemodelview.Contours
import simplemodelview.Core
import simplemodelview.Kind
import simplemodelview.PaintballLines
import simplemodelview.Palettes
import simplemodelview.Product
import simplemodelview.Stop
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.WindProducts
import simplemodelview.fixed
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.withClip

/** A second field drawn over the data (under the map lines): [bitmap] has one pixel per cell of its own window and is stretched onto [dst], in pixels of the base picture. */
class Overlay(
    val bitmap: Bitmap, val dst: android.graphics.RectF, val bold: Boolean, val marker: Boolean = false, val markerScale: Float = 1f,
    /** Edge the shapes in black with a white halo outside (hail swaths, rotation tracks). */
    val halo: Boolean = false,
    /** Markers: the color of every cross (0xRRGGBB) when it stands for an age (1 / 5 / 15 / 30 min); null: each cross takes its cell's color. */
    val markerColor: Int? = null,
    /** The values and colors the bitmap was drawn from, on the picture's own grid: what lets the GPU draw the layer itself (a flat export); null: only the bitmap is known. */
    val source: OverlaySource? = null,
)

/** What a bitmap overlay was drawn from: the values on [grid] (null: the picture's own) in [style]; [smooth]: blended between cells (the bitmap's own pixels are finer than the cells). */
class OverlaySource(val values: FloatArray, val style: Style, val grid: simplemodelview.Grid? = null, val smooth: Boolean = false)

/** The dashes of a line drawn twice as wide are longer, their gaps more so: the round ends of the dashes would close the usual ones. */
internal const val WIDE_DASH = 1.6f
internal const val WIDE_GAP = 2.2f

/**
 * An alert outline in pixels of the base picture: [rings] as x0, y0, x1, y1, ... A watch or warning is filled faintly; a discussion is dashed.
 * [open]: the rings are lines, not outlines (LightningCast contours): not closed, not filled, a little thinner.
 * [combined]: the rings are one polygon (the outer ring, then its holes), filled together by the even-odd rule so a hole stays empty (SPC outlooks).
 */
class AlertDraw(val rings: List<FloatArray>, val color: Int, val dashed: Boolean, val fill: Boolean, val combined: Boolean = false, val open: Boolean = false, val hatch: Int = 1, val strong: Boolean = false, val shade: Boolean = false, val heavy: Boolean = false, val weight: Float = 1f,
    /** Shaded: the rings after the first are holes, cut out of the shade (and outlined) instead of being one more piece of a patchwork. */ val holes: Boolean = false,
    /** A warning's outline, drawn above the other lines: 1 the outline itself (full color, solid black edge), 2 the dashes of its flag over it. 0: anything else. */
    val warning: Int = 0,
    /** Twice as wide ([simplemodelview.WarningLook]): 2 on this picture, 1 only when zoomed in further than it (the GPU's lines; a picture stays as it is), 0 never. */
    val wide: Int = 0)   // 1 = "/", 2 = "\\", 3 = both

/**
 * Contour lines of a second field (the dewpoint under the MRMS radar): [values] on [grid] (the picture's own grid), shown in [style]'s units at [spec]'s levels.
 * [key] names the field and frame, so its lines are traced once and reused while it stays the same (an hourly field under a loop of 2-minute scans).
 * [dst]: the field is on a coarser grid of its own (a smooth model field needs no 1 km cells), whose whole extent covers this rectangle of the picture;
 * null: it is on the picture's grid. The globe ignores it (it places every line by latitude and longitude).
 */
class FieldLines(val values: FloatArray, val grid: simplemodelview.Grid, val style: Style, val spec: ContourSpec, val key: String, val dst: android.graphics.RectF? = null, val name: String = "",
    /** Drawn dashed (the model's line beside the radar's solid one), and without level labels. */
    val dashed: Boolean = false, val labeled: Boolean = true,
    /** The lines' width against the usual (the radar widget's temperature lines are heavier: a small picture). */
    val widthScale: Float = 1f)

/** How many barbs the density levels (1 to 5) put across a picture's width: 10 (sparse) to 42, about what SPC's mesoanalysis charts draw across the country; the default is 24. */
internal fun barbsAcross(barbDensity: Int): Float = when (barbDensity) { 1 -> 10f; 2 -> 16f; 3 -> 24f; 4 -> 34f; else -> 42f }

/** A strike cross: the length of each arm from the middle, and the widths of its color and its dark rim, in pixels of a 900 pixel wide picture. */
internal const val MARKER_ARM = 6.8f
internal const val MARKER_INK = 3.0f
internal const val MARKER_RIM = 5.6f

/** Draws one finished map picture: background, data (native rasteriser), an optional overlay, lines. */
/** What [MapRenderer.render] draws: the whole picture, or (for a compare) only the product's own part on a see-through bitmap, or only what lies over it (lines, stations, alerts). */
enum class RenderPart { All, Field, Over }

/**
 * A surface wind for barbs over a picture: planes in the wind products' layout (knots) on the wind's own grid, east and north from true north ([trueFrame]) or along the
 * grid's axes (the HRRR and RRFS files, like the REFS ones). The MRMS surface analysis, the NBM's speed and direction, and the hourly models' 10 m wind.
 */
class SurfaceWind(val grid: simplemodelview.Grid, val planes: FloatArray, /** The gust in the same layout: drawn as a red barb under each (its excess over the wind). */ val gust: FloatArray? = null,
    val trueFrame: Boolean = true)

val VORTICITY_STYLE = Style(Kind.Banded, listOf(Stop(14.0, 0xFFF176), Stop(18.0, 0xFFC107), Stop(22.0, 0xFF7043), Stop(26.0, 0xE53935), Stop(31.0, 0xD81B60), Stop(37.0, 0x8E24AA), Stop(45.0, 0x4A148C)), hideBelow = 14.0, units = "10-5 /s", digits = 0, top = 55.0, opacity = 0.75)

class MapRenderer(private val core: Core, private val lines: MapLines) {
    /** The GPU engine for [render]'s `gpu` option (its own: it keeps the line layers it traced and its own failure switch). */
    internal val gpuEngine: GpuMapEngine by lazy { GpuMapEngine(core, this) }

    /** The distance from the left to the right edge of [view], along its middle row. */
    fun kilometersAcross(view: View): Double {
        val row = view.row0 + view.rows / 2.0
        val a = core.gridToLatLon(view.grid, view.col0.toDouble(), row)
        val b = core.gridToLatLon(view.grid, (view.col0 + view.cols).toDouble(), row)
        val east = ((b[1] - a[1] + 540.0) % 360.0 - 180.0) * Math.cos(Math.toRadians((a[0] + b[0]) / 2))
        return Math.hypot(east, b[0] - a[0]) * 111.2
    }

    fun render(product: Product, style: Style, values: FloatArray, memberNames: List<String>, view: View, dark: Boolean, overlays: List<Overlay> = emptyList(), alerts: List<AlertDraw> = emptyList(), contours: Boolean = false, halo: Boolean = false, barbDensity: Int = DEFAULT_BARB_DENSITY, counties: Int = 0, barbZoom: Float = 1f,
               /** A field under the data (the MRMS temperature): stretched over the whole picture, smoothly, before the data is drawn. */
               underlay: Overlay? = null, fieldLines: List<FieldLines> = emptyList(), stations: List<StationPlot> = emptyList(),
               /** The color behind the data (default: the map's own grays); white for a picture that is laid out with others on white. */
               background: Int? = null, part: RenderPart = RenderPart.All, surfaceWind: SurfaceWind? = null,
               /** Off for a layer that only adds to a picture that already has its borders. */
               borders: Boolean = true, stationGrowth: Float = 1f,
               /** The 500 mb wind as streamlines (true) or barbs (false), whatever the map's setting; null: the setting ([WindDraw.streamlines]). A stack keeps its 850 / 700 mb barbs when this is true. */
               streamlines500: Boolean? = null,
               /** Highways (under the borders and everything after them), city names and storm reports. */
               extras: MapExtras? = null,
               /** A picture drawn over more than what is on screen (a margin for the drag): symbols are sized as if it were this many times narrower. */
               symbolWiden: Float = 1f,
               /** Off when the GPU draws the wind barbs (the stack's level key is still drawn). */
               windBarbs: Boolean = true,
               /** Location markers (exports only; the screen's are the GPU's): a dot for a saved place, a dot in a circle for the GPS position. */
               marks: List<LocationMark> = emptyList(),
               /** Try the GPU first (the same field, line and text layers the screen draws, into an off-screen surface); the native picture below is the fallback for what it does not draw. Not on the main thread. */
               gpu: Boolean = false): Bitmap {
        if (gpu && part == RenderPart.All && borders && symbolWiden == 1f && stationGrowth == 1f && streamlines500 != true && windBarbs &&
            (extras == null || (extras.cities.isEmpty() && extras.reports.isEmpty())) && android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            val picture = try {
                kotlinx.coroutines.runBlocking {
                    gpuPicture(gpuEngine, this@MapRenderer, PaneField(view.grid, values, product, style, memberNames), view, RenderExtras(overlays, alerts, underlay, fieldLines, stations, halo, surfaceWind),
                        Drawing(contours, counties, barbDensity), dark, background ?: if (dark) 0xFF202428.toInt() else 0xFFEDEFF2.toInt(), marks, extras?.roads == true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            if (picture != null) return picture
        }
        // counted for retiring this path: which pages still reach the CPU picture, for which product and part (Settings → Developer, and adb logcat -s CpuRender)
        CpuRenderStats.record(part.name, product.id, gpu, Throwable().stackTrace.firstOrNull { !it.className.contains("MapRenderer") && !it.className.startsWith("kotlin") && !it.className.startsWith("java") }?.let { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" })
        val fieldPart = part != RenderPart.Over
        val overPart = part != RenderPart.Field
        val pictureStart = System.nanoTime()
        val w = view.pixelWidth
        val h = view.pixelHeight
        val sw = (w / symbolWiden).toInt()        // (what sizes are relative to)
        val argb = IntArray(if (fieldPart) w * h else 0)
        val memberRgb = IntArray(PaintballLines.MEMBER_SLOTS) { Palettes.memberColors[if (it < 10) memberNames.getOrNull(it) else PaintballLines.extraNames.getOrNull(it - 10)] ?: 0x808080 }
        val paintLines = PaintballLines.isPaintballLines(product.id)
        // the probability contours lie over the model's own paintball (each member's cells over the threshold in its color): the mask is the same
        if (fieldPart) Timings.timed("raster") { core.render(values, view, if (paintLines) Style(Kind.Paintball, units = "members") else style, memberRgb, argb) }
        if (halo && fieldPart) outline(argb, w, h, edgeFor(w))
        val picture = argb
        val bitmap = createBitmap(w, h)
        val canvas = Canvas(bitmap)
        if (part == RenderPart.All) canvas.drawColor(background ?: if (dark) 0xFF202428.toInt() else 0xFFEDEFF2.toInt())
        if (fieldPart && underlay != null) Timings.timed("underlay") { canvas.drawBitmap(underlay.bitmap, null, underlay.dst, Paint().apply { isFilterBitmap = true }) }
        if (fieldPart && paintLines) drawPaintballLines(canvas, product, values, memberNames, view, dark, w)   // the member cells go over the contours
        if (fieldPart) canvas.drawBitmap(Bitmap.createBitmap(picture, w, h, Bitmap.Config.ARGB_8888), 0f, 0f, if (paintLines) Paint().apply { alpha = 0x90 } else null)
        if (fieldPart) for (overlay in overlays) {
            if (overlay.marker) { drawMarkers(canvas, overlay, w); continue }
            if (overlay.halo) { drawHaloed(canvas, overlay, w, h); continue }
            val paint = Paint().apply { isFilterBitmap = false }       // cells stay crisp
            canvas.drawBitmap(overlay.bitmap, null, overlay.dst, paint)
            if (overlay.bold) for ((dx, dy) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {   // a pixel of weight for single cells (a strike, a thin track)
                val r = android.graphics.RectF(overlay.dst); r.offset(dx, dy)
                canvas.drawBitmap(overlay.bitmap, null, r, paint)
            }
        }
        // REFS: the absolute vorticity of the wind at the level, worked out from its u and v (a translucent layer under the lines and barbs); the GFS page has its own, from the model's field
        if (fieldPart && WindDraw.vorticity && product.grid == simplemodelview.Grid.REFS) Timings.timed("vorticity") {
            vorticityOf(product, values)?.let { zeta ->
                val argb = IntArray(view.pixelWidth * view.pixelHeight)
                core.render(zeta, view, VORTICITY_STYLE, IntArray(10), argb)
                canvas.drawBitmap(Bitmap.createBitmap(argb, view.pixelWidth, view.pixelHeight, Bitmap.Config.ARGB_8888), 0f, 0f, null)
            }
        }
        if (overPart && extras?.roads == true && kilometersAcross(view) <= ROADS_MAX_KM) Timings.timed("lines") { lines.draw(canvas, view, dark, roadsOnly = true) }
        if (overPart && borders) Timings.timed("lines") { lines.draw(canvas, view, dark, counties) }
        if (fieldPart && contours) Contours.specFor(product.id, style.units)?.let { spec -> Timings.timed("contours") { drawContourLines(canvas, Contours.lines(values, product.grid, view, style, spec, every = every(view.cols)), spec.color, dark, sw) } }
        if (overPart) WindProducts.planeLevel(product.id)?.let { level ->
            if (WindProducts.hasPlanes(values, product.grid.cells)) drawWind(canvas, product, values, level, view, dark, sw, contours, barbDensity, barbZoom, windBarbs, streamlines500)
        }
        if (overPart) for (f in fieldLines) Timings.timed("contours") { drawContourLines(canvas, fieldLinesFor(f, view), f.spec.color, dark, sw, f.dashed, f.labeled, f.widthScale) }
        if (overPart && surfaceWind != null) Timings.timed("barbs") {      // laid out for what is on screen, like the wind products' barbs
            val lineWidth = (maxOf(1.2f, sw / 1300f) * barbZoom).coerceAtLeast(0.6f)
            drawWindBarbs(canvas, core, FlatProjector(core, view, view.pixelWidth, view.pixelHeight), surfaceWind.grid, surfaceWind.planes, 10, dark, sw * barbZoom / barbsAcross(barbDensity), lineWidth, 2f * barbZoom, trueFrame = surfaceWind.trueFrame, keyScale = barbZoom, gusts = surfaceWind.gust)
        }
        if (overPart && alerts.isNotEmpty()) drawAlerts(canvas, alerts, sw)
        val place: PlaceProjection = { lat, lon ->
            val s = view.scale.toFloat() / view.step
            val g = core.latLonToGrid(view.grid, lat, lon)
            doubleArrayOf((g[0] - view.col0 + 0.5) * s, (view.row0 + view.rows - 0.5 - g[1]) * s)
        }
        if (overPart && extras != null) drawCities(canvas, extras.cities, place, w, h, dark, stationGrowth, stations.map { it.x to it.y } + extras.reports.map { r -> place(r.lat, r.lon)!!.let { it[0].toFloat() to it[1].toFloat() } })
        if (overPart && stations.isNotEmpty()) Timings.timed("stations") { drawStationPlots(canvas, stations, dark, (w * stationGrowth).toInt()) }
        if (overPart && extras != null) drawReports(canvas, extras.reports, place, w, h, dark, stationGrowth, labels = stationGrowth > 1f)
        if (overPart && marks.isNotEmpty()) drawLocationMarks(canvas, marks, place, w)
        Timings.record("picture", (System.nanoTime() - pictureStart) / 1_000_000)
        return bitmap
    }

    /** The absolute vorticity (10^-5 per second) of the wind at the level of a REFS wind product, from its u and v planes; null for anything else. */
    fun vorticityOf(product: Product, values: FloatArray): FloatArray? {
        if (product.grid != simplemodelview.Grid.REFS) return null
        val level = WindProducts.planeLevel(product.id) ?: return null
        val cells = product.grid.cells
        if (!WindProducts.hasPlanes(values, cells)) return null
        val stack = level == WindProducts.STACK && WindProducts.isStackFrame(values, cells)
        val uv = if (stack) WindProducts.stackU(WindProducts.stackLevels.lastIndex) to WindProducts.stackV(WindProducts.stackLevels.lastIndex) else WindProducts.U to WindProducts.V
        val u = values.copyOfRange(cells * uv.first, cells * (uv.first + 1)); val v = values.copyOfRange(cells * uv.second, cells * (uv.second + 1))
        val grid = product.grid
        return simplemodelview.Vorticity.absolute(u, v, grid.columns, grid.rows, 3000.0) { c, r -> core.gridToLatLon(grid, c, r)[0] }
    }

    private fun drawLocationMarks(canvas: Canvas, marks: List<LocationMark>, place: PlaceProjection, width: Int) {
        val r = maxOf(6f, width / 150f)
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2FFFFFF.toInt() }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = r * 0.35f; color = 0xFF1E88E5.toInt() }
        val ringEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = r * 0.35f + 2f; color = 0xF2FFFFFF.toInt() }
        for (m in marks) {
            val p = place(m.lat, m.lon) ?: continue
            val x = p[0].toFloat(); val y = p[1].toFloat()
            if (m.gps) { canvas.drawCircle(x, y, r * 2.4f, ringEdge); canvas.drawCircle(x, y, r * 2.4f, ring) }
            canvas.drawCircle(x, y, r + 1.5f, edge)
            fill.color = if (m.gps) 0xFF1E88E5.toInt() else 0xFF1565C0.toInt()
            canvas.drawCircle(x, y, r, fill)
        }
    }

    /** The borders (and counties) of [view] alone, on nothing: what stands in a picture's place while it is made. */
    fun basemap(view: View, dark: Boolean, counties: Int): Bitmap =
        createBitmap(view.pixelWidth, view.pixelHeight).also { lines.draw(Canvas(it), view, dark, counties) }

    // the traced lines of the last few fields and views (a loop over an hourly field draws the same lines on every frame of the hour)
    private val fieldLineCache = LinkedHashMap<Pair<String, View>, List<ContourLine>>(8, 0.75f, true)

    /** Traces [f]'s lines for [view] ahead of the picture that will draw them. */
    fun prepare(f: FieldLines, view: View) { fieldLinesFor(f, view) }

    internal fun fieldLinesFor(f: FieldLines, view: View): List<ContourLine> = synchronized(fieldLineCache) {
        val key = f.key to view
        fieldLineCache[key] ?: traceField(f, view).also {
            fieldLineCache[key] = it
            while (fieldLineCache.size > 8) fieldLineCache.remove(fieldLineCache.keys.first())
        }
    }

    /** Across the whole country a field's lines are traced from every third cell: a fraction of the work, much the same lines. */
    private fun every(cellsAcross: Int) = if (cellsAcross > 1200) 3 else 1

    private fun traceField(f: FieldLines, view: View): List<ContourLine> {
        val dst = f.dst ?: return Contours.lines(f.values, f.grid, view, f.style, f.spec, every = every(view.cols))
        val g = f.grid
        val whole = View("field", 0, 0, g.columns, g.rows, 1, 1, g)
        val sx = dst.width() / g.columns
        val sy = dst.height() / g.rows
        return Contours.lines(f.values, g, whole, f.style, f.spec, every = every(whole.cols)).map { line ->
            val p = line.points
            val q = FloatArray(p.size)
            var k = 0
            while (k + 1 < p.size) { q[k] = dst.left + p[k] * sx; q[k + 1] = dst.top + p[k + 1] * sy; k += 2 }
            ContourLine(line.level, line.bold, q, line.label, line.labelAt, line.closed, line.rail)
        }
    }

    /** Lines of the share of members at or above the threshold (10 / 30 / 50 / 70 / 90 %), blurred over a neighborhood; one color per level, the 50 % line heavier. */
    private fun drawPaintballLines(canvas: Canvas, product: Product, mask: FloatArray, memberNames: List<String>, view: View, dark: Boolean, pictureWidth: Int) {
        val cells = product.grid.cells
        if (mask.size < cells) return
        val grid = product.grid
        val share = simplemodelview.PaintballLines.share(mask, grid.columns, grid.rows, memberNames.size.takeIf { it > 0 } ?: 10)
        val spec = ContourSpec(10.0, boldEvery = 50.0, labelSuffix = "%")
        val lines = Contours.lines(share, product.grid, view, Style(), spec, smoothing = 1, levelsOverride = PaintballLines.levels)
        drawPaintballContourLines(canvas, lines + PaintballLines.outlines(mask, grid, view), dark, pictureWidth)
    }

    /** A wind product's height contours (from its height plane) and barbs (from its u / v planes), over the speed colors. */
    private fun drawWind(canvas: Canvas, product: Product, values: FloatArray, level: Int, view: View, dark: Boolean, pictureWidth: Int, contours: Boolean, barbDensity: Int, barbZoom: Float = 1f, barbs: Boolean = true, streamlines500: Boolean? = null) {
        val cells = product.grid.cells
        val stack = level == WindProducts.STACK && WindProducts.isStackFrame(values, cells)
        if (contours) Contours.specFor("z${if (level == WindProducts.STACK) 500 else level}", "m")?.let { spec ->
            Timings.timed("contours") {
                // across the whole country the heights are traced from every third cell (9 km): they are far smoother than that
                val lines = Contours.lines(WindProducts.plane(values, cells, WindProducts.HEIGHT), product.grid, view, Style(), spec, every = if (view.cols > 1200 && product.grid == simplemodelview.Grid.REFS) 3 else 1)
                drawContourLines(canvas, lines, spec.color, dark, pictureWidth)
            }
        }
        // barbs across the picture's width, whatever area it shows (a sector gets as many as the whole country): 12 (sparse) to 56 (dense); 42 is about what SPC's
        // mesoanalysis charts draw across the country (one barb per 24 pixels of a 1000 pixel chart). [barbZoom]: the fraction of the picture on screen (pinch-zoom):
        // the barbs are laid out for what is shown, so they keep their size on screen as the picture is magnified. Drawn by the code the globe uses too.
        val across = barbsAcross(barbDensity) * if (stack) STACK_DENSITY else 1f
        val spacing = pictureWidth * barbZoom / across
        val lineWidth = (maxOf(1.2f, pictureWidth / 1300f) * barbZoom).coerceAtLeast(0.6f)      // SPC's mesoanalysis barbs are drawn with thin lines
        if (streamlines500 == true && stack) {
            // the widget's choice: the 500 mb jet as streamlines, the 850 / 700 mb barbs kept (the low-level jet stays readable)
            val k = WindProducts.stackLevels.indexOf(500)
            Timings.timed("streamlines") { drawStreamlines(canvas, product.grid, values, WindProducts.stackU(k) to WindProducts.stackV(k), view, dark, pictureWidth * barbZoom / barbsAcross(barbDensity), (maxOf(1.4f, pictureWidth / 1000f) * barbZoom).coerceAtLeast(0.8f), barbZoom) }
            Timings.timed("barbs") { drawWindBarbs(canvas, core, FlatProjector(core, view, view.pixelWidth, view.pixelHeight), product.grid, values, level, dark, spacing, lineWidth, 2f * barbZoom, trueFrame = false, keyScale = barbZoom, glyphs = barbs, skipSet = k) }
            return
        }
        if ((streamlines500 ?: WindDraw.streamlines) && (level == 500 || level == WindProducts.STACK) && WindProducts.hasPlanes(values, cells)) {
            // streamlines of the 500 mb wind in place of the barbs (the stack's 500 mb set is its third)
            val uv = if (stack) WindProducts.stackU(WindProducts.stackLevels.lastIndex) to WindProducts.stackV(WindProducts.stackLevels.lastIndex) else WindProducts.U to WindProducts.V
            Timings.timed("streamlines") { drawStreamlines(canvas, product.grid, values, uv, view, dark, pictureWidth * barbZoom / barbsAcross(barbDensity), (maxOf(1.4f, pictureWidth / 1000f) * barbZoom).coerceAtLeast(0.8f), barbZoom) }
            return
        }
        Timings.timed("barbs") { drawWindBarbs(canvas, core, FlatProjector(core, view, view.pixelWidth, view.pixelHeight), product.grid, values, level, dark, spacing, lineWidth, 2f * barbZoom, trueFrame = false, keyScale = barbZoom, glyphs = barbs) }
    }

    /** Diagonal lines inside [path] instead of a solid fill, so what is underneath stays readable. */
    private fun hatchInside(canvas: Canvas, path: android.graphics.Path, paint: Paint, gap: Float, kind: Int = 1) {
        val box = android.graphics.RectF().also { path.computeBounds(it, true) }
        canvas.withClip(path) {
            var x = box.left - box.height()
            if (kind and 1 != 0) while (x < box.right) { drawLine(x, box.bottom, x + box.height(), box.top, paint); x += gap }
            if (kind and 2 != 0) {
                x = box.left
                while (x < box.right + box.height()) { drawLine(x, box.bottom, x - box.height(), box.top, paint); x += gap }
            }
        }
    }

    /** Alert outlines over everything else: a dark casing under a colored line so they read on any background. */
    internal fun drawAlerts(canvas: Canvas, alerts: List<AlertDraw>, pictureWidth: Int) {
        val width = maxOf(2f, pictureWidth / 600f)
        val casing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = width + 2f; color = 0x4D000000.toInt(); strokeJoin = Paint.Join.ROUND }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = width; strokeJoin = Paint.Join.ROUND }
        val baseHatch = maxOf(1f, pictureWidth / 1400f)
        val hatch = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = baseHatch }
        val gap = maxOf(12f, pictureWidth / 80f)
        val shadeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        for (a in alerts.sortedBy { if (it.warning > 0) 1 else 0 }) {
            line.strokeWidth = (if (a.open) width * 0.75f else width) * (if (a.heavy) 1.6f else 1f) * a.weight * (if (a.wide == 2) 2f else 1f)
            casing.strokeWidth = line.strokeWidth + (if (a.warning == 1) width else 2f)
            line.color = (if (a.warning > 0) 0xFF000000.toInt() else if (a.weight > 1f) 0xF2000000.toInt() else if (a.heavy) 0xCC000000.toInt() else 0x66000000) or a.color
            casing.color = if (a.warning == 1) 0xFF000000.toInt() else if (a.warning == 2) 0 else if (a.weight > 1f) 0x99000000.toInt() else 0x4D000000
            line.pathEffect = if (a.dashed) android.graphics.DashPathEffect(if (a.wide == 2) floatArrayOf(width * 4f * WIDE_DASH, width * 3f * WIDE_GAP) else floatArrayOf(width * 4f, width * 3f), 0f) else null
            casing.pathEffect = line.pathEffect
            shadeFill.color = 0x30000000 or a.color
            hatch.color = (if (a.strong) 0x99000000.toInt() else 0x66000000) or a.color
            hatch.strokeWidth = baseHatch * (if (a.strong) 1.8f else 1f)
            if (a.combined && a.fill) {
                val whole = android.graphics.Path().apply { fillType = android.graphics.Path.FillType.EVEN_ODD }
                for (ring in a.rings) {
                    if (ring.size < 6) continue
                    whole.moveTo(ring[0], ring[1])
                    var i = 2
                    while (i + 1 < ring.size) { whole.lineTo(ring[i], ring[i + 1]); i += 2 }
                    whole.close()
                }
                if (a.strong) hatchInside(canvas, whole, hatch, gap, a.hatch)   // only the CIG / significant areas are hatched
            }
            // a watch is a patchwork of counties: shade and hatch each, but outline only the outer edge of the union, not the county lines inside it
            var outer: android.graphics.Path? = null
            if (a.shade && !a.holes && a.rings.size > 1) {
                outer = unionOf(a.rings)
            }
            if (a.shade && a.holes && a.fill && !a.combined) {          // one piece with holes: filled once, the even-odd rule leaves the holes out
                val whole = android.graphics.Path().apply { fillType = android.graphics.Path.FillType.EVEN_ODD }
                for (ring in a.rings) {
                    if (ring.size < 6) continue
                    whole.moveTo(ring[0], ring[1])
                    var i = 2
                    while (i + 1 < ring.size) { whole.lineTo(ring[i], ring[i + 1]); i += 2 }
                    whole.close()
                }
                canvas.drawPath(whole, shadeFill)
            }
            for (ring in a.rings) {
                if (ring.size < 6) continue
                val path = android.graphics.Path()
                path.moveTo(ring[0], ring[1])
                var i = 2
                while (i + 1 < ring.size) { path.lineTo(ring[i], ring[i + 1]); i += 2 }
                if (!a.open) path.close()
                if (a.fill && !a.combined) { if (a.shade && !a.holes) canvas.drawPath(path, shadeFill); if (a.strong) hatchInside(canvas, path, hatch, gap, a.hatch) }
                if (outer == null) { canvas.drawPath(path, casing); canvas.drawPath(path, line) }
            }
            outer?.let { canvas.drawPath(it, casing); canvas.drawPath(it, line) }
        }
    }

    /**
     * The outer edge of many outlines taken together, or null when it cannot be made. A day's forecast hazards are thousands of county and zone outlines, so the points
     * are put on whole pixels (what falls on the same pixel is dropped; a shared border stays shared) and the outlines are merged in pairs, then the pairs, and so on:
     * adding them one at a time to one growing shape takes minutes.
     */
    internal fun unionOf(rings: List<FloatArray>): android.graphics.Path? {
        var parts = rings.mapNotNull { ring ->
            if (ring.size < 6) return@mapNotNull null
            val p = android.graphics.Path()
            var x = Math.round(ring[0]).toFloat(); var y = Math.round(ring[1]).toFloat()
            p.moveTo(x, y)
            var points = 1
            var i = 2
            while (i + 1 < ring.size) {
                val nx = Math.round(ring[i]).toFloat(); val ny = Math.round(ring[i + 1]).toFloat()
                if (nx != x || ny != y) { p.lineTo(nx, ny); x = nx; y = ny; points += 1 }
                i += 2
            }
            p.close()
            p.takeIf { points >= 3 }
        }
        while (parts.size > 1) {
            parts = parts.chunked(2).map { pair ->
                if (pair.size == 2 && !pair[0].op(pair[1], android.graphics.Path.Op.UNION)) return null
                pair[0]
            }
        }
        return parts.firstOrNull()
    }

    /**
     * One cross per non-empty cell (strikes; a cell is far too small to see at map scale), as wxqt draws them: a colored "+" on a dark one so it reads on any
     * color, a little larger than wxqt's. It keeps the cell's color and opacity; an older, larger window (markerScale) gets a larger cross.
     */
    private fun drawMarkers(canvas: Canvas, overlay: Overlay, pictureWidth: Int) {
        val bw = overlay.bitmap.width
        val bh = overlay.bitmap.height
        val pixels = IntArray(bw * bh)
        overlay.bitmap.getPixels(pixels, 0, bw, 0, 0, bw, bh)
        val unit = maxOf(1f, pictureWidth / 900f) * overlay.markerScale
        val arm = MARKER_ARM * unit
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = MARKER_INK * unit; strokeCap = Paint.Cap.BUTT }
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = MARKER_RIM * unit; strokeCap = Paint.Cap.BUTT; color = Color.BLACK }
        val cw = overlay.dst.width() / bw
        val ch = overlay.dst.height() / bh
        for (i in pixels.indices) {
            val c = pixels[i]
            val alpha = c ushr 24
            if (alpha == 0) continue
            val x = overlay.dst.left + (i % bw + 0.5f) * cw
            val y = overlay.dst.top + (i / bw + 0.5f) * ch
            ink.color = overlay.markerColor?.let { (alpha shl 24) or it } ?: c
            rim.alpha = maxOf(alpha * 2 / 3, 90)         // (even a 20 % shadow gets a visible rim)
            canvas.drawLine(x - arm, y, x + arm, y, rim); canvas.drawLine(x, y - arm, x, y + arm, rim)
            canvas.drawLine(x - arm, y, x + arm, y, ink); canvas.drawLine(x, y - arm, x, y + arm, ink)
        }
    }

    /** How many pixels a thin shape (a rotation track one cell wide) is thickened by on a wide picture, so it still shows at the scale of the whole country. */
    private fun growFor(pictureWidth: Int) = if (pictureWidth >= 800) 1 + maxOf(0, pictureWidth - 2000) / 2500 else 0

    /** Thickens the shapes (pixels with any opacity) by [r] pixels: a clear pixel takes the most opaque neighbor within [r] along the row, then along the column. */
    private fun grow(px: IntArray, w: Int, h: Int, r: Int) {
        if (r <= 0) return
        val row = IntArray(w)
        for (j in 0 until h) {
            System.arraycopy(px, j * w, row, 0, w)
            for (i in 0 until w) {
                if ((row[i] ushr 24) != 0) continue
                var best = 0
                for (k in maxOf(0, i - r)..minOf(w - 1, i + r)) if ((row[k] ushr 24) > (best ushr 24)) best = row[k]
                if (best != 0) px[j * w + i] = best
            }
        }
        val col = IntArray(h)
        for (i in 0 until w) {
            for (j in 0 until h) col[j] = px[j * w + i]
            for (j in 0 until h) {
                if ((col[j] ushr 24) != 0) continue
                var best = 0
                for (k in maxOf(0, j - r)..minOf(h - 1, j + r)) if ((col[k] ushr 24) > (best ushr 24)) best = col[k]
                if (best != 0) px[j * w + i] = best
            }
        }
    }

    /** Edge width in picture pixels: 2 on a small picture, 3 on a large one. */
    private fun edgeFor(pictureWidth: Int) = 1 + maxOf(1, pictureWidth / 1200)

    /** A picture's shapes (pixels with any opacity) edged in black and haloed in white, grown first on a wide picture: the globe's hail swaths and rotation tracks. */
    internal fun haloPixels(px: IntArray, w: Int, h: Int) { grow(px, w, h, growFor(w)); outline(px, w, h, edgeFor(w)) }

    /** The overlay drawn at picture resolution, its shapes edged in black and haloed in white (see [outline]). */
    private fun drawHaloed(canvas: Canvas, overlay: Overlay, w: Int, h: Int) {
        val plain = Paint().apply { isFilterBitmap = false }
        try {
            val layer = createBitmap(w, h)
            Canvas(layer).drawBitmap(overlay.bitmap, null, overlay.dst, plain)
            val pixels = IntArray(w * h)
            layer.getPixels(pixels, 0, w, 0, 0, w, h)
            grow(pixels, w, h, growFor(w))
            outline(pixels, w, h, edgeFor(w))
            layer.setPixels(pixels, 0, w, 0, 0, w, h)
            canvas.drawBitmap(layer, 0f, 0f, null)
            layer.recycle()
        } catch (_: OutOfMemoryError) {
            // a very wide picture with the heap nearly full: the overlay without its edge and halo
            canvas.drawBitmap(overlay.bitmap, null, overlay.dst, plain)
        }
    }

    /**
     * wxqt's swath style: the shapes (pixels with any opacity) edged in black, `edge` pixels deep along the border, and a white halo (92 % opaque) on the clear
     * pixels within `edge` pixels of a shape, so a hail swath or a rotation track reads whatever color is under it.
     */
    private fun outline(src: IntArray, w: Int, h: Int, edge: Int) {
        // [src] is changed in place, so which pixels are shapes is read from a mask taken first (7 MB on a 28 MB picture, not another copy)
        val solid = BooleanArray(w * h) { (src[it] ushr 24) != 0 }
        // the clear pixels near a shape: a square dilation of the shapes, one pass along the rows and one along the columns
        val along = BooleanArray(w * h)
        for (j in 0 until h) {
            var i = 0
            while (i < w) {
                if (solid[j * w + i]) for (k in maxOf(0, i - edge)..minOf(w - 1, i + edge)) along[j * w + k] = true
                i += 1
            }
        }
        for (j in 0 until h) for (i in 0 until w) {
            val k = j * w + i
            if (!solid[k]) {
                var near = false
                var jj = maxOf(0, j - edge)
                while (jj <= minOf(h - 1, j + edge) && !near) { near = along[jj * w + i]; jj += 1 }
                if (near) src[k] = HALO
                continue
            }
            var border = false
            var d = 1
            while (d <= edge && !border) {
                border = i - d < 0 || i + d >= w || j - d < 0 || j + d >= h ||
                    !solid[k - d] || !solid[k + d] || !solid[k - d * w] || !solid[k + d * w]
                d += 1
            }
            if (border) src[k] = 0xFF000000.toInt()
        }
    }

    /** The picture to share: a header (product / run / valid time), the map and a color key. */
    fun shareImage(map: Bitmap, product: Product, style: Style, header: String, memberNames: List<String>, lineKey: List<LineKeyItem> = emptyList(), colorKeys: List<ColorKey> = emptyList()): Bitmap {
        val pad = maxOf(12, map.width / 90)
        val titleSize = maxOf(18f, map.width / 48f)
        val legendHeight = (titleSize * 2.6f).toInt()
        val lines = headerLines(header, titleSize * 0.8f, map.width - 2f * pad)
        val titles = wrapWords(product.title, Paint().apply { isAntiAlias = true; textSize = titleSize; isFakeBoldText = true }, map.width - 2f * pad)
        val headerHeight = (titleSize * (3.2f + (lines.size - 1) + (titles.size - 1) * 1.15f)).toInt()
        val keyRows = lineKeyRows(lineKey, map.width - 2 * pad, titleSize * 0.7f)
        val keyHeight = if (keyRows.isEmpty()) 0 else (keyRows.size * titleSize * 1.1f + titleSize * 0.4f).toInt()
        val bars = byFamily(combineKeys(listOf(KeyBar(emptyList(), style, memberNames)) + colorKeys.map { KeyBar(listOf(it.name), it.style, marks = it.marks) }))
        val out = createBitmap(map.width, headerHeight + map.height + barsHeight(bars, legendHeight, titleSize) + keyHeight)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val text = Paint().apply { isAntiAlias = true; color = Color.BLACK; textSize = titleSize; isFakeBoldText = true }
        for ((i, line) in titles.withIndex()) canvas.drawText(line, pad.toFloat(), titleSize * (1.3f + i * 1.15f), text)
        text.isFakeBoldText = false
        text.textSize = titleSize * 0.8f
        for ((i, line) in lines.withIndex()) canvas.drawText(line, pad.toFloat(), titleSize * (2.4f + (titles.size - 1) * 1.15f + i), text)
        canvas.drawBitmap(map, 0f, headerHeight.toFloat(), null)
        val after = drawBars(canvas, bars, product, pad.toFloat(), (headerHeight + map.height).toFloat(), map.width - 2f * pad, legendHeight.toFloat(), titleSize)
        drawLineKey(canvas, keyRows, pad.toFloat(), after + titleSize * 0.2f, titleSize * 0.7f)
        return out
    }

    /** The header's parts (set apart by three spaces) on as many lines as [width] needs; a part wider than a line is broken between its words. */
    private fun headerLines(header: String, textSize: Float, width: Float): List<String> {
        val paint = Paint().apply { isAntiAlias = true; this.textSize = textSize }
        val lines = ArrayList<String>()
        for (part in header.split("   ").filter { it.isNotBlank() }) {
            val joined = if (lines.isEmpty()) part else lines.last() + "   " + part
            if (lines.isNotEmpty() && paint.measureText(joined) <= width) lines[lines.size - 1] = joined else lines += wrapWords(part, paint, width)
        }
        return lines.ifEmpty { listOf("") }
    }

    /** [text] on as many lines as [width] needs, broken between words. */
    private fun wrapWords(text: String, paint: Paint, width: Float): List<String> {
        if (paint.measureText(text) <= width) return listOf(text)
        val lines = ArrayList<String>()
        for (word in text.split(' ').filter { it.isNotEmpty() }) {
            val joined = if (lines.isEmpty()) word else lines.last() + " " + word
            if (lines.isNotEmpty() && paint.measureText(joined) <= width) lines[lines.size - 1] = joined else lines += word
        }
        return lines
    }

    /** The room above a bar: for its name, or just for the unit over its right end. */
    /** The winter radar's style is three color bars in plain dBZ (rain, snow, hail), not one of all its stops. */
    private fun byFamily(bars: List<KeyBar>) = bars.flatMap { bar ->
        if (bar.style != WinterRadar.style) listOf(bar)
        else WinterRadar.keys.map { (family, style) -> KeyBar(listOf(family.label.replaceFirstChar { it.uppercase() }), style) }
    }

    private fun barGap(bar: KeyBar, titleSize: Float) = (titleSize * if (bar.names.isEmpty()) 0.4f else 0.9f).toInt()

    private fun barsHeight(bars: List<KeyBar>, height: Int, titleSize: Float) = bars.sumOf { barGap(it, titleSize) + height }

    /** The color bars, one under the other from [top], each with its layers' names when they are not the picture's own; returns where they end. */
    private fun drawBars(canvas: Canvas, bars: List<KeyBar>, product: Product, x: Float, top: Float, w: Float, h: Float, titleSize: Float): Float {
        var y = top
        val name = Paint().apply { isAntiAlias = true; textSize = titleSize * 0.7f; color = Color.BLACK; isFakeBoldText = true }
        for (bar in bars) {
            y += barGap(bar, titleSize)
            if (bar.names.isNotEmpty()) canvas.drawText(bar.names.joinToString(" \u00B7 "), x, y + h * 0.15f - titleSize * 0.25f, name)
            drawLegend(canvas, bar.style, product, bar.members, x, y, w, h, titleSize * 0.7f, bar.marks)
            y += h
        }
        return y
    }

    /** The line key broken into rows that fit [width]. */
    private fun lineKeyRows(items: List<LineKeyItem>, width: Int, textSize: Float): List<List<LineKeyItem>> {
        if (items.isEmpty()) return emptyList()
        val paint = Paint().apply { isAntiAlias = true; this.textSize = textSize }
        val rows = ArrayList<ArrayList<LineKeyItem>>()
        var used = 0f
        for (i in items) {
            val w = textSize * (2.3f * i.colors.size + 0.3f) + paint.measureText(i.text) + textSize
            if (rows.isEmpty() || used + w > width) { rows.add(ArrayList()); used = 0f }
            rows.last().add(i); used += w
        }
        return rows
    }

    private fun drawLineKey(canvas: Canvas, rows: List<List<LineKeyItem>>, x: Float, y: Float, textSize: Float) {
        val paint = Paint().apply { isAntiAlias = true; this.textSize = textSize; color = Color.BLACK }
        val line = Paint().apply { isAntiAlias = true; strokeWidth = textSize * 0.22f; strokeCap = Paint.Cap.ROUND }
        for ((r, row) in rows.withIndex()) {
            var cx = x
            val base = y + textSize * 1.1f * (r + 1) - textSize * 0.15f
            for (i in row) {
                for ((k, c) in i.colors.withIndex()) {
                    line.color = c; val from = cx + k * textSize * 2.3f
                    canvas.drawLine(from, base - textSize * 0.32f, from + textSize * 2f, base - textSize * 0.32f, line)
                }
                i.dash?.let { c ->
                    val over = Paint(line).apply { color = c; style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT; pathEffect = android.graphics.DashPathEffect(floatArrayOf(textSize * 0.45f, textSize * 0.33f), 0f) }
                    val path = android.graphics.Path().apply { moveTo(cx, base - textSize * 0.32f); lineTo(cx + textSize * 2f, base - textSize * 0.32f) }
                    canvas.drawPath(path, over)
                }
                val textAt = cx + textSize * (2.3f * i.colors.size + 0.1f)
                // words too long for the picture are drawn narrower, not cut off
                paint.color = Color.BLACK; paint.textScaleX = 1f
                val room = canvas.width - textAt - textSize * 0.3f
                val wide = paint.measureText(i.text)
                if (wide > room && room > 0) paint.textScaleX = room / wide
                canvas.drawText(i.text, textAt, base, paint)
                cx = textAt + paint.measureText(i.text) + textSize * 1.2f
            }
        }
    }

    /** The picture to share from a compare: both panes one above the other, each with its name on it and its own color key. */
    fun shareCompareImage(a: Bitmap, b: Bitmap, titleA: String, titleB: String, productA: Product, styleA: Style, productB: Product, styleB: Style, header: String, maxWidth: Int = 0, colorKeys: List<ColorKey> = emptyList(), lineKey: List<LineKeyItem> = emptyList(), membersA: List<String> = emptyList(), membersB: List<String> = emptyList()): Bitmap {
        val w = a.width
        val bScaled = if (b.width == w) b else b.scale(w, (b.height * (w.toFloat() / b.width)).toInt().coerceAtLeast(1))
        val pad = maxOf(12, w / 90)
        val titleSize = maxOf(18f, w / 48f)
        val legendHeight = (titleSize * 2.6f).toInt()
        val lines = headerLines(header, titleSize * 0.8f, w - 2f * pad)
        val titles = wrapWords(simplemodelview.ModelDifference.headline(titleA, titleB), Paint().apply { isAntiAlias = true; textSize = titleSize; isFakeBoldText = true }, w - 2f * pad)
        val headerHeight = (titleSize * (3.2f + (lines.size - 1) + (titles.size - 1) * 1.15f)).toInt()
        val keyRows = lineKeyRows(lineKey, w - 2 * pad, titleSize * 0.7f)
        val keyHeight = if (keyRows.isEmpty()) 0 else (keyRows.size * titleSize * 1.1f + titleSize * 0.4f).toInt()
        val bars = byFamily(combineKeys(listOf(KeyBar(emptyList(), styleA, membersA), KeyBar(emptyList(), styleB, membersB)) + colorKeys.map { KeyBar(listOf(it.name), it.style, marks = it.marks) }))
        val out = createBitmap(w, headerHeight + a.height + bScaled.height + barsHeight(bars, legendHeight, titleSize) + keyHeight)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val text = Paint().apply { isAntiAlias = true; color = Color.BLACK; textSize = titleSize; isFakeBoldText = true }
        for ((i, line) in titles.withIndex()) canvas.drawText(line, pad.toFloat(), titleSize * (1.3f + i * 1.15f), text)
        text.isFakeBoldText = false
        text.textSize = titleSize * 0.8f
        for ((i, line) in lines.withIndex()) canvas.drawText(line, pad.toFloat(), titleSize * (2.4f + (titles.size - 1) * 1.15f + i), text)
        fun pane(map: Bitmap, title: String, top: Int) {
            canvas.drawBitmap(map, 0f, top.toFloat(), null)
            val chip = Paint().apply { color = 0xB0000000.toInt() }
            val label = Paint().apply { isAntiAlias = true; color = Color.WHITE; textSize = titleSize * 0.9f; isFakeBoldText = true }
            val tw = label.measureText(title)
            canvas.drawRect(pad / 2f, top + pad / 2f, pad / 2f + tw + pad, top + pad / 2f + label.textSize * 1.4f, chip)
            canvas.drawText(title, pad.toFloat(), top + pad / 2f + label.textSize * 1.05f, label)
        }
        pane(a, titleA, headerHeight)
        pane(bScaled, titleB, headerHeight + a.height)
        val after = drawBars(canvas, bars, productA, pad.toFloat(), (headerHeight + a.height + bScaled.height).toFloat(), w - 2f * pad, legendHeight.toFloat(), titleSize)
        drawLineKey(canvas, keyRows, pad.toFloat(), after + titleSize * 0.2f, titleSize * 0.7f)
        if (maxWidth in 1 until out.width) return out.scale(maxWidth, (out.height.toLong() * maxWidth / out.width).toInt())     // the chosen picture size
        return out
    }

    /** A compare pane's layers (its field, then the lines over it) flattened on [background] into one picture. */
    fun composeLayers(layers: List<Bitmap>, background: Int): Bitmap {
        val first = layers.first()
        val out = createBitmap(first.width, first.height)
        val canvas = Canvas(out)
        canvas.drawColor(background)
        for (l in layers) canvas.drawBitmap(l, 0f, 0f, null)
        return out
    }

    private fun drawLegend(canvas: Canvas, given: Style, product: Product, members: List<String>, x: Float, y: Float, w: Float, h: Float, textSize: Float, marks: List<Float> = emptyList()) {
        // the color bar's choice, as on the screen: the safe colors put in, the bands outside the range faded
        val choice = ColorChoices.of(given)
        val style = simplemodelview.ColorScales.apply(given, choice?.copy(low = null, high = null))
        val range = choiceRange(style.stops, choice)
        val paint = Paint().apply { isAntiAlias = true; this.textSize = textSize; color = Color.BLACK }
        if (style.kind == Kind.Paintball) {
            val cell = w / 10f
            for (i in 0 until 10) {
                paint.color = 0xFF000000.toInt() or (Palettes.memberColors[members.getOrNull(i)] ?: 0x808080)
                canvas.drawRect(x + i * cell, y + h * 0.15f, x + (i + 1) * cell, y + h * 0.45f, paint)
                paint.color = Color.BLACK
                canvas.drawText(Palettes.memberDisplayName(members.getOrNull(i) ?: ""), x + i * cell, y + h * 0.85f, paint)
            }
            return
        }
        val stops = style.stops
        if (stops.isEmpty()) return
        if (style.kind == Kind.Categorical) {      // swatches with the category names, two lines if needed
            val per = (stops.size + 1) / 2
            val cellW = w / per
            for ((i, stop) in stops.withIndex()) {
                val row = i / per
                val col = i % per
                val top = y + h * (0.1f + 0.45f * row)
                paint.color = 0xFF000000.toInt() or stop.rgb
                canvas.drawRect(x + col * cellW, top, x + col * cellW + textSize, top + textSize, paint)
                paint.color = Color.BLACK
                canvas.drawText(style.labels.getOrElse(i) { "" }, x + col * cellW + textSize * 1.3f, top + textSize * 0.9f, paint)
            }
            return
        }
        val cell = w / stops.size
        for ((i, stop) in stops.withIndex()) {
            paint.color = (if (hiddenBand(i, range)) 0x26000000 else 0xFF000000.toInt()) or stop.rgb
            canvas.drawRect(x + i * cell, y + h * 0.15f, x + (i + 1) * cell, y + h * 0.45f, paint)
        }
        paint.color = Color.BLACK
        val every = maxOf(1, (stops.size * textSize * 3.2f / w).toInt() + 1)
        if (marks.isEmpty()) {
            for ((i, stop) in stops.withIndex()) {
                if (i % every == 0) canvas.drawText(label(stop, style), x + i * cell, y + h * 0.85f, paint)
            }
        } else {
            // the range of what is drawn (the surface fill's coldest and warmest): a line across the bar at each, and its number written bold in the number row, as on the screen
            val white = Paint().apply { color = Color.WHITE; strokeWidth = maxOf(2f, textSize * 0.2f) }
            val black = Paint().apply { color = Color.BLACK; strokeWidth = maxOf(1f, textSize * 0.07f) }
            for (m in marks) {
                val at = x + w * legendPosition(stops, style.top, m)
                canvas.drawLine(at, y + h * 0.12f, at, y + h * 0.48f, white)
                canvas.drawLine(at, y + h * 0.12f, at, y + h * 0.48f, black)
            }
            val f = textSize / 11f              // the screen's small labels are 11 sp: its dp are this many pixels here
            val bold = Paint(paint).apply { isFakeBoldText = true }
            for (n in markedLabels(stops, stops.map { label(it, style) }, style.top, marks, every, w / f)) canvas.drawText(n.text, x + n.x * f, y + h * 0.85f, if (n.mark) bold else paint)
        }
        canvas.drawText(style.units, x + w - textSize * (style.units.length + 1), y + h * 0.15f - 2f, paint)
    }

    companion object {
        private const val HALO = 0xEBFFFFFF.toInt()

        fun label(stop: Stop, style: Style): String {
            val v = stop.value
            if (v.isNaN()) return ""      // a stop without a value (a style built from a missing level) has no label; fixed() throws on NaN
            // Celsius steps are Fahrenheit ones converted (-17.8, 21.1): whole degrees are enough on a color bar
            if (style.units == "C") return kotlin.math.round(v).toInt().toString()
            // a whole number as it is; otherwise two places with the trailing zero dropped (1.25 and 1.75 are not 1.3 and 1.8)
            return if (v == v.toLong().toDouble()) v.toLong().toString() else fixed(v, 2).let { t -> if (t.endsWith("0")) t.dropLast(1) else t }
        }
    }
}
