package simplemodelview

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlobeZoomAtTest {
    @Test
    fun keepsThePlaceUnderTheFingers() {
        var cam = GlobeCamera(38.0, -97.0, 900.0)
        val under = globeInverse(cam, 1080, 2400, 800.0, 900.0)!!
        repeat(20) { cam = cam.zoomedAt(1.25, 300.0, 130000.0, 1080, 2400, 800.0, 900.0) }
        val p = globeForward(cam, 1080, 2400, under[0], under[1])!!
        assertTrue(abs(p[0] - 800.0) < 1.0 && abs(p[1] - 900.0) < 1.0, "${p[0]} ${p[1]}")
    }

    @Test
    fun offTheSphereZoomsAboutTheMiddle() {
        val cam = GlobeCamera(0.0, 0.0, 300.0)
        val out = cam.zoomedAt(1.5, 100.0, 1000.0, 1080, 2400, 5.0, 5.0)
        assertEquals(cam.zoomed(1.5, 100.0, 1000.0), out)
    }
}
