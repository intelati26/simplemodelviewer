package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A stored value goes through one conversion, never a conversion of a conversion: in metric the radar page's numbers are the source's own units again. */
class UnitsOnceTest {
    private val metric = Units(metricLength = true, celsius = true, kilometers = true)
    private fun shown(s: Style, raw: Double) = s.factor * raw + s.offset

    @Test fun temperaturesArriveInCelsiusAndAreConvertedOnce() {
        val all = MrmsCatalog.all.filter { it.quantity == Quantity.Temperature }
        assertTrue(all.isNotEmpty())
        for (p in all) {
            assertEquals(77.0, shown(p.styleIn(Units()), 25.0), 1e-9, p.id)        // 25 C is 77 F
            assertEquals(25.0, shown(p.styleIn(metric), 25.0), 1e-9, p.id)         // and 25 C again, not converted a second time
        }
    }

    @Test fun lengthsAndHeightsComeBackToTheirOwnUnits() {
        for (p in MrmsCatalog.all.filter { it.quantity == Quantity.Length }) {
            assertEquals(1.0, p.styleIn(metric).factor, 1e-9, p.id + " (millimeters)")
            assertEquals(1.0, shown(p.styleIn(Units()), 25.4), 1e-9, p.id + " (inches)")
        }
        for (p in MrmsCatalog.all.filter { it.quantity == Quantity.Height }) {
            val us = p.styleIn(Units()).factor
            assertEquals(us * 0.3048, p.styleIn(metric).factor, 1e-12, p.id)
        }
    }
}
