package simplemodelview

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlobeDomainTest {
    // a box of 22 to 52 N, 128 to 66 W, outlined every degree
    private val box: GlobeDomain = run {
        val pts = ArrayList<Double>()
        for (lon in -128..-66) { pts += 22.0; pts += lon.toDouble(); pts += 52.0; pts += lon.toDouble() }
        for (lat in 22..52) { pts += lat.toDouble(); pts += -128.0; pts += lat.toDouble(); pts += -66.0 }
        val x = pts.chunked(2).map { (lat, lon) -> kotlin.math.cos(lat * PI_ / 180) * kotlin.math.sin((lon + 97) * PI_ / 180) }
        GlobeDomain(x.max() - x.min(), pts.toDoubleArray())
    }

    private fun bounds(cam: GlobeCamera, w: Int, h: Int): DoubleArray {
        var x0 = 1e9; var x1 = -1e9; var y0 = 1e9; var y1 = -1e9
        for (i in box.edge.indices step 2) globeForward(cam, w, h, box.edge[i], box.edge[i + 1])?.let { x0 = minOf(x0, it[0]); x1 = maxOf(x1, it[0]); y0 = minOf(y0, it[1]); y1 = maxOf(y1, it[1]) }
        return doubleArrayOf(x0, x1, y0, y1)
    }

    @Test
    fun theWidthFitsTheScreenAtTheSmallestRadius() {
        val c = GlobeCamera(37.0, -97.0, 300.0).limitedTo(box, 1080, 2400)
        assertEquals(box.minRadius(1080), c.radius, 1e-9)
        val b = bounds(c, 1080, 2400)
        assertTrue(abs(b[1] - b[0] - 1080) < 4, "${b[1] - b[0]}")
    }

    @Test
    fun aSmallerGridSitsInTheMiddleOfAScreenTallerThanIt() {
        // a drag far north or east moves nothing: the grid stays centered on the tall screen, covering its width
        for (cam in listOf(GlobeCamera(60.0, -97.0, 1200.0), GlobeCamera(37.0, -40.0, 1200.0), GlobeCamera(10.0, -150.0, 1200.0))) {
            val b = bounds(cam.limitedTo(box, 1080, 2400), 1080, 2400)
            assertTrue(abs((b[2] + b[3]) / 2 - 1200) < 3, "vertical ${(b[2] + b[3]) / 2}")
            assertTrue(b[0] <= 1 && b[1] >= 1079, "horizontal ${b[0]} ${b[1]}")
        }
    }

    @Test
    fun zoomedInTheGridCoversTheScreenAndTheEdgeCannotBePulledIn() {
        val b = bounds(GlobeCamera(52.0, -128.0, 6000.0).limitedTo(box, 1080, 2400), 1080, 2400)
        assertTrue(b[0] <= 1 && b[1] >= 1079 && b[2] <= 1 && b[3] >= 2399, b.toList().toString())
        val inside = GlobeCamera(37.0, -97.0, 6000.0)
        assertEquals(inside, inside.limitedTo(box, 1080, 2400))
    }
}

private const val PI_ = 3.141592653589793
