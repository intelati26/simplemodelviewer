package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SurfaceWindTest {
    @Test fun planesFromDirectionAndSpeed() {
        // a north wind blows toward the south; a west wind toward the east; 10 m/s is 19.4 kt
        val p = Underlay.windPlanes(floatArrayOf(0f, 270f, 90f, Float.NaN), floatArrayOf(10f, 10f, 5f, 3f))
        val cells = 4
        fun u(i: Int): Float { return p[cells * WindProducts.U + i] }
        fun v(i: Int): Float { return p[cells * WindProducts.V + i] }
        assertEquals(0f, u(0), 0.01f); assertEquals(-19.44f, v(0), 0.01f)
        assertEquals(19.44f, u(1), 0.01f); assertEquals(0f, v(1), 0.01f)
        assertEquals(-9.72f, u(2), 0.01f); assertEquals(0f, v(2), 0.01f)
        assertTrue(u(3).isNaN() && v(3).isNaN())
    }
}
