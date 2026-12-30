package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** With a longer time step the loop's words count the frames that are played, not every frame of the span. */
class LoopRangeStepTest {
    private val start = epochOf(2026, 12, 30, 6, 0, 0)
    private val hourly = (0..40).map { start + it * 3600L }

    @Test fun onlyTheFramesTheStepStopsAtAreCounted() {
        val every3 = stepIndices(hourly, 3)
        assertTrue("  6 frames  " in loopRangeSummary(hourly, 3..18, every3)); assertTrue("  15 h" in loopRangeSummary(hourly, 3..18, every3))
        assertEquals(loopRangeSummary(hourly, 3..18), loopRangeSummary(hourly, 3..18, stepIndices(hourly, 1)))
    }

    @Test fun aRangeBetweenTwoStepsStillCountsSomething() = assertTrue("  2 frames  " in loopRangeSummary(hourly, 1..2, stepIndices(hourly, 24)))
}
