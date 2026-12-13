package io.github.intelati26.simplemodelview

import simplemodelview.Core
import simplemodelview.Grid
import simplemodelview.SpherePoints
import simplemodelview.WindBarbs
import simplemodelview.WindProducts

/**
 * The wind barbs of the globe for the GPU: the same lattice, glyphs, sizes and colors as [drawWindBarbs] draws on the picture, but each barb is its place on the sphere, its
 * wind and a glyph in a frame of its own; the GPU turns it to where the wind lies on the screen, with the live camera, so a turn of the globe moves every barb at once.
 * The lattice is the one of the view this was made for (its step follows the zoom) and reaches past the screen's edge, so a short turn needs no new one.
 */
internal object GlobeBarbs {
    private class Out { var a = FloatArray(4096); var n = 0
        fun add(vararg v: Float) { if (n + v.size > a.size) a = a.copyOf(maxOf(a.size * 2, n + v.size)); for (x in v) a[n++] = x }
        fun done() = a.copyOf(n)
    }

    fun layers(core: Core, cam: simplemodelview.GlobeCamera, width: Int, height: Int, grid: Grid, values: FloatArray, level: Int, dark: Boolean, spacing: Float, lineWidth: Float, haloExtra: Float, trueFrame: Boolean = true): List<GpuLayer> =
        layers(core, GlobeProjector(cam, width, height), grid, values, level, dark, spacing, lineWidth, haloExtra, trueFrame)

    /** The barbs on the picture [proj] makes (the sphere or a polar map); see [layers] above. */
    fun layers(core: Core, proj: MapProjector, grid: Grid, values: FloatArray, level: Int, dark: Boolean, spacing: Float, lineWidth: Float, haloExtra: Float, trueFrame: Boolean = true): List<GpuLayer> {
        val cells = grid.cells
        val stack = level == WindProducts.STACK && WindProducts.isStackFrame(values, cells)
        val length = spacing * 0.7f
        val sets = if (stack) WindProducts.stackLevels.indices.map { k -> WindProducts.stackU(k) to WindProducts.stackV(k) } else listOf(WindProducts.U to WindProducts.V)
        val inks = if (stack) {
            if (dark) listOf(0xFF5EDC8A.toInt(), 0xFF6CB4FF.toInt(), 0xFFFF7A7A.toInt()) else listOf(0xFF157A3A.toInt(), 0xFF1F5FBF.toInt(), 0xFFC62828.toInt())
        } else listOf(if (dark) 0xFFF4F4F4.toInt() else 0xFF101010.toInt())
        val halo = if (dark) 0xAA000000.toInt() else 0xCCFFFFFF.toInt()
        val width = proj.width; val height = proj.height
        val stages = doubleArrayOf(0.25, 0.3, 0.4, 0.5, 0.6, 0.8, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0, 12.0, 16.0, 20.0)
        val delta = stages.firstOrNull { it >= spacing / proj.pixelsPerDegree } ?: stages.last()
        val lines = sets.map { Out() }       // the staff and the feathers
        val edges = sets.map { Out() }       // the same and the edges of the flags: what the halo goes under
        val flags = sets.map { Out() }
        val glyphs = HashMap<Int, simplemodelview.BarbGlyph>()
        val margin = maxOf(width, height) * 0.35f + length
        val p = FloatArray(3)
        var lat = Math.ceil(proj.latRange.start / delta) * delta
        while (lat <= proj.latRange.endInclusive) {
            if (lat < 89.3 && lat > -89.3) {
                val c = Math.cos(Math.toRadians(lat))
                val lonStep = delta * maxOf(1.0, Math.round(1.0 / maxOf(c, 0.05)).toDouble())
                val range = proj.lonRange(lat)
                var lon = Math.ceil(range.start / lonStep) * lonStep
                while (lon <= range.endInclusive) {
                    val lonNow = ((lon + 540.0) % 360.0 + 360.0) % 360.0 - 180.0
                    val here = proj.project(lat, lonNow)
                    if (here != null && here[0] > -margin && here[0] < width + margin && here[1] > -margin && here[1] < height + margin) {
                        val rc = core.latLonToGrid(grid, lat, lonNow)
                        val col = Math.round(rc[0]).toInt(); val row = Math.round(rc[1]).toInt()
                        if (col in 0 until grid.columns && row in 0 until grid.rows) {
                            SpherePoints.put(lat, lonNow, p, 0)
                            for ((k, uv) in sets.withIndex()) {
                                val gu = values[cells * uv.first + row * grid.columns + col]
                                val gv = values[cells * uv.second + row * grid.columns + col]
                                val speed = WindProducts.speed(gu, gv)
                                if (speed.isNaN() || speed < 2.5f) continue
                                var eu = gu; var nv = gv
                                if (!trueFrame) {
                                    val bearing = Math.toRadians(WindProducts.compassDegrees(WindProducts.fromDegrees(gu, gv), lonNow))
                                    eu = (-speed * Math.sin(bearing)).toFloat(); nv = (-speed * Math.cos(bearing)).toFloat()
                                }
                                // the glyph with the staff along +x (a wind from the east: u = -speed), made once for each speed of 5 knots
                                val g = glyphs.getOrPut((speed / 5f).let { Math.round(it) }) { WindBarbs.glyph(0f, 0f, -speed, 0f, speed, length) }
                                var i = 0
                                while (i + 3 < g.lines.size) {
                                    lines[k].add(p[0], p[1], p[2], g.lines[i], g.lines[i + 1], g.lines[i + 2], g.lines[i + 3], 0f, 0f, eu, nv)
                                    edges[k].add(p[0], p[1], p[2], g.lines[i], g.lines[i + 1], g.lines[i + 2], g.lines[i + 3], 0f, 0f, eu, nv)
                                    i += 4
                                }
                                i = 0
                                while (i + 5 < g.pennants.size) {
                                    val q = g.pennants
                                    flags[k].add(p[0], p[1], p[2], q[i], q[i + 1], q[i + 2], q[i + 3], q[i + 4], q[i + 5], eu, nv)
                                    edges[k].add(p[0], p[1], p[2], q[i], q[i + 1], q[i + 2], q[i + 3], 0f, 0f, eu, nv)
                                    edges[k].add(p[0], p[1], p[2], q[i + 2], q[i + 3], q[i + 4], q[i + 5], 0f, 0f, eu, nv)
                                    edges[k].add(p[0], p[1], p[2], q[i + 4], q[i + 5], q[i], q[i + 1], 0f, 0f, eu, nv)
                                    i += 6
                                }
                            }
                        }
                    }
                    lon += lonStep
                }
            }
            lat += delta
        }
        val out = ArrayList<GpuLayer>()
        for (k in sets.indices) {
            val e = edges[k].done(); val l = lines[k].done(); val f = flags[k].done()
            if (e.isNotEmpty()) out += GpuLayer(e, halo, lineWidth + haloExtra, sphere = true, barb = 1)
            if (l.isNotEmpty()) out += GpuLayer(l, inks[k], lineWidth, sphere = true, barb = 1)
            if (f.isNotEmpty()) out += GpuLayer(f, inks[k], lineWidth, sphere = true, barb = 2)
        }
        return out
    }
}
