package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WinterRadarTest {
    @Test
    fun foldsTheTypeIntoTheEcho() {
        val dbz = floatArrayOf(40f, 40f, 40f, 40f, 2f, Float.NaN, 40f)
        val flags = floatArrayOf(1f, 3f, 7f, Float.NaN, 3f, 3f, 0f)
        WinterRadar.fold(dbz, flags)
        assertEquals(40f, dbz[0])
        assertEquals(WinterRadar.SNOW + 40f, dbz[1])
        assertEquals(WinterRadar.HAIL + 40f, dbz[2])
        assertEquals(40f, dbz[3])
        assertTrue(dbz[4].isNaN())
        assertTrue(dbz[5].isNaN())
        assertEquals(40f, dbz[6])
        assertEquals(WinterRadar.Family.Snow, WinterRadar.familyOfValue(dbz[1]))
        assertEquals(40f, WinterRadar.plain(dbz[2]))
        assertEquals(-8f, WinterRadar.plain(-8f))
    }

    @Test
    fun stopsRiseAcrossTheFamilies() {
        val v = WinterRadar.style.stops.map { it.value }
        assertEquals(v.sorted(), v)
        assertEquals(45, v.size)
    }

    @Test
    fun onlyObservedReflectivity() {
        assertTrue(WinterRadar.applies(MrmsCatalog.byId("MergedReflectivityQCComposite_00.50")!!))
        assertTrue(WinterRadar.applies(MrmsCatalog.byId("SeamlessHSR_00.00")!!))
        assertFalse(WinterRadar.applies(MrmsCatalog.byId(WinterRadar.FLAG_ID)!!))
    }
}
