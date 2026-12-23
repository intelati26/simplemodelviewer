package io.github.intelati26.simplemodelview

import simplemodelview.City
import simplemodelview.ReportKind
import simplemodelview.SpherePoints
import simplemodelview.StormReport
import simplemodelview.WindBarbs

/** What the globe's GPU draws over the radar besides fields and outlines: [layers] are lines and filled marks on the sphere, [texts] the names that go with them. */
internal class GlobeMarks(val layers: List<GpuLayer> = emptyList(), val texts: List<GpuTextLayer> = emptyList()) {
    companion object { val NONE = GlobeMarks() }
}

/** A place as the unit vector the GPU's globe takes. */
internal fun unitAt(lat: Double, lon: Double): FloatArray = FloatArray(3).also { SpherePoints.put(lat, lon, it, 0) }

/**
 * The station [plots] on the globe, as [drawStationPlots] draws them on a picture: the same sizes ([pictureWidth], grown with the zoom), colors and layout. Each barb is
 * its station's place, a glyph and the wind there, so the GPU turns it with the globe (see [GlobeBarbs]).
 */
internal fun globeStations(gpu: GpuMapEngine, plots: List<StationPlot>, dark: Boolean, pictureWidth: Int): GlobeMarks {
    if (plots.isEmpty()) return GlobeMarks.NONE
    val size = stationTextSize(pictureWidth)
    val halo = if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt()
    val ink = if (dark) 0xFFF2F2F2.toInt() else 0xFF111111.toInt()
    val lines = FloatBuf(); val flags = FloatBuf()
    for (p in plots) if (p.speed >= 2.5f) {
        val dir = p.metar.windDir ?: continue
        val at = unitAt(p.metar.lat, p.metar.lon)
        val from = Math.toRadians(dir.toDouble())
        val east = (-p.speed * Math.sin(from)).toFloat(); val north = (-p.speed * Math.cos(from)).toFloat()
        // (the glyph with the staff along +x: a wind from the east)
        val g = WindBarbs.glyph(0f, 0f, -p.speed, 0f, p.speed, size * 2.4f)
        var i = 0
        while (i + 3 < g.lines.size) { lines.add(at[0], at[1], at[2], g.lines[i], g.lines[i + 1], g.lines[i + 2], g.lines[i + 3], 0f, 0f, east, north); i += 4 }
        i = 0
        while (i + 5 < g.pennants.size) {
            val q = g.pennants
            flags.add(at[0], at[1], at[2], q[i], q[i + 1], q[i + 2], q[i + 3], q[i + 4], q[i + 5], east, north)
            for ((a, b) in listOf(0 to 2, 2 to 4, 4 to 0)) lines.add(at[0], at[1], at[2], q[i + a], q[i + a + 1], q[i + b], q[i + b + 1], 0f, 0f, east, north)
            i += 6
        }
    }
    val width = maxOf(1.2f, size / 11f)
    val layers = ArrayList<GpuLayer>()
    val staff = lines.toArray(); val filled = flags.toArray()
    if (staff.isNotEmpty()) { layers += GpuLayer(staff, halo, width + 2.5f, sphere = true, barb = 1); layers += GpuLayer(staff, ink, width, sphere = true, barb = 1) }
    if (filled.isNotEmpty()) layers += GpuLayer(filled, ink, width, sphere = true, barb = 2)
    return GlobeMarks(layers, gpu.plotTexts(plots, size, dark, sphere = true) { unitAt(it.metar.lat, it.metar.lon) })
}

/** The highways on the globe, as [MapLines.drawGlobe] draws them on a picture [w] x [h] whose globe is [radius] pixels. */
internal fun globeRoads(w: Int, h: Int, radius: Double): GpuLayer {
    val width = 0.9f * (if (radius > w * 1.4) 1.5f else 1f) * maxOf(1f, minOf(w, h) / 1100f)
    return GpuLayer(AppContainer.lines.unitSegments("roads"), ROADS_COLOR, width, sphere = true)
}

