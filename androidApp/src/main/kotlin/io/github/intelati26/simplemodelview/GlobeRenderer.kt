package io.github.intelati26.simplemodelview

import kotlin.math.roundToInt
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import simplemodelview.ContourLine
import simplemodelview.ContourSpec
import simplemodelview.Contours
import simplemodelview.Kind
import simplemodelview.PaintballLines
import simplemodelview.Core
import simplemodelview.GlobeCamera
import simplemodelview.Grid
import simplemodelview.Palettes
import simplemodelview.PolarCamera
import simplemodelview.Product
import simplemodelview.SpherePoints
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.WindProducts
import simplemodelview.globeForward
import simplemodelview.globeInverse
import androidx.core.graphics.createBitmap

/** The side of the square a globe or polar picture is saved at, and of a loop frame (before the video size scales it). */
internal const val GLOBE_EXPORT_SIDE = 3000
internal const val GLOBE_LOOP_SIDE = 2000

/** How many coordinates of contour lines a globe renderer keeps for the frames of a loop (4 bytes each, three to a point). */
private const val GEO_BUDGET = 18_000_000L

/** A second field over the globe's data (the MRMS overlays): its [values] on [grid], drawn with [style]; [marker] fields are a cross per cell, [halo] ones edged and haloed. */
class GlobeOverlay(
    val grid: Grid, val values: FloatArray, val style: Style, val marker: Boolean = false, val markerScale: Float = 1f,
    val halo: Boolean = false, val markerColor: Int? = null,
)

/** Draws the globe picture: space, a shaded sphere, a graticule, the data wrapped onto it and the border lines. */
class GlobeRenderer(private val core: Core, private val lines: MapLines) {
    private var buffer = IntArray(0)
    private val alertPainter = MapRenderer(core, lines)
    private var layerBuffer = IntArray(0)

    /** A contour line on the sphere ([SpherePoints], three numbers to a point), so any camera can project it. */
    private class GeoLine(val level: Double, val bold: Boolean, val label: String, val points: FloatArray, val rail: Boolean = false)       // (float is a meter or so: half the memory of a double)
    private var geoKey: Any? = null
    private var geoLines: List<GeoLine> = emptyList()

    /**
     * The contour lines of frames a loop plays, by the frame's name: tracing a field and turning every vertex into a place on the sphere is the costly part of a
     * frame, and a loop shows the same frames again and again. Kept until about [GEO_BUDGET] coordinates (some 70 MB) are held, the least recently used going first.
     */
    private val geoCache = LinkedHashMap<String, List<GeoLine>>(32, 0.75f, true)
    private var geoCacheSize = 0L
    private val geoLock = Any()

    private fun cachedGeo(key: String): List<GeoLine>? = synchronized(geoLock) { geoCache[key] }

    /** Keeps a frame's lines; over the budget the new ones are not kept (rather than the oldest dropped): a loop is a circle, and the frames kept stay kept. */
    private fun putGeo(key: String, lines: List<GeoLine>) = synchronized(geoLock) {
        val size = lines.sumOf { it.points.size.toLong() }
        if (key !in geoCache && geoCacheSize + size > GEO_BUDGET) return@synchronized
        geoCache.put(key, lines)?.let { old -> geoCacheSize -= old.sumOf { it.points.size.toLong() } }
        geoCacheSize += lines.sumOf { it.points.size.toLong() }
        val it = geoCache.entries.iterator()
        while (geoCacheSize > GEO_BUDGET && geoCache.size > 1 && it.hasNext()) {
            val eldest = it.next()
            if (eldest.key == key) continue
            geoCacheSize -= eldest.value.sumOf { l -> l.points.size.toLong() }
            it.remove()
        }
    }

    /** What decides which contour lines a frame has: the spec of its product, and for a wind product the height plane. Null when it has none. */
    private fun contourSpecFor(grid: Grid, values: FloatArray, style: Style, product: Product): Pair<ContourSpec, Int?>? {
        val windLevel = WindProducts.planeLevel(product.id)?.takeIf { WindProducts.hasPlanes(values, grid.cells) }
        val spec = if (windLevel != null) Contours.specFor("z${if (windLevel == WindProducts.STACK) 500 else windLevel}", "m") else Contours.specFor(product.id, style.units)
        return spec?.let { it to windLevel }
    }

    /**
     * Every how many cells of [grid] a field's contours are traced under [cam], in a picture [width] x [height]: on a grid of small cells (the 2.5 km blend, 3 km HRRR and
     * REFS) from blocks a few pixels wide, 24 km with the whole country in view, then 12 and 8 closer in. Cell by cell the mountains are a tangle, and the lines take many
     * times as long. A coarse grid (GFS) is traced as it is. In steps, so a small zoom does not trace the lines again.
     */
    internal fun contourEvery(grid: Grid, cam: GlobeCamera, width: Int, height: Int): Int {
        if (grid.columns <= 1200) return 1
        val a = core.gridToLatLon(grid, grid.columns / 2.0, grid.rows / 2.0)
        val b = core.gridToLatLon(grid, grid.columns / 2.0, grid.rows / 2.0 + 1)
        val cell = kotlin.math.abs(b[0] - a[0]) * 111.2
        if (cell <= 0) return 1
        val wanted = 6371 / cam.radius * minOf(width, height) / 1080 * 5.5
        return ((if (wanted > 18) 24 else if (wanted > 10) 12 else 8) / cell).roundToInt().coerceIn(1, 24)
    }

