package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class RefsHazardTest {
    @Test
    fun everyGuidanceHasItsHazardAndWindow() {
        assertEquals(RefsHazard.Thunder, RefsGuidance.ThunderDay.hazard)
        assertEquals(RefsWindow.Day, RefsGuidance.ThunderDay.window)
        assertEquals(RefsWindow.Day, RefsGuidance.Hail24.window)
        assertEquals(9, RefsGuidance.entries.map { it.hazard to it.window }.toSet().size)
    }

    @Test
    fun aMissingWindowFallsBackToFourHours() {
        assertEquals(RefsGuidance.Tornado4, RefsGuidance.pick(RefsHazard.Tornado, RefsWindow.Hour))
        assertEquals(RefsGuidance.Thunder1, RefsGuidance.pick(RefsHazard.Thunder, RefsWindow.Hour))
        assertEquals(RefsGuidance.Wind4, RefsGuidance.pick(RefsHazard.Wind, RefsWindow.Day, setOf("grefs-4hr/wind_prob")))
        assertEquals(null, RefsGuidance.pick(RefsHazard.Wind, RefsWindow.Day, emptySet()))
    }

    @Test
    fun aModelFrameTakesThePeriodEndingAtItsTime() {
        val times = listOf(4, 5, 6, 7, 8).map { it * 3600L }
        assertEquals(4, guidanceIndex(times, 4 * 3600L, 4))
        assertEquals(0, guidanceIndex(times, 4 * 3600L, 4, ending = true))
        assertEquals(2, guidanceIndex(times, 2 * 3600L, 4, ending = true))     // none ends then: as for a scan
    }

    @Test
    fun oldFavoritesFoldIntoTheHazard() {
        assertEquals(setOf("cref", "refs-tornado"), RefsHazard.foldIds(setOf("cref", "grefs-4hr/tor_prob", "grefs-24hr/tor_prob")))
    }
}
