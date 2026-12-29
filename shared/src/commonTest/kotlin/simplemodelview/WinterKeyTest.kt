package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Winter mode's color keys show what its map draws: the plain radar's range and safe colors change neither. */
class WinterKeyTest {
    private val choice = ColorChoice(low = 35.0, safe = true)

    @Test fun aChoiceForThePlainRadarLeavesTheWinterKeysAlone() {
        for ((family, key) in WinterRadar.keys) {
            assertNull(ColorScales.key(key), family.label)
            assertSame(key, ColorScales.apply(key, choice), family.label)
        }
    }

    @Test fun theKeysHaveTheMapsColors() {
        val map = WinterRadar.style.stops.associate { it.value to it.rgb }
        for ((family, key) in WinterRadar.keys) for (stop in key.stops) assertEquals(map[stop.value + family.offset], stop.rgb, "${family.label} ${stop.value}")
    }

    @Test fun thePlainRadarStillFollowsItsChoice() {
        val plain = MrmsCatalog.byId("MergedReflectivityQCComposite_00.50")!!.style
        assertNotNull(ColorScales.key(plain))
        assertEquals(35.0, ColorScales.apply(plain, choice).hideBelow)
    }
}
