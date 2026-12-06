package io.github.intelati26.simplemodelview

import simplemodelview.City
import simplemodelview.ContourLine
import simplemodelview.Core
import simplemodelview.Kind
import simplemodelview.Style
import simplemodelview.View

/**
 * What every page that draws its map on the GPU shares: the test preference ("gpu_lines_test": 1 lines, 2 magenta lines, 3 forced failure, 4 field + lines + names),
 * the line layers (cached per view), the field's colors, the choice of place names, and the switch that sends the page back to the bitmap for good when the GPU
 * cannot draw. A page keeps its own decision of what is eligible (its products) and its own state; it does not copy any of this.
 */
internal class GpuMapEngine(private val core: Core, private val renderer: MapRenderer) {
    /** The GPU could not draw: every page that asks gets null from now on (for this run of the app). */
    @Volatile var off = false; private set

    fun mode(): Int = AppContainer.prefs.getInt("gpu_lines_test", 0)

    private var layerCache: Pair<List<Any?>, List<GpuLayer>>? = null
    private var tableCache: Pair<Style, FloatArray?>? = null
    private var cityFractions: Triple<View, List<City>, FloatArray>? = null

    /** True when the GPU draws this page's map lines (the alpha switch, mode 4, and no failure): the bitmap leaves them out, wherever the field is drawn. */
    fun linesOwned(): Boolean = !off && mode() == 4

    /** Goes to the bitmap path: the page calls this from the surface's failure and then redraws. */
    fun fail() { off = true; layerCache = null }

    /** The line layers of [v] (null when the GPU lines are off); cached while nothing they depend on changes. */
    fun layers(v: View, dark: Boolean, roads: Boolean, counties: Int): List<GpuLayer>? {
        val mode = mode()
        if (off) return null
        if (mode !in 1..4) return null
        val key = listOf(v, mode, dark, roads, counties)
        layerCache?.let { if (it.first == key) return it.second }
        return gpuLineLayers(v, renderer.kilometersAcross(v).toFloat(), dark, roads, counties, mode)?.also { layerCache = key to it }
    }

    /**
     * Contour lines (traced in the picture's pixels by the core, as the bitmap draws them) as GPU layers: the ordinary levels and the bold ones, each a halo under its ink
     * (the same colors and relative weights as [drawContourLines]), so they stay sharp however far the map is zoomed. The labels are not drawn yet.
     */
    fun contourLayers(lines: List<ContourLine>, v: View, color: Int, dark: Boolean): List<GpuLayer> {
        if (lines.isEmpty()) return emptyList()
        val unit = android.content.res.Resources.getSystem().displayMetrics.density
        fun segments(bold: Boolean): FloatArray {
            val out = ArrayList<Float>()
            for (c in lines) if (c.bold == bold && c.points.size >= 4) {
                val p = c.points
                var i = 0
                while (i + 3 < p.size) { out += p[i] / v.pixelWidth; out += p[i + 1] / v.pixelHeight; out += p[i + 2] / v.pixelWidth; out += p[i + 3] / v.pixelHeight; i += 2 }
                if (c.closed && (p[0] != p[p.size - 2] || p[1] != p[p.size - 1])) { out += p[p.size - 2] / v.pixelWidth; out += p[p.size - 1] / v.pixelHeight; out += p[0] / v.pixelWidth; out += p[1] / v.pixelHeight }
            }
            return out.toFloatArray()
        }
        val ink = contourInk(color, dark)
        val halo = if (dark) 0xAA000000.toInt() else 0xCCFFFFFF.toInt()
        val out = ArrayList<GpuLayer>()
        val normal = segments(false); val bold = segments(true)
        if (normal.isNotEmpty()) {
            out += GpuLayer(normal, (halo and 0x00FFFFFF) or 0x90000000.toInt(), 1.5f * unit)
            out += GpuLayer(normal, (ink and 0x00FFFFFF) or 0xE0000000.toInt(), 0.8f * unit)
        }
        if (bold.isNotEmpty()) {
            out += GpuLayer(bold, halo, 2.0f * unit)
            out += GpuLayer(bold, ink, 1.3f * unit)
        }
        return out
    }

    /** The contours' labels (the level's number, centered on its line), the same size as the place names so the two share one glyph atlas. */
    fun contourLabels(lines: List<ContourLine>, v: View, color: Int, dark: Boolean): GpuTextLayer? {
        val out = ArrayList<GpuLabel>()
        for (c in lines) if (c.labelAt >= 0 && c.labelAt + 1 < c.points.size) {
            val x = c.points[c.labelAt] / v.pixelWidth; val y = c.points[c.labelAt + 1] / v.pixelHeight
            if (x in 0f..1f && y in 0f..1f) out += GpuLabel(c.label, x, y)
        }
        if (out.isEmpty()) return null
        val size = 11f * android.content.res.Resources.getSystem().displayMetrics.density
        return GpuTextLayer(out, size, contourInk(color, dark), if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt(), dots = false)
    }

