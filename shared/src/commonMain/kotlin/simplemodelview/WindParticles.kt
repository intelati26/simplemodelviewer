package simplemodelview

import kotlin.math.floor

/**
 * A wind for the moving particles: u and v along the grid's own axes (u toward increasing columns, v toward increasing rows, which is north on the picture), on a
 * [gridCols] x [gridRows] grid with row 0 at the south, and the part of it the picture shows ([col0], [row0], [cols] x [rows] cells). The grid's cells start at
 * [uAt] in [u] and [vAt] in [v], so the planes of a wind frame are read where they are, not copied.
 */
class ParticleWind(
    val u: FloatArray, val v: FloatArray, val gridCols: Int, val gridRows: Int, val col0: Int, val row0: Int, val cols: Int, val rows: Int,
    val uAt: Int = 0, val vAt: Int = 0,
) {
    /** The wind at a place on the picture (fractions, y down), between cells bilinearly, into [out] (u, v); false where there is none. The GPU's update shader does the same. */
    fun at(fx: Float, fy: Float, out: FloatArray): Boolean {
        val column = col0 + fx * cols - 0.5f
        val row = row0 + rows - fy * rows - 0.5f
        if (column < 0f || row < 0f || column > gridCols - 1 || row > gridRows - 1) return false
        val c0 = minOf(floor(column).toInt(), gridCols - 2).coerceAtLeast(0); val r0 = minOf(floor(row).toInt(), gridRows - 2).coerceAtLeast(0)
        val tx = column - c0; val ty = row - r0
        val i00 = r0 * gridCols + c0; val i10 = i00 + 1; val i01 = i00 + gridCols; val i11 = i01 + 1
        val a = u[uAt + i00]; val b = u[uAt + i10]; val c = u[uAt + i01]; val d = u[uAt + i11]
        val e = v[vAt + i00]; val f = v[vAt + i10]; val g = v[vAt + i01]; val h = v[vAt + i11]
        if (a.isNaN() || b.isNaN() || c.isNaN() || d.isNaN() || e.isNaN() || f.isNaN() || g.isNaN() || h.isNaN()) return false
        out[0] = (a * (1 - tx) + b * tx) * (1 - ty) + (c * (1 - tx) + d * tx) * ty
        out[1] = (e * (1 - tx) + f * tx) * (1 - ty) + (g * (1 - tx) + h * tx) * ty
        return true
    }

    /**
     * The view's cells as one interleaved (u, v) array for the GPU, row 0 at the south; no wind is [noData]. Only the cells the picture shows, so a regional view
     * uploads its part, not the whole grid.
     */
    fun viewPairs(noData: Float): FloatArray {
        val out = FloatArray(cols * rows * 2)
        var k = 0
        for (r in row0 until row0 + rows) for (c in col0 until col0 + cols) {
            val i = r * gridCols + c
            val a = u.getOrElse(uAt + i) { Float.NaN }; val b = v.getOrElse(vAt + i) { Float.NaN }
            if (a.isNaN() || b.isNaN()) { out[k] = noData; out[k + 1] = noData } else { out[k] = a; out[k + 1] = b }
            k += 2
        }
        return out
    }
}

/**
 * The moving particles, after mapbox/webgl-wind (ISC license, Copyright (c) 2016 Mapbox; the notice is in NOTICE): the particles' places live in a texture, a shader moves them by the wind each frame
 * and starts some again at random, they are drawn as points into a picture of the screen that fades a little each frame, which leaves the trails. Here the places are
 * fractions of the map picture (so a pan keeps them on the map) and particles start again only on the part of the map on screen.
 */
object WindParticleSettings {
    /** The particle texture's side: up to SIDE * SIDE particles. */
    const val SIDE = 256

