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
internal class GlobeGpuKit(private val core: Core, private val renderer: GlobeRenderer, private val engine: () -> GpuMapEngine, private val fieldsKept: Int = 8) {
    /** How much the GPU draws: 3 everything below, 0 nothing (the one GPU switch in Settings > Developer is off, or the GPU failed). */
    fun mode(): Int = engine().let { if (it.off || it.mode() == 0) 0 else 3 }

    /** The lines have a lock of their own: the page asks for them as it is laid out, and must not wait while a field or the outlines are built. */
    private val linesLock = Any()
    private var borderKey: String? = null
    private var borderLayers: List<GpuLayer> = emptyList()

    /**
     * The state borders, sized as the picture's own, for a globe picture [w] x [h] with a camera [radius] pixels across; on the screen ([counties] 0 or more) the highways
     * too, when they are on and the globe is close enough ([roads] false: the page draws its own).
     */
    fun borders(w: Int, h: Int, radius: Double, dark: Boolean, counties: Int = -1, polar: simplemodelview.PolarCamera? = null, roads: Boolean = AppContainer.extras.state.value.roads): List<GpuLayer> = synchronized(linesLock) {
        val mode = mode()
        if (mode < 2 || w == 0) return@synchronized emptyList()
        val scale = maxOf(1f, minOf(w, h) / 1100f)
        val zoomedIn = radius > w * 1.4
        val highways = roads && counties >= 0 && polar == null && w / radius * 6371.0 <= ROADS_MAX_KM
        val key = "$mode|$dark|$scale|$zoomedIn|$counties|${polar != null}|$highways"
        if (key != borderKey) {
            borderKey = key
            val seg = AppContainer.lines.unitSegments("statev2")
            val boost = if (zoomedIn) 1.5f else 1f
            // (the screen also has the country, province and county lines here: [counties] 0 auto, 1 always, 2 never; below 0 only the states, as an export has it)
            val gray = if (dark) 0xFF9AA4B0.toInt() else 0xFF4A5560.toInt()
            val extras = if (counties < 0) emptyList() else listOf(
                GpuLayer(AppContainer.lines.unitSegments("mx"), gray, 0.8f * boost * scale, sphere = true),
                GpuLayer(AppContainer.lines.unitSegments("ca"), gray, 0.8f * boost * scale, sphere = true),
            ) + (if (when (counties) { 1 -> true; 2 -> false; else -> zoomedIn }) listOf(GpuLayer(AppContainer.lines.unitSegments("county"), if (dark) 0x50AAAAAA else 0x50606060, 0.45f * boost * scale, sphere = true)) else emptyList()) +
                (if (highways) listOf(globeRoads(w, h, radius)) else emptyList())
            borderLayers = extras + listOf(
                GpuLayer(seg, if (dark) 0x99000000.toInt() else 0xB0FFFFFF.toInt(), 3.2f * boost * scale, sphere = true),
                GpuLayer(seg, if (dark) 0xFFE0E4E8.toInt() else 0xFF2A3036.toInt(), 1.7f * boost * scale, sphere = true),
            )
        }
        graticule(w, h, dark, polar) + borderLayers
    }

