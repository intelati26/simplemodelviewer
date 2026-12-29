package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

/** Where a barb's parts are, not only how many: the staff points to where the wind comes from, and in this hemisphere its flags stand on the low-pressure side (left, going with the wind). */
class WindBarbShapeTest {
    private fun same(expected: List<Float>, actual: FloatArray) {
        assertEquals(expected.size, actual.size, "${actual.toList()}")
        for (i in expected.indices) assertEquals(expected[i], actual[i], 0.01f, "number $i of ${actual.toList()}")
    }

    @Test fun aFiftyKnotFlagFromTheWest() {
        val g = WindBarbs.glyph(100f, 100f, 50f, 0f, 50f, 100f)
        same(listOf(100f, 100f, 0f, 100f), g.lines)
        same(listOf(0f, 100f, 14f, 100f, 0f, 55f), g.pennants)                 // on the north side (y runs down)
    }

    @Test fun aFiftyKnotFlagFromTheSouth() {
        val g = WindBarbs.glyph(100f, 100f, 0f, 50f, 50f, 100f)
        same(listOf(100f, 100f, 100f, 200f), g.lines)
        same(listOf(100f, 200f, 100f, 186f, 55f, 200f), g.pennants)            // on the west side
    }

    @Test fun twoFlagsStandOneBehindTheOther() {
        val g = WindBarbs.glyph(100f, 100f, 100f, 0f, 100f, 100f)
        same(listOf(0f, 100f, 14f, 100f, 0f, 55f, 16.8f, 100f, 30.8f, 100f, 16.8f, 55f), g.pennants)
    }
}