    /** How many to draw for this many screen pixels of map: one per [PIXELS_PER_PARTICLE], at least [MIN], at most SIDE * SIDE. */
    const val PIXELS_PER_PARTICLE = 40f
    const val MIN = 1024
    /** Bigger particles come fewer (by the width, [FIRST_SIZE_DP] / [sizeDp]), so a bigger size does not bury the map in ink. */
    fun countFor(widthPx: Float, heightPx: Float, density: Int = DEFAULT_LEVEL, size: Int = DEFAULT_LEVEL): Int =
        (widthPx * heightPx / PIXELS_PER_PARTICLE * densityFactor(density) * minOf(1f, FIRST_SIZE_DP / sizeDp(size))).toInt().coerceIn(MIN, SIDE * SIDE)
    const val FIRST_SIZE_DP = 0.75f

    /** The owner's choices (Settings > Map), each 1 to [LEVELS], [DEFAULT_LEVEL] the default: how many particles, how long their trails last, and how big they are. */
    const val LEVELS = 5
    const val DEFAULT_LEVEL = 3
    private val DENSITY = floatArrayOf(0.35f, 0.6f, 1f, 1.6f, 2.5f)
    private val FADES = floatArrayOf(0.85f, 0.90f, 0.94f, 0.965f, 0.98f)
    fun densityFactor(level: Int): Float = DENSITY[level.coerceIn(1, LEVELS) - 1]
    /** The trails' fading a frame for a trail-length level (the middle one is [FADE]). */
    fun fade(level: Int): Float = FADES[level.coerceIn(1, LEVELS) - 1]
    /** A particle's width in dp for a size level (the first tuning was 0.75 dp, about 2 px on a phone: too small to see there). */
    private val SIZES = floatArrayOf(FIRST_SIZE_DP, 1f, 1.4f, 1.9f, 2.5f)
    fun sizeDp(level: Int): Float = SIZES[level.coerceIn(1, LEVELS) - 1]

    /** The trails' fading a frame (at 30 frames a second, about 1.2 s to fade to a tenth). */
    const val FADE = 0.94f

    /** A frame's move is cut into steps of at most this many pixels (or 3/4 of a particle's width, if that is more), each drawn, so a fast particle leaves a line, not dots; at most [MAX_STEPS] a frame. */
    const val STEP_PX = 1.5f
    const val MAX_STEPS = 6

    /** The chance a frame that a particle starts again somewhere else, and the extra chance in the fastest wind (where trails would otherwise all bunch up). */
    const val DROP = 0.004f
    const val DROP_BUMP = 0.01f
}

/**
 * An earth-relative wind ([u] toward true east, [v] toward true north, on [source], cells starting at [uAt] / [vAt]) carried onto the picture [view] shows, for the
 * moving particles: a grid of at most [across] cells over the view's part, each wind looked up at its place and turned into the view grid's own axes (on a
 * Lambert or a latitude-longitude picture true north is not straight up everywhere), its speed kept. The RTMA's wind on the MRMS page comes this way.
 */