    private fun traceGeo(grid: Grid, values: FloatArray, style: Style, spec: ContourSpec, windLevel: Int?, every: Int = 1): List<GeoLine> {
        val field = if (windLevel != null) WindProducts.plane(values, grid.cells, WindProducts.HEIGHT) else values
        val cstyle = if (windLevel != null) Style() else style
        // the lines are traced on the whole grid (pixels of a one-pixel-per-cell view), then every vertex becomes a place on the sphere
        val whole = View("globe", 0, 0, grid.columns, grid.rows, 1, 1, grid)
        return Contours.lines(field, grid, whole, cstyle, spec, every = every).map { line -> GeoLine(line.level, line.bold, line.label, toLatLon(grid, whole, line), line.rail) }
    }

    private var fieldMarksKey: List<Any>? = null
    private var fieldMarksLines: List<GpuLayer> = emptyList()

    /**
     * The surface and guidance lines ([fields]) on the globe for the GPU, as [drawContourLines] draws them on the picture: each line a halo under its ink, the bold levels
     * heavier, a railroad line with its ties, and a label or three a level placed for this view.
     */
    @Synchronized
    internal fun fieldLineMarks(fields: List<FieldLines>, cam: GlobeCamera, width: Int, height: Int, dark: Boolean): GlobeMarks {
        if (fields.isEmpty()) return GlobeMarks.NONE
        val zoom = Math.exp(Math.round(Math.log(cam.radius) * 6.0) / 6.0)          // (the ties' spacing follows the zoom in steps)
        val unit = maxOf(1.5f, width / 900f)
        val halo = if (dark) 0xAA000000.toInt() else 0xCCFFFFFF.toInt()
        val key = listOf<Any>(dark, width, zoom) + fields.flatMap { listOf("${it.key}|${it.grid.id}", System.identityHashCode(it.values)) }
        val build = key != fieldMarksKey
        val layers = ArrayList<GpuLayer>(); val texts = ArrayList<GpuTextLayer>()
        for (f in fields) {
            val name = "field|${f.key}|${f.grid.id}"
            val geo = cachedGeo(name) ?: traceGeo(f.grid, f.values, f.style, f.spec, null).also { putGeo(name, it) }
            val ink = contourInk(f.spec.color, dark)
            if (build) for (bold in listOf(false, true)) {
                val segments = FloatBuf(); val ties = FloatBuf()
                for (line in geo) if (line.bold == bold) {
                    var i = 0
                    while (i + 5 < line.points.size) { for (k in 0 until 6) segments.add(line.points[i + k]); i += 3 }
                    if (line.rail) railTies(line.points, unit * 6f / zoom.toFloat(), unit * 2.5f / zoom.toFloat(), ties)
                }
                val on = segments.toArray()
                if (on.isEmpty()) continue
                val w = unit * (if (bold) 2.3f else 1.3f)
                val color = if (bold) ink else (ink and 0x00FFFFFF) or 0xE0000000.toInt()
                layers += GpuLayer(on, if (bold) halo else (halo and 0x00FFFFFF) or 0x90000000.toInt(), w + 2f, sphere = true)
                layers += GpuLayer(on, color, w, sphere = true)
                val across = ties.toArray()
                if (across.isNotEmpty()) layers += GpuLayer(across, color, w, sphere = true)
            }
            val labels = projectedContours(geo, cam, null, width, height).mapNotNull { c ->
                if (c.labelAt < 0) return@mapNotNull null
                val place = globeInverse(cam, width, height, c.points[c.labelAt].toDouble(), c.points[c.labelAt + 1].toDouble()) ?: return@mapNotNull null
                val at = unitAt(place[0], place[1])
                GpuLabel(c.label, at[0], at[1], z = at[2])
            }
            if (labels.isNotEmpty()) {
                val size = maxOf(11f, width / 90f)
                // (a wider halo than a name's: the line runs right through the number, so copies in the halo's color, two pixels out, open a gap for it)
                val around = listOf(-2f to 0f, 2f to 0f, 0f to -2f, 0f to 2f).flatMap { (dx, dy) -> labels.map { GpuLabel(it.text, it.x, it.y, dx, dy, z = it.z) } }
                texts += GpuTextLayer(around, size, halo or 0xFF000000.toInt(), halo, dots = false, sphere = true)
                texts += GpuTextLayer(labels, size, ink, halo, dots = false, sphere = true)
            }
        }
        if (build) { fieldMarksKey = key; fieldMarksLines = layers }
        return GlobeMarks(fieldMarksLines, texts)
    }

    /** Short strokes across a line of unit vectors (x, y, z each), every [spacing] radians and [half] to each side: a railroad line's ties. */
    private fun railTies(points: FloatArray, spacing: Float, half: Float, out: FloatBuf) {
        var next = spacing / 2
        var i = 0
        while (i + 5 < points.size) {
            val ax = points[i]; val ay = points[i + 1]; val az = points[i + 2]
            val dx = points[i + 3] - ax; val dy = points[i + 4] - ay; val dz = points[i + 5] - az
            val length = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
            // the direction across: the place crossed with the line's way
            var sx = ay * dz - az * dy; var sy = az * dx - ax * dz; var sz = ax * dy - ay * dx
            val s = kotlin.math.sqrt(sx * sx + sy * sy + sz * sz)
            if (s > 1e-9f) {
                sx *= half / s; sy *= half / s; sz *= half / s
                while (next <= length) {
                    val t = next / length
                    val x = ax + dx * t; val y = ay + dy * t; val z = az + dz * t
                    out.add(x - sx, y - sy, z - sz, x + sx, y + sy, z + sz)
                    next += spacing
                }
            }
            next -= length
            i += 3
        }
    }

