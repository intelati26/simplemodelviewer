package simplemodelview

import kotlin.math.hypot

/** The cross ties of a railroad-track line: short strokes across a polyline, evenly spaced along it however its pieces are cut. */
object RailTies {
    /** [points] are x0, y0, x1, y1, ...; the ties are [spacing] apart and reach [half] to each side. Returns x1, y1, x2, y2 for each tie. */
    fun of(points: FloatArray, closed: Boolean, spacing: Float, half: Float): FloatArray {
        val out = ArrayList<Float>()
        var next = spacing / 2
        fun piece(x1: Float, y1: Float, x2: Float, y2: Float) {
            val length = hypot(x2 - x1, y2 - y1)
            if (length <= 0f || spacing <= 0f) return
            val dx = (x2 - x1) / length; val dy = (y2 - y1) / length
            while (next <= length) {
                val x = x1 + dx * next; val y = y1 + dy * next
                out += x - dy * half; out += y + dx * half; out += x + dy * half; out += y - dx * half
                next += spacing
            }
            next -= length
        }
        var i = 0
        while (i + 3 < points.size) { piece(points[i], points[i + 1], points[i + 2], points[i + 3]); i += 2 }
        if (closed && points.size >= 4) piece(points[points.size - 2], points[points.size - 1], points[0], points[1])
        return out.toFloatArray()
    }
}
