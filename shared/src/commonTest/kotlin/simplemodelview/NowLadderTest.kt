package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class NowLadderTest {
    private val now = 100_000L
    private fun inputs(
        warnings: List<NowLadder.Alert>? = emptyList(), watches: List<NowLadder.Alert>? = emptyList(), lightning: Boolean? = false, before: Boolean? = false,
        hours: List<HourChance>? = listOf(HourChance(now + 3600, 2.0)), day: Double? = 5.0,
    ) = NowLadder.Inputs(warnings, watches, lightning, before, hours, day)
    private fun state(i: NowLadder.Inputs) = NowLadder.decide(i, now) { it.toString() }.state

    @Test fun theFirstStepThatHoldsWins() {
        val warning = listOf(NowLadder.Alert("Tornado Warning", "3:00"))
        assertEquals(NowLadder.State.WARNING, state(inputs(warnings = warning, lightning = true)))
        assertEquals(NowLadder.State.ACTIVE, state(inputs(lightning = true, before = true, day = 90.0)))
        assertEquals(NowLadder.State.PASSING, state(inputs(before = true)))
        assertEquals(NowLadder.State.PREPARE, state(inputs(hours = listOf(HourChance(now + 7200, 10.0)))))
        assertEquals(NowLadder.State.OUTLOOK, state(inputs(day = 40.0)))
        assertEquals(NowLadder.State.CLEAR, state(inputs()))
    }

    @Test fun twoHazardsMakeOneSummaryLedByTheHigher() {
        val both = listOf(NowLadder.Alert("Flash Flood Warning", "4:00"), NowLadder.Alert("Tornado Warning", "3:00"))
        assertEquals("Tornado Warning until 3:00, and Flash Flood Warning until 4:00. Take cover on the lowest dry level.", NowLadder.decide(inputs(warnings = both), now) { it.toString() }.summary)
    }

    @Test fun missingDataIsNeverClear() {
        assertEquals(NowLadder.State.UNKNOWN, state(inputs(warnings = null)))
        assertEquals(NowLadder.State.UNKNOWN, state(inputs(lightning = null)))
        assertEquals(NowLadder.State.UNKNOWN, state(inputs(hours = null)))
        assertEquals(NowLadder.State.UNKNOWN, state(inputs(day = null)))
        assertEquals(NowLadder.State.ACTIVE, state(inputs(warnings = null, lightning = true)))
    }
}