    /** Whether [render] with contours on draws lines of [product] itself. */
    internal fun hasContours(grid: Grid, values: FloatArray, style: Style, product: Product): Boolean = contourSpecFor(grid, values, style, product) != null

    /** A frame's contour lines as segments on the sphere for the GPU ([SpherePoints] pairs: six numbers each), the ordinary levels and the bold ones apart, with the lines' color. */
    class ContourSegments(val normal: FloatArray, val bold: FloatArray, val color: Int)

    @Synchronized
    fun contourSegments(grid: Grid, values: FloatArray, style: Style, product: Product, frameKey: String?, every: Int): ContourSegments? {
        val (spec, wind) = contourSpecFor(grid, values, style, product) ?: return null
        val key = frameKey?.let { "$it|${product.id}|$every" }
        val lines = if (key != null) (cachedGeo(key) ?: traceGeo(grid, values, style, spec, wind, every).also { putGeo(key, it) }) else {
            val k = listOf(values, product.id, grid, every)
            if (geoKey != k) { geoLines = traceGeo(grid, values, style, spec, wind, every); geoKey = k }
            geoLines
        }
        fun segments(bold: Boolean): FloatArray {
            val of = lines.filter { it.bold == bold }
            val out = FloatArray(of.sumOf { maxOf(0, it.points.size / 3 - 1) } * 6)
            var n = 0
            for (l in of) { var i = 0; while (i + 5 < l.points.size) { System.arraycopy(l.points, i, out, n, 6); n += 6; i += 3 } }
            return out
        }
        return ContourSegments(segments(false), segments(true), spec.color)
    }

    /** The barbs' line width in pixels: the flat map's (0.55 of the screen's density, its halo 0.5 more), more on a picture bigger than the screen so an export keeps the look. */
    private fun barbLine(width: Int): Float = maxOf(0.55f * android.content.res.Resources.getSystem().displayMetrics.density, width / 1300f)

    /** The wind barbs of a height-and-wind frame for the GPU ([GlobeBarbs]), as the picture would draw them; empty for any other product. */
    fun barbLayers(grid: Grid, values: FloatArray, product: Product, cam: GlobeCamera, width: Int, height: Int, dark: Boolean, barbDensity: Int, trueFrame: Boolean = true, polar: simplemodelview.PolarCamera? = null): List<GpuLayer> {
        val windLevel = WindProducts.planeLevel(product.id)?.takeIf { WindProducts.hasPlanes(values, grid.cells) } ?: return emptyList()
        val across = barbsAcross(barbDensity) * if (level(windLevel, values, grid.cells)) STACK_DENSITY else 1f
        return GlobeBarbs.layers(core, if (polar != null) PolarProjector(polar, width, height) else GlobeProjector(cam, width, height), grid, values, windLevel, dark, width / across, barbLine(width), barbLine(width) * 0.9f, trueFrame)
    }

    /** The surface wind's barbs (the 10 m wind drawn over a field) for the GPU, laid out as the picture's own; null when it has a gust (drawn under each barb in the picture). */
    fun surfaceWindLayers(wind: SurfaceWind?, cam: GlobeCamera, width: Int, height: Int, dark: Boolean, barbDensity: Int, polar: simplemodelview.PolarCamera? = null): List<GpuLayer> {
        if (wind == null || wind.gust != null) return emptyList()
        return GlobeBarbs.layers(core, if (polar != null) PolarProjector(polar, width, height) else GlobeProjector(cam, width, height), wind.grid, wind.planes, 10, dark, width / barbsAcross(barbDensity), barbLine(width), barbLine(width) * 0.9f, wind.trueFrame)
    }

    /** Makes the contour lines of a frame ahead of its turn (a loop prepares the next frame while this one is shown): [frameKey] is the name [render] is given. Not locked: it runs beside a picture. */
    fun warmContours(grid: Grid, values: FloatArray, style: Style, product: Product, frameKey: String, every: Int) {
        val key = "$frameKey|${product.id}|$every"
        if (cachedGeo(key) != null) return
        val (spec, windLevel) = contourSpecFor(grid, values, style, product) ?: return
        putGeo(key, traceGeo(grid, values, style, spec, windLevel, every))
    }

