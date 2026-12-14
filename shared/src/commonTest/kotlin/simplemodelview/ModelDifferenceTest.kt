package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelDifferenceTest {
    @Test fun subtractsCellForCell() {
        val d = assertNotNull(ModelDifference.values(floatArrayOf(5f, Float.NaN, 2f), floatArrayOf(3f, 1f, 4f)))
        assertEquals(2f, d[0]); assertTrue(d[1].isNaN()); assertEquals(-2f, d[2])
    }

    @Test fun quietAirHasNoDifferenceWhenThereIsAnEchoFloor() {
        val d = assertNotNull(ModelDifference.values(floatArrayOf(5f, 5f, 30f), floatArrayOf(8f, 20f, 25f), echoFloor = 10.0))
        assertTrue(d[0].isNaN()); assertEquals(-15f, d[1]); assertEquals(5f, d[2])
        assertEquals(10.0, ModelDifference.echoFloor(Style(units = "dBZ"))); assertNull(ModelDifference.echoFloor(Style(units = "F")))
    }

    @Test fun differentGridsHaveNoDifference() {
        assertNull(ModelDifference.values(FloatArray(3), FloatArray(4)))
    }

    @Test fun stepIsOneTwoOrFiveTimesAPowerOfTen() {
        assertEquals(1.0, ModelDifference.niceStep(0.7)); assertEquals(2.0, ModelDifference.niceStep(1.3)); assertEquals(5.0, ModelDifference.niceStep(3.0))
        assertEquals(10.0, ModelDifference.niceStep(7.0)); assertEquals(50.0, ModelDifference.niceStep(30.0))
    }

    @Test fun bandsScaleWithTheSpread() {
        val small = ModelDifference.style(Style(Kind.Blended, units = "F"), FloatArray(100) { (it % 5 - 2) * 0.1f })
        val big = ModelDifference.style(Style(Kind.Blended, units = "F"), FloatArray(100) { (it % 5 - 2) * 10f })
        assertTrue(big.stops.last().value > small.stops.last().value * 10)
        assertEquals("F", big.units); assertEquals(11, big.stops.size); assertEquals(-big.stops[6].value, big.stops[5].value)
    }

    @Test fun headlineNamesTheProductOnce() {
        assertEquals("Reflectivity \u00B7 RRFS Ctl  minus  HRRR", ModelDifference.headline("Reflectivity \u00B7 RRFS Ctl", "1 minus 2 \u00B7 Reflectivity \u00B7 HRRR"))
        assertEquals("Temperature minus Dewpoint", ModelDifference.headline("Temperature", "Temperature minus Dewpoint"))
        assertEquals("Apparent temperature  minus  06Z f36", ModelDifference.headline("Apparent temperature", "1 minus 2 \u00B7 Apparent temperature \u00B7 06Z f36"))
        assertEquals("A  vs  B", ModelDifference.headline("A", "B"))
    }
}
