package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class OutlookShortTitleTest {
    @Test fun shortNames() {
        assertEquals("TSTM", outlookShortTitle("General Thunderstorms Risk"))
        assertEquals("ENH", outlookShortTitle("Enhanced Risk"))
        assertEquals("15%", outlookShortTitle("15% Tornado Risk"))
        assertEquals("Above normal", outlookShortTitle("Above normal"))
    }
}
