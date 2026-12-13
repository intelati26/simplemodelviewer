package io.github.intelati26.simplemodelview

import simplemodelview.Core
import simplemodelview.Grid
import simplemodelview.Product
import simplemodelview.Style
import simplemodelview.View

/**
 * What a model page needs to have its globe drawn by the GPU (the GFS page has its own, older copy of the same): the state borders, the color field of any grid (a plain
 * latitude / longitude grid by its two steps, any other grid through a table of where each place falls on it), the contour lines and the wind barbs, all with the live
 * camera. Each answers an empty list or null when the GPU is off, the switch is off, or the picture is one the GPU does not draw; the page then keeps the old picture whole.
 */
internal class GlobeGpuKit(private val core: Core, private val renderer: GlobeRenderer, private val engine: () -> GpuMapEngine) {
    /** How much the GPU draws (preference `gpu_globe_lines`, on unless switched off in Settings > Developer): 0 nothing, 2 the borders, 3 everything below. */
    fun mode(): Int = if (engine().off) 0 else AppContainer.prefs.getInt("gpu_globe_lines", 3)

    private var borderKey: String? = null
    private var borderLayers: List<GpuLayer> = emptyList()

    /** The state borders, sized as the picture's own, for a globe picture [w] x [h] with a camera [radius] pixels across. */
    fun borders(w: Int, h: Int, radius: Double, dark: Boolean): List<GpuLayer> {
        val mode = mode()
        if (mode < 2 || w == 0) return emptyList()
        val scale = maxOf(1f, minOf(w, h) / 1100f)
        val zoomedIn = radius > w * 1.4
        val key = "$mode|$dark|$scale|$zoomedIn"
        if (key != borderKey) {
            borderKey = key
            val seg = AppContainer.lines.unitSegments("statev2")
            val boost = if (zoomedIn) 1.5f else 1f
            borderLayers = listOf(
                GpuLayer(seg, if (dark) 0x99000000.toInt() else 0xB0FFFFFF.toInt(), 3.2f * boost * scale, sphere = true),
                GpuLayer(seg, if (dark) 0xFFE0E4E8.toInt() else 0xFF2A3036.toInt(), 1.7f * boost * scale, sphere = true),
            )
        }
        return graticule(w, h, dark) + borderLayers
    }

    private var graticuleKey: String? = null
    private var graticuleLayers: List<GpuLayer> = emptyList()
    private val graticuleSegments: FloatArray by lazy {
        val out = ArrayList<Float>()
        fun unit(lat: Int, lon: Int): FloatArray {
            val la = Math.toRadians(lat.toDouble()); val lo = Math.toRadians(lon.toDouble())
            return floatArrayOf((Math.cos(la) * Math.cos(lo)).toFloat(), (Math.cos(la) * Math.sin(lo)).toFloat(), Math.sin(la).toFloat())
        }
        fun line(points: List<Pair<Int, Int>>) { for (k in 0 until points.size - 1) { val a = unit(points[k].first, points[k].second); val b = unit(points[k + 1].first, points[k + 1].second); a.forEach { out += it }; b.forEach { out += it } } }
        for (lat in -60..60 step 20) line((-180..180 step 3).map { lat to it })
        for (lon in -180 until 180 step 20) line((-85..85 step 3).map { it to lon })
        out.toFloatArray()
    }

    /** The graticule (a line every 20 degrees) for a globe picture [w] x [h], drawn under the field: what the sphere picture used to hold. */
    fun graticule(w: Int, h: Int, dark: Boolean): List<GpuLayer> {
        if (mode() < 2 || w == 0) return emptyList()
        val width = maxOf(1f, minOf(w, h) / 1100f)
        val key = "$dark|$width"
        if (key != graticuleKey) {
            graticuleKey = key
            graticuleLayers = listOf(GpuLayer(graticuleSegments, if (dark) 0x33FFFFFF else 0x33000000, width, sphere = true, beneath = true))
        }
        return graticuleLayers
    }

