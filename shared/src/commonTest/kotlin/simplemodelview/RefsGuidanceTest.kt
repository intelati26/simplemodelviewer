package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RefsGuidanceTest {
    @Test fun aPeriodFieldIsMatchedByTheWindowThatHoldsTheTime() {
        val h = 3600L
        val ends = (4..10).map { it * h }                                      // 4-hour fields stamped at their ends
        assertEquals(10 * h, ends[guidanceIndex(ends, 6 * h + 2700, 4)!!])     // of 07 to 10 Z, which hold 06:45, the one reaching furthest
        assertNull(guidanceIndex(ends, 11 * h, 4))
        val days = listOf(36 * h, 60 * h)                                      // 24-hour fields
        assertEquals(0, guidanceIndex(days, 14 * h + 2700, 24))
        assertEquals(1, guidanceIndex(days, 40 * h, 24))
        val hourly = (1..5).map { it * h }
        assertEquals(2 * h, hourly[guidanceIndex(hourly, h + 1700, 1)!!])
        assertEquals(1, guidanceIndex(hourly, 2 * h + 1700, 0))                // stamped at the start: the nearest
        assertNull(guidanceIndex(hourly, 5 * h + 2000, 0))
        assertNull(guidanceIndex(emptyList(), 0L, 4))
    }

    @Test fun fixedLevelsAreNamedInTheKey() {
        val g = RefsGuidance.ThunderDay
        val entry = LineKeys.entries(listOf(LineDesc(g.color, g.title, g.spec(), "%"))).single()
        assertEquals("REFS thunder, rest of the convective day: 10, 40, 70%", entry.text)
        assertEquals(g, RefsGuidance.of(g.productId))
    }

    @Test fun onlyTornadoAndHailHaveALevelUnderSpcsAndOnlyWhenAsked() {
        assertEquals(listOf(1.0, 2.0), RefsGuidance.Tornado4.drawn(low = true).take(2))
        assertEquals(listOf(2.0, 5.0), RefsGuidance.Hail24.drawn(low = true).take(2))
        assertEquals(RefsGuidance.Wind4.levels, RefsGuidance.Wind4.drawn(low = true))
        assertEquals(RefsGuidance.Tornado4.levels, RefsGuidance.Tornado4.drawn(low = false))     // (the radar)
    }

    @Test fun theFilledGuidanceMapsStartAtTheSameLevels() {
        fun first(id: String) = siteStyle(id, Catalog.styleFor(id, "%")).stops.first().value      // (SPC's viewer tables, as a product is styled)
        assertEquals(1.0, first("grefs-4hr/tor_prob"))
        assertEquals(2.0, first("grefs-24hr/hail_prob"))
        assertEquals(5.0, first("grefs-4hr/wind_prob"))
    }
}
