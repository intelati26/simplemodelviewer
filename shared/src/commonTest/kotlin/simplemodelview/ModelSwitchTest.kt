package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ModelSwitchTest {
    private val stored = ModelPick("hw", 300, "speed")
    private fun toAifs(product: String, level: Int = 500, color: String = "speed") = ModelSwitch.counterpart(ModelPick(product, level, color), true, stored)
    private fun toGfs(product: String, level: Int = 500, color: String = "speed") = ModelSwitch.counterpart(ModelPick(product, level, color), false, stored)

    @Test fun theSameFieldIsShownWhereBothModelsHaveIt() {
        for (name in listOf("t2m", "td2m", "pmsl", "apcp6", "apcptot")) {
            assertEquals("${name}_aifs", toAifs("${name}_gfs").product)
            assertEquals("${name}_gfs", toGfs("${name}_aifs").product)
        }
    }

    @Test fun heightsAndWindsKeepTheirLevelAndColor() {
        assertEquals(ModelPick("hw", 850, "tlev"), toAifs("hw", 850, "tlev"))
        assertEquals(ModelPick("hw", 850, "tlev"), toGfs("hw", 850, "tlev"))
        assertEquals(WindProducts.STACK, toAifs("hw", WindProducts.STACK).level)
    }

    @Test fun whatAifsLacksOfTheLevelsAndColorsIsReplaced() {
        assertEquals(ModelPick("hw", 500, "speed"), toAifs("hw", 30, "speed"))
        assertEquals(ModelPick("hw", 500, "speed"), toAifs("hw", 500, "absv"))
    }

    @Test fun aFieldTheOtherModelLacksGivesWhatThatModelShowedLast() {
        assertEquals(stored, toAifs("mucape_gfs"))
        assertEquals(stored, toAifs("refc_gfs"))
    }

    @Test fun aPlainHeightOrTemperatureOfAifsIsTheHeightsAndWindsOfThatLevel() {
        assertEquals(ModelPick("hw", 500, "speed"), toGfs("z500_aifs", 250, "td2m"))
        assertEquals(ModelPick("hw", 925, "tlev"), toGfs("t925_aifs"))
    }

    @Test fun theNearestHourIsFound() {
        val hour = 3600L
        val sixHourly = (0L..60L step 6L).map { it * hour }
        for ((wanted, index) in listOf(0L to 0, 12L to 2, 14L to 2, 15L to 2, 16L to 3, 90L to 10)) assertEquals(index, ModelSwitch.nearest(sixHourly, wanted * hour), "hour $wanted")
        assertNull(ModelSwitch.nearest(emptyList(), 0L))
    }

    @Test fun aDifferentHourIsSaidAndTheSameOneIsNot() {
        val clock = { t: Long -> "${t / 3600}Z" }
        assertEquals("AIFS has no 15Z: showing 12Z, its nearest.", ModelSwitch.note("AIFS", 15 * 3600L, 12 * 3600L, clock))
        assertNull(ModelSwitch.note("GFS", 12 * 3600L, 12 * 3600L, clock))
    }
}