    /**
     * The strike crosses of the marker [overlays] (lightning) for a globe picture [w] wide: a dark rim under a cross in the overlay's color, the sizes and the cap of the picture's
     * own drawing. Camera-free (a place and a glyph in pixels), so a turn of the globe only moves them.
     */
    fun markers(overlays: List<GlobeOverlay>, w: Int): List<GpuLayer> {
        if (mode() < 2 || w == 0) return emptyList()
        val out = ArrayList<GpuLayer>()
        for (ov in overlays) {
            if (!ov.marker) continue
            val g = ov.grid
            val st = ov.style
            val f = if (st.factor == 0.0) 1.0 else st.factor
            val unit = maxOf(1f, w / 900f) * ov.markerScale
            val arm = MARKER_ARM * unit
            val data = ArrayList<Float>()
            var drawn = 0
            scan@ for (r in 0 until g.rows) for (c in 0 until g.columns) {
                val raw = ov.values[r * g.columns + c]
                if (raw.isNaN() || raw * f + st.offset < st.hideBelow) continue
                val ll = core.gridToLatLon(g, c.toDouble(), r.toDouble())
                val la = Math.toRadians(ll[0]); val lo = Math.toRadians(ll[1])
                val x = (Math.cos(la) * Math.cos(lo)).toFloat(); val y = (Math.cos(la) * Math.sin(lo)).toFloat(); val z = Math.sin(la).toFloat()
                data += listOf(x, y, z, -arm, 0f, arm, 0f, 0f, 0f, 1f, 0f)
                data += listOf(x, y, z, 0f, -arm, 0f, arm, 0f, 0f, 1f, 0f)
                if (++drawn >= 20_000) break@scan                // a storm-wide burst: enough to read
            }
            if (data.isEmpty()) continue
            val segs = data.toFloatArray()
            val alpha = (255 * st.opacity).toInt().coerceIn(0, 255)
            val ink = ((alpha shl 24) or (ov.markerColor ?: 0xFFFFFF))
            out += GpuLayer(segs, ((maxOf(alpha * 2 / 3, 90)) shl 24), MARKER_RIM * unit, sphere = true, barb = 1, upright = true)
            out += GpuLayer(segs, ink, MARKER_INK * unit, sphere = true, barb = 1, upright = true)
        }
        return out
    }

    private val tables = HashMap<Grid, GlobeLut?>()

    /** The table of where each place of a box around [grid] falls on it (a point every tenth of a degree, coarser for a very wide grid); null for a grid the table cannot cover. */
    private fun tableOf(grid: Grid): GlobeLut? = synchronized(tables) {
        if (tables.containsKey(grid)) return tables[grid]
        val built = buildTable(grid)
        tables[grid] = built
        built
    }

    private fun buildTable(grid: Grid): GlobeLut? {
        val edge = GlobeDomains.of(core, grid)?.edge ?: return null
        var la0 = 90.0; var la1 = -90.0; var lo0 = 180.0; var lo1 = -180.0
        var i = 0
        while (i + 1 < edge.size) { la0 = minOf(la0, edge[i]); la1 = maxOf(la1, edge[i]); lo0 = minOf(lo0, edge[i + 1]); lo1 = maxOf(lo1, edge[i + 1]); i += 2 }
        if (lo1 - lo0 > 300.0) return null                 // (a grid across the date line, or around a pole: not a box)
        la0 = maxOf(-90.0, la0 - 1.0); la1 = minOf(90.0, la1 + 1.0); lo0 = maxOf(-180.0, lo0 - 1.0); lo1 = minOf(180.0, lo1 + 1.0)
        val step = maxOf(0.1, maxOf(la1 - la0, lo1 - lo0) / 1500.0)
        val nLat = ((la1 - la0) / step).toInt() + 2; val nLon = ((lo1 - lo0) / step).toInt() + 2
        val cells = FloatArray(nLat * nLon * 2)
        var k = 0
        for (j in 0 until nLat) for (n in 0 until nLon) {
            val rc = core.latLonToGrid(grid, la0 + j * step, lo0 + n * step)
            cells[k++] = rc[0].toFloat(); cells[k++] = rc[1].toFloat()
        }
        return GlobeLut(cells, nLon, nLat, la0.toFloat(), lo0.toFloat(), step.toFloat())
    }

    private var fieldCache: Triple<FloatArray, Style, GpuField>? = null

    /** The field of a frame for the GPU (the first plane of [values]); null when the style is one the shader does not draw or the grid has no table. */
    fun field(grid: Grid, style: Style, values: FloatArray): GpuField? {
        if (mode() != 3 || values.size < grid.cells) return null
        fieldCache?.let { if (it.first === values && it.second == style) return it.third }
        val plane = if (values.size == grid.cells) values else values.copyOfRange(0, grid.cells)
        val o = core.gridToLatLon(grid, 0.0, 0.0); val x = core.gridToLatLon(grid, 1.0, 0.0); val y = core.gridToLatLon(grid, 0.0, 1.0)
        val plain = Math.abs(x[0] - o[0]) < 1e-6 && Math.abs(y[1] - o[1]) < 1e-6
        val view = View("globe", 0, 0, grid.columns, grid.rows, 1, 1, grid)
        val base = engine().fieldOn(style, plane, grid, view, null, 0, true) ?: return null
        val f = if (plain) base.onSphere(floatArrayOf(o[0].toFloat(), o[1].toFloat(), (y[0] - o[0]).toFloat(), (x[1] - o[1]).toFloat()))
            else base.onSphere(floatArrayOf(0f, 0f, 1f, 1f), tableOf(grid) ?: return null)
        fieldCache = Triple(values, style, f)
        return f
    }