    /**
     * Draws the globe. [product] (with [contours] and [barbDensity]) adds what the flat map draws over its data: the field's contour lines, and for the wind
     * products (height and winds) the height lines and barbs, which lie the way the sphere does.
     */
    @Synchronized
    fun render(
        grid: Grid, values: FloatArray, style: Style, members: List<String>, cam: GlobeCamera, width: Int, height: Int, stride: Int, dark: Boolean,
        product: Product? = null, contours: Boolean = false, barbDensity: Int = DEFAULT_BARB_DENSITY, windInTrueFrame: Boolean = false, polar: PolarCamera? = null, alerts: List<AlertDraw> = emptyList(),
        counties: Int = 0, overlays: List<GlobeOverlay> = emptyList(), baseHalo: Boolean = false, frameKey: String? = null,
        /** A field under the data (the MRMS temperature) and lines of another field over everything but the alerts (the dewpoint). */
        underlay: GlobeOverlay? = null, fieldLines: List<FieldLines> = emptyList(),
        extras: MapExtras? = null,
        /** Off where moving particles show the wind instead. */
        windBarbs: Boolean = true,
        /** The GPU draws the field: the picture then holds only what goes over it (transparent elsewhere), and the sphere and its graticule are left in [splitUnder] to go under the GPU's field. */
        gpuField: Boolean = false,
        /** The GPU draws the state borders (on the screen only: a shared picture has them). */
        gpuStates: Boolean = false,
        /** The GPU draws the country, province and county lines too ([GlobeGpuKit.borders] with its extras): the picture keeps only the roads. */
        gpuBorders: Boolean = false,
        /** The GPU draws the surface wind's barbs (from [surfaceWindLayers]). */
        gpuSurfaceWind: Boolean = false,
        /** The GPU draws the contour lines ([contourSegments]); the picture keeps their labels. */
        gpuContours: Boolean = false,
        /** The GPU draws the marker overlays' crosses ([GlobeGpuKit.markers]). */
        gpuMarkers: Boolean = false,
        /** The GPU draws the wind barbs ([barbLayers]); the picture keeps the stack's key. */
        gpuBarbs: Boolean = false,
        /** The surface analysis' wind barbs, and the station plots (placed for this view), as the flat radar map has them. */
        surfaceWind: SurfaceWind? = null, stations: List<StationPlot> = emptyList(),
    ): Bitmap {
        // counted with the flat picture (Settings → Developer → "CPU pictures"): the globe's own bitmap, "Globe" with the GPU field flag (a GPU field: only what goes over it is on the picture)
        CpuRenderStats.record(if (gpuField) "Globe-over" else "Globe", product?.id ?: "?", gpuField, Throwable().stackTrace.firstOrNull { !it.className.contains("GlobeRenderer") && !it.className.startsWith("kotlin") && !it.className.startsWith("java") }?.let { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" })
        val pictureStart = System.nanoTime()
        val bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)
        if (!gpuField) canvas.drawColor(if (dark) 0xFF070B14.toInt() else 0xFFE8EDF3.toInt())
        val cx = width / 2f
        val cy = height / 2f
        val r = (polar?.radius ?: cam.radius).toFloat()

        // what does not depend on the frame (the sphere and its graticule below the data, the map lines over it) is drawn once per view and kept: a loop at one zoom
        // only draws its data. Not while the view is being dragged (every picture is another view), and not for a big export picture.
        val keep = stride == 1 && width.toLong() * height <= 4_000_000L
        val layerKey = LayerKey(cam, polar, width, height, dark, counties, gpuStates, gpuBorders)
        if (gpuField) {
            if (splitKey != layerKey || split == null) {
                // (not recycled: the screen may still be drawing the last one while the new one is made; the garbage collector frees it)
                split = createBitmap(width, height).also { val c = Canvas(it); c.drawColor(if (dark) 0xFF070B14.toInt() else 0xFFE8EDF3.toInt()); drawUnder(c, cam, polar, width, height, dark, cx, cy, r, gpuStates) }
                splitKey = layerKey
            }
            splitUnder = split
        } else if (keep) {
            if (underKey != layerKey || under == null) {
                under?.recycle()
                under = createBitmap(width, height).also { drawUnder(Canvas(it), cam, polar, width, height, dark, cx, cy, r, gpuStates) }
                underKey = layerKey
            }
            canvas.drawBitmap(under!!, 0f, 0f, null)
        } else drawUnder(canvas, cam, polar, width, height, dark, cx, cy, r, gpuStates)

        // data
        if (buffer.size < width * height) buffer = IntArray(width * height)
        val memberRgb = IntArray(PaintballLines.MEMBER_SLOTS) { Palettes.memberColors[if (it < 10) members.getOrNull(it) else PaintballLines.extraNames.getOrNull(it - 10)] ?: 0x808080 }
        // a member-probability contour product: the members' paintball under lines of the share of members, as the flat map has it
        val paintLines = product != null && PaintballLines.isPaintballLines(product.id)
        val rasterStyle = if (paintLines) Style(Kind.Paintball, units = "members") else style
        val domain = if (dark) 0x66FFFFFF else 0x99FFFFFF.toInt()
        val baseDomain = if (baseHalo || underlay != null) 0 else domain          // an edged swath is only the shapes, not the whole domain; a field underneath shows instead
        if (underlay != null) Timings.timed("underlay") { drawOverlay(canvas, underlay, cam, polar, width, height, stride) }
        if (!gpuField) Timings.timed("raster") {
            if (polar != null) core.renderPolar(grid, values, width, height, polar.radius, polar.lon, polar.edgeLat, polar.north, stride, baseDomain, rasterStyle, memberRgb, buffer)
            else core.renderGlobe(grid, values, width, height, cam.radius, cam.lat, cam.lon, stride, baseDomain, rasterStyle, memberRgb, buffer)
        }
        if (baseHalo && !gpuField) alertPainter.haloPixels(buffer, width, height)
        if (paintLines) Timings.timed("contours") { drawPaintball(canvas, grid, values, members.size, cam, polar, width, height, dark, labelsOnly = gpuContours) }
        if (!gpuField) canvas.drawBitmap(buffer, 0, width, 0, 0, width, height, true, if (paintLines) Paint().apply { alpha = 0x90 } else null)
        for (overlay in overlays) if (!(gpuMarkers && overlay.marker)) Timings.timed("overlay") { drawOverlay(canvas, overlay, cam, polar, width, height, stride) }

        Timings.timed("lines") {
            if (keep) {
                if (overKey != layerKey || over == null) {
                    over?.recycle()
                    over = createBitmap(width, height).also { drawLines(Canvas(it), cam, polar, width, height, dark, stride, counties, gpuStates, gpuBorders) }
                    overKey = layerKey
                }
                canvas.drawBitmap(over!!, 0f, 0f, null)
            } else drawLines(canvas, cam, polar, width, height, dark, stride, counties, gpuStates, gpuBorders)
        }
        if (product != null) decorate(canvas, grid, values, style, product, cam, polar, width, height, dark, contours, barbDensity, windInTrueFrame, frameKey, windBarbs, gpuContours, gpuBarbs)
        for (f in fieldLines) Timings.timed("contours") {
            val key = "field|${f.key}|${f.grid.id}"
            val geo = cachedGeo(key) ?: traceGeo(f.grid, f.values, f.style, f.spec, null).also { putGeo(key, it) }
            drawContourLines(canvas, projectedContours(geo, cam, polar, width, height), f.spec.color, dark, width)
        }
        if (surfaceWind != null && !gpuSurfaceWind) Timings.timed("barbs") {
            drawWindBarbs(canvas, core, if (polar != null) PolarProjector(polar, width, height) else GlobeProjector(cam, width, height), surfaceWind.grid, surfaceWind.planes, 10, dark, width / barbsAcross(barbDensity), maxOf(1.2f, width / 1300f), 2f, trueFrame = surfaceWind.trueFrame, gusts = surfaceWind.gust)
        }
        if (extras?.roads == true && polar == null && width / cam.radius * 6371.0 <= ROADS_MAX_KM) lines.drawGlobe(canvas, cam, width, height, dark, detailed = stride == 1, roadsOnly = true)
        if (alerts.isNotEmpty()) Timings.timed("alerts") { alertPainter.drawAlerts(canvas, alerts, width) }       // watches, warnings and outlooks over everything
        if (stations.isNotEmpty()) Timings.timed("stations") { drawStationPlots(canvas, stations, dark, (width * stationGrowth(width, r)).toInt()) }
        if (extras != null && polar == null && stride == 1) {
            val grow = stationGrowth(width, r)
            val place: PlaceProjection = { lat, lon -> simplemodelview.globeForward(cam, width, height, lat, lon) }
            // (names only once the map is close enough for them to mean a place)
            if (grow > 1f) drawCities(canvas, extras.cities, place, width, height, dark, grow, stations.map { it.x to it.y } + extras.reports.mapNotNull { rep -> place(rep.lat, rep.lon)?.let { it[0].toFloat() to it[1].toFloat() } })
            drawReports(canvas, extras.reports, place, width, height, dark, grow, labels = grow > 1f)
        }
        Timings.record("picture", (System.nanoTime() - pictureStart) / 1_000_000)

        if (!(gpuBorders && gpuField)) canvas.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {       // (the GPU draws the rim on the screen)
            this.style = Paint.Style.STROKE; strokeWidth = maxOf(1.5f, minOf(width, height) / 800f); color = if (dark) 0x66FFFFFF else 0x66000000
        })
        return bitmap
    }

