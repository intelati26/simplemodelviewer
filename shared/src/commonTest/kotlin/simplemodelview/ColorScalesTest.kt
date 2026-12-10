package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ColorScalesTest {
    private val mrms = MrmsCatalog.all.first { it.style.units == "dBZ" && it.style.stops.size == 15 }.style
    private val spc = Style(Kind.Banded, Palettes.reflectivity, hideBelow = 10.0, units = "dBZ")

    @Test fun rangeNarrowsButNeverWidens() {
        val s = ColorScales.apply(spc, ColorChoice(low = 35.0, high = 60.0))
        assertEquals(35.0, s.hideBelow)
        assertTrue(s.hideAbove < 60.0 && s.hideAbove > 59.99)
        assertEquals(10.0, ColorScales.apply(spc, ColorChoice(low = 5.0)).hideBelow)    // the style's own floor stays
        assertSame(spc, ColorScales.apply(spc, ColorChoice()))
    }

    @Test fun safeColorsOnlyForReflectivity() {
        assertTrue(ColorScales.safeAvailable(mrms)); assertTrue(ColorScales.safeAvailable(spc))
        val safe = ColorScales.apply(mrms, ColorChoice(safe = true))
        assertEquals(ColorScales.SAFE_REFLECTIVITY, safe.stops.map { it.rgb })
        assertEquals(mrms.stops.map { it.value }, safe.stops.map { it.value })
        assertTrue(ColorScales.safeAvailable(safe))                                    // (applied twice: the same)
        val cape = Style(Kind.Banded, Palettes.cape, units = "J/kg")
        assertEquals(cape.stops, ColorScales.apply(cape, ColorChoice(safe = true)).stops)
        // SPC's 2.5 dBZ table: 35 is the yellow, 32.5 still blue
        assertEquals(0xfde74c, ColorScales.safeReflectivity(35.0))
        assertEquals(0x10224f, ColorScales.safeReflectivity(32.5))
    }

    @Test fun categoriesHaveNoScale() {
        assertNull(ColorScales.key(Style(Kind.Categorical, Palettes.cape)))
        assertEquals("dBZ|5.0|75.0|15", ColorScales.key(mrms))
    }

    @Test fun prefsRoundTrip() {
        val m = mapOf("dBZ|5.0|75.0|15" to ColorChoice(35.0, null, true), "kt|10.0|80.0|11" to ColorChoice(null, 50.0, false), "x" to ColorChoice())
        val back = ColorScales.parse(ColorScales.format(m))
        assertEquals(m - "x", back)
        assertTrue(ColorScales.parse("junk\n=;;").isEmpty())
    }
}
