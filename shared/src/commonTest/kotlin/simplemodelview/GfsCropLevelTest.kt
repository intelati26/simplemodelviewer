package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class GfsCropLevelTest {
    @Test fun compositeReflectivityIsOnItsOwnAtmosphereLevel() {
        val refc = assertNotNull(gfsCropSpec(GfsMessage("REFC", "entire atmosphere")))
        assertEquals("lev_entire_atmosphere", refc.levelParam)
        assertEquals(10, refc.levelType)               // (checked against a NOMADS file: category 16, number 196, surface 10)
        val pwat = assertNotNull(gfsCropSpec(GfsMessage("PWAT", "entire atmosphere (considered as a single layer)")))
        assertEquals(200, pwat.levelType)
    }
}