    private var graticuleKey: String? = null
    private var graticuleLayers: List<GpuLayer> = emptyList()
    /** The polar map's graticule: a parallel every 10 degrees from 30 to 80 and a meridian every 30, out to the map's edge. */
    private fun polarGraticule(polar: simplemodelview.PolarCamera): FloatArray {
        val out = ArrayList<Float>()
        val sign = if (polar.north) 1 else -1
        fun unit(lat: Double, lon: Double): FloatArray { val la = Math.toRadians(lat); val lo = Math.toRadians(lon); return floatArrayOf((Math.cos(la) * Math.cos(lo)).toFloat(), (Math.cos(la) * Math.sin(lo)).toFloat(), Math.sin(la).toFloat()) }
        fun line(points: List<Pair<Double, Double>>) { for (k in 0 until points.size - 1) { unit(points[k].first, points[k].second).forEach { out += it }; unit(points[k + 1].first, points[k + 1].second).forEach { out += it } } }
        for (lat in 30..80 step 10) line((-180..180 step 3).map { (sign * lat).toDouble() to it.toDouble() })
        for (lon in -180 until 180 step 30) line(listOf((sign * 89.9) to lon.toDouble(), (sign * polar.edgeLat) to lon.toDouble()))
        return out.toFloatArray()
    }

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
    fun graticule(w: Int, h: Int, dark: Boolean, polar: simplemodelview.PolarCamera? = null): List<GpuLayer> = synchronized(linesLock) {
        if (mode() < 2 || w == 0) return@synchronized emptyList()
        val width = maxOf(1f, minOf(w, h) / 1100f)
        val key = "$dark|$width|${polar?.north}|${polar?.edgeLat}"
        if (key != graticuleKey) {
            graticuleKey = key
            graticuleLayers = listOf(GpuLayer(if (polar != null) polarGraticule(polar) else graticuleSegments, if (dark) 0x33FFFFFF else 0x33000000, width, sphere = true, beneath = true))
        }
        graticuleLayers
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

    private var alertFingerprint = 0L
    private var alertCache: List<GpuLayer> = emptyList()

    /**
     * The alerts, outlooks and contour lines of the page ([build] makes them as the picture's [AlertDraw]s for a projection) as layers on the globe: shaded and hatched fills, and the
     * outlines with their dark casing, in [GlobeRenderer]'s look (its sizes, for a picture [w] wide). The outlines are built on a latitude / longitude plane, so they do not depend on the camera
     * (a turn only moves them) and are kept while they do not change; [radius] sets the dashes' length (kept in a steps of a zoom).
     */
    @Synchronized
    fun alertLayers(w: Int, radius: Double, edge: Int = 0, build: (PlaceProjection) -> List<AlertDraw>): List<GpuLayer> {
        if (mode() < 2 || w == 0) return emptyList()
        val draws = build(GEO_PLANE)
        if (draws.isEmpty()) return emptyList()
        val dashStep = Math.round(Math.log(radius) * 6.0)
        var fp = 1469598103934665603L
        fun mix(v: Long) { fp = (fp xor v) * 1099511628211L }
        mix(edge.toLong())
        for (a in draws) {
            mix(a.color.toLong()); mix(a.rings.size.toLong()); mix(((if (a.dashed) 1 else 0) + (if (a.fill) 2 else 0) + (if (a.open) 4 else 0) + (if (a.strong) 8 else 0) + (if (a.shade) 16 else 0) + (if (a.heavy) 32 else 0) + (if (a.combined) 64 else 0) + (if (a.holes) 128 else 0) + a.warning * 256 + a.wide * 1024).toLong())
            if (a.dashed) mix(dashStep)
            for (r in a.rings) { mix(r.size.toLong()); if (r.size >= 2) { mix(r[0].toRawBits().toLong()); mix(r[1].toRawBits().toLong()); mix(r[r.size - 2].toRawBits().toLong()); mix(r[r.size / 2].toRawBits().toLong()) } }
        }
        if (fp == alertFingerprint && alertCache.isNotEmpty()) return alertCache
        alertFingerprint = fp
        alertCache = buildAlertLayers(draws, w, radius, edge)
        return alertCache
    }

    private fun buildAlertLayers(draws: List<AlertDraw>, w: Int, radius: Double, edge: Int): List<GpuLayer> {
        val lineW = maxOf(2f, w / 600f)
        val baseHatch = maxOf(1f, w / 1400f)
        val gap = maxOf(12f, w / 80f)
        val dashOn = (lineW * 4f / radius).toFloat(); val dashOff = (lineW * 3f / radius).toFloat()          // (radians)
        fun unit(x: Float, y: Float): FloatArray {
            val lon = Math.toRadians(((x - GEO_X0) / GEO_K).toDouble()); val lat = Math.toRadians(((y - GEO_Y0) / GEO_K).toDouble())
            return floatArrayOf((Math.cos(lat) * Math.cos(lon)).toFloat(), (Math.cos(lat) * Math.sin(lon)).toFloat(), Math.sin(lat).toFloat())
        }
        /** The ring as unit vectors, a long edge cut into steps of about a degree so it stays an arc, not a chord through the sphere. */
        fun ringUnits(r: FloatArray, closed: Boolean): List<FloatArray> {
            val pts = ArrayList<FloatArray>(r.size / 2)
            val n = r.size / 2
            val last = if (closed) n else n - 1
            for (k in 0 until last) {
                val a = unit(r[2 * k], r[2 * k + 1]); val b = unit(r[2 * ((k + 1) % n)], r[2 * ((k + 1) % n) + 1])
                pts += a
                val ang = Math.acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).toDouble().coerceIn(-1.0, 1.0))
                val cuts = (ang / 0.0175).toInt()
                for (c in 1..cuts) {
                    val t = c.toFloat() / (cuts + 1)
                    val x = a[0] + (b[0] - a[0]) * t; val y = a[1] + (b[1] - a[1]) * t; val z = a[2] + (b[2] - a[2]) * t
                    val l = Math.sqrt((x * x + y * y + z * z).toDouble()).toFloat().coerceAtLeast(1e-6f)
                    pts += floatArrayOf(x / l, y / l, z / l)
                }
            }
            if (!closed && n > 0) pts += unit(r[2 * (n - 1)], r[2 * (n - 1) + 1])
            return pts
        }
        fun angle(a: FloatArray, b: FloatArray) = Math.acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).toDouble().coerceIn(-1.0, 1.0)).toFloat()
        fun walk(out: ArrayList<Float>, pts: List<FloatArray>, closed: Boolean, dashed: Boolean, wide: Boolean = false) {
            val n = pts.size
            if (n < 2) return
            val last = if (closed) n else n - 1
            val on = if (wide) dashOn * WIDE_DASH else dashOn; val off = if (wide) dashOff * WIDE_GAP else dashOff
            var onNow = true; var left = on
            fun put(a: FloatArray, b: FloatArray) { for (v in a) out += v; for (v in b) out += v }
            for (k in 0 until last) {
                val a = pts[k]; val b = pts[(k + 1) % n]
                if (!dashed) { put(a, b); continue }
                val len = angle(a, b)
                if (len <= 0f) continue
                var at = 0f
                fun lerp(t: Float): FloatArray {
                    val x = a[0] + (b[0] - a[0]) * t; val y = a[1] + (b[1] - a[1]) * t; val z = a[2] + (b[2] - a[2]) * t
                    val l = Math.sqrt((x * x + y * y + z * z).toDouble()).toFloat().coerceAtLeast(1e-6f)
                    return floatArrayOf(x / l, y / l, z / l)
                }
                while (at < len) {
                    val take = minOf(left, len - at)
                    if (onNow) put(lerp(at / len), lerp((at + take) / len))
                    at += take; left -= take
                    if (left <= 1e-6f) { onNow = !onNow; left = if (onNow) on else off }
                }
            }
        }
        data class Key(val color: Int, val open: Boolean, val heavy: Boolean, val weight: Float, val dashed: Boolean, val warning: Int, val wide: Int)
        val groups = LinkedHashMap<Key, ArrayList<Float>>()
        val fills = ArrayList<GpuLayer>()
        for (a in draws) {
            val rings = a.rings.filter { it.size >= 6 }
            if (rings.isEmpty()) continue
            if (a.fill && (a.shade && !a.combined || a.strong)) {
                val units = rings.map { ringUnits(it, true) }
                val flat = FloatArray(units.sumOf { it.size } * 3)
                var o = 0
                for (u in units) for (p in u) { flat[o++] = p[0]; flat[o++] = p[1]; flat[o++] = p[2] }
                val shade = if (a.shade && !a.combined) 0x30000000 or a.color else 0
                fills += GpuLayer(flat, shade, 0f, sphere = true, ringSizes = IntArray(units.size) { units[it].size }, clip = if (a.strong) 1 else 0)
                if (a.strong) fills += GpuLayer(FloatArray(6), 0x99000000.toInt() or a.color, baseHatch * 1.8f, sphere = true, hatch = a.hatch, hatchGap = gap, clip = 3)
            }
            val key = Key(a.color, a.open, a.heavy, a.weight, a.dashed, a.warning, a.wide)
            val out = groups.getOrPut(key) { ArrayList() }
            val outer = if (a.shade && !a.holes && rings.size > 1) alertUnion(rings) else null
            if (outer != null) for (ring in outer) walk(out, ringUnits(ring, true), true, a.dashed)
            else for (r in rings) walk(out, ringUnits(r, !a.open), !a.open, a.dashed, a.wide > 0 && w / radius * 6371.0 <= simplemodelview.WarningLook.WIDE_KM)
        }
        val casings = ArrayList<GpuLayer>(); val inks = ArrayList<GpuLayer>()
        var others = -1; var otherInks = 0      // where the warnings' layers begin: all of them above everything else's
        for ((k, segs) in groups.entries.sortedBy { if (it.key.warning > 0) 1 else 0 }.map { it.key to it.value }) {
            if (k.warning > 0 && others < 0) { others = casings.size; otherInks = inks.size }
            if (segs.isEmpty()) continue
            val arr = segs.toFloatArray()
            val width = lineW * (if (k.open) 0.75f else 1f) * (if (k.heavy) 1.6f else 1f) * k.weight
            val strong = k.weight > 1f
            val near = if (k.wide > 0) width else 0f
            // (the same light edge as the flat map's outlines, see GpuMapEngine.alertLayers)
            if (k.warning == 1) casings += GpuLayer(arr, 0xFF000000.toInt(), width + 1.2f * lineW, sphere = true, nearPx = near)
            else if (k.warning == 0) casings += if (edge != 0 && k.heavy) GpuLayer(arr, edge, width + 1.2f * lineW, sphere = true) else GpuLayer(arr, if (strong) 0x99000000.toInt() else 0x4D000000, width + 2f, sphere = true)
            inks += GpuLayer(arr, (if (k.warning > 0) 0xFF000000.toInt() else if (strong) 0xF2000000.toInt() else if (k.heavy) 0xCC000000.toInt() else 0x66000000) or k.color, width, sphere = true, nearPx = near)
        }
        if (others < 0) return fills + casings + inks
        return fills + casings.take(others) + inks.take(otherInks) + casings.drop(others) + inks.drop(otherInks)
    }

    /** The outer edge of a watch's counties taken together (as the picture draws it), as rings on the latitude / longitude plane; null when it cannot be made. */
    private fun alertUnion(rings: List<FloatArray>): List<FloatArray>? {
        val path = MapRenderer(core, AppContainer.lines).unionOf(rings) ?: return null
        val out = ArrayList<FloatArray>()
        val pm = android.graphics.PathMeasure(path, false)
        do {
            val len = pm.length
            if (len <= 0f) continue
            val n = maxOf(3, (len / (GEO_K * 0.02f)).toInt()); val pts = FloatArray(n * 2); val pos = FloatArray(2)
            for (k in 0 until n) { pm.getPosTan(len * k / n, pos, null); pts[2 * k] = pos[0]; pts[2 * k + 1] = pos[1] }
            out += pts
        } while (pm.nextContour())
        return out.takeIf { it.isNotEmpty() }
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

    // a few fields at once (the MRMS globe draws the temperature fill, the radar and up to four overlay fields), kept by the identity of their values: one slot would rebuild a texture every frame
    private val fieldCache = ArrayList<Triple<FloatArray, Style, GpuField>>()

    /** Lets go of the fields kept for the GPU (and the grids they hold). */
    @Synchronized
    fun drop() = fieldCache.clear()

    /** The field of a frame for the GPU (the first plane of [values]); null when the style is one the shader does not draw or the grid has no table. */
    @Synchronized
    fun field(grid: Grid, style: Style, values: FloatArray, effect: Int = 0, members: List<String> = emptyList()): GpuField? {
        if (mode() != 3 || values.size < grid.cells) return null
        fieldCache.firstOrNull { style.kind != simplemodelview.Kind.Paintball && it.first === values && it.second == style && it.third.effect == effect }?.let { return it.third }

        val plane = if (values.size == grid.cells) values else values.copyOfRange(0, grid.cells)
        val o = core.gridToLatLon(grid, 0.0, 0.0); val x = core.gridToLatLon(grid, 1.0, 0.0); val y = core.gridToLatLon(grid, 0.0, 1.0)
        val plain = Math.abs(x[0] - o[0]) < 1e-6 && Math.abs(y[1] - o[1]) < 1e-6
        val view = View("globe", 0, 0, grid.columns, grid.rows, 1, 1, grid)
        val base = (if (style.kind == simplemodelview.Kind.Paintball) engine().paintballField(plane, view, members, style.opacity) else engine().fieldOn(style, plane, grid, view, null, effect, true)) ?: return null
        val f = if (plain) base.onSphere(floatArrayOf(o[0].toFloat(), o[1].toFloat(), (y[0] - o[0]).toFloat(), (x[1] - o[1]).toFloat()))
            else base.onSphere(floatArrayOf(0f, 0f, 1f, 1f), tableOf(grid) ?: return null)
        if (style.kind != simplemodelview.Kind.Paintball) fieldCache.add(Triple(values, style, f)); while (fieldCache.size > fieldsKept) fieldCache.removeAt(0)
        return f
    }

    /** The contour lines of a frame for the GPU: a halo under each line, ordinary levels then the bold ones, sized and colored as the picture's own. */
    fun contours(grid: Grid, values: FloatArray, style: Style, product: Product, frameKey: String?, width: Int, dark: Boolean, every: Int): List<GpuLayer> {
        val c = renderer.contourSegments(grid, values, style, product, frameKey, every) ?: return emptyList()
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

    /** The share-of-members lines of a paintball-lines product on the sphere: a halo under each level's line, in the level's own color, as the picture draws them. */
    fun paintballLines(grid: Grid, mask: FloatArray, memberCount: Int, width: Int, dark: Boolean): List<GpuLayer> {
        val w = maxOf(1.0f, width / 1100f)          // (the GPU's line widths are screen pixels: the picture's 2.2 came out two and a half times as heavy)
        val halo = if (dark) 0xDD000000.toInt() else 0xEEFFFFFF.toInt()
        val levels = renderer.paintballSegments(grid, mask, memberCount).filter { it.segments.isNotEmpty() }.sortedBy { if (it.level < 0) 1000.0 else it.level }
        val out = ArrayList<GpuLayer>()
        for (l in levels) out += GpuLayer(l.segments, halo, (if (l.bold) w * 1.8f else if (l.level < 0) w * 0.7f else w) + 1.6f, sphere = true)
        for (l in levels) out += GpuLayer(l.segments, 0xFF000000.toInt() or simplemodelview.PaintballLines.levelColor(l.level), if (l.bold) w * 1.8f else if (l.level < 0) w * 0.7f else w, sphere = true)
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
        polar: simplemodelview.PolarCamera? = null, effect: Int = 0, members: List<String> = emptyList(),
    ): Plan? {
        if (mode() < 3) return null
        val paint = product != null && simplemodelview.PaintballLines.isPaintballLines(product.id)
        // (a member-probability product: the members' cells, then the share-of-members lines as sphere layers; the labels stay in the picture)
        if (paint && polar != null) return null
        val gf = (if (paint) field(grid, Style(simplemodelview.Kind.Paintball, units = "members", opacity = 0.56), values, effect, members) else field(grid, style, values, effect)) ?: return null
        val contours = if (paint) paintballLines(grid, values, members.size, maxOf(w, h), dark)
            else if (contoursOn && product != null) contours(grid, values, style, product, frameKey, maxOf(w, h), dark, renderer.contourEvery(grid, cam, w, h)) else emptyList()
        val barbs = if (product != null && barbsOn) renderer.barbLayers(grid, values, product, cam, w, h, dark, barbDensity, trueFrame, polar) else emptyList()
        return Plan(gf, contours, barbs, Timings.timed("surface barbs") { renderer.surfaceWindLayers(surfaceWind, cam, w, h, dark, barbDensity, polar) })
    }

    /**
     * A globe picture for sharing or a video drawn by the GPU renderer, as the screen is: the [plan] and the borders off screen, the sphere under and what [over] draws over
     * them (the page's own drawing, told [Flags] of what to leave out). Null when the GPU is not to draw it: the page then draws the whole picture itself.
     */
    suspend fun picture(
        grid: Grid, values: FloatArray, style: Style, product: Product?, cam: simplemodelview.GlobeCamera, w: Int, h: Int, contoursOn: Boolean, barbDensity: Int,
        surfaceWind: SurfaceWind?, trueFrame: Boolean = false, beneath: GpuField? = null, effect: Int = 0, over: suspend (Flags) -> android.graphics.Bitmap,
    ): android.graphics.Bitmap? {
        val plan = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { plan(grid, values, style, product, cam, w, h, false, contoursOn, barbDensity, surfaceWind, trueFrame, effect = effect) } ?: return null
        val long = maxOf(w, h)
        val borders = borders(long, long, cam.radius, false)         // (sized by the picture's longer side, as the lines are)
        val picture = over(plan.flags)
        return GpuExport.composite(w, h, renderer.splitUnder, picture, borders + plan.contours + plan.barbs, listOfNotNull(beneath, plan.field), cam)
    }

    companion object {
        /** A plane of the places (x east, y north, [GEO_K] to the degree, with an offset so both are positive): what the alert builders project onto to give outlines that do not depend on a camera. */
        const val GEO_K = 1000f
        const val GEO_X0 = 200000f
        const val GEO_Y0 = 100000f
        val GEO_PLANE: PlaceProjection = { lat, lon -> doubleArrayOf(lon * GEO_K + GEO_X0, lat * GEO_K + GEO_Y0) }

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
