package simplemodelview

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SphereChunksTest {
    private fun unit(lat: Double, lon: Double): FloatArray {
        val p = lat * PI / 180; val l = lon * PI / 180
        return floatArrayOf((cos(p) * cos(l)).toFloat(), (cos(p) * sin(l)).toFloat(), sin(p).toFloat())
    }

    /** 200 wandering lines of 100 pieces each, all over the sphere. */
    private val lines = Random(5).let { r ->
        val out = ArrayList<Float>()
        repeat(200) {
            var la = r.nextDouble(-80.0, 80.0); var lo = r.nextDouble(-180.0, 180.0)
            repeat(100) { val a = unit(la, lo); la += r.nextDouble(-0.2, 0.2); lo += r.nextDouble(-0.2, 0.2); val b = unit(la, lo); for (v in a) out += v; for (v in b) out += v }
        }
        out.toFloatArray()
    }

    private fun drawn(chunks: SphereChunks, lat: Double, lon: Double, radius: Float, w: Int, h: Int): Pair<BooleanArray, List<FloatArray>> {
        val p = lat * PI / 180; val l = lon * PI / 180
        val axes = listOf(floatArrayOf(-sin(l).toFloat(), cos(l).toFloat(), 0f), floatArrayOf((-sin(p) * cos(l)).toFloat(), (-sin(p) * sin(l)).toFloat(), cos(p).toFloat()), unit(lat, lon))
        val on = BooleanArray(chunks.count)
        chunks.visible(axes[0], axes[1], axes[2], radius, w, h, 4f) { first, n -> for (k in first until first + n) { assertTrue(!on[k]); on[k] = true } }
        return on to axes
    }

    @Test fun everyPieceInViewIsDrawnAndMostOthersAreNot() {
        val chunks = SphereChunks(lines)
        assertEquals(20_000, chunks.count)
        for ((lat, lon, radius) in listOf(Triple(39.0, -97.0, 1400f), Triple(31.0, -97.0, 5465f), Triple(-60.0, 175.0, 60_000f), Triple(85.0, 10.0, 900f))) {
            val (on, axes) = drawn(chunks, lat, lon, radius, 1080, 2400)
            fun dot(k: Int, a: FloatArray) = lines[k] * a[0] + lines[k + 1] * a[1] + lines[k + 2] * a[2]
            for (i in 0 until chunks.count) for (end in 0..1) {
                val k = i * 6 + end * 3
                if (dot(k, axes[2]) > 0 && abs(radius * dot(k, axes[0])) <= 540 && abs(radius * dot(k, axes[1])) <= 1200) assertTrue(on[i], "piece $i is in view at $lat $lon")
            }
            if (radius > 5000f) assertTrue(on.count { it } < chunks.count / 4, "${on.count { it }} of ${chunks.count} drawn")
        }
    }

    @Test fun theLastShortGroupEndsWithTheArray() {
        val few = SphereChunks(lines.copyOf(6 * 130))
        var total = 0
        few.visible(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0f, 1f), 1e-3f, 10, 10, 4f) { _, n -> total += n }
        assertTrue(total <= 130)
        assertEquals(0, SphereChunks(FloatArray(0)).count)
    }
}