    /** The contour lines and the barbs of [product] on the sphere, drawn by the code the flat map uses. */
    private fun decorate(
        canvas: Canvas, grid: Grid, values: FloatArray, style: Style, product: Product, cam: GlobeCamera, polar: PolarCamera?, width: Int, height: Int, dark: Boolean,
        contours: Boolean, barbDensity: Int, trueFrame: Boolean, frameKey: String? = null, barbs: Boolean = true, gpuContours: Boolean = false, gpuBarbs: Boolean = false,
    ) {
        val cells = grid.cells
        val windLevel = WindProducts.planeLevel(product.id)?.takeIf { WindProducts.hasPlanes(values, cells) }
        if (contours) {
            val found = contourSpecFor(grid, values, style, product)
            if (found != null) {
                val (spec, wind) = found
                val every = contourEvery(grid, cam, width, height)
                val lines: List<GeoLine> = if (frameKey != null) {
                    val key = "$frameKey|${product.id}|$every"
                    cachedGeo(key) ?: Timings.timed("contours") { traceGeo(grid, values, style, spec, wind, every) }.also { putGeo(key, it) }
                } else {
                    val key = listOf(values, product.id, grid, every)
                    if (geoKey != key) { Timings.timed("contours") { geoLines = traceGeo(grid, values, style, spec, wind, every) }; geoKey = key }
                    geoLines
                }
                drawContourLines(canvas, projectedContours(lines, cam, polar, width, height), spec.color, dark, width, strokes = !gpuContours)
            }
        }
        if (windLevel != null && barbs) {
            // the barbs of the flat map: as long and as far apart on screen at the same density setting
            val across = barbsAcross(barbDensity) * if (level(windLevel, values, cells)) STACK_DENSITY else 1f
            Timings.timed("barbs") { drawWindBarbs(canvas, core, if (polar != null) PolarProjector(polar, width, height) else GlobeProjector(cam, width, height), grid, values, windLevel, dark, width / across, maxOf(1.2f, width / 1300f), 2f, trueFrame, glyphs = !gpuBarbs) }
        }
    }

