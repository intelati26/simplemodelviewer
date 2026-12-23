package simplemodelview

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class RailTiesTest {
    @Test fun tiesCrossTheLineAndKeepTheirSpacingOverACorner() {
        // two pieces of 6: with ties every 4 they sit 2, 6 and 10 along
        val ties = RailTies.of(floatArrayOf(0f, 0f, 6f, 0f, 6f, 6f), closed = false, spacing = 4f, half = 1f)
        assertEquals(12, ties.size)
        assertContentEquals(floatArrayOf(2f, 1f, 2f, -1f), ties.copyOfRange(0, 4))
        assertContentEquals(floatArrayOf(5f, 4f, 7f, 4f), ties.copyOfRange(8, 12))
    }
}
