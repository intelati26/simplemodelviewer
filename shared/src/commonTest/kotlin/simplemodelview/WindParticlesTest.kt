package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindParticlesTest {
    @Test fun windIsReadBetweenCellsAndNorthIsUp() {
        val cols = 4; val rows = 4
        // u grows with the column: 0, 10, 20, 30
        val w = ParticleWind(FloatArray(cols * rows) { (it % cols) * 10f }, FloatArray(cols * rows) { 5f }, cols, rows, 0, 0, cols, rows)
        val out = FloatArray(2)
        assertTrue(w.at(0.5f, 0.5f, out))          // between columns 1 and 2
        assertEquals(15f, out[0], 1e-4f); assertEquals(5f, out[1], 1e-4f)
        assertFalse(w.at(0.01f, 0.5f, out))        // half a cell outside the first cell center
    }

    @Test fun noWindIsNoPlace() {
        val w = ParticleWind(FloatArray(4) { Float.NaN }, FloatArray(4) { 0f }, 2, 2, 0, 0, 2, 2)
        assertFalse(w.at(0.5f, 0.5f, FloatArray(2)))
    }

    @Test fun planesAreReadWhereTheyLie() {
        // one array holding a 2 x 2 speed plane, then u, then v (a wind frame's layout)
        val frame = floatArrayOf(0f, 0f, 0f, 0f, 1f, 2f, 3f, 4f, 10f, 20f, 30f, 40f)
        val w = ParticleWind(frame, frame, 2, 2, 0, 0, 2, 2, uAt = 4, vAt = 8)
        assertEquals(listOf(1f, 10f, 2f, 20f, 3f, 30f, 4f, 40f), w.viewPairs(-1f).toList())
    }

    @Test fun aRegionUploadsItsOwnCells() {
        // a 3 x 2 grid, the view its right two columns of the top row (row 1 is the north)
        val u = FloatArray(6) { it.toFloat() }; val v = FloatArray(6) { 100f + it }
        val w = ParticleWind(u, v, 3, 2, 1, 1, 2, 1)
        assertEquals(listOf(4f, 104f, 5f, 105f), w.viewPairs(-1f).toList())
        val nan = ParticleWind(FloatArray(6) { Float.NaN }, v, 3, 2, 0, 0, 3, 2)
        assertTrue(nan.viewPairs(-9f).all { it == -9f })
    }

    @Test fun countFollowsTheScreen() {
        assertEquals(WindParticleSettings.SIDE * WindParticleSettings.SIDE, WindParticleSettings.countFor(3000f, 3000f))
        assertEquals(WindParticleSettings.MIN, WindParticleSettings.countFor(100f, 100f))
        assertEquals((1080f * 700f / WindParticleSettings.PIXELS_PER_PARTICLE).toInt(), WindParticleSettings.countFor(1080f, 700f, size = 1))
        assertTrue(WindParticleSettings.countFor(1080f, 700f, size = 5) < WindParticleSettings.countFor(1080f, 700f, size = 1))
    }

    @Test fun theDefaultsAreTheFirstTunedValues() {
        assertEquals(1f, WindParticleSettings.densityFactor(WindParticleSettings.DEFAULT_LEVEL))
        assertEquals(WindParticleSettings.FADE, WindParticleSettings.fade(WindParticleSettings.DEFAULT_LEVEL))
        // more density, more particles; longer trails, slower fading; out-of-range levels are held to the ends
        assertTrue(WindParticleSettings.countFor(1080f, 700f, 5) > WindParticleSettings.countFor(1080f, 700f, 1))
        assertTrue(WindParticleSettings.fade(5) > WindParticleSettings.fade(1))
        assertTrue(WindParticleSettings.sizeDp(5) > WindParticleSettings.sizeDp(1))
        assertTrue(WindParticleSettings.sizeDp(WindParticleSettings.DEFAULT_LEVEL) > 0.75f)
        assertEquals(WindParticleSettings.fade(1), WindParticleSettings.fade(-3))
    }

    @Test
    fun earthWindTurnsIntoTheViewsAxes() {
        // a view grid turned a quarter: its columns run north and its rows run west (near the equator, so a degree is a degree either way)
        val viewGrid = Grid(901, 10, 10); val source = Grid(902, 1, 1)
        val core = object : Core by StubCore {
            override fun gridToLatLon(grid: Grid, column: Double, row: Double) = doubleArrayOf(column * 0.01, -row * 0.01)
            override fun latLonToGrid(grid: Grid, lat: Double, lon: Double) = if (grid == source) doubleArrayOf(0.0, 0.0) else doubleArrayOf(lat / 0.01, -lon / 0.01)
        }
        // 10 kt from the west (toward the east): on this view that is toward lower rows
        val w = earthWindOn(core, source, floatArrayOf(10f), floatArrayOf(0f), 0, 0, View("t", 0, 0, 10, 10, 1, 1, viewGrid), across = 4)
        val out = FloatArray(2)
        assertTrue(w.at(0.5f, 0.5f, out))
        assertEquals(0f, out[0], 0.05f)
        assertEquals(-10f, out[1], 0.05f)
    }

    @Test
    fun earthWindOnAPictureFollowsItsProjection() {
        // a picture with north to the right and east down (pixels: x = lat * 100, y = lon * 100 near 0, 0)
        val source = Grid(903, 1, 1)
        val core = object : Core by StubCore { override fun latLonToGrid(grid: Grid, lat: Double, lon: Double) = doubleArrayOf(0.0, 0.0) }
        val w = earthWindOnPicture(core, source, floatArrayOf(0f), floatArrayOf(10f), 0, 0, 100, 100,
            inverse = { x, y -> doubleArrayOf(x / 1000.0, y / 1000.0) }, forward = { lat, lon -> doubleArrayOf(lat * 1000.0, lon * 1000.0) }, across = 4)
        val out = FloatArray(2)
        // 10 kt toward the north: toward the right on this picture
        assertTrue(w.at(0.5f, 0.5f, out))
        assertEquals(10f, out[0], 0.05f)
        assertEquals(0f, out[1], 0.05f)
        // off the earth: no wind
        val none = earthWindOnPicture(core, source, floatArrayOf(0f), floatArrayOf(10f), 0, 0, 100, 100, inverse = { _, _ -> null }, forward = { _, _ -> null }, across = 4)
        assertFalse(none.at(0.5f, 0.5f, out))
    }
}