    private fun level(windLevel: Int, values: FloatArray, cells: Int) = windLevel == WindProducts.STACK && WindProducts.isStackFrame(values, cells)

    private val affines = HashMap<Grid, DoubleArray>()
    private val notAffine = HashSet<Grid>()

    /**
     * For a latitude / longitude grid (GFS, MRMS): lat = a + col b + row c, lon = d + col e + row f, checked against the core at a far cell; null for a projected
     * grid. A contour line's vertices then become places with no call into the core each (a frame has a hundred thousand of them).
     */
    private fun affineOf(grid: Grid): DoubleArray? = synchronized(affines) {
        affines[grid]?.let { return@synchronized it }
        if (grid in notAffine) return@synchronized null
        val o = core.gridToLatLon(grid, 0.0, 0.0); val x = core.gridToLatLon(grid, 1.0, 0.0); val y = core.gridToLatLon(grid, 0.0, 1.0)
        val a = doubleArrayOf(o[0], x[0] - o[0], y[0] - o[0], o[1], x[1] - o[1], y[1] - o[1])
        val col = (grid.columns - 1) * 0.83; val row = (grid.rows - 1) * 0.71
        val far = core.gridToLatLon(grid, col, row)
        val ok = kotlin.math.abs(a[0] + col * a[1] + row * a[2] - far[0]) < 1e-6 && kotlin.math.abs(a[3] + col * a[4] + row * a[5] - far[1]) < 1e-6
        if (ok) { affines[grid] = a; a } else { notAffine += grid; null }
    }

    private fun toLatLon(grid: Grid, whole: View, line: ContourLine): FloatArray {
        val p = line.points
        val out = FloatArray(p.size / 2 * 3)
        val a = affineOf(grid)
        var i = 0
        var k = 0
        while (i + 1 < p.size) {
            val col = p[i] - 0.5 + whole.col0
            val row = whole.row0 + whole.rows - 0.5 - p[i + 1]
            if (a != null) SpherePoints.put(a[0] + col * a[1] + row * a[2], a[3] + col * a[4] + row * a[5], out, k)
            else core.gridToLatLon(grid, col, row).let { SpherePoints.put(it[0], it[1], out, k) }
            i += 2
            k += 3
        }
        return out
    }

    /**
     * The contour lines as the camera sees them, in picture pixels: broken where a line goes over the horizon. Labels as on the flat map: one per level, on its
     * longest piece, and at most two more on pieces that cross a good part of the picture (far from the level's other labels); the many small rings of a
     * noisy field (a dewpoint analysis) get none.
     */
    private fun projectedContours(lines: List<GeoLine>, cam: GlobeCamera, polar: PolarCamera?, width: Int, height: Int): List<ContourLine> {
        class Piece(val line: GeoLine, val pts: FloatArray, val length: Float)
        val pieces = ArrayList<Piece>()
        val view = if (polar != null) SpherePoints.polar(polar, width, height) else SpherePoints.globe(cam, width, height)
        var current = FloatArray(4096)
        var n = 0
        for (line in lines) {
            if (current.size < line.points.size / 3 * 2) current = FloatArray(line.points.size / 3 * 2)
            fun close() { if (n >= 4) { val pts = current.copyOf(n); pieces += Piece(line, pts, screenLength(pts)) }; n = 0 }
            var i = 0
            while (i + 2 < line.points.size) {
                if (view.project(line.points, i, current, n)) n += 2 else close()
                i += 3
            }
            close()
        }
        val labelAt = HashMap<Piece, Int>()
        val far = maxOf(width, height) / 4f
        for ((_, ofLevel) in pieces.groupBy { it.line.level }) {
            val placed = ArrayList<FloatArray>()
            for ((rank, piece) in ofLevel.sortedByDescending { it.length }.withIndex()) {
                if (placed.size >= 3 || piece.pts.size < 24) break
                if (rank > 0 && piece.length < width * 0.4f) break
                val at = labelPoint(piece.pts, width, height) ?: continue
                val x = piece.pts[at]; val y = piece.pts[at + 1]
                if (placed.any { kotlin.math.hypot(it[0] - x, it[1] - y) < far }) continue
                placed += floatArrayOf(x, y)
                labelAt[piece] = at
            }
        }
        return pieces.map { ContourLine(it.line.level, it.line.bold, it.pts, it.line.label, labelAt[it] ?: -1, false, it.line.rail) }
    }

    private fun screenLength(pts: FloatArray): Float {
        var sum = 0f
        var i = 2
        while (i + 1 < pts.size) { sum += kotlin.math.hypot(pts[i] - pts[i - 2], pts[i + 1] - pts[i - 1]); i += 2 }
        return sum
    }

    /** A vertex of [pts] for the label, inside the picture with a margin: the middle, else a quarter or three quarters along; null when none is. */
    private fun labelPoint(pts: FloatArray, width: Int, height: Int): Int? {
        val n = pts.size / 2
        val margin = 24f
        for (f in listOf(0.5, 0.25, 0.75)) {
            val k = (n * f).toInt().coerceIn(0, n - 1) * 2
            if (pts[k] in margin..(width - margin) && pts[k + 1] in margin..(height - margin)) return k
        }
        return null
    }

