package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Today's lightning is not drawn on the map of another day. */
class LightningPastDateTest {
    private val first = epochOf(2026, 12, 30, 8, 0, 0)
    private val frames = listOf(LightningFrame(first, emptyList()), LightningFrame(first + 300, emptyList()))

    @Test fun aPastDateHasNone() {
        assertNull(lightningFrameAt(frames, epochOf(2024, 5, 7, 1, 30, 0)))
        assertNull(lightningFrameAt(frames, first - 31 * 60))
    }

    @Test fun theFeedsOwnHourHasItsScans() {
        assertEquals(frames[0], lightningFrameAt(frames, first - 10 * 60)); assertEquals(frames[0], lightningFrameAt(frames, first + 60))
        assertEquals(frames[1], lightningFrameAt(frames, first + 900)); assertEquals(frames[1], lightningFrameAt(frames, null))
        assertNull(lightningFrameAt(emptyList(), first))
    }
}
