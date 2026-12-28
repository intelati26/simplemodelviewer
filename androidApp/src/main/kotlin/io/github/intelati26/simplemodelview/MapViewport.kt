package io.github.intelati26.simplemodelview

import simplemodelview.Contours
import simplemodelview.Core
import simplemodelview.Grid
import simplemodelview.Product
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.WindProducts
import kotlin.math.floor

/**
 * The map of a page, apart from what it shows: the part of the picture on screen, the finer redraw after a zoom, and what the GPU draws (the borders and counties, the
 * contours and their labels, warning and outlook outlines, wind barbs, the place marks and, when it can, the field itself). Every model page owns one, so a change to
 * how the map behaves is made once. The page keeps its own state (the picture, the read-out) and tells this what it drew.
 *
 * The GPU's layers are kept with the view they were laid out for ([View] by identity): a layer of an older picture is never drawn over a newer one.
 */
internal class MapViewport(private val core: Core, private val renderer: MapRenderer, scope: kotlinx.coroutines.CoroutineScope) {
    val gpu = GpuMapEngine(core, renderer)

    /** The part of the flat picture on screen: left, top, right, bottom fractions. */
    var viewport = floatArrayOf(0f, 0f, 1f, 1f)
        private set

    /** The page's waiting finer redraw (one at a time). */
    val detail = DetailScheduler(scope)

    /** The zoom or drag changed what is on screen. */
    fun setViewport(left: Float, top: Float, right: Float, bottom: Float) { viewport = clampedViewport(left, top, right, bottom) }

    /** The window of [base] to draw again, finer, for the part on screen now; null when little is zoomed. */
    fun detailWindowOf(base: View): DetailWindow? { val (l, t, r, b) = viewport.toList(); return detailWindow(base, l, t, r, b) }

    // ---- what the GPU draws ----

    class GpuContours(val view: View, val layers: List<GpuLayer>, val labels: GpuTextLayer?)
    var contours: GpuContours? = null
    private var outlineLayers: Pair<View, List<GpuLayer>>? = null
    var barbs: Pair<View, List<GpuLayer>>? = null
    private var fieldLines: Pair<View, Pair<List<GpuLayer>, List<GpuTextLayer>>>? = null

    /**
     * A page's own lines of other fields (the updraft helicity's, the model's dewpoint beside the radar's) as GPU layers for [v], traced as the bitmap does (the renderer keeps the
     * traced lines). True when the GPU draws them, and the page then leaves them off its bitmap; false when it cannot (the bitmap keeps them).
     */
    fun gpuFieldLines(lines: List<FieldLines>, v: View, dark: Boolean): Boolean {
        fieldLines = traceFieldLines(lines, v, dark)
        return lines.isEmpty() || fieldLines != null
    }

    /** [lines] traced for [v] without keeping them as the page's own (a compare's second pane has its own); null when there are none or the GPU cannot draw them. */
    fun traceFieldLines(lines: List<FieldLines>, v: View, dark: Boolean): Pair<View, Pair<List<GpuLayer>, List<GpuTextLayer>>>? {
        if (lines.isEmpty() || gpu.off || !contoursOwned()) return null
        val layers = ArrayList<GpuLayer>(); val labels = ArrayList<GpuTextLayer>()
        for (f in lines) {
            val traced = renderer.fieldLinesFor(f, v)
            layers += gpu.contourLayers(traced, v, f.spec.color, dark, f.dashed)
            if (f.labeled) gpu.contourLabels(traced, v, f.spec.color, dark)?.let { labels += it }
        }
        return v to (layers to labels)
    }

    /**
     * Every GPU line layer for [v], in the one order every page uses: borders (and counties, and the highways when they are on: one choice for every page), the
     * contours, the outlines, the wind barbs, [extra] (a page's own), then the place marks on top. Null when the GPU does not draw lines (it then draws nothing: the
     * bitmap has it all, see [bitmapExtras]).
     */
    fun layers(v: View?, dark: Boolean, counties: Int, roads: Boolean = AppContainer.extras.state.value.roads, extra: List<GpuLayer> = emptyList(), contoursOf: GpuContours? = contours, barbsOf: Pair<View, List<GpuLayer>>? = barbs, linesOf: Pair<View, Pair<List<GpuLayer>, List<GpuTextLayer>>>? = fieldLines): List<GpuLayer>? {
        if (v == null) return null
        val lines = gpu.layers(v, dark, roads, counties) ?: return null
        val c = contoursOf?.takeIf { it.view === v }?.layers ?: emptyList()
        val o = outlineLayers?.takeIf { it.first === v }?.second ?: emptyList()
        val b = barbsOf?.takeIf { it.first === v }?.second ?: emptyList()
        val f = linesOf?.takeIf { it.first === v }?.second?.first ?: emptyList()
        return lines + c + f + o + b + extra + gpu.markLayers(LocationMarks.current(), v, dark)
    }