    private fun drawGraticule(canvas: Canvas, cam: GlobeCamera, width: Int, height: Int, dark: Boolean) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = maxOf(1f, minOf(width, height) / 1100f); color = if (dark) 0x33FFFFFF else 0x33000000
        }
        fun polyline(points: Sequence<Pair<Double, Double>>) {
            var prev: DoubleArray? = null
            for ((lat, lon) in points) {
                val p = globeForward(cam, width, height, lat, lon)
                if (p != null && prev != null) canvas.drawLine(prev[0].toFloat(), prev[1].toFloat(), p[0].toFloat(), p[1].toFloat(), paint)
                prev = p
            }
        }
        for (lat in -60..60 step 20) polyline((-180..180 step 3).asSequence().map { lat.toDouble() to it.toDouble() })
        for (lon in -180 until 180 step 20) polyline((-85..85 step 3).asSequence().map { it.toDouble() to lon.toDouble() })
    }

    private fun drawPolarGraticule(canvas: Canvas, cam: PolarCamera, width: Int, height: Int, dark: Boolean) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = maxOf(1f, minOf(width, height) / 1100f); color = if (dark) 0x33FFFFFF else 0x33000000
        }
        fun polyline(points: Sequence<Pair<Double, Double>>) {
            var prev: DoubleArray? = null
            for ((lat, lon) in points) {
                val p = cam.project(width, height, lat, lon)
                if (p != null && prev != null) canvas.drawLine(prev[0].toFloat(), prev[1].toFloat(), p[0].toFloat(), p[1].toFloat(), paint)
                prev = p
            }
        }
        val sign = if (cam.north) 1 else -1
        for (lat in 30..80 step 10) polyline((-180..180 step 3).asSequence().map { (sign * lat).toDouble() to it.toDouble() })
        for (lon in -180 until 180 step 30) polyline(sequenceOf((sign * 89.9) to lon.toDouble(), (sign * cam.edgeLat) to lon.toDouble()))
    }

    private data class LayerKey(val cam: GlobeCamera, val polar: PolarCamera?, val width: Int, val height: Int, val dark: Boolean, val counties: Int, val gpuStates: Boolean = false, val gpuBorders: Boolean = false)
    private var underKey: LayerKey? = null
    private var under: Bitmap? = null            // the sphere and the graticule
    private var splitKey: LayerKey? = null
    private var split: Bitmap? = null            // the same on the ocean color, for under a GPU field
    /** The sphere and graticule of the last [render] with `gpuField`, to go under the GPU's field (read straight after the call). */
    @Volatile var splitUnder: Bitmap? = null; private set
    private var overKey: LayerKey? = null
    private var over: Bitmap? = null             // the map lines (clear where there are none)

    /** The sphere, lit from the upper left, and its graticule. */
    private fun drawUnder(canvas: Canvas, cam: GlobeCamera, polar: PolarCamera?, width: Int, height: Int, dark: Boolean, cx: Float, cy: Float, r: Float, gpuGraticule: Boolean = false) {
        val ocean = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx - 0.35f * r, cy - 0.35f * r, r * 1.5f,
                if (dark) intArrayOf(0xFF2B5278.toInt(), 0xFF10263D.toInt(), 0xFF08121F.toInt()) else intArrayOf(0xFFD6E8F7.toInt(), 0xFFA9C8E4.toInt(), 0xFF7FA6CB.toInt()),
                floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawCircle(cx, cy, r, ocean)
        if (gpuGraticule) Unit else if (polar != null) drawPolarGraticule(canvas, polar, width, height, dark) else drawGraticule(canvas, cam, width, height, dark)
    }

    private fun drawLines(canvas: Canvas, cam: GlobeCamera, polar: PolarCamera?, width: Int, height: Int, dark: Boolean, stride: Int, counties: Int, gpuStates: Boolean = false, gpuBorders: Boolean = false) {
        if (polar != null) lines.drawPolar(canvas, polar, width, height, dark, detailed = stride == 1, countyMode = counties, skipStates = gpuStates, skipBorders = gpuBorders)
        else lines.drawGlobe(canvas, cam, width, height, dark, detailed = stride == 1, countyMode = counties, skipStates = gpuStates, skipBorders = gpuBorders)
    }

    /** One overlay field over the data: rastered like the base field into its own buffer (clear where it has nothing), then edged or drawn as crosses where it asks. */
    private fun drawOverlay(canvas: Canvas, ov: GlobeOverlay, cam: GlobeCamera, polar: PolarCamera?, width: Int, height: Int, stride: Int) {
        if (layerBuffer.size < width * height) layerBuffer = IntArray(width * height)
        val rgb = IntArray(10)
        if (polar != null) core.renderPolar(ov.grid, ov.values, width, height, polar.radius, polar.lon, polar.edgeLat, polar.north, stride, 0, ov.style, rgb, layerBuffer)
        else core.renderGlobe(ov.grid, ov.values, width, height, cam.radius, cam.lat, cam.lon, stride, 0, ov.style, rgb, layerBuffer)
        if (ov.marker) { drawMarkers(canvas, ov, cam, polar, width, height); return }
        if (ov.halo && stride == 1) alertPainter.haloPixels(layerBuffer, width, height)
        canvas.drawBitmap(layerBuffer, 0, width, 0, 0, width, height, true, null)
    }

    /** A cross for each cell that shows (strikes), in the overlay's color there (or the marker color), on a dark rim: the flat map's look. */
    private fun drawMarkers(canvas: Canvas, ov: GlobeOverlay, cam: GlobeCamera, polar: PolarCamera?, width: Int, height: Int) {
        val g = ov.grid
        val st = ov.style
        val f = if (st.factor == 0.0) 1.0 else st.factor
        val unit = maxOf(1f, width / 900f) * ov.markerScale
        val arm = MARKER_ARM * unit
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = MARKER_INK * unit; strokeCap = Paint.Cap.BUTT }
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = MARKER_RIM * unit; strokeCap = Paint.Cap.BUTT; color = Color.BLACK }
        var drawn = 0
        for (r in 0 until g.rows) {
            for (c in 0 until g.columns) {
                val raw = ov.values[r * g.columns + c]
                if (raw.isNaN()) continue
                val shown = raw * f + st.offset
                if (shown < st.hideBelow) continue
                val ll = core.gridToLatLon(g, c.toDouble(), r.toDouble())
                val p = (if (polar != null) polar.project(width, height, ll[0], ll[1]) else globeForward(cam, width, height, ll[0], ll[1])) ?: continue
                val x = p[0].toFloat(); val y = p[1].toFloat()
                if (x < -arm || y < -arm || x > width + arm || y > height + arm) continue
                val sampled = if (x >= 0 && y >= 0 && x < width && y < height) layerBuffer[y.toInt() * width + x.toInt()] else 0
                val alpha = if (sampled ushr 24 == 0) 255 else sampled ushr 24
                ink.color = ov.markerColor?.let { (alpha shl 24) or it } ?: if (sampled ushr 24 == 0) Color.WHITE else sampled
                rim.alpha = maxOf(alpha * 2 / 3, 90)
                canvas.drawLine(x - arm, y, x + arm, y, rim); canvas.drawLine(x, y - arm, x, y + arm, rim)
                canvas.drawLine(x - arm, y, x + arm, y, ink); canvas.drawLine(x, y - arm, x, y + arm, ink)
                drawn += 1
                if (drawn >= 20_000) return                     // a storm-wide burst: enough to read
            }
        }
    }

    private var paintKey: Any? = null
    private var paintGeo: List<GeoLine> = emptyList()

    /** Lines of the share of members at or above the threshold: traced once per frame on the whole grid (the neighborhood and blur are the costly part), then projected. */
    private fun drawPaintball(canvas: Canvas, grid: Grid, mask: FloatArray, memberCount: Int, cam: GlobeCamera, polar: PolarCamera?, width: Int, height: Int, dark: Boolean, labelsOnly: Boolean = false) {
        if (mask.size < grid.cells) return
        ensurePaint(grid, mask, memberCount)
        drawPaintballContourLines(canvas, projectedContours(paintGeo, cam, polar, width, height), dark, width, linesToo = !labelsOnly)
    }

    /** One level's lines on the sphere for the GPU ([SpherePoints] pairs, six numbers each): the share-of-members lines of the paintball-lines products. */
    class PaintSegments(val level: Double, val bold: Boolean, val segments: FloatArray)

    @Synchronized
    fun paintballSegments(grid: Grid, mask: FloatArray, memberCount: Int): List<PaintSegments> {
        if (mask.size < grid.cells) return emptyList()
        ensurePaint(grid, mask, memberCount)
        return paintGeo.groupBy { it.level to it.bold }.map { (k, of) ->
            val out = FloatArray(of.sumOf { maxOf(0, it.points.size / 3 - 1) } * 6)
            var n = 0
            for (l in of) { var i = 0; while (i + 5 < l.points.size) { System.arraycopy(l.points, i, out, n, 6); n += 6; i += 3 } }
            PaintSegments(k.first, k.second, out)
        }
    }

    private fun ensurePaint(grid: Grid, mask: FloatArray, memberCount: Int) {
        val key = Triple(mask, grid, memberCount)
        if (paintKey != key) {
            val share = PaintballLines.share(mask, grid.columns, grid.rows, memberCount.takeIf { it > 0 } ?: 10)          // (SPC's own field for the frame where it is held)
            val whole = View("globe", 0, 0, grid.columns, grid.rows, 1, 1, grid)
            val spec = ContourSpec(10.0, boldEvery = 50.0, labelSuffix = "%")
            paintGeo = Contours.lines(share, grid, whole, Style(), spec, smoothing = 1, levelsOverride = PaintballLines.levels).plus(PaintballLines.outlines(mask, grid, whole)).map { GeoLine(it.level, it.bold, it.label, toLatLon(grid, whole, it)) }
            paintKey = key
        }
    }
}

/**
 * How much larger the station plots are drawn when the globe is zoomed in: as on the zoomed-in regional map, from the usual size with 8 degrees or more across
 * the picture to 1.8 times it with 2 degrees or less ([radius] is the globe's, in the picture's pixels).
 */
internal fun stationGrowth(width: Int, radius: Float): Float {
    val across = Math.toDegrees((width / radius).toDouble())
    return (1.0 + 0.8 * (kotlin.math.ln(8.0 / across) / kotlin.math.ln(4.0)).coerceIn(0.0, 1.0)).toFloat()
}
