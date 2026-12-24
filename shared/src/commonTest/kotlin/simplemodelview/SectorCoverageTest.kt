package simplemodelview

import kotlin.test.Test
import kotlin.test.assertTrue

class SectorCoverageTest {
    /** The places that were in no region (2026-12-23): each is in one now. */
    @Test fun thePlacesThatWereInNoRegionAreInOne() {
        val places = mapOf(
            "Roswell NM" to (-104.52 to 33.39), "Marfa TX" to (-104.02 to 30.31), "Brownsville TX" to (-97.50 to 25.90), "Key West FL" to (-81.78 to 24.56),
            "Miami FL" to (-80.19 to 25.76), "Eastport ME" to (-66.99 to 44.91), "Nantucket MA" to (-70.10 to 41.28), "Ocean City MD" to (-75.08 to 38.34),
            "Miles City MT" to (-105.84 to 46.41), "Northwest Angle MN" to (-95.15 to 49.35),
        )
        val regions = Sector.all.drop(1)      // CONUS covers everything: the question is the regions
        for ((name, at) in places) assertTrue(regions.any { at.first in it.west..it.east && at.second in it.south..it.north }, name)
    }

    @Test fun theRegionsAreAllTheSameGroundSize() {
        for (s in Sector.all.drop(1)) {
            val width = (s.east - s.west) * kotlin.math.cos((s.south + s.north) / 2 * kotlin.math.PI / 180)
            assertTrue(kotlin.math.abs(width - 10.5) < 0.15 && kotlin.math.abs(s.north - s.south - 9.5) < 0.15, "${s.name}: $width by ${s.north - s.south}")
        }
    }
}
