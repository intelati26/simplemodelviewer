package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class ExportRulesTest {
    private fun style(units: String, vararg stops: Pair<Double, Int>) = Style(Kind.Banded, stops.map { Stop(it.first, it.second) }, units = units)
    private val temperature = style("F", 0.0 to 1, 10.0 to 2, 20.0 to 3)

    @Test fun theCaption() {
        val t = NbmCycle(2026, 10, 1, 18).epoch
        assertEquals(
            "Valid Thu 01 Oct 2026 18:00Z (+7 h)   Run 11Z   Data: NOAA/NWS Global Forecast System (experimental viewer)",
            ExportCaption.header(listOf(ExportCaption.GFS), ExportCaption.valid(t, "(+7 h)"), "Run 11Z", null, ""),
        )
    }

    @Test fun layersWithTheSameScaleShareABar() {
        val own = KeyBar(emptyList(), temperature)
        val same = KeyBar(listOf("Temperature (fill)"), temperature.copy(opacity = 0.4))
        val cut = KeyBar(listOf("Overlay"), temperature.copy(stops = temperature.stops.drop(1)))
        val other = KeyBar(listOf("Dewpoint (fill)"), style("F", 0.0 to 9, 10.0 to 2, 20.0 to 3))
        val kelvin = KeyBar(listOf("K"), temperature.copy(units = "K"))
        val got = combineKeys(listOf(own, same, cut, other, kelvin))
        assertEquals(listOf(emptyList(), listOf("Dewpoint (fill)"), listOf("K")), got.map { it.names })
        assertEquals(3, got[0].style.stops.size)
    }

    @Test fun twoNamedBarsKeepBothNamesAndTheLongerScale() {
        val cut = KeyBar(listOf("Hail 1 h"), temperature.copy(stops = temperature.stops.drop(2)))
        val full = KeyBar(listOf("Hail 24 h"), temperature)
        val got = combineKeys(listOf(cut, full))
        assertEquals(listOf("Hail 1 h", "Hail 24 h"), got.single().names)
        assertEquals(3, got.single().style.stops.size)
    }

    private val ten = ContourSpec(10.0, boldEvery = 1000.0, boldBase = 32.0)

    @Test fun linesSpacedAlikeAreDescribedOnce() {
        val both = LineKeys.entries(listOf(LineDesc(1, "Temperature lines", ten, "F"), LineDesc(2, "Dewpoint", ten.copy(boldBase = 60.0), "F")))
        assertEquals("Temperature and dewpoint lines: every 10 °F; heavier: temperature 32 °F, dewpoint 60 °F", both.single().text)
        assertEquals(listOf(1, 2), both.single().colors)
        val shared = LineKeys.entries(listOf(LineDesc(1, "Temperature", ten, "F"), LineDesc(2, "Dewpoint", ten, "F")))
        assertEquals("Temperature and dewpoint lines: every 10 °F, 32 °F heavier", shared.single().text)
    }

    @Test fun oneSetReadsAsBeforeAndOtherSpacingsStayApart() {
        val one = LineDesc(1, "Dewpoint", ten.copy(boldBase = 60.0), "F")
        assertEquals("Dewpoint: every 10 °F, 60 °F heavier", LineKeys.entries(listOf(one, one)).single().text)
        val rh = LineDesc(3, "Relative humidity", ContourSpec(10.0, boldEvery = 50.0), "%")
        assertEquals(2, LineKeys.entries(listOf(one, rh)).size)
    }
}
