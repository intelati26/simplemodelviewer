package simplemodelview

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The line pieces of a globe layer ([segments]: six numbers each, the unit vectors of both ends) in groups of up to [SIZE] as they stand in the array, each with the circle on the sphere that
 * holds it, so a frame draws only the groups that can be in view. Neighbors in the array are mostly neighbors on the map (borders and outlines are walked along); where the next outline begins
 * far away, a new group does too, so the circles stay small.
 */
class SphereChunks(segments: FloatArray) {
    val count = segments.size / 6
    private val starts: IntArray = run {          // the first piece of each group, and the end of the last
        val out = ArrayList<Int>()
        var first = -SIZE
        for (i in 0 until count) {
            val a = first * 6; val b = i * 6
            if (i - first >= SIZE || segments[a] * segments[b] + segments[a + 1] * segments[b + 1] + segments[a + 2] * segments[b + 2] < NEAR) { first = i; out += i }
        }
        out += count
        out.toIntArray()
    }
    private val groups = starts.size - 1
    private val circles = FloatArray(groups * 4)          // the middle (x, y, z) and the angular radius

    init {
        for (g in 0 until groups) {
            val from = starts[g] * 6; val to = starts[g + 1] * 6
            var x = 0f; var y = 0f; var z = 0f
            for (k in from until to step 3) { x += segments[k]; y += segments[k + 1]; z += segments[k + 2] }
            val l = sqrt(x * x + y * y + z * z)
            // (ends spread all around the sphere have no middle: that group is always drawn)
            if (l < 1e-3f) { circles[4 * g + 3] = ALL; continue }
            x /= l; y /= l; z /= l
            var least = 1f
            for (k in from until to step 3) least = minOf(least, segments[k] * x + segments[k + 1] * y + segments[k + 2] * z)
            circles[4 * g] = x; circles[4 * g + 1] = y; circles[4 * g + 2] = z
            circles[4 * g + 3] = acos(least.coerceIn(-1f, 1f)) + 1e-3f          // (a little more, for the rounding of 32-bit numbers)
        }
    }

    /**
     * Calls [draw] (first piece, number of pieces) for each stretch that can be in view: the sphere of [radius] pixels in the middle of a [width] x [height] view, with the camera's
     * three axes ([east] to the right, [north] up, [toward] the viewer); [margin] pixels are added around the view for the lines' width.
     */
    fun visible(east: FloatArray, north: FloatArray, toward: FloatArray, radius: Float, width: Int, height: Int, margin: Float, draw: (Int, Int) -> Unit) {
        var start = -1
        for (g in 0 until groups) {
            val x = circles[4 * g]; val y = circles[4 * g + 1]; val z = circles[4 * g + 2]; val a = circles[4 * g + 3]
            val seen = a >= HALF || run {
                val depth = x * toward[0] + y * toward[1] + z * toward[2]
                val reach = radius * 2f * sin(a / 2f) + margin
                depth > -sin(a) && abs(radius * (x * east[0] + y * east[1] + z * east[2])) <= width / 2f + reach &&
                    abs(radius * (x * north[0] + y * north[1] + z * north[2])) <= height / 2f + reach
            }
            if (seen) { if (start < 0) start = g } else if (start >= 0) { draw(starts[start], starts[g] - starts[start]); start = -1 }
        }
        if (start >= 0) draw(starts[start], count - starts[start])
    }

    companion object {
        const val SIZE = 128
        private const val NEAR = 0.9994f         // the cosine of about 2 degrees
        private const val ALL = 4f
        private const val HALF = 1.5707f
    }
}
