package io.github.intelati26.simplemodelview

import simplemodelview.City
import simplemodelview.ContourLine
import simplemodelview.Core
import simplemodelview.Kind
import simplemodelview.Style
import simplemodelview.Metar
import simplemodelview.ReportKind
import simplemodelview.StormReport
import simplemodelview.View
import simplemodelview.WindBarbs

/**
 * What every page that draws its map on the GPU shares: the test preference ("gpu_lines_test": 1 lines, 2 magenta lines, 3 forced failure, 4 field + lines + names),
 * the line layers (cached per view), the field's colors, the choice of place names, and the switch that sends the page back to the bitmap for good when the GPU
 * cannot draw. A page keeps its own decision of what is eligible (its products) and its own state; it does not copy any of this.
 */
internal class GpuMapEngine(private val core: Core, private val renderer: MapRenderer) {
    /** The GPU could not draw: every page that asks gets null from now on (for this run of the app). */
    @Volatile var off = false; private set

    fun mode(): Int = AppContainer.prefs.getInt("gpu_lines_test", 4)

    private var layerCache: Pair<List<Any?>, List<GpuLayer>>? = null
    private var tableCache: Pair<Style, FloatArray?>? = null
    private var cityFractions: Triple<View, List<City>, FloatArray>? = null

    /** True when the GPU draws this page's map lines (the alpha switch, mode 4, and no failure): the bitmap leaves them out, wherever the field is drawn. */
    fun linesOwned(): Boolean = !off && mode() == 4

