package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutlookNearbyTest {
    /** A square area, rings as lat0, lon0, lat1, lon1... */
    private fun box(title: String, rank: Int, s: Double, w: Double, n: Double, e: Double, hatched: Boolean = false) =
        OutlookShape(title, rank, 0, listOf(listOf(doubleArrayOf(s, w, s, e, n, e, n, w, s, w))), hatched)

    // a Slight area that starts 0.3 degrees of latitude (about 20.7 miles) north of 37.0
    private val slight = box("Slight Risk", 3, 37.3, -95.0, 38.0, -94.0)

    @Test fun findsAnAreaWithinTheRadiusWithItsDistanceAndDirection() {
        val n = assertNotNull(nearestWithin(listOf(slight), 37.0, -94.5))
        assertEquals("N", n.direction)
        assertTrue(n.miles in 20.0..21.5, "was ${n.miles}")
        assertEquals("Slight Risk 21 mi N", n.text())
    }

    @Test fun nothingBeyondTheRadius() = assertNull(nearestWithin(listOf(slight), 36.9, -94.5))      // about 27.6 miles

    @Test fun directionFollowsTheNearestPoint() {
        assertEquals("NW", nearestWithin(listOf(box("x", 2, 37.1, -95.2, 37.4, -95.1)), 37.0, -94.9)!!.direction)
        assertEquals("W", nearestWithin(listOf(box("x", 2, 36.9, -95.2, 37.1, -95.1)), 37.0, -94.9)!!.direction)
    }

    @Test fun theMoreSevereAreaWinsAndRankFloorAndHatchingAreHonored() {
        val marginal = box("Marginal Risk", 2, 37.05, -95.0, 38.0, -94.0)      // nearer, but less severe
        assertEquals("Slight Risk", nearestWithin(listOf(marginal, slight), 37.0, -94.5)!!.shape.title)
        assertNull(nearestWithin(listOf(marginal, slight), 37.0, -94.5, aboveRank = 3))      // already in (or above) a Slight there
        assertNull(nearestWithin(listOf(box("Sig", 9, 37.1, -95.0, 38.0, -94.0, hatched = true)), 37.0, -94.5))
    }

    @Test fun aHoleCountsAsItsEdge() {
        val ring = doubleArrayOf(36.0, -96.0, 36.0, -93.0, 38.0, -93.0, 38.0, -96.0, 36.0, -96.0)
        val hole = doubleArrayOf(36.95, -94.6, 36.95, -94.4, 37.05, -94.4, 37.05, -94.6, 36.95, -94.6)
        val donut = OutlookShape("Slight Risk", 3, 0, listOf(listOf(ring, hole)))
        // the place is in the hole: the area's nearest edge is the hole's, about 3.5 miles away
        assertTrue(nearestWithin(listOf(donut), 37.0, -94.5)!!.miles < 5.0)
    }
}
