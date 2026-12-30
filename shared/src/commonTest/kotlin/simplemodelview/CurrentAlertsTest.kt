package simplemodelview

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Today's warnings are drawn on the newest scan only, never on the last frame of an old date. */
class CurrentAlertsTest {
    private val now = epochOf(2026, 12, 30, 9, 30, 0)

    @Test fun theLastFrameOfAnOldDateHasItsOwn() = assertFalse(showsCurrentAlerts(last = true, history = true, valid = epochOf(2026, 1, 25, 12, 26, 0), now = now))

    @Test fun theNewestScanHasThoseOfNow() {
        assertTrue(showsCurrentAlerts(last = true, history = false, valid = now - 120, now = now))
        assertTrue(showsCurrentAlerts(last = true, history = false, valid = now - 7200, now = now), "a feed that runs late is still the newest there is")
        assertTrue(showsCurrentAlerts(last = true, history = true, valid = now - 1800, now = now), "the last 24 hours end at now")
        assertFalse(showsCurrentAlerts(last = false, history = false, valid = now - 240, now = now))
    }
}