/** The city names on the globe, chosen for this view as [drawCities] chooses them, clear of the places in [avoid]; [size] tall. */
internal fun globeCities(cities: List<City>, project: PlaceProjection, w: Int, h: Int, size: Float, dark: Boolean, avoid: List<Pair<Float, Float>>): GlobeMarks {
    val picked = pickCities(cities, project, w, h, size, avoid)
    if (picked.isEmpty()) return GlobeMarks.NONE
    val labels = picked.map { val a = unitAt(it.city.lat, it.city.lon); GpuLabel(it.city.name, a[0], a[1], z = a[2]) }
    return GlobeMarks(texts = listOf(GpuTextLayer(labels, size, if (dark) 0xFFE8E8E8.toInt() else 0xFF202020.toInt(), if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt(), sphere = true)))
}

/** The storm reports on the globe, as [drawReports] draws them: filled marks by kind with a white edge, tornadoes on top; [labels] adds the magnitude beside each. */
internal fun globeReports(reports: List<StormReport>, dark: Boolean, size: Float, labels: Boolean): GlobeMarks {
    if (reports.isEmpty()) return GlobeMarks.NONE
    val r = size * 0.55f
    val edge = maxOf(1.5f, size / 8f)
    val layers = ArrayList<GpuLayer>()
    for (kind in listOf(ReportKind.Hail, ReportKind.Wind, ReportKind.Tornado)) {
        val of = reports.filter { it.kind == kind }
        if (of.isEmpty()) continue
        // the mark's corners in pixels from its place, y down
        val corners = when (kind) {
            ReportKind.Tornado -> floatArrayOf(-r * 1.2f, -r * 0.8f, r * 1.2f, -r * 0.8f, 0f, r * 1.2f)
            ReportKind.Wind -> floatArrayOf(-r * 0.8f, -r * 0.8f, r * 0.8f, -r * 0.8f, r * 0.8f, r * 0.8f, -r * 0.8f, r * 0.8f)
            ReportKind.Hail -> FloatArray(24) { i -> val a = Math.PI * 2 * (i / 2) / 12; (r * 0.9f * (if (i % 2 == 0) Math.cos(a) else Math.sin(a))).toFloat() }
        }
        val n = corners.size / 2
        val fill = FloatBuf(); val rim = FloatBuf()
        for (report in of) {
            val at = unitAt(report.lat, report.lon)
            for (k in 1 until n - 1) fill.add(at[0], at[1], at[2], corners[0], corners[1], corners[2 * k], corners[2 * k + 1], corners[2 * k + 2], corners[2 * k + 3], 0f, 0f)
            for (k in 0 until n) { val j = (k + 1) % n; rim.add(at[0], at[1], at[2], corners[2 * k], corners[2 * k + 1], corners[2 * j], corners[2 * j + 1], 0f, 0f, 0f, 0f) }
        }
        layers += GpuLayer(fill.toArray(), reportColor(kind), 1f, sphere = true, barb = 2, upright = true, top = true)
        layers += GpuLayer(rim.toArray(), 0xFFFFFFFF.toInt(), edge, sphere = true, barb = 1, upright = true, top = true)
    }
    val named = if (labels) reports.filter { it.magnitude.isNotEmpty() } else emptyList()
    if (named.isEmpty()) return GlobeMarks(layers)
    val texts = named.map { report ->
        val t = report.magnitude.removeSuffix(" mph").removeSuffix(" in").let { if (report.kind == ReportKind.Hail) "$it\u2033" else it }
        val at = unitAt(report.lat, report.lon)
        GpuLabel(t, at[0], at[1], r * 1.3f, 0f, -1, at[2])
    }
    return GlobeMarks(layers, listOf(GpuTextLayer(texts, size, if (dark) 0xFFF2F2F2.toInt() else 0xFF111111.toInt(), if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt(), dots = false, sphere = true)))
}
