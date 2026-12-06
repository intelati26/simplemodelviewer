package io.github.intelati26.simplemodelview

import simplemodelview.City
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
