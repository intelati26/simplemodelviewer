package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class NextRunTest {
    private val noon = 1_800_000_000L / 86400 * 86400 + 12 * 3600      // 12Z of some day
    private val clock = { t: Long -> "+" + (t - noon) / 60 }

    @Test fun theNextRefsRunCountsDownThenIsDueThenLeavesItToTheLateLine() {
        val next = Lateness.nextRefs(noon)
        assertEquals("18Z run in ~1 h 30 min (usually +480)", next.text(noon + 6 * 3600 + 1800, clock))
        assertEquals("18Z run in ~5 min (usually +480)", next.text(noon + 8 * 3600 - 300, clock))
        assertEquals("18Z run due any minute (usually +480)", next.text(noon + 8 * 3600 + 60, clock))
        assertEquals(null, next.text(noon + 8 * 3600 + 1800, clock))      // 2:30 after its start: late
    }

    @Test fun m04FollowsTheClockAndComesSoonerAfterA06Or18ZStart() {
        assertEquals("12Z M04 in ~40 min (usually +100)", Lateness.nextM04(noon + 3600).text(noon + 3600, clock))
        assertEquals(noon + 6 * 3600 + 75 * 60, Lateness.nextM04(noon + 2 * 3600).expected)      // 12Z's is in: 18Z's is next
    }

    @Test fun anHourlyRunIsTheNextOneThatWritesHourlyFiles() {
        assertEquals(noon + 3600, Lateness.nextHourly(HourlyModel.HRRR, noon).run)
        assertEquals(noon + 3 * 3600, Lateness.nextHourly(HourlyModel.RRFS, noon).run)      // RRFS writes them every third hour
        assertEquals(noon + 3600 + 55 * 60, Lateness.nextHourly(HourlyModel.HRRR, noon).expected)
    }
}
