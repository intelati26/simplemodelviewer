package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FitToDataTest {
    private val style = Style(Kind.Banded, listOf(Stop(0.1, 1), Stop(1.0, 2), Stop(4.0, 3), Stop(12.0, 4)), hideBelow = 0.1, units = "in", top = 24.0, fit = true)

    @Test fun bottomStaysAndTopReachesTheDataRoundedUp() {
        val s = withAutoStops(style, floatArrayOf(0.2f, 17.3f, Float.NaN))
        assertEquals(0.1, s.stops.first().value)
        assertEquals(18.0, s.top)
        assertEquals(listOf(0.1, 0.1 + 0.9 * 17.9 / 23.9, 0.1 + 3.9 * 17.9 / 23.9, 0.1 + 11.9 * 17.9 / 23.9).map { kotlin.math.round(it * 100) / 100.0 }, s.stops.map { it.value })
    }

    @Test fun aSmallStormSqueezesTheMiddle() {
        val s = withAutoStops(style, floatArrayOf(2.4f))
        assertEquals(3.0, s.top)
        assertEquals(0.1, s.stops.first().value)
        assert(s.stops.last().value < 12.0)
    }

    @Test fun anInfiniteCellDoesNotMakeNaNStops() {
        val s = withAutoStops(style, floatArrayOf(0.2f, Float.POSITIVE_INFINITY, 2.4f))
        assertEquals(3.0, s.top)
        assert(s.stops.none { it.value.isNaN() })
    }

    @Test fun noFitFlagKeepsTheTable() { val plain = style.copy(fit = false); assertSame(plain, withAutoStops(plain, floatArrayOf(50f))) }
}