    /** The contour lines of a frame for the GPU: a halo under each line, ordinary levels then the bold ones, sized and colored as the picture's own. */
    fun contours(grid: Grid, values: FloatArray, style: Style, product: Product, frameKey: String?, width: Int, dark: Boolean): List<GpuLayer> {
        val c = renderer.contourSegments(grid, values, style, product, frameKey) ?: return emptyList()
        val w = maxOf(1.5f, width / 900f)
        val ink = contourInk(c.color, dark)
        val halo = if (dark) 0xAA000000.toInt() else 0xCCFFFFFF.toInt()
        val out = ArrayList<GpuLayer>()
        if (c.normal.isNotEmpty()) out += GpuLayer(c.normal, (halo and 0x00FFFFFF) or 0x90000000.toInt(), w * 1.3f + 2f, sphere = true)
        if (c.bold.isNotEmpty()) out += GpuLayer(c.bold, halo, w * 2.3f + 2f, sphere = true)
        if (c.normal.isNotEmpty()) out += GpuLayer(c.normal, (ink and 0x00FFFFFF) or 0xE0000000.toInt(), w * 1.3f, sphere = true)
        if (c.bold.isNotEmpty()) out += GpuLayer(c.bold, ink, w * 2.3f, sphere = true)
        return out
    }

    /** What the GPU draws of a picture: told to the page's own drawing of the rest, so it leaves those out. */
    class Flags(val field: Boolean, val contours: Boolean, val barbs: Boolean, val surfaceWind: Boolean)

    /** What the GPU draws of one frame: the field and the layers over it. The screen and the shared picture both come from here, so they cannot drift apart. */
    class Plan(val field: GpuField, val contours: List<GpuLayer>, val productBarbs: List<GpuLayer>, val wind: List<GpuLayer>) {
        /** The barbs of the product and of the surface wind, as the screen keeps them. */
        val barbs: List<GpuLayer> get() = productBarbs + wind
        val flags = Flags(true, contours.isNotEmpty(), productBarbs.isNotEmpty(), wind.isNotEmpty())
    }

    /**
     * Everything the GPU draws of a frame for a picture [w] x [h] under [cam]: the field, its contour lines, the product's barbs and the surface wind's. The one place that decides it,
     * for the screen ([dark] as the screen is) and for a shared picture alike. Null when the GPU is not to draw it: the page then draws the whole picture itself.
     */
    fun plan(
        grid: Grid, values: FloatArray, style: Style, product: Product?, cam: simplemodelview.GlobeCamera, w: Int, h: Int, dark: Boolean,
        contoursOn: Boolean, barbDensity: Int, surfaceWind: SurfaceWind?, trueFrame: Boolean = false, frameKey: String? = null, barbsOn: Boolean = true,
    ): Plan? {
        if (mode() < 3 || (product != null && simplemodelview.PaintballLines.isPaintballLines(product.id))) return null
        val gf = field(grid, style, values) ?: return null
        val contours = if (contoursOn && product != null) contours(grid, values, style, product, frameKey, maxOf(w, h), dark) else emptyList()
        val barbs = if (product != null && barbsOn) renderer.barbLayers(grid, values, product, cam, w, h, dark, barbDensity, trueFrame) else emptyList()
        return Plan(gf, contours, barbs, renderer.surfaceWindLayers(surfaceWind, cam, w, h, dark, barbDensity))
    }

    /**
     * A globe picture for sharing or a video drawn by the GPU renderer, as the screen is: the [plan] and the borders off screen, the sphere under and what [over] draws over
     * them (the page's own drawing, told [Flags] of what to leave out). Null when the GPU is not to draw it: the page then draws the whole picture itself.
     */
    suspend fun picture(
        grid: Grid, values: FloatArray, style: Style, product: Product?, cam: simplemodelview.GlobeCamera, w: Int, h: Int, contoursOn: Boolean, barbDensity: Int,
        surfaceWind: SurfaceWind?, trueFrame: Boolean = false, over: suspend (Flags) -> android.graphics.Bitmap,
    ): android.graphics.Bitmap? {
        val plan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { plan(grid, values, style, product, cam, w, h, false, contoursOn, barbDensity, surfaceWind, trueFrame) } ?: return null
        val long = maxOf(w, h)
        val borders = borders(long, long, cam.radius, false)         // (sized by the picture's longer side, as the lines are)
        val picture = over(plan.flags)
        return GpuExport.composite(w, h, renderer.splitUnder, picture, borders + plan.contours + plan.barbs, listOf(plan.field), cam)
    }

    companion object {
        /**
         * The picture of an export of the globe: tight on [region] (a box as wide and as tall as the region is, [longSide] pixels along its longer side) when the region is in view
         * of the globe on screen ([cam] on a [screenW] x [screenH] screen), else the globe as turned now on a square of [longSide].
         */
        fun exportFraming(cam: simplemodelview.GlobeCamera, screenW: Int, screenH: Int, region: simplemodelview.Sector?, longSide: Int): simplemodelview.GlobeFraming {
            if (region != null && screenW > 0) {
                val mid = simplemodelview.globeForward(cam, screenW, screenH, (region.south + region.north) / 2, (region.west + region.east) / 2)
                if (mid != null && mid[0] in 0.0..screenW.toDouble() && mid[1] in 0.0..screenH.toDouble()) {
                    simplemodelview.globeFraming(doubleArrayOf(region.west, region.south, region.east, region.north), longSide)?.let { return it }
                }
            }
            return simplemodelview.GlobeFraming(cam.copy(radius = cam.radius * longSide / minOf(screenW, screenH)), longSide, longSide)
        }
    }
}
