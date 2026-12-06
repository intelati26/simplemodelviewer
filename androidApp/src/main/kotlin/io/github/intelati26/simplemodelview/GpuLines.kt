package io.github.intelati26.simplemodelview

import simplemodelview.View

/**
 * The line layers of the GPU map for a flat picture of [v] ([km] across): the same layers, colors and weights as [MapLines.draw], and which show is decided by
 * the zoom (counties under about 1500 km across, highways under [ROADS_MAX_KM]). [mode] is the "gpu_lines_test" preference (1 as the lines look, 2 in magenta to
 * compare with the bitmap lines); null when it is off. Every page uses this one, so the pages cannot drift apart.
 */
internal fun gpuLineLayers(v: View, km: Float, dark: Boolean, roads: Boolean, counties: Int, mode: Int): List<GpuLayer>? {
    if (mode !in 1..2 && mode != 4) return null
    val unit = android.content.res.Resources.getSystem().displayMetrics.density * 0.8f
    val shown = km.coerceAtLeast(1f)
    fun layer(name: String, color: Int, weight: Float, maxKm: Float = Float.MAX_VALUE) =
        GpuLayer(AppContainer.lines.fractions(name, v), if (mode == 2) 0xFFFF00FF.toInt() else color, weight * unit, if (maxKm == Float.MAX_VALUE) 0f else shown / maxKm)
    val edge = if (dark) 0xFF8A8A8A.toInt() else 0xFF5A5A5A.toInt()
    val out = ArrayList<GpuLayer>()
    out += layer("mx", edge, 1.0f)
    out += layer("ca", edge, 1.0f)
    if (counties != 2) out += layer("county", if (dark) 0x50AAAAAA else 0x50606060, 0.5f, 1500f)
    if (roads) out += layer("roads", ROADS_COLOR, 1.0f, ROADS_MAX_KM.toFloat())
    out += layer("statev2", if (dark) 0xFFD0D0D0.toInt() else 0xFF323232.toInt(), 1.3f)
    return out
}