    /** Goes to the bitmap path: the page calls this from the surface's failure and then redraws. */
    fun fail() { off = true; layerCache = null; markCache = null }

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
    fun contourLayers(lines: List<ContourLine>, v: View, color: Int, dark: Boolean, dashed: Boolean = false, dashScale: Float = 1f): List<GpuLayer> {
        if (lines.isEmpty()) return emptyList()
        val unit = android.content.res.Resources.getSystem().displayMetrics.density
        fun segments(bold: Boolean): FloatArray {
            val out = ArrayList<Float>()
            for (c in lines) if (c.bold == bold && c.points.size >= 4) {
                val p = c.points
                var i = 0
                fun piece(x1: Float, y1: Float, x2: Float, y2: Float) { out += x1 / v.pixelWidth; out += y1 / v.pixelHeight; out += x2 / v.pixelWidth; out += y2 / v.pixelHeight }
                // dashed: each piece cut into dashes along the line (5 widths on, 3.5 off, as the picture's own dash), the pattern running on from one piece to the next
                val on = 5f * unit * dashScale; val off = 3.5f * unit * dashScale
                var left = on; var drawing = true
                fun seg(x1: Float, y1: Float, x2: Float, y2: Float) {
                    if (!dashed) { piece(x1, y1, x2, y2); return }
                    val len = Math.hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()
                    var at = 0f
                    while (at < len) {
                        val take = minOf(left, len - at)
                        if (drawing) piece(x1 + (x2 - x1) * at / len, y1 + (y2 - y1) * at / len, x1 + (x2 - x1) * (at + take) / len, y1 + (y2 - y1) * (at + take) / len)
                        at += take; left -= take
                        if (left <= 0.0001f) { drawing = !drawing; left = if (drawing) on else off }
                    }
                }
                while (i + 3 < p.size) { seg(p[i], p[i + 1], p[i + 2], p[i + 3]); i += 2 }
                if (c.closed && (p[0] != p[p.size - 2] || p[1] != p[p.size - 1])) seg(p[p.size - 2], p[p.size - 1], p[0], p[1])
                if (c.rail) {
                    val ties = simplemodelview.RailTies.of(p, c.closed, 8f * unit * dashScale, 3.5f * unit * dashScale)
                    var t = 0
                    while (t + 3 < ties.size) { piece(ties[t], ties[t + 1], ties[t + 2], ties[t + 3]); t += 4 }
                }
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

    /** The product's contour lines for the GPU, traced for [v]: the field's own, or for a wind product the height plane's. Null when the GPU does not draw lines or the product has none. */
    fun traceContours(product: simplemodelview.Product, style: Style, values: FloatArray, v: View, dark: Boolean): MapViewport.GpuContours? {
        if ((mode() !in 1..2 && mode() != 4) || off) return null
        val wl = simplemodelview.WindProducts.planeLevel(product.id)
        if (wl != null && !simplemodelview.WindProducts.hasPlanes(values, product.grid.cells)) return null
        val spec = (if (wl != null) simplemodelview.Contours.specFor("z${if (wl == simplemodelview.WindProducts.STACK) 500 else wl}", "m") else simplemodelview.Contours.specFor(product.id, style.units)) ?: return MapViewport.GpuContours(v, emptyList(), null)          // (a product with no contours: none to draw, but the GPU still owns them, so it draws the field too)
        val lines = if (wl != null) simplemodelview.Contours.lines(simplemodelview.WindProducts.plane(values, product.grid.cells, simplemodelview.WindProducts.HEIGHT), product.grid, v, Style(), spec, every = if (v.cols > 1200 && product.grid == simplemodelview.Grid.REFS) 3 else 1)
            else simplemodelview.Contours.lines(values, product.grid, v, style, spec, every = if (v.cols > 1200) 3 else 1)
        return MapViewport.GpuContours(v, contourLayers(lines, v, spec.color, dark), contourLabels(lines, v, spec.color, dark))
    }

    /** The contours' labels (the level's number, centered on its line), the same size as the place names so the two share one glyph atlas. */
    /**
     * The member-probability lines of a paintball-lines product (10 / 30 / 50 / 70 / 90 %) as layers: in each level's color with a pale halo, the 50 % line heavier, one label a level
     * in the same color (as [drawPaintballContourLines] draws them). The layers are the lines, the text layers the labels.
     */
    fun paintballLayers(lines: List<ContourLine>, v: View, dark: Boolean, k: Float = 1f): Pair<List<GpuLayer>, List<GpuTextLayer>> {
        val unit = android.content.res.Resources.getSystem().displayMetrics.density
        val halo = if (dark) 0xDD000000.toInt() else 0xEEFFFFFF.toInt()
        val layers = ArrayList<GpuLayer>(); val texts = ArrayList<GpuTextLayer>()
        for (level in simplemodelview.PaintballLines.levels + listOf(-1.0, -2.0)) for (bold in listOf(false, true)) {
            val out = ArrayList<Float>()
            for (c in lines) if (c.level == level && c.bold == bold && c.points.size >= 4) {
                val p = c.points
                var i = 0
                while (i + 3 < p.size) { out += p[i] / v.pixelWidth; out += p[i + 1] / v.pixelHeight; out += p[i + 2] / v.pixelWidth; out += p[i + 3] / v.pixelHeight; i += 2 }
            }
            if (out.isEmpty()) continue
            val w = maxOf(2.2f, v.pixelWidth / 600f) / k * (if (bold) 1.8f else if (level < 0) 0.7f else 1f)      // (the picture's own widths; the picture scales layers by k)
            val segs = out.toFloatArray()
            layers += GpuLayer(segs, halo, w + 4f / k)
            layers += GpuLayer(segs, 0xFF000000.toInt() or simplemodelview.PaintballLines.levelColor(level), w)
        }
        for (level in simplemodelview.PaintballLines.levels) {
            val labels = ArrayList<GpuLabel>()
            for (c in lines) if (c.level == level && c.labelAt >= 0 && c.labelAt + 1 < c.points.size) {
                val x = c.points[c.labelAt] / v.pixelWidth; val y = c.points[c.labelAt + 1] / v.pixelHeight
                if (x in 0f..1f && y in 0f..1f) labels += GpuLabel(c.label, x, y)
            }
            if (labels.isNotEmpty()) texts += GpuTextLayer(labels, maxOf(11f, v.pixelWidth / 90f), 0xFF000000.toInt() or simplemodelview.PaintballLines.levelColor(level), halo, dots = false)
        }
        return layers to texts
    }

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

    /**
     * A field of any grid as a GPU field in [style]: on the picture's own grid (the radar, the overlays on it), or on a grid of its own over the part [dst] of the picture
     * (picture pixels: the surface analysis under the radar). [effect] 1: edged in black with a white halo, 2: a pixel thicker (see [GpuField]); null when it cannot be drawn.
     */
    fun fieldOn(given: Style, values: FloatArray, grid: simplemodelview.Grid, v: View, dst: android.graphics.RectF?, effect: Int, smooth: Boolean): GpuField? {
        val style = ColorChoices.styled(given)
        if (off || mode() != 4 || style.cubic) return null
        val stops = gpuStops(style) ?: return null
        if (values.size != grid.columns * grid.rows) return null
        val own = dst == null || grid.id == v.grid.id
        val pw = v.pixelWidth.toFloat(); val ph = v.pixelHeight.toFloat()
        return GpuField(values, grid.columns, grid.rows, v.col0, v.row0, v.cols, v.rows, stops, style.kind == Kind.Banded, style.hideBelow.toFloat(), style.opacity.toFloat(), style.factor.toFloat(), style.offset.toFloat(),
            smooth || (own && v.scale > 1), if (own) null else floatArrayOf(dst!!.left / pw, dst.top / ph, dst.right / pw, dst.bottom / ph), effect, style.hideAbove.coerceAtMost(3.0e38).toFloat(), categorical = style.kind == Kind.Categorical)
    }

    /**
     * Strike crosses (lightning) for the GPU: one cross a lit cell of [bitmap] (one pixel a cell of the picture's grid, the cell's color), black rim under the color, sizes in
     * screen pixels. Null when there are too many different colors to keep as layers.
     */
    fun markerLayers(bitmap: android.graphics.Bitmap, scale: Float, color: Int?): List<GpuLayer>? {
        val bw = bitmap.width; val bh = bitmap.height
        val row = IntArray(bw)          // (a row at a time: the whole picture as pixels is another 28 MB on a 7-million-cell grid, on top of the bitmap and the page's own copy)
        val dens = android.content.res.Resources.getSystem().displayMetrics.density
        val arm = 3.2f * dens * scale
        val groups = LinkedHashMap<Int, FloatBuf>()
        for (r in 0 until bh) {
            bitmap.getPixels(row, 0, bw, 0, r, bw, 1)
            for (cx in 0 until bw) {
                val c = row[cx]; val a = c ushr 24
                if (a == 0) continue
                val qa = (a and 0xE0) or 0x10      // (eight levels of opacity: a layer each, not one for every value)
                val key = if (color != null) (qa shl 24) or color else (qa shl 24) or (c and 0xFFFFFF)
                val out = groups.getOrPut(key) { FloatBuf() }
                val x = (cx + 0.5f) / bw; val y = (r + 0.5f) / bh
                out.add(x, y, x, y, -arm, 0f, arm, 0f)
                out.add(x, y, x, y, 0f, -arm, 0f, arm)
                if (groups.size > 64) return null
            }
        }
        val rims = ArrayList<GpuLayer>(); val inks = ArrayList<GpuLayer>()
        for ((key, segs) in groups) {
            val arr = segs.toArray()
            rims += GpuLayer(arr, (maxOf((key ushr 24) * 2 / 3, 90) shl 24), 3.4f * dens * scale * 0.55f + 1.2f, anchored = true)
            inks += GpuLayer(arr, key, 1.7f * dens * scale * 0.55f + 0.6f, anchored = true)
        }
        return rims + inks
    }

    /**
     * Wind barbs for the GPU: anchored line layers (each barb keeps its screen size at every zoom), in tiers. Tier 0 is a lattice laid out as the bitmap does (so many across the
     * screen); tier k adds the lattice points halfway between, shown from zoom 2^k, so a zoomed-in screen holds as many barbs as the whole-picture one. A color of its own per
     * level of the stack. Null when the product is no wind product or the GPU is off.
     */
    fun windBarbs(product: simplemodelview.Product, values: FloatArray, v: View, dark: Boolean, barbDensity: Int): List<GpuLayer>? {
        if (off || mode() != 4) return null
        val level = simplemodelview.WindProducts.planeLevel(product.id) ?: return null
        val grid = product.grid; val cells = grid.cells
        if (!simplemodelview.WindProducts.hasPlanes(values, cells)) return null
        val stack = level == simplemodelview.WindProducts.STACK && simplemodelview.WindProducts.isStackFrame(values, cells)
        val planes = if (stack) simplemodelview.WindProducts.stackLevels.indices.map { k -> simplemodelview.WindProducts.stackU(k) to simplemodelview.WindProducts.stackV(k) } else listOf(simplemodelview.WindProducts.U to simplemodelview.WindProducts.V)
        val inks = if (stack) {
            if (dark) listOf(0xFF5EDC8A.toInt(), 0xFF6CB4FF.toInt(), 0xFFFF7A7A.toInt()) else listOf(0xFF157A3A.toInt(), 0xFF1F5FBF.toInt(), 0xFFC62828.toInt())
        } else listOf(if (dark) 0xFFF4F4F4.toInt() else 0xFF101010.toInt())
        // the planes hold u and v in the grid's own axes: the speed, and the compass direction it blows from at the cell's longitude
        val sets = planes.map { (u, v0) -> WindAt { cell, lon, from ->
            val gu = values[cells * u + cell]; val gv = values[cells * v0 + cell]
            val speed = simplemodelview.WindProducts.speed(gu, gv)
            if (speed.isNaN()) Float.NaN else { from[0] = simplemodelview.WindProducts.compassDegrees(simplemodelview.WindProducts.fromDegrees(gu, gv), lon); speed }
        } }
        return barbLayers(grid, sets, inks, v, dark, barbDensity, stack)
    }

    /** The wind at a cell of the grid (row * columns + column) for a barb: its speed in knots (NaN: none), with the compass direction it blows from put in from[0]. */
    private fun interface WindAt { fun speed(cell: Int, lon: Double, from: DoubleArray): Float }

    /**
     * Wind barbs from a speed and a direction on the grid of [grid] (the NBM's wind speed with its WDIR message): one set, in the map's ink. [fromDegrees] is the direction the
     * wind blows from, from true north. Null when the GPU is off.
     */
    fun directionBarbs(grid: simplemodelview.Grid, speedKnots: FloatArray, fromDegrees: FloatArray, v: View, dark: Boolean, barbDensity: Int): List<GpuLayer>? {
        if (off || mode() != 4 || speedKnots.size != grid.cells || fromDegrees.size != grid.cells) return null
        val set = WindAt { cell, _, out ->
            val speed = speedKnots[cell]; val from = fromDegrees[cell]
            if (speed.isNaN() || from.isNaN()) Float.NaN else { out[0] = from.toDouble(); speed }
        }
        return barbLayers(grid, listOf(set), listOf(if (dark) 0xFFF4F4F4.toInt() else 0xFF101010.toInt()), v, dark, barbDensity, false)
    }

    /**
     * Wind barbs from u and v components in m/s along the axes of [grid] (the HRRR and RRFS 10 m wind, on the REFS Lambert grid): one set, in the map's ink. Null when the
     * GPU is off.
     */
    fun componentBarbs(grid: simplemodelview.Grid, u: FloatArray, v0: FloatArray, v: View, dark: Boolean, barbDensity: Int): List<GpuLayer>? {
        if (off || mode() != 4 || u.size != grid.cells || v0.size != grid.cells) return null
        val set = WindAt { cell, lon, out ->
            val gu = u[cell]; val gv = v0[cell]
            if (gu.isNaN() || gv.isNaN()) Float.NaN else {
                out[0] = simplemodelview.WindProducts.compassDegrees(simplemodelview.WindProducts.fromDegrees(gu, gv), lon)
                kotlin.math.sqrt(gu * gu + gv * gv) * 1.943844f
            }
        }
        return barbLayers(grid, listOf(set), listOf(if (dark) 0xFFF4F4F4.toInt() else 0xFF101010.toInt()), v, dark, barbDensity, false)
    }

    /**
     * Wind barbs from a [SurfaceWind] (planes in the wind products' layout, knots) on the picture's own grid, one set in the map's ink. Null when the GPU is off. Gusts are red barbs under the wind's (the excess over it, from 5 knots).
     */
    fun surfaceWindBarbs(w: SurfaceWind, v: View, dark: Boolean, barbDensity: Int): List<GpuLayer>? {
        if (off || mode() != 4) return null
        val cells = w.grid.cells
        if (w.planes.size < cells * (maxOf(simplemodelview.WindProducts.U, simplemodelview.WindProducts.V) + 1)) return null
        val set = WindAt { cell, lon, out ->
            val gu = w.planes[cells * simplemodelview.WindProducts.U + cell]; val gv = w.planes[cells * simplemodelview.WindProducts.V + cell]
            val speed = simplemodelview.WindProducts.speed(gu, gv)
            if (speed.isNaN()) Float.NaN else {
                val from = simplemodelview.WindProducts.fromDegrees(gu, gv)
                out[0] = if (w.trueFrame) from else simplemodelview.WindProducts.compassDegrees(from, lon)
                speed
            }
        }
        return barbLayers(w.grid, listOf(set), listOf(if (dark) 0xFFF4F4F4.toInt() else 0xFF101010.toInt()), v, dark, barbDensity, false, w.gust)
    }

    /** The barbs of [sets] (one color each, [inks]) laid out in tiers over [v]; see [windBarbs]. */
    private fun barbLayers(grid: simplemodelview.Grid, sets: List<WindAt>, inks: List<Int>, v: View, dark: Boolean, barbDensity: Int, stack: Boolean, gusts: FloatArray? = null): List<GpuLayer> {
        val halo = if (dark) 0xAA000000.toInt() else 0xCCFFFFFF.toInt()
        val dens = android.content.res.Resources.getSystem().displayMetrics.density
        val across = barbsAcross(barbDensity) * if (stack) STACK_DENSITY else 1f
        val length = android.content.res.Resources.getSystem().displayMetrics.widthPixels / across * 0.7f
        val pw = v.pixelWidth.toFloat(); val ph = v.pixelHeight.toFloat()
        val s = v.scale.toFloat() / v.step
        val proj = FlatProjector(core, v, v.pixelWidth, v.pixelHeight)
        val step0 = pw / across
        val out = ArrayList<GpuLayer>()
        var total = 0
        val from = DoubleArray(1)
        for (k in 0 until 3) {
            val step = step0 / (1 shl k)
            val segs = sets.map { ArrayList<Float>() }
            val gustSegs = ArrayList<Float>()
            val nx = ((pw - step0 / 2) / step).toInt() + 1; val ny = ((ph - step0 / 2) / step).toInt() + 1
            for (j in 0 until ny) for (i in 0 until nx) {
                if (k > 0 && i % 2 == 0 && j % 2 == 0) continue
                val x = step0 / 2 + i * step; val y = step0 / 2 + j * step
                if (x >= pw || y >= ph) continue
                val g0 = x / s + v.col0 - 0.5; val g1 = v.row0 + v.rows - 0.5 - y / s
                val ll = core.gridToLatLon(v.grid, g0, g1)
                val lat = ll[0]; val lon = ll[1]
                // (a wind on a grid of its own, coarser than the picture's: its cell is the one the place falls in)
                val own = grid.id == v.grid.id
                val rc = if (own) null else core.latLonToGrid(grid, lat, lon)
                val col = if (rc == null) Math.round(g0).toInt() else Math.round(rc[0]).toInt(); val row = if (rc == null) Math.round(g1).toInt() else Math.round(rc[1]).toInt()
                if (col !in 0 until grid.columns || row !in 0 until grid.rows) continue
                val flip = lat + 0.7 > 90.0
                val up = proj.project(if (flip) lat - 0.7 else lat + 0.7, lon) ?: continue
                var ux = (up[0] - x).toFloat(); var uy = (up[1] - y).toFloat()
                if (flip) { ux = -ux; uy = -uy }
                val len = Math.hypot(ux.toDouble(), uy.toDouble()).toFloat()
                if (len < 1e-6f) continue
                ux /= len; uy /= len
                val ex = -uy; val ey = ux
                for ((n, wind) in sets.withIndex()) {
                    val speed = wind.speed(row * grid.columns + col, lon, from)
                    if (speed.isNaN() || speed < 2.5f) continue
                    val bearing = Math.toRadians(from[0])
                    val eu = (-speed * Math.sin(bearing)).toFloat(); val nv = (-speed * Math.cos(bearing)).toFloat()
                    val glyph = simplemodelview.WindBarbs.glyph(0f, 0f, eu * ex + nv * ux, -(eu * ey + nv * uy), speed, length)
                    val ax = x / pw; val ay = y / ph
                    if (gusts != null && !stack && n == 0) {
                        // the gust's excess over the wind: red barbs on the wind's own staff after its barbs, as wX has them
                        val cells = grid.cells; val ci = row * grid.columns + col
                        val g = simplemodelview.WindProducts.speed(gusts[cells * simplemodelview.WindProducts.U + ci], gusts[cells * simplemodelview.WindProducts.V + ci])
                        val extra = g - speed
                        if (!g.isNaN() && extra >= 5f) {
                            val sx = eu * ex + nv * ux; val sy = -(eu * ey + nv * uy)
                            val gg = simplemodelview.WindBarbs.gustExtra(0f, 0f, sx, sy, speed, extra, length)
                            var q = 0
                            while (q + 3 < gg.lines.size) { gustSegs += ax; gustSegs += ay; gustSegs += ax; gustSegs += ay; gustSegs += gg.lines[q]; gustSegs += gg.lines[q + 1]; gustSegs += gg.lines[q + 2]; gustSegs += gg.lines[q + 3]; q += 4 }
                            q = 0
                            while (q + 5 < gg.pennants.size) {
                                val p = gg.pennants
                                for ((a, b) in listOf(0 to 2, 2 to 4, 4 to 0)) { gustSegs += ax; gustSegs += ay; gustSegs += ax; gustSegs += ay; gustSegs += p[q + a]; gustSegs += p[q + a + 1]; gustSegs += p[q + b]; gustSegs += p[q + b + 1] }
                                q += 6
                            }
                        }
                    }
                    val o = segs[n]
                    var q = 0
                    while (q + 3 < glyph.lines.size) { o += ax; o += ay; o += ax; o += ay; o += glyph.lines[q]; o += glyph.lines[q + 1]; o += glyph.lines[q + 2]; o += glyph.lines[q + 3]; q += 4 }
                    q = 0
                    while (q + 5 < glyph.pennants.size) {
                        val p = glyph.pennants
                        for ((a, b) in listOf(0 to 2, 2 to 4, 4 to 0)) { o += ax; o += ay; o += ax; o += ay; o += p[q + a]; o += p[q + a + 1]; o += p[q + b]; o += p[q + b + 1] }
                        q += 6
                    }
                    total += 1
                }
            }
            val from = if (k == 0) 0f else (1 shl k).toFloat()
            val arrs = segs.map { it.toFloatArray() }
            for (a in arrs) if (a.isNotEmpty()) out += GpuLayer(a, halo, 0.55f * dens + 1.0f * dens * 0.5f, from, anchored = true)
            for ((n, a) in arrs.withIndex()) if (a.isNotEmpty()) out += GpuLayer(a, inks[n], 0.55f * dens, from, anchored = true)
            if (gustSegs.isNotEmpty()) {
                val red = if (dark) 0xFFFF7A6E.toInt() else 0xFFC62828.toInt()
                val ga = gustSegs.toFloatArray()
                out += GpuLayer(ga, halo, 0.55f * dens + 1.0f * dens * 0.5f, from, anchored = true)
                out += GpuLayer(ga, red, 0.55f * dens, from, anchored = true)
            }
            if (total > 60000) break
        }
        return out
    }

    private var markCache: Pair<List<Any?>, List<GpuLayer>>? = null

    /**
     * The location markers for the GPU: a dot for each saved place, a dot inside a circle for the GPS position, in screen pixels at every zoom (anchored lines: the dot is
     * an octagon of four crossed bars; the ring is a polygon), a white edge under the color. Cached while the marks and the view stay as they are.
     */
    fun markLayers(marks: List<LocationMark>, v: View, dark: Boolean): List<GpuLayer> {
        if (off || mode() != 4 || marks.isEmpty()) return emptyList()
        val key = listOf(v, marks, dark)
        markCache?.let { if (it.first == key) return it.second }
        val dens = android.content.res.Resources.getSystem().displayMetrics.density
        val pw = v.pixelWidth.toFloat(); val ph = v.pixelHeight.toFloat()
        val s = v.scale.toFloat() / v.step
        val dot = ArrayList<Float>(); val dotEdge = ArrayList<Float>(); val ring = ArrayList<Float>(); val ringEdge = ArrayList<Float>()
        val gdot = ArrayList<Float>(); val gdotEdge = ArrayList<Float>()
        val r = 6f * dens
        // an octagon [across] wide: a bar between each pair of opposite sides, as wide as a side (the shader reaches half the bar's width past each end)
        fun side(across: Float) = across * 0.4142f
        fun dotOf(into: ArrayList<Float>, ax: Float, ay: Float, across: Float) {
            val h = (across - side(across)) / 2f
            for (k in 0 until 4) {
                val dx = h * Math.cos(k * Math.PI / 4).toFloat(); val dy = h * Math.sin(k * Math.PI / 4).toFloat()
                into += ax; into += ay; into += ax; into += ay; into += -dx; into += -dy; into += dx; into += dy
            }
        }
        val across = 2f * r; val acrossEdge = across + 2.2f * dens
        for (m in marks) {
            val g = core.latLonToGrid(v.grid, m.lat, m.lon)
            val x = ((g[0] - v.col0 + 0.5) * s / pw).toFloat(); val y = ((v.row0 + v.rows - 0.5 - g[1]) * s / ph).toFloat()
            if (x < -0.05f || x > 1.05f || y < -0.05f || y > 1.05f) continue
            val d = if (m.gps) gdot else dot
            val e = if (m.gps) gdotEdge else dotEdge
            dotOf(d, x, y, across); dotOf(e, x, y, acrossEdge)
            if (m.gps) {
                val rr = 15f * dens
                for (k in 0 until 20) {
                    val a0 = (k * 2 * Math.PI / 20).toFloat(); val a1 = ((k + 1) * 2 * Math.PI / 20).toFloat()
                    val seg = floatArrayOf(x, y, x, y, rr * Math.cos(a0.toDouble()).toFloat(), rr * Math.sin(a0.toDouble()).toFloat(), rr * Math.cos(a1.toDouble()).toFloat(), rr * Math.sin(a1.toDouble()).toFloat())
                    for (f in seg) { ring += f; ringEdge += f }
                }
            }
        }
        val edge = if (dark) 0xE6202428.toInt() else 0xF2FFFFFF.toInt()
        val blue = 0xFF1565C0.toInt(); val gpsBlue = 0xFF1E88E5.toInt()
        val out = ArrayList<GpuLayer>()
        fun add(list: ArrayList<Float>, argb: Int, width: Float) { if (list.isNotEmpty()) out += GpuLayer(list.toFloatArray(), argb, width, anchored = true) }
        add(ringEdge, edge, 3.6f * dens); add(dotEdge, edge, side(acrossEdge)); add(gdotEdge, edge, side(acrossEdge))
        add(ring, gpsBlue, 1.6f * dens); add(dot, blue, side(across)); add(gdot, gpsBlue, side(across))
        markCache = key to out
        return out
    }

    /** The members' cells as a GPU field: a color for each member (the member colors stand where the stops are), [opacity] over what is under. */
    fun paintballField(values: FloatArray, v: View, members: List<String>, opacity: Double): GpuField? {
        if (off || mode() != 4 || values.size != v.grid.columns * v.grid.rows) return null
        val colors = FloatArray(4 * simplemodelview.PaintballLines.MEMBER_SLOTS)
        for (i in 0 until simplemodelview.PaintballLines.MEMBER_SLOTS) {
            val c = simplemodelview.Palettes.memberColors[if (i < 10) members.getOrNull(i) else simplemodelview.PaintballLines.extraNames.getOrNull(i - 10)] ?: 0x808080
            colors[4 * i] = i.toFloat(); colors[4 * i + 1] = ((c shr 16) and 255) / 255f; colors[4 * i + 2] = ((c shr 8) and 255) / 255f; colors[4 * i + 3] = (c and 255) / 255f
        }
        return GpuField(values, v.grid.columns, v.grid.rows, v.col0, v.row0, v.cols, v.rows, colors, false, -3.0e38f, opacity.toFloat(), 1f, 0f, false, paintball = true)
    }

    /** [values] of the grid [v] shows, as a GPU field in [style]; null when the GPU field is off or the colors are not ones the shader can walk (the page has already checked its own products). */
    fun field(given: Style, values: FloatArray, v: View, members: List<String> = emptyList()): GpuField? {
        val style = ColorChoices.styled(given)
        if (off || mode() != 4) return null
        if (style.kind == Kind.Paintball) return paintballField(values, v, members, style.opacity)
        if (style.cubic) return null
        val stops = (tableCache?.takeIf { it.first == style } ?: (style to gpuStops(style)).also { tableCache = it }).second ?: return null
        if (values.size != v.grid.columns * v.grid.rows) return null
        return GpuField(values, v.grid.columns, v.grid.rows, v.col0, v.row0, v.cols, v.rows, stops, style.kind == Kind.Banded, style.hideBelow.toFloat(), style.opacity.toFloat(), style.factor.toFloat(), style.offset.toFloat(), v.scale > 1, hideAbove = style.hideAbove.coerceAtMost(3.0e38).toFloat(), categorical = style.kind == Kind.Categorical)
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

    /** What the GPU draws of the station plots: texts (dots, temperatures, dew points, weather, ids), the wind barbs, and the plots as picture-pixel positions for taps. */
    class Plots(val texts: List<GpuTextLayer>, val marks: List<GpuLayer>, val tapPlots: List<StationPlot>)

    /**
     * The station plots for the part of [v] on screen, thinned for the screen (about four text heights apart whatever the zoom, the ASOS stations first, as the bitmap does), in
     * the bitmap's layout: a dot in its flight category's color, the temperature (red) upper left, the dew point (green) lower left, the weather and the id to the right, a
     * wind barb from the dot. Sizes are screen pixels, so a plot reads the same at every zoom.
     */
    fun plots(metars: List<Metar>, v: View, vp: FloatArray, celsius: Boolean, density: Int, dark: Boolean): Plots {
        val started = System.nanoTime()
        try { return buildPlots(metars, v, vp, celsius, density, dark) } finally { Timings.record("gpu plots", (System.nanoTime() - started) / 1_000_000) }
    }

    private fun buildPlots(metars: List<Metar>, v: View, vp: FloatArray, celsius: Boolean, density: Int, dark: Boolean): Plots {
        val dens = android.content.res.Resources.getSystem().displayMetrics.density
        val textPx = 7.5f * dens
        val vw = (vp[2] - vp[0]).coerceAtLeast(0.0001f)
        val screenW = android.content.res.Resources.getSystem().displayMetrics.widthPixels.toFloat()
        val virtW = screenW / vw
        val virtH = virtW * v.pixelHeight / v.pixelWidth
        val sc = virtW / v.pixelWidth
        val s = v.scale.toFloat() / v.step
        val mx = vw * 0.15f; val my = (vp[3] - vp[1]) * 0.15f
        val near = metars.filter { m ->
            val g = core.latLonToGrid(v.grid, m.lat, m.lon)
            val fx = ((g[0] - v.col0 + 0.5) * s / v.pixelWidth).toFloat(); val fy = ((v.row0 + v.rows - 0.5 - g[1]) * s / v.pixelHeight).toFloat()
            fx in (vp[0] - mx)..(vp[2] + mx) && fy in (vp[1] - my)..(vp[3] + my)
        }
        val project: PlaceProjection = { lat, lon ->
            val g = core.latLonToGrid(v.grid, lat, lon)
            doubleArrayOf((g[0] - v.col0 + 0.5) * s * sc, (v.row0 + v.rows - 0.5 - g[1]) * s * sc)
        }
        val grow = textPx / stationTextSize(virtW.toInt())
        val plots = stationPlotsOn(near, virtW.toInt(), virtH.toInt(), celsius, density, project, grow).take(500)
        val (texts, marks) = plotGraphics(plots, virtW, virtH, textPx, dens, dark)
        val tap = plots.map { p -> StationPlot(p.metar, p.x / sc, p.y / sc, p.temp, p.dew, p.weather, p.u, p.v, p.speed, p.category, p.ice) }
        return Plots(texts, marks, tap)
    }

    /**
     * The texts of station plots, [textPx] tall, in the bitmap's layout: the dot in its flight category's color, temperature, dew point, weather and id. [at] is where a
     * plot's station lies: a picture fraction (z unused), or with [sphere] a unit vector on the globe.
     */
    fun plotTexts(plots: List<StationPlot>, textPx: Float, dark: Boolean, sphere: Boolean = false, at: (StationPlot) -> FloatArray): List<GpuTextLayer> {
        val halo = if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt()
        val ink = if (dark) 0xFFF2F2F2.toInt() else 0xFF111111.toInt()
        val tempInk = if (dark) 0xFFFF7A6E.toInt() else 0xFFC62828.toInt()
        val dewInk = if (dark) 0xFF6EE08A.toInt() else 0xFF1B7A2E.toInt()
        val idInk = if (dark) 0xFFB8C4D6.toInt() else 0xFF38465A.toInt()
        val r = textPx * 0.32f
        val anchors = plots.associateWith(at)
        fun label(p: StationPlot, text: String, dx: Float = 0f, dy: Float = 0f, align: Int = 0): GpuLabel { val a = anchors.getValue(p); return GpuLabel(text, a[0], a[1], dx, dy, align, a[2]) }
        val texts = ArrayList<GpuTextLayer>()
        for (cat in listOf("VFR", "MVFR", "IFR", "LIFR", null)) {
            val of = plots.filter { it.category == cat || (cat == null && it.category !in listOf("VFR", "MVFR", "IFR", "LIFR")) }
            if (of.isNotEmpty()) texts += GpuTextLayer(of.map { label(it, "") }, textPx, categoryColor(cat), halo, dots = true, dotScale = 1.8f, sphere = sphere)
        }
        fun layer(color: Int, of: (StationPlot) -> GpuLabel?) {
            val ls = plots.mapNotNull(of)
            if (ls.isNotEmpty()) texts += GpuTextLayer(ls, textPx, color, halo, dots = false, sphere = sphere)
        }
        layer(tempInk) { p -> p.temp?.let { label(p, it, -(r + 2f), -0.46f * textPx, 1) } }
        layer(dewInk) { p -> p.dew?.let { label(p, it, -(r + 2f), 0.62f * textPx, 1) } }
        for (kind in simplemodelview.IceReport.entries) layer(iceInk(kind)) { p -> if (p.ice != kind) null else p.weather?.let { label(p, it, r + 3f, 0.02f * textPx, -1) } }
        layer(ink) { p -> if (p.ice != null) null else p.weather?.let { label(p, it, r + 3f, 0.02f * textPx, -1) } }
        layer(idInk) { p -> label(p, p.metar.id, r + 3f, 1.12f * textPx, -1) }
        return texts
    }

    /** The texts and wind barbs of [plots] (in picture pixels of a [virtW] x [virtH] picture), [textPx] tall, in the bitmap's layout; sizes in screen (or picture) pixels as [textPx] is. */
    fun plotGraphics(plots: List<StationPlot>, virtW: Float, virtH: Float, textPx: Float, dens: Float, dark: Boolean): Pair<List<GpuTextLayer>, List<GpuLayer>> {
        val halo = if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt()
        val ink = if (dark) 0xFFF2F2F2.toInt() else 0xFF111111.toInt()
        fun fx(p: StationPlot) = p.x / virtW
        fun fy(p: StationPlot) = p.y / virtH
        val texts = plotTexts(plots, textPx, dark) { floatArrayOf(fx(it), fy(it), 0f) }
        // the wind barbs: anchored at the dot, offsets in pixels
        val staff = ArrayList<Float>()
        for (p in plots) if (p.speed >= 2.5f) {
            val g = WindBarbs.glyph(0f, 0f, p.u, p.v, p.speed, textPx * 2.4f)
            val ax = fx(p); val ay = fy(p)
            var i = 0
            while (i + 3 < g.lines.size) { staff += listOf(ax, ay, ax, ay, g.lines[i], g.lines[i + 1], g.lines[i + 2], g.lines[i + 3]); i += 4 }
            i = 0
            while (i + 5 < g.pennants.size) {
                val q = g.pennants
                for ((a, b) in listOf(0 to 2, 2 to 4, 4 to 0)) staff += listOf(ax, ay, ax, ay, q[i + a], q[i + a + 1], q[i + b], q[i + b + 1])
                i += 6
            }
        }
        val marks = ArrayList<GpuLayer>()
        if (staff.isNotEmpty()) {
            val arr = staff.toFloatArray()
            val w = maxOf(1.2f, 0.09f * textPx)
            marks += GpuLayer(arr, halo, w + 1.6f * dens, anchored = true)
            marks += GpuLayer(arr, ink, w, anchored = true)
        }
        return texts to marks
    }

    /**
     * Every alert, outlook and track as GPU layers, in the bitmap's look ([MapRenderer.drawAlerts]): shaded fills (the stencil, even-odd), hatching clipped to the area, solid or
     * dashed outlines with a dark casing, a watch's outline being the edge of the union of its counties. Fills and hatching first, outlines over them. Widths are screen pixels
     * (so they stay fine when zoomed); dashes and hatch spacing are in picture pixels as in the bitmap. Nothing is left for the bitmap.
     */
    /** [edge] (0: none) is a color drawn solid around the outlook outlines, to set them apart where other lines share their colors. */
    /** [still]: for a picture to share, which has no zoom: only what is wide on it as a whole is drawn wide. */
    fun alertLayers(draws: List<AlertDraw>, v: View, edge: Int = 0, still: Boolean = false): List<GpuLayer> {
        if (draws.isEmpty()) return emptyList()
        val nearFrom = if (still || draws.none { it.wide == 1 }) Float.MAX_VALUE else (kilometersAcross(core, v) / simplemodelview.WarningLook.WIDE_KM).toFloat()
        val w = v.pixelWidth.toFloat(); val h = v.pixelHeight.toFloat()
        val density = android.content.res.Resources.getSystem().displayMetrics.density
        val unit = density * 0.7f
        val dashOn = maxOf(2f, w / 600f) * 4f; val dashOff = maxOf(2f, w / 600f) * 3f
        val gap = maxOf(12f, w / 80f)
        val fills = ArrayList<GpuLayer>()
        data class Key(val color: Int, val open: Boolean, val heavy: Boolean, val weight: Float, val dashed: Boolean, val warning: Int, val wide: Int)
        val groups = LinkedHashMap<Key, ArrayList<Float>>()
        fun frac(r: FloatArray) = FloatArray(r.size) { if (it % 2 == 0) r[it] / w else r[it] / h }
        fun seg(out: ArrayList<Float>, x1: Float, y1: Float, x2: Float, y2: Float) { out += x1 / w; out += y1 / h; out += x2 / w; out += y2 / h }
        fun walk(out: ArrayList<Float>, pts: FloatArray, closed: Boolean, dashed: Boolean, wide: Boolean = false) {
            val n = pts.size / 2
            if (n < 2) return
            val last = if (closed) n else n - 1
            val on = if (wide) dashOn * WIDE_DASH else dashOn; val off = if (wide) dashOff * WIDE_GAP else dashOff
            var onNow = true; var left = on
            for (k in 0 until last) {
                val x1 = pts[2 * k]; val y1 = pts[2 * k + 1]; val x2 = pts[2 * ((k + 1) % n)]; val y2 = pts[2 * ((k + 1) % n) + 1]
                if (!dashed) { seg(out, x1, y1, x2, y2); continue }
                val len = Math.hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()
                if (len <= 0f) continue
                var at = 0f
                while (at < len) {
                    val take = minOf(left, len - at)
                    if (onNow) seg(out, x1 + (x2 - x1) * at / len, y1 + (y2 - y1) * at / len, x1 + (x2 - x1) * (at + take) / len, y1 + (y2 - y1) * (at + take) / len)
                    at += take; left -= take
                    if (left <= 0.0001f) { onNow = !onNow; left = if (onNow) on else off }
                }
            }
        }
        for (a in draws) {
            val rings = a.rings.filter { it.size >= 6 }
            // shade and hatch
            if (a.fill && rings.isNotEmpty() && (a.shade && !a.combined || a.strong)) {
                val shade = if (a.shade && !a.combined) 0x30000000 or a.color else 0
                val hatchHere = a.strong
                fills += GpuLayer(FloatArray(0), shade, 0f, fillRings = rings.map { frac(it) }, clip = if (hatchHere) 1 else 0)
                if (hatchHere) {
                    var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                    for (r in rings) { var i = 0; while (i + 1 < r.size) { minX = minOf(minX, r[i]); maxX = maxOf(maxX, r[i]); minY = minOf(minY, r[i + 1]); maxY = maxOf(maxY, r[i + 1]); i += 2 } }
                    val bh = maxY - minY
                    val hs = ArrayList<Float>()
                    var x = minX - bh
                    if (a.hatch and 1 != 0) while (x < maxX) { seg(hs, x, maxY, x + bh, minY); x += gap }
                    if (a.hatch and 2 != 0) { x = minX; while (x < maxX + bh) { seg(hs, x, maxY, x - bh, minY); x += gap } }
                    if (hs.isNotEmpty()) fills += GpuLayer(hs.toFloatArray(), 0x99000000.toInt() or a.color, 1.6f * density * 0.7f, clip = 3)
                    else fills += GpuLayer(FloatArray(4), 0, 1f, clip = 3)
                }
            }
            // outline
            val key = Key(a.color, a.open, a.heavy, a.weight, a.dashed, a.warning, a.wide)
            val out = groups.getOrPut(key) { ArrayList() }
            val outer = if (a.shade && !a.holes && rings.size > 1) renderer.unionOf(rings) else null
            if (outer != null) {
                val pm = android.graphics.PathMeasure(outer, false)
                do {
                    val len = pm.length
                    if (len <= 0f) continue
                    val n = maxOf(3, (len / 2f).toInt()); val pts = FloatArray(n * 2); val pos = FloatArray(2)
                    for (k in 0 until n) { pm.getPosTan(len * k / n, pos, null); pts[2 * k] = pos[0]; pts[2 * k + 1] = pos[1] }
                    walk(out, pts, true, a.dashed)
                } while (pm.nextContour())
            } else for (r in rings) walk(out, r, !a.open, a.dashed, a.wide == 2)
        }
        val casings = ArrayList<GpuLayer>(); val inks = ArrayList<GpuLayer>()
        var others = -1; var otherInks = 0      // where the warnings' layers begin: all of them above everything else's
        for ((k, segs) in groups.entries.sortedBy { if (it.key.warning > 0) 1 else 0 }.map { it.key to it.value }) {
            if (k.warning > 0 && others < 0) { others = casings.size; otherInks = inks.size }
            if (segs.isEmpty()) continue
            val arr = segs.toFloatArray()
            val width = unit * (if (k.open) 0.75f else 1f) * (if (k.heavy) 1.6f else 1f) * k.weight
            val strong = k.weight > 1f
            val near = if (k.wide > 0) width else 0f
            if (k.warning == 1) casings += GpuLayer(arr, 0xFF000000.toInt(), width + 1.2f * unit, nearPx = near, nearFrom = if (k.wide == 2) 0f else nearFrom)
            else if (k.warning == 0) casings += if (edge != 0 && k.heavy) GpuLayer(arr, edge, width + 1.2f * unit) else GpuLayer(arr, (if (strong) 0x99000000.toInt() else 0x4D000000), width + 1.5f)
            inks += GpuLayer(arr, (if (k.warning > 0) 0xFF000000.toInt() else if (strong) 0xF2000000.toInt() else if (k.heavy) 0xCC000000.toInt() else 0x66000000) or k.color, width, nearPx = near, nearFrom = if (k.wide == 2) 0f else nearFrom)
        }
        if (others < 0) return fills + casings + inks
        return fills + casings.take(others) + inks.take(otherInks) + casings.drop(others) + inks.drop(otherInks)
    }

    /**
     * The SPC storm reports on screen as marks, as [drawReports] draws them: a red inverted triangle (tornado, on top), a blue square (wind), a green circle (hail), each with a
     * white edge; the magnitude beside each when zoomed in. Sizes in screen pixels. Squares are a zero-length thick line, circles the text layer's dot, triangles stacked rows.
     */
    fun reports(reports: List<StormReport>, v: View, vp: FloatArray, dark: Boolean): Pair<List<GpuLayer>, List<GpuTextLayer>> {
        if (reports.isEmpty()) return emptyList<GpuLayer>() to emptyList()
        val dens = android.content.res.Resources.getSystem().displayMetrics.density
        val size = 7.5f * dens; val r = size * 0.55f
        val sc = v.scale.toFloat() / v.step
        val mx = (vp[2] - vp[0]) * 0.1f; val my = (vp[3] - vp[1]) * 0.1f
        class At(val rep: StormReport, val x: Float, val y: Float)
        val on = reports.mapNotNull { rep ->
            val g = core.latLonToGrid(v.grid, rep.lat, rep.lon)
            val x = ((g[0] - v.col0 + 0.5) * sc / v.pixelWidth).toFloat(); val y = ((v.row0 + v.rows - 0.5 - g[1]) * sc / v.pixelHeight).toFloat()
            if (x in (vp[0] - mx)..(vp[2] + mx) && y in (vp[1] - my)..(vp[3] + my)) At(rep, x, y) else null
        }.take(1500)
        val layers = ArrayList<GpuLayer>(); val texts = ArrayList<GpuTextLayer>()
        val white = 0xFFFFFFFF.toInt(); val edge = maxOf(1.5f, size / 8f)
        val halo = if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt()
        val ink = if (dark) 0xFFF2F2F2.toInt() else 0xFF111111.toInt()
        val hail = on.filter { it.rep.kind == ReportKind.Hail }
        if (hail.isNotEmpty()) {
            texts += GpuTextLayer(hail.map { GpuLabel("", it.x, it.y) }, size, reportColor(ReportKind.Hail), white, dots = true, dotScale = 1.8f)
        }
        val wind = on.filter { it.rep.kind == ReportKind.Wind }
        if (wind.isNotEmpty()) {
            val a = FloatArray(wind.size * 8) { k -> val m = wind[k / 8]; when (k % 8) { 0, 2 -> m.x; 1, 3 -> m.y; else -> 0f } }
            layers += GpuLayer(a, white, r * 1.6f + edge * 2f, anchored = true)
            layers += GpuLayer(a, reportColor(ReportKind.Wind), r * 1.6f, anchored = true)
        }
        val tor = on.filter { it.rep.kind == ReportKind.Tornado }
        if (tor.isNotEmpty()) {
            fun rows(grow: Float, out: ArrayList<Float>, m: At) {
                val top = -r * 0.8f - grow; val bottom = r * 1.2f + grow * 1.5f
                var y = top
                while (y <= bottom) {
                    val half = (r * 1.2f + grow) * (1f - (y - top) / (bottom - top))
                    out += m.x; out += m.y; out += m.x; out += m.y; out += -half; out += y; out += half; out += y
                    y += 1f
                }
            }
            for ((grow, color) in listOf(edge to white, 0f to reportColor(ReportKind.Tornado))) {
                val out = ArrayList<Float>()
                for (m in tor) rows(grow, out, m)
                layers += GpuLayer(out.toFloatArray(), color, 1.4f, anchored = true)
            }
        }
        if (vp[2] - vp[0] < 0.5f) {
            val labelled = on.filter { it.rep.magnitude.isNotEmpty() }
            if (labelled.isNotEmpty()) texts += GpuTextLayer(labelled.map { m ->
                val t = m.rep.magnitude.removeSuffix(" mph").removeSuffix(" in").let { if (m.rep.kind == ReportKind.Hail) "$it\u2033" else it }
                GpuLabel(t, m.x, m.y, r * 1.3f, 0f, -1)
            }, size, ink, halo, dots = false)
        }
        return layers to texts
    }
}

/** A growing list of floats without the box each one would have (a lightning day has hundreds of thousands of cells, 16 floats each). */
internal class FloatBuf {
    private var data = FloatArray(256)
    private var n = 0
    fun add(vararg v: Float) {
        if (n + v.size > data.size) data = data.copyOf(maxOf(data.size * 2, n + v.size))
        for (x in v) data[n++] = x
    }
    fun toArray(): FloatArray = data.copyOf(n)
}
