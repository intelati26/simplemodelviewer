package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LatenessTest {
    private val day = 20_000L * 86400
    private fun at(h: Int, m: Int = 0) = day + h * 3600L + m * 60L

    @Test
    fun newestRunWhoseTimeHasPassed() {
        // 12Z has not had its 2:30 yet at 14:29, so 06Z is the newest that should be there
        assertEquals(at(6), Lateness.newestDue(at(14, 29), 6) { Lateness.refs.first })
        assertEquals(at(12), Lateness.newestDue(at(14, 30), 6) { Lateness.refs.first })
        assertEquals(at(6), Lateness.newestDue(at(14, 30), 6) { Lateness.refs.done })
        // across midnight
        assertEquals(day - 6 * 3600L, Lateness.newestDue(at(1), 6) { Lateness.refs.first })
    }

    @Test
    fun hourlyRunsHaveTheirOwnTimes() {
        val rrfs = { run: Long -> Lateness.hourly(HourlyModel.RRFS, (run % 86400 / 3600).toInt())?.first }
        assertEquals(at(9), Lateness.newestDue(at(11), 1, rrfs))      // 10Z and 11Z write no hourly files
        assertNull(Lateness.hourly(HourlyModel.RRFS, 10))
        assertEquals(2 * 3600L + 15 * 60, Lateness.hourly(HourlyModel.HRRR, 12)!!.done)
        assertEquals(3600L + 35 * 60, Lateness.hourly(HourlyModel.HRRR, 13)!!.done)
    }

    @Test
    fun words() {
        val clock = { t: Long -> "${t % 86400 / 3600}h" }
        assertEquals("12Z run late: nothing yet (due by 14h)", Late(at(12), at(14, 30)).text(clock))
        assertEquals("06Z run late: 34 of 60 h (due by 10h)", Late(at(6), at(10, 20), 34, 60).text(clock))
        assertEquals("00Z severe probabilities late (due by 5h)", Late(at(0), at(5), severe = true).text(clock))
    }
}
