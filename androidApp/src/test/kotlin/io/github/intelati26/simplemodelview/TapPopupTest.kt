package io.github.intelati26.simplemodelview

import org.junit.Assert.assertEquals
import org.junit.Test

class TapPopupTest {
    /** The pieces a line may be broken into. */
    private fun pieces(text: String) = keptTogether(text).split(' ', '\n').map { it.replace('\u00A0', ' ') }

    @Test fun aValueStaysWithItsUnitAndTheDotEndsTheLine() =
        assertEquals(listOf("28.2 dBZ \u00B7", "rain (MRMS) \u00B7", "T: 66 F \u00B7", "Td: 63 F"), pieces("28.2 dBZ \u00B7 rain (MRMS)   \u00B7 T: 66 F   \u00B7 Td: 63 F"))

    @Test fun aLongLineBreaksBetweenWordsOnly() =
        assertEquals(listOf("LightningCast,", "next", "hour:", "under", "10%", "(scan 20:36Z)", "Strikes:", "none", "within", "8 km", "in", "30 min"),
            pieces("LightningCast, next hour: under 10% (scan 20:36Z)\nStrikes: none within 8 km in 30 min"))
}
