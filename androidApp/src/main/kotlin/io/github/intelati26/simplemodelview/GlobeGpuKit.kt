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
        return borderLayers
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

    /** What the GPU draws of a shared or video picture: told to the page's own drawing of the rest, so it leaves those out. */
    class Flags(val field: Boolean, val contours: Boolean, val barbs: Boolean, val surfaceWind: Boolean)

    /**
     * A globe picture for sharing or a video drawn by the GPU renderer, as the screen is: the field, contour lines, barbs and borders off screen, the sphere under and what [over] draws over
     * them (the page's own drawing, told [Flags] of what to leave out). Null when the GPU is not to draw it: the page then draws the whole picture itself.
     */
    suspend fun picture(
        grid: Grid, values: FloatArray, style: Style, product: Product?, cam: simplemodelview.GlobeCamera, side: Int, contoursOn: Boolean, barbDensity: Int,
        surfaceWind: SurfaceWind?, trueFrame: Boolean = false, over: suspend (Flags) -> android.graphics.Bitmap,
    ): android.graphics.Bitmap? {
        if (mode() < 3 || (product != null && simplemodelview.PaintballLines.isPaintballLines(product.id))) return null
        val gf = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { field(grid, style, values) } ?: return null
        val contours = if (contoursOn && product != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { contours(grid, values, style, product, null, side, false) } else emptyList()
        val barbs = if (product != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { renderer.barbLayers(grid, values, product, cam, side, side, false, barbDensity, trueFrame) } else emptyList()
        val wind = renderer.surfaceWindLayers(surfaceWind, cam, side, side, false, barbDensity)
        val borders = borders(side, side, cam.radius, false)
        val picture = over(Flags(true, contours.isNotEmpty(), barbs.isNotEmpty(), wind.isNotEmpty()))
        return GpuExport.composite(side, renderer.splitUnder, picture, borders + contours + barbs + wind, listOf(gf), cam)
    }
}
