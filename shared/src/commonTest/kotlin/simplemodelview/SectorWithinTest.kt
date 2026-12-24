package simplemodelview

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SectorWithinTest {
    @Test fun aRegionIsWithinTheCountryButNotItself() {
        val conus = Sector("CONUS", -125.0, 24.0, -66.5, 50.0)
        assertTrue(Sector("Plains", -105.0, 30.0, -92.0, 43.0).isWithin(conus))
        assertTrue(Sector.all.drop(1).filter { it.west > -130 && it.north < 52 }.all { it.isWithin(Sector.all[0]) })
        assertFalse(conus.isWithin(conus))
        assertFalse(Sector("Alaska", -170.0, 52.0, -130.0, 72.0).isWithin(conus))
    }
}