    /** [values] of the grid [v] shows, as a GPU field in [style]; null when the GPU field is off or the colors are not ones the shader can walk (the page has already checked its own products). */
    fun field(style: Style, values: FloatArray, v: View): GpuField? {
        if (off || mode() != 4) return null
        if (style.cubic) return null
        val stops = (tableCache?.takeIf { it.first == style } ?: (style to gpuStops(style)).also { tableCache = it }).second ?: return null
        if (values.size != v.grid.columns * v.grid.rows) return null
        return GpuField(values, v.grid.columns, v.grid.rows, v.col0, v.row0, v.cols, v.rows, stops, style.kind == Kind.Banded, style.hideBelow.toFloat(), style.opacity.toFloat(), style.factor.toFloat(), style.offset.toFloat(), v.scale > 1)
    }

    /**
     * The place names for the GPU map, chosen as wX does: the list is in population order, names show only when the screen is under about 800 km across (wX: zoom 0.5),
     * and the first places of the list that are on screen (a little more than on screen, so a drag has them ready) get a name unless it would land on a name already
     * chosen or on a station plot. A bigger place always wins; zooming in lets smaller ones in as the bigger ones leave the screen.
     */
    fun cities(v: View, vp: FloatArray, dark: Boolean, plots: List<StationPlot>): GpuTextLayer? {
        val started = System.nanoTime()
        try { return chooseCities(v, vp, dark, plots) } finally { Timings.record("gpu cities", (System.nanoTime() - started) / 1_000_000) }
    }

    private fun chooseCities(v: View, vp: FloatArray, dark: Boolean, plots: List<StationPlot>): GpuTextLayer? {
        val across = renderer.kilometersAcross(v) * (vp[2] - vp[0])
        if (across > 806.0) return GpuTextLayer(emptyList(), 1f, 0, 0)
        val cities = AppContainer.extras.cityList()
        val cached = cityFractions?.takeIf { it.first === v && it.second === cities }
        val fr = cached?.third ?: FloatArray(cities.size * 2).also { out ->
            val s = v.scale.toFloat() / v.step; val w = v.pixelWidth.toFloat(); val h = v.pixelHeight.toFloat()
            for ((i, c) in cities.withIndex()) {
                val g = core.latLonToGrid(v.grid, c.lat, c.lon)
                out[2 * i] = (((g[0] - v.col0 + 0.5) * s) / w).toFloat(); out[2 * i + 1] = (((v.row0 + v.rows - 0.5 - g[1]) * s) / h).toFloat()
            }
            cityFractions = Triple(v, cities, out)
        }
        val density = android.content.res.Resources.getSystem().displayMetrics.density
        val size = 11f * density
        val paint = android.graphics.Paint().apply { textSize = size }
        val screenW = android.content.res.Resources.getSystem().displayMetrics.widthPixels.toFloat()
        val vw = (vp[2] - vp[0]).coerceAtLeast(0.0001f)
        val pxPer = screenW / vw      // screen pixels to a fraction of the picture
        val mx = vw * 0.25f; val my = (vp[3] - vp[1]) * 0.25f
        val taken = ArrayList<FloatArray>()      // left, top, right, bottom in screen pixels
        val stationBoxes = plots.map { p -> floatArrayOf(p.x / v.pixelWidth * pxPer - size * 1.6f, p.y / v.pixelHeight * pxPer - size * 1.4f, p.x / v.pixelWidth * pxPer + size * 3.6f, p.y / v.pixelHeight * pxPer + size * 1.9f) }
        val out = ArrayList<GpuLabel>()
        for ((i, c) in cities.withIndex()) {
            val x = fr[2 * i]; val y = fr[2 * i + 1]
            if (x < vp[0] - mx || x > vp[2] + mx || y < vp[1] - my || y > vp[3] + my) continue
            val sx = x * pxPer; val sy = y * pxPer
            val half = paint.measureText(c.name) / 2f + size * 0.3f
            val r = floatArrayOf(sx - half, sy - size * 1.5f, sx + half, sy + size * 0.4f)
            if (taken.any { r[0] < it[2] && r[2] > it[0] && r[1] < it[3] && r[3] > it[1] }) continue
            taken += r      // (a place that loses its name to a station plot still holds its ground: a smaller neighbor does not take its place)
            if (stationBoxes.any { r[0] < it[2] && r[2] > it[0] && r[1] < it[3] && r[3] > it[1] }) continue
            out += GpuLabel(c.name, x, y)
            if (out.size >= 40) break
        }
        return GpuTextLayer(out, size, if (dark) 0xFFE8E8E8.toInt() else 0xFF202020.toInt(), if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt())
    }
}
