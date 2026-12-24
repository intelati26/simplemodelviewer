package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class WinterIceTest {
    @Test fun iceNeedsBothTheTypeAndAChanceOfPrecipitation() {
        // 4 x 3, the middle row's two inner cells: one with precipitation likely, one dry
        val type = FloatArray(12) { 60f }
        val precip = FloatArray(12) { if (it == 6) 5f else 80f }
        val m = WinterIce.mask(type, precip, columns = 4)
        assertEquals(60f, m[5])
        assertEquals(0f, m[6])
        assertEquals(0f, m[0])      // the border is empty, so outlines close
    }

    @Test fun aPointIsNamedByTheOutlinesAroundIt() {
        val square = doubleArrayOf(30.0, -100.0, 30.0, -90.0, 40.0, -90.0, 40.0, -100.0, 30.0, -100.0)
        val hole = doubleArrayOf(33.0, -97.0, 33.0, -93.0, 37.0, -93.0, 37.0, -97.0, 33.0, -97.0)
        val ice = IceArea(0, 0, listOf(square, hole), listOf(square))
        assertEquals("freezing rain and sleet", ice.kindsAt(31.0, -99.0))
        assertEquals("sleet", ice.kindsAt(35.0, -95.0))
        assertEquals(null, ice.kindsAt(45.0, -95.0))
    }
}
