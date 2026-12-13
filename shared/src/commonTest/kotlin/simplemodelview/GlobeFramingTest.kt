package simplemodelview

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlobeFramingTest {
    private val conus = doubleArrayOf(-125.0, 24.0, -66.5, 50.0)

    @Test
    fun theLongerSideIsAsAskedAndTheRegionFillsIt() {
        val f = assertNotNull(globeFraming(conus, 3000))
        assertEquals(3000, maxOf(f.width, f.height))
        assertTrue(f.width > f.height, "CONUS is wider than tall: ${f.width} x ${f.height}")
        // every edge point of the box is inside the picture, and the box touches near its edges
        var minX = 1e9; var maxX = -1e9; var minY = 1e9; var maxY = -1e9
        for (i in 0..20) {
            val t = i / 20.0
            for ((la, lo) in listOf(24.0 to -125.0 + 58.5 * t, 50.0 to -125.0 + 58.5 * t, 24.0 + 26.0 * t to -125.0, 24.0 + 26.0 * t to -66.5)) {
                val p = assertNotNull(globeForward(f.cam, f.width, f.height, la, lo))
                minX = minOf(minX, p[0]); maxX = maxOf(maxX, p[0]); minY = minOf(minY, p[1]); maxY = maxOf(maxY, p[1])
            }
        }
        assertTrue(minX >= 0 && maxX <= f.width && minY >= 0 && maxY <= f.height, "$minX $maxX $minY $maxY in ${f.width} x ${f.height}")
        assertTrue(minX < f.width * 0.06 && f.width - maxX < f.width * 0.06 && minY < f.height * 0.06 && f.height - maxY < f.height * 0.06, "tight: $minX $maxX $minY $maxY")
    }

    @Test
    fun aTallRegionGivesATallPicture() {
        val f = assertNotNull(globeFraming(doubleArrayOf(-100.0, 5.0, -90.0, 60.0), 2000))
        assertTrue(f.height == 2000 && f.width < 1000, "${f.width} x ${f.height}")
    }

    @Test
    fun aBoxOverTheHorizonHasNoFraming() {
        assertNull(globeFraming(doubleArrayOf(-180.0, -60.0, 180.0, 60.0), 2000))
    }
}
