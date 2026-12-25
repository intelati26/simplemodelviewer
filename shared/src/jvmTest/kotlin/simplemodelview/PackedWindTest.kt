package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackedWindTest {
    @Test
    fun comesBackWithinATwentiethOfAKnot() {
        val u = floatArrayOf(0f, 12.34f, -57.89f, 163.02f); val v = floatArrayOf(-0.04f, -8.06f, 44.44f, -201.5f)
        val p = PackedWind.of(u, v).planes()
        assertEquals(4 * WindProducts.PLANES, p.size)
        for (i in u.indices) {
            assertEquals(u[i], p[4 * WindProducts.U + i], 0.051f)
            assertEquals(v[i], p[4 * WindProducts.V + i], 0.051f)
        }
    }

    @Test
    fun aCellMissingEitherComponentIsMissing() {
        val p = PackedWind.of(floatArrayOf(Float.NaN, 5f, 5f), floatArrayOf(5f, Float.NaN, 5f)).planes()
        for (i in 0..1) { assertTrue(p[3 * WindProducts.U + i].isNaN()); assertTrue(p[3 * WindProducts.V + i].isNaN()) }
        assertEquals(5f, p[3 * WindProducts.U + 2])
    }
}
