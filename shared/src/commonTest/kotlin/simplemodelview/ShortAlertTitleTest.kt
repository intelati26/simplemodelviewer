package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class ShortAlertTitleTest {
    @Test fun warningsAndWatchesAreShortAndAWatchKeepsItsNumber() {
        assertEquals("FFlood", shortAlertTitle("Flash Flood Warning"))
        assertEquals("TWatch", shortAlertTitle("Tornado Watch"))
        assertEquals("TWatch 741", shortAlertTitle("Tornado Watch 741"))
        assertEquals("SVR", shortAlertTitle("Severe Thunderstorm Warning"))
        assertEquals("TOR", shortAlertTitle("Tornado Warning"))
    }

    @Test fun aWarningsDamageThreatIsItsShortName() {
        fun tag(event: String, tier: Int, note: String = "") = SvrTag.of(DangerAlert(event, "", null, null, tier, note, "", "", emptyList()))
        assertEquals("TOR-E", tag("Tornado Warning", 3, "Tornado emergency"))
        assertEquals("TOR-C", tag("Tornado Warning", 2, "Confirmed tornado, considerable damage threat"))
        assertEquals(null, tag("Tornado Warning", 2, "Confirmed tornado"))
        assertEquals("FFlood-E", tag("Flash Flood Warning", 3))
        assertEquals("SVR-DES", tag("Severe Thunderstorm Warning", 2))
    }

    @Test fun aDiscussionDropsItsCenterAndAnUnlistedTitleStaysWhole() {
        assertEquals("MD 2588", shortAlertTitle("SPC MD 2588"))
        assertEquals("Flood Warning", shortAlertTitle("Flood Warning"))
        assertEquals("Blowing Dust Advisory", shortAlertTitle("Blowing Dust Advisory"))
    }
}
