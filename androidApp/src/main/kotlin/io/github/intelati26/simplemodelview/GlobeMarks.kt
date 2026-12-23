package io.github.intelati26.simplemodelview

import simplemodelview.SpherePoints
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
