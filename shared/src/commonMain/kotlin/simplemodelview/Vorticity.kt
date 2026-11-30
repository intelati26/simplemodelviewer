package simplemodelview

import kotlin.math.PI
import kotlin.math.sin

/**
 * Absolute vorticity worked out from a wind field on a square-cell grid (REFS has no vorticity array, but it has the wind): the relative vorticity dv/dx - du/dy by centered
 * differences, smoothed, plus the Coriolis parameter of the cell's latitude. [u] and [v] are in knots along the grid's own axes (u along the columns, v along the rows: row 0 is
 * the south, as everywhere here); the result is in 10^-5 per second, the unit of the GFS's own field in this app.
 */
object Vorticity {
    private const val KNOT = 0.514444f
    private const val OMEGA = 7.2921e-5

    /** [latAt] gives the latitude (degrees) of a cell, asked only on a coarse lattice (the Coriolis term changes slowly). */
    fun absolute(u: FloatArray, v: FloatArray, columns: Int, rows: Int, cellMeters: Double, smoothing: Int = 2, latAt: (Double, Double) -> Double): FloatArray {
        val out = FloatArray(columns * rows) { Float.NaN }
        val inv2d = (1.0 / (2.0 * cellMeters)).toFloat() * KNOT * 1e5f              // (knots to m/s, and to 10^-5 per second)
        for (r in 1 until rows - 1) {
            val row = r * columns
            for (c in 1 until columns - 1) {
                val dv = v[row + c + 1] - v[row + c - 1]
                val du = u[row + columns + c] - u[row - columns + c]
                out[row + c] = (dv - du) * inv2d
            }
        }
        var field = out
        repeat(smoothing) { field = boxMean(field, columns, rows, 2) }
        // + f at the cell's latitude: asked every 48 cells and interpolated
        val step = 48
        val lc = columns / step + 2; val lr = rows / step + 2
        val f = FloatArray(lc * lr) { i -> (2.0 * OMEGA * sin(latAt(((i % lc) * step).coerceAtMost(columns - 1).toDouble(), ((i / lc) * step).coerceAtMost(rows - 1).toDouble()) * PI / 180.0) * 1e5).toFloat() }
        for (r in 0 until rows) {
            val fr = r.toFloat() / step; val r0 = fr.toInt().coerceAtMost(lr - 2); val ty = fr - r0
            for (c in 0 until columns) {
                val i = r * columns + c
                if (field[i].isNaN()) continue
                val fc = c.toFloat() / step; val c0 = fc.toInt().coerceAtMost(lc - 2); val tx = fc - c0
                val top = f[r0 * lc + c0] * (1 - tx) + f[r0 * lc + c0 + 1] * tx
                val bottom = f[(r0 + 1) * lc + c0] * (1 - tx) + f[(r0 + 1) * lc + c0 + 1] * tx
                field[i] += top * (1 - ty) + bottom * ty
            }
        }
        return field
    }

    /** A mean over the (2 [radius] + 1) square around each cell (NaN cells left out), by running sums: along the rows, then along the columns. */
    internal fun boxMean(src: FloatArray, columns: Int, rows: Int, radius: Int): FloatArray {
        val tmp = FloatArray(src.size); val out = FloatArray(src.size)
        for (r in 0 until rows) {
            val row = r * columns
            var sum = 0f; var n = 0
            for (c in 0 until minOf(radius, columns)) { val x = src[row + c]; if (!x.isNaN()) { sum += x; n += 1 } }
            for (c in 0 until columns) {
                val add = c + radius; val drop = c - radius - 1
                if (add < columns) { val x = src[row + add]; if (!x.isNaN()) { sum += x; n += 1 } }
                if (drop >= 0) { val x = src[row + drop]; if (!x.isNaN()) { sum -= x; n -= 1 } }
                tmp[row + c] = if (n > 0) sum / n else Float.NaN
            }
        }
        for (c in 0 until columns) {
            var sum = 0f; var n = 0
            for (r in 0 until minOf(radius, rows)) { val x = tmp[r * columns + c]; if (!x.isNaN()) { sum += x; n += 1 } }
            for (r in 0 until rows) {
                val add = r + radius; val drop = r - radius - 1
                if (add < rows) { val x = tmp[add * columns + c]; if (!x.isNaN()) { sum += x; n += 1 } }
                if (drop >= 0) { val x = tmp[drop * columns + c]; if (!x.isNaN()) { sum -= x; n -= 1 } }
                out[r * columns + c] = if (n > 0) sum / n else Float.NaN
            }
        }
        return out
    }
}