    /**
     * The line layers of a compare's second pane: the shared borders, outlines and marks, with only the contours, barbs and field lines given here. The page's own ([contours], [barbs],
     * the field lines) belong to the first pane and are never drawn on the second.
     */
    fun secondLayers(v: View?, dark: Boolean, counties: Int, contoursOf: GpuContours?, barbsOf: Pair<View, List<GpuLayer>>? = null, linesOf: Pair<View, Pair<List<GpuLayer>, List<GpuTextLayer>>>? = null): List<GpuLayer>? =
        layers(v, dark, counties, contoursOf = contoursOf, barbsOf = barbsOf, linesOf = linesOf)

    /**
     * The member-probability lines of a paintball-lines product (10 / 30 / 50 / 70 / 90 % of the members over the threshold, blurred over a neighborhood, a color a level, the 50 % line
     * heavier) as GPU layers with their labels, as the exports draw them. True when the GPU draws them (the bitmap then leaves them out).
     */
    fun gpuPaintballLines(product: Product, mask: FloatArray, members: Int, v: View, dark: Boolean): Boolean {
        if (gpu.off || !contoursOwned() || mask.size < product.grid.cells) { fieldLines = null; return false }
        val grid = product.grid
        val share = simplemodelview.PaintballLines.share(mask, grid.columns, grid.rows, members.takeIf { it > 0 } ?: 10)
        val lines = Contours.lines(share, grid, v, Style(), simplemodelview.ContourSpec(10.0, boldEvery = 50.0, labelSuffix = "%"), smoothing = 1, levelsOverride = simplemodelview.PaintballLines.levels) + simplemodelview.PaintballLines.outlines(mask, grid, v)
        val k = (v.pixelWidth / android.content.res.Resources.getSystem().displayMetrics.widthPixels.toFloat()).coerceAtLeast(0.35f)
        val (layers, labels) = gpu.paintballLayers(lines, v, dark, k)
        fieldLines = v to (layers to labels)
        return true
    }

    /** What the bitmap draws of the shared map extras: the highways, when they are on and the GPU does not draw the lines. */
    fun bitmapExtras(): MapExtras? = if (AppContainer.extras.state.value.roads && !gpu.linesOwned()) MapExtras(roads = true) else null

    /** The names the GPU draws for [v]: the contours' labels. */
    fun text(v: View?): List<GpuTextLayer> = (contours?.takeIf { !gpu.off && v != null && it.view === v }?.labels?.let { listOf(it) } ?: emptyList()) + (fieldLines?.takeIf { !gpu.off && v != null && it.first === v }?.second?.second ?: emptyList())

    /**
     * Warning and outlook outlines: drawn by the GPU when it draws the field ([gf]), so they stay sharp at every zoom; else they go back to the bitmap.
     * Returns what the bitmap still has to draw.
     */
    fun outlines(v: View, gf: GpuField?, draws: List<AlertDraw>, edge: Int = 0): List<AlertDraw> {
        outlineLayers = if (gf != null && !gpu.off) v to gpu.alertLayers(draws, v, edge) else null
        return if (outlineLayers != null) emptyList() else draws
    }

    /**
     * The product's contour lines for the GPU, traced for [v] (off the main thread, with the picture): the field's own, or for a wind product the height plane's. Null when
     * the contours are off ([on]), the GPU does not draw lines, or the product has none.
     */
    fun traceContours(product: Product, style: Style, values: FloatArray, v: View, dark: Boolean, on: Boolean): GpuContours? =
        if (!on) GpuContours(v, emptyList(), null).takeIf { gpu.linesOwned() } else gpu.traceContours(product, style, values, v, dark)          // (contours off: none to draw, the GPU still draws the field)

    /**
     * True when the GPU draws the contours and the bitmap leaves them out (the GPU switch is on). A failing GPU turns it off for good
     * ([fail]), and the bitmap brings its contours back.
     */
    fun contoursOwned(): Boolean = contours != null && gpu.linesOwned()

    /**
     * The field as a GPU field, when the GPU draws the picture whole: its contours and lines are on the GPU (so the bitmap's part over the field loses nothing), the page
     * [allows] it (no comparison, no globe, no layer the shader does not draw), the product is no wind plane stack, and the style is one the shader can walk.
     */
    fun field(product: Product, style: Style, values: FloatArray, v: View, allows: Boolean, members: List<String> = emptyList()): GpuField? {
        if (!allows || !contoursOwned() || WindProducts.planeLevel(product.id) != null) return null
        return gpu.field(style, values, v, members)
    }

    /** The GPU could not draw: everything goes back to the bitmap for the rest of the run (the page then draws its picture again). */
    fun fail() {
        if (gpu.off) return
        gpu.fail()
        contours = null
        barbs = null
        outlineLayers = null
    }

    // ---- taps and places ----

    /** The grid cell (column, row) under the picture's fractions ([fx], [fy]) of [v]; null outside the picture. */
    fun cellAt(v: View, fx: Float, fy: Float): IntArray? {
        if (fx !in 0f..1f || fy !in 0f..1f) return null
        val column = v.col0 + floor(fx * v.cols).toInt().coerceIn(0, v.cols - 1)
        val row = v.row0 + v.rows - 1 - floor(fy * v.rows).toInt().coerceIn(0, v.rows - 1)
        return intArrayOf(column, row)
    }
}
