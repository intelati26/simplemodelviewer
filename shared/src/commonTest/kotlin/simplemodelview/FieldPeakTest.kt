package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FieldPeakTest {
    private fun field(vararg at: Triple<Int, Int, Float>) = FloatArray(40 * 20) { Float.NaN }.also { f -> for ((c, r, v) in at) f[r * 40 + c] = v }

    @Test fun thePeakOnScreenAndAStrongerOneElsewhere() {
        val b = BlockPeaks(field(Triple(3, 3, 58f), Triple(35, 15, 71f), Triple(4, 4, 20f)), 40, 20)
        assertEquals(FieldPeak(58f, 71f), b.peak(5f, 3f) { c, _ -> c < 20 })
        assertEquals(FieldPeak(71f, null), b.peak(5f, 3f) { _, _ -> true })
        assertEquals("Highest on screen 58 dBZ, 71 elsewhere", b.peak(5f, 3f) { c, _ -> c < 20 }!!.words("dBZ"))
    }

    @Test fun nothingOnScreenIsSaidAndNothingAnywhereIsNoPeak() {
        val b = BlockPeaks(field(Triple(35, 15, 40f)), 40, 20)
        assertEquals(FieldPeak(null, 40f), b.peak(5f, 3f) { c, _ -> c < 20 })
        assertEquals("Nothing on screen; highest elsewhere 40 dBZ", b.peak(5f, 3f) { c, _ -> c < 20 }!!.words("dBZ"))
        assertNull(BlockPeaks(field(), 40, 20).peak(5f, 3f) { _, _ -> true })
        assertNull(BlockPeaks(field(Triple(1, 1, 3f)), 40, 20).peak(5f, 3f) { _, _ -> true })       // (under what is drawn)
    }

    @Test fun halvesRoundUpAsOnTheBar() = assertEquals("Highest on screen 39 dBZ", FieldPeak(38.5f, null).words("dBZ"))

    @Test fun theWinterFoldIsTakenOff() {
        val b = BlockPeaks(field(Triple(1, 1, 45f), Triple(9, 1, WinterRadar.SNOW + 30f)), 40, 20, WinterRadar::plain)
        assertEquals(FieldPeak(45f, null), b.peak(5f, 3f) { _, _ -> true })
    }

    @Test fun theLowestIsTheHighestOfTheNegatedValues() {
        val low = BlockPeaks(field(Triple(3, 3, -12f), Triple(4, 4, 20f), Triple(35, 15, -30f)), 40, 20, { -it })
        assertEquals(FieldPeak(12f, null), low.peak(-Float.MAX_VALUE, Float.POSITIVE_INFINITY) { c, _ -> c < 20 })
        assertNull(low.peak(-Float.MAX_VALUE, Float.POSITIVE_INFINITY) { c, _ -> c in 20.0..25.0 }!!.here)       // (a part without data has no range)
    }
}