fun earthWindOn(core: Core, source: Grid, u: FloatArray, v: FloatArray, uAt: Int, vAt: Int, view: View, across: Int = 192): ParticleWind {
    val n = minOf(across, view.cols).coerceAtLeast(2)
    val m = (n.toLong() * view.rows / view.cols).toInt().coerceAtLeast(2)
    val outU = FloatArray(n * m) { Float.NaN }; val outV = FloatArray(n * m) { Float.NaN }
    for (j in 0 until m) for (i in 0 until n) {
        val column = view.col0 + (i + 0.5) * view.cols / n - 0.5
        val row = view.row0 + (j + 0.5) * view.rows / m - 0.5
        val ll = core.gridToLatLon(view.grid, column, row)
        val lat = ll[0]; val lon = ll[1]
        val rc = core.latLonToGrid(source, lat, lon)
        val c = kotlin.math.round(rc[0]).toInt(); val r = kotlin.math.round(rc[1]).toInt()
        if (c !in 0 until source.columns || r !in 0 until source.rows) continue
        val eu = u.getOrElse(uAt + r * source.columns + c) { Float.NaN }; val nv = v.getOrElse(vAt + r * source.columns + c) { Float.NaN }
        if (eu.isNaN() || nv.isNaN()) continue
        val k = j * n + i
        val speed = kotlin.math.hypot(eu, nv)
        if (speed < 1e-3f) { outU[k] = 0f; outV[k] = 0f; continue }
        // a short step along the wind, in degrees, and where it lands on the view's grid: that is the wind's way on the picture
        val d = 0.05
        val lat2 = lat + d * nv / speed
        val lon2 = lon + d * eu / speed / kotlin.math.cos(lat * kotlin.math.PI / 180.0).coerceAtLeast(0.05)
        val a = core.latLonToGrid(view.grid, lat, lon); val b = core.latLonToGrid(view.grid, lat2, lon2)
        val dx = (b[0] - a[0]).toFloat(); val dy = (b[1] - a[1]).toFloat()
        val len = kotlin.math.hypot(dx, dy)
        if (len < 1e-9f || len.isNaN()) continue
        outU[k] = speed * dx / len; outV[k] = speed * dy / len
    }
    return ParticleWind(outU, outV, n, m, 0, 0, n, m)
}

/**
 * As [earthWindOn], for a picture drawn by a projection rather than a grid (the globe, the polar map): a grid of at most [across] cells over the [width] x
 * [height] pixel picture, row 0 at the bottom; [inverse] gives a pixel's latitude and longitude (null off the earth: no wind there), [forward] a place's pixel.
 */
fun earthWindOnPicture(
    core: Core, source: Grid, u: FloatArray, v: FloatArray, uAt: Int, vAt: Int, width: Int, height: Int,
    inverse: (Double, Double) -> DoubleArray?, forward: (Double, Double) -> DoubleArray?, across: Int = 192,
): ParticleWind {
    val n = minOf(across, width).coerceAtLeast(2)
    val m = (n.toLong() * height / width).toInt().coerceAtLeast(2)
    val outU = FloatArray(n * m) { Float.NaN }; val outV = FloatArray(n * m) { Float.NaN }
    for (j in 0 until m) for (i in 0 until n) {
        val px = (i + 0.5) * width / n; val py = height - (j + 0.5) * height / m
        val ll = inverse(px, py) ?: continue
        val lat = ll[0]; val lon = ll[1]
        val rc = core.latLonToGrid(source, lat, lon)
        val c = kotlin.math.round(rc[0]).toInt(); val r = kotlin.math.round(rc[1]).toInt()
        if (c !in 0 until source.columns || r !in 0 until source.rows) continue
        val eu = u.getOrElse(uAt + r * source.columns + c) { Float.NaN }; val nv = v.getOrElse(vAt + r * source.columns + c) { Float.NaN }
        if (eu.isNaN() || nv.isNaN()) continue
        val k = j * n + i
        val speed = kotlin.math.hypot(eu, nv)
        if (speed < 1e-3f) { outU[k] = 0f; outV[k] = 0f; continue }
        val d = 0.05
        val lat2 = (lat + d * nv / speed).coerceIn(-89.999, 89.999)
        val lon2 = lon + d * eu / speed / kotlin.math.cos(lat * kotlin.math.PI / 180.0).coerceAtLeast(0.02)
        val a = forward(lat, lon) ?: continue; val b = forward(lat2, lon2) ?: continue
        val dx = (b[0] - a[0]).toFloat(); val dy = -(b[1] - a[1]).toFloat()       // (pixels run down; the wind's rows run up)
        val len = kotlin.math.hypot(dx, dy)
        if (len < 1e-9f || len.isNaN()) continue
        outU[k] = speed * dx / len; outV[k] = speed * dy / len
    }
    return ParticleWind(outU, outV, n, m, 0, 0, n, m)
}
