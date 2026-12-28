package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** CPC's U.S. Hazards Outlook as the NWS map service serves it (checked on the live service 2026-12-20). */
class CpcHazardsTest {
    private val polygon = """{"type":"Polygon","coordinates":[[[-124.0,38.0],[-120.0,38.0],[-120.0,49.0],[-124.0,49.0],[-124.0,38.0]]]}"""
    private fun feature(label: String, start: Long, end: Long, geometry: String = polygon) =
        """{"type":"Feature","properties":{"label":"$label","start_date":$start,"end_date":$end},"geometry":$geometry}"""
    // 2026-12-26 00Z, 27, 28 and 2027-01-01 in milliseconds
    private val dec26 = 1798243200000L
    private val dec27 = dec26 + 86400000L
    private val dec28 = dec27 + 86400000L
    private val jan1 = dec28 + 4 * 86400000L

    @Test fun layersOfEachOutlook() {
        assertEquals(listOf(1, 4, 7), CpcHazards.layers(3))
        assertEquals(listOf(3, 6, 8), CpcHazards.layers(8))
    }

    @Test fun severeWeatherIsLeftOutBecauseSpcHasIt() {
        val h = CpcHazards.parse("""{"features":[${feature("Severe Weather", dec26, dec26)},${feature("High Winds", dec26, dec27)}]}""")
        assertEquals(listOf("High Winds"), h.map { it.label })
    }

    @Test fun datesAreWrittenForOneDayManyDaysAndAcrossAMonth() {
        assertEquals("26 Dec", CpcHazards.dates(dec26 / 1000, dec26 / 1000))
        assertEquals("26-27 Dec", CpcHazards.dates(dec26 / 1000, dec27 / 1000))
        assertEquals("28 Dec-1 Jan", CpcHazards.dates(dec28 / 1000, jan1 / 1000))
    }

    @Test fun aShapeIsTitledWithItsLabelAndDaysAndTheSeriousOnesComeLast() {
        val h = CpcHazards.parse("""{"features":[${feature("Heavy Precipitation", dec28, jan1)},${feature("Flooding Likely", dec26, dec27)},${feature("Frost/Freeze", dec26, dec26)}]}""")
        val shapes = CpcHazards.shapes(h)
        assertEquals(listOf("Frost/Freeze, 26 Dec", "Heavy Precipitation, 28 Dec-1 Jan", "Flooding Likely, 26-27 Dec"), shapes.map { it.title })
        assertTrue(shapes.all { it.shaded && it.polygons.size == 1 })
    }

    @Test fun aDayKeepsOnlyTheHazardsThatCoverIt() {
        val h = CpcHazards.parse("""{"features":[${feature("High Winds", dec26, dec27)},${feature("Heavy Precipitation", dec28, jan1)},${feature("Frost/Freeze", dec27, dec27)}]}""")
        assertEquals(listOf("High Winds, 26-27 Dec"), CpcHazards.shapes(h, dec26 / 1000).map { it.title })
        assertEquals(setOf("High Winds, 26-27 Dec", "Frost/Freeze, 27 Dec"), CpcHazards.shapes(h, dec27 / 1000).map { it.title }.toSet())
        assertTrue(CpcHazards.shapes(h, (jan1 + 86400000L) / 1000).isEmpty())
    }

    @Test fun theTimesOfTheOutlookAreTheFirstStartAndTheLastEndDay() {
        val d = CpcHazards.data(CpcHazards.parse("""{"features":[${feature("High Winds", dec26, dec27)},${feature("Heavy Precipitation", dec28, jan1)}]}"""))
        assertEquals(dec26 / 1000, d.valid)
        assertEquals(jan1 / 1000 + 86400L, d.expires)
    }

    @Test fun theTimesOfADayAreThoseOfTheHazardsThatCoverIt() {
        val h = CpcHazards.parse("""{"features":[${feature("High Winds", dec26, dec27)},${feature("Heavy Precipitation", dec28, jan1)}]}""")
        val d = CpcHazards.data(h, dec28 / 1000)
        assertEquals(dec28 / 1000, d.valid)
        assertEquals(jan1 / 1000 + 86400L, d.expires)
        assertEquals(1, d.shapes.size)
    }

    @Test fun damagedTextGeometryOrAFeatureWithoutDatesGivesNothingAndNoException() {
        kotlin.test.assertFailsWith<RefsException> { CpcHazards.parse("not json") }
        assertTrue(CpcHazards.parse("""{"features":[${feature("High Winds", dec26, dec26, geometry = "null")},{"properties":{"label":"High Winds"}},{"properties":null}]}""").isEmpty())
        assertTrue(CpcHazards.data(emptyList()).shapes.isEmpty())
    }
}
