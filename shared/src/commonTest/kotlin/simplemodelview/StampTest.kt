package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class StampTest {
    @Test fun theStampHasTheYearAndTheMinutes() {
        val t = NbmCycle(2026, 10, 1, 18).epoch + 45 * 60
        assertEquals("Thu 01 Oct 2026 18:45Z", formatStamp(t))
        assertEquals("Fri 01 Jan 2021 00:00Z", formatStamp(NbmCycle(2021, 1, 1, 0).epoch))
    }
}
