package simplemodelview

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class SpherePointsTest {
    private fun check(view: SpherePoints.View, expected: (Double, Double) -> DoubleArray?) {
        val p = FloatArray(3)
        val out = FloatArray(2)
        var seen = 0
        for (lat in -89..89 step 7) for (lon in -180..180 step 11) {
            SpherePoints.put(lat.toDouble(), lon.toDouble(), p, 0)
            val want = expected(lat.toDouble(), lon.toDouble())
            val got = view.project(p, 0, out, 0)
            assertTrue(got == (want != null), "in view at $lat $lon")
            if (want != null) {
                seen += 1
                assertTrue(abs(out[0] - want[0]) < 0.01 && abs(out[1] - want[1]) < 0.01, "$lat $lon: ${out[0]}, ${out[1]} not ${want[0]}, ${want[1]}")
            }
        }
        assertTrue(seen > 50)
    }

    @Test fun globeAsGlobeForward() {
        for (cam in listOf(GlobeCamera(38.0, -97.0, 900.0), GlobeCamera(90.0, 10.0, 500.0), GlobeCamera(-55.0, 179.0, 3000.0))) {
            check(SpherePoints.globe(cam, 1080, 1500)) { la, lo -> globeForward(cam, 1080, 1500, la, lo) }
        }
    }

    @Test fun polarAsPolarForward() {
        for (cam in listOf(PolarCamera(true, -100.0, 540.0), PolarCamera(false, 30.0, 900.0))) {
            check(SpherePoints.polar(cam, 1080, 1500)) { la, lo -> cam.project(1080, 1500, la, lo) }
        }
    }
}
