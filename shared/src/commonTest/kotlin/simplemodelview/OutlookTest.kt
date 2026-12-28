package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutlookTest {
    private fun square(w: Double, s: Double, e: Double, n: Double) = "[[$w,$s],[$e,$s],[$e,$n],[$w,$n],[$w,$s]]"

    private fun feature(props: String, geometry: String) = """{"type":"Feature","properties":{$props},"geometry":$geometry}"""

    private val cat = """{"type":"FeatureCollection","features":[
        ${feature(""""DN":2,"VALID":"202610301200","EXPIRE":"202610311200","ISSUE":"202610301630","LABEL":"MRGL","LABEL2":"Marginal Risk","stroke":"#005500","fill":"#66A366"""",
        """{"type":"Polygon","coordinates":[${square(-100.0, 30.0, -90.0, 40.0)}]}""")},
        ${feature(""""DN":3,"VALID":"202610301200","EXPIRE":"202610311200","ISSUE":"202610301630","LABEL":"SLGT","LABEL2":"Slight Risk","stroke":"#DDAA00"""",
        """{"type":"MultiPolygon","coordinates":[[${square(-98.0, 32.0, -92.0, 38.0)},${square(-96.0, 34.0, -94.0, 36.0)}]]}""")},
        ${feature(""""DN":5,"LABEL":"MDT","LABEL2":"Moderate Risk"""", """{"type":"Polygon","coordinates":[${square(-95.5, 34.5, -94.5, 35.5)}]}""")},
        ${feature(""""LABEL":"MRGL"""", """{"type":"Point","coordinates":[-95.0,35.0]}""")}
    ]}"""

    @Test fun parsesCategoriesLowestFirstWithTimesAndColors() {
        val data = parseOutlookGeoJson(cat)
        assertEquals(listOf("Marginal Risk", "Slight Risk", "Moderate Risk"), data.shapes.map { it.title })      // the label point is skipped
        assertEquals(listOf(2, 3, 5), data.shapes.map { it.rank })
        assertEquals(0x005500, data.shapes[0].color)
        assertEquals(0xDDAA00, data.shapes[1].color)
        assertEquals(0xFF0000, data.shapes[2].color)                       // no stroke given: the category's own color
        assertEquals(epochOf(2026, 10, 30, 12, 0, 0), data.valid)
        assertEquals(epochOf(2026, 10, 31, 12, 0, 0), data.expires)
        assertEquals(epochOf(2026, 10, 30, 16, 30, 0), data.issued)
        assertEquals(2, data.shapes[1].polygons[0].size)                   // the outer ring and its hole
    }

    @Test fun tapFindsTheMostSevereAreaAndRespectsHoles() {
        val shapes = parseOutlookGeoJson(cat).shapes
        assertEquals("Marginal Risk", outlookAt(shapes, 31.0, -99.0)?.title)
        assertEquals("Slight Risk", outlookAt(shapes, 33.0, -97.0)?.title)
        // inside the Slight polygon's hole (which is the small inner square) only the Marginal area is left, until the Moderate area inside the hole
        assertEquals("Marginal Risk", outlookAt(shapes, 34.2, -95.8)?.title)
        assertEquals("Moderate Risk", outlookAt(shapes, 35.0, -95.0)?.title)
        assertNull(outlookAt(shapes, 45.0, -80.0))
        assertEquals("SPC Day 1 categorical risk: Slight Risk", outlookReadout(OutlookChoice(1, OutlookType.Categorical), shapes[1]))
        assertEquals("SPC Day 2 tornado: no risk area here", outlookReadout(OutlookChoice(2, OutlookType.Tornado), null))
    }

    @Test fun parsesProbabilitiesAndTheHatchedArea() {
        val torn = """{"type":"FeatureCollection","features":[
            ${feature(""""DN":2,"LABEL":"0.02","LABEL2":"2% Tornado Risk","stroke":"#008B00"""", """{"type":"Polygon","coordinates":[${square(-100.0, 30.0, -90.0, 40.0)}]}""")},
            ${feature(""""DN":10,"LABEL":"0.10"""", """{"type":"Polygon","coordinates":[${square(-98.0, 32.0, -92.0, 38.0)}]}""")},
            ${feature(""""DN":10,"LABEL":"SIGN","LABEL2":"10% Significant Tornado Risk"""", """{"type":"Polygon","coordinates":[${square(-97.0, 33.0, -93.0, 37.0)}]}""")}
        ]}"""
        val data = parseOutlookGeoJson(torn)
        assertEquals(listOf("2% Tornado Risk", "10%", "10% Significant Tornado Risk"), data.shapes.map { it.title })
        assertEquals(0xFFC800, data.shapes[1].color)                       // no stroke: the probability's own color
        assertTrue(data.shapes[2].hatched)
        assertEquals("10%", outlookAt(data.shapes, 35.0, -95.0)?.title)    // the hatched area is not a level
        assertEquals(null, data.valid)
    }

    @Test fun intensityGroupsAreHatchedAreasWithTheirOwnPattern() {
        val torn = """{"type":"FeatureCollection","features":[
            ${feature(""""DN":2,"LABEL":"CIG3","LABEL2":"Tornado Conditional Intensity Group 3 Risk"""", """{"type":"Polygon","coordinates":[${square(-97.0, 33.0, -93.0, 37.0)}]}""")},
            ${feature(""""DN":2,"LABEL":"CIG1","LABEL2":"Tornado Conditional Intensity Group 1 Risk"""", """{"type":"Polygon","coordinates":[${square(-98.0, 32.0, -92.0, 38.0)}]}""")}
        ]}"""
        val shapes = parseOutlookGeoJson(torn).shapes
        assertEquals(listOf(1, 3), shapes.map { it.intensity })           // the more intense group lies on top
        assertTrue(shapes.all { it.hatched })
        assertNull(outlookAt(shapes, 35.0, -95.0))                        // not a level to read out
    }

    @Test fun damagedFilesGiveNoAreas() {
        kotlin.test.assertFailsWith<RefsException> { parseOutlookGeoJson("not json") }
        assertEquals(0, parseOutlookGeoJson("""{"features":[{"properties":{"LABEL":"SLGT"},"geometry":{"type":"Polygon","coordinates":[[[1,2]]]}}]}""").shapes.size)
        assertEquals(1, parseOutlookGeoJson("""{"features":[7, {"properties":{"LABEL":"ENH"},"geometry":{"type":"Polygon","coordinates":[${square(-100.0, 30.0, -90.0, 40.0)}]}}]}""").shapes.size)
        assertEquals(0, parseOutlookGeoJson("""{"type":"FeatureCollection","features":[]}""").shapes.size)
    }

    @Test fun winterStormSeverityPages() {
        fun feature(impact: String, lon: Double) = """{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[$lon,35.0],[$lon,36.0],[${lon + 1},36.0],[$lon,35.0]]]},"properties":{"impact":"$impact","issue_time":"12Z 2026/12/14","start_time":"12Z 2026/12/14","end_time":"12Z 2026/12/15"}}"""
        val one = Wssi.parse("""{"features":[${feature("MINOR", -90.0)},${feature("MAJOR", -95.0)},${feature("MINOR", -91.0)},${feature("NOPE", -80.0)}]}""")
        assertEquals(listOf("Minor impacts", "Major impacts"), one.shapes.map { it.title })
        assertEquals(2, one.shapes[0].polygons.size)                  // (the pieces of one level are joined)
        assertTrue(one.shapes.all { it.shaded })
        assertEquals(epochOf(2026, 12, 14, 12, 0, 0), one.valid); assertEquals(epochOf(2026, 12, 15, 12, 0, 0), one.expires)
        val two = Wssi.parse("""{"features":[${feature("MINOR", -70.0)},${feature("EXTREME", -71.0)}]}""")
        val all = Wssi.merge(listOf(one, two))
        assertEquals(listOf("Minor impacts", "Major impacts", "Extreme impacts"), all.shapes.map { it.title }); assertEquals(3, all.shapes[0].polygons.size)
        assertEquals(2, Wssi.featureCount("""{"features":[${feature("MINOR", -90.0)},${feature("MAJOR", -95.0)}]}"""))
        kotlin.test.assertFailsWith<RefsException> { Wssi.parse("not json") }; assertEquals(0, Wssi.featureCount("not json"))
        assertTrue(OutlookChoice(2, OutlookType.WinterStorm).url.contains("/wpc_wssi/MapServer/2/query?"))
        assertEquals("Day 2 winter storm severity", OutlookChoice(2, OutlookType.WinterStorm).label)
        assertNull(outlookChoiceFor(OutlookType.WinterStorm, convectiveDayStart(1_800_000_000L) + 3 * 86400L, 1_800_000_000L))
    }

    @Test fun choicesAndUrls() {
        assertEquals("https://www.spc.noaa.gov/products/outlook/day1otlk_cat.lyr.geojson", OutlookChoice(1, OutlookType.Categorical).url)
        assertEquals("day2otlk_torn", OutlookChoice(2, OutlookType.Tornado).fileName)
        assertEquals("day2otlk_wind", OutlookChoice(2, OutlookType.Wind).fileName)
        assertEquals("day1otlk_hail", OutlookChoice(1, OutlookType.Hail).fileName)
        assertEquals("day3otlk_prob", OutlookChoice(3, OutlookType.Probability).fileName)
        assertEquals("day3otlk_cat", OutlookChoice(3, OutlookType.Categorical).fileName)
        assertEquals("day5otlk_prob", OutlookChoice(5, OutlookType.Probability).fileName)
        assertEquals("Day 1 tornado", OutlookChoice(1, OutlookType.Tornado).label)
        assertEquals("Day 6 severe chance", OutlookChoice(6, OutlookType.Probability).label)
        assertEquals(4 + 4 + 2 + 5 + 5 + 3 + 6 + 7 + 4, OutlookChoice.all.size)      // (then the WPC rainfall outlook, Days 1 to 5, its winter storm severity, Days 1 to 3, the machine-learning probabilities, Days 3 to 8, and the thunder probabilities, Days 2 to 8, then the CPC outlooks: two periods of temperature and of precipitation)
        assertEquals(OutlookChoice.all.size, OutlookChoice.all.map { it.id }.toSet().size)
        assertEquals(OutlookChoice(3, OutlookType.Probability), OutlookChoice.byId("3:Probability"))
        assertNull(OutlookChoice.byId("9:Hail"))
        assertNull(OutlookChoice.byId(null))
    }

    private class FakeHttp(val status: Int, val body: String) : Http {
        var url = ""
        override suspend fun get(url: String): HttpResult { this.url = url; return HttpResult(status, body.encodeToByteArray()) }
    }

    @Test fun loadsAnOutlook() = runTest {
        val choice = OutlookChoice(1, OutlookType.Categorical)
        val http = FakeHttp(200, cat)
        val data = OutlookRepository(http).load(choice)
        assertEquals(choice.url, http.url)
        assertEquals(3, data.shapes.size)
        assertNotNull(data.valid)
        assertFailsWith<RefsException> { OutlookRepository(FakeHttp(404, "")).load(choice) }
        assertFailsWith<RefsException> { OutlookRepository(FakeHttp(500, "")).load(choice) }
        assertFailsWith<RefsException> { OutlookRepository(FakeHttp(404, "")).load(OutlookChoice(5, OutlookType.Probability)) }   // a missing file is not "no area"
        assertFailsWith<RefsException> { OutlookRepository(FakeHttp(404, "")).load(OutlookChoice(3, OutlookType.Categorical)) }
        assertEquals(0, OutlookRepository(FakeHttp(200, """{"features":[]}""")).load(choice).shapes.size)
    }

    @Test fun laterDaysAreFoundByTheDateTheyAreValidFor() = runTest {
        // an issue a day old: the file named day5 is today's Day 4
        fun file(valid: String, label: String) = """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"GeometryCollection","geometries":[]},"properties":{"DN":0,"VALID":"$valid","ISSUE":"202612020953","LABEL":"$label"}}]}"""
        val files = mapOf(4 to file("202612051200", "Potential Too Low"), 5 to file("202612061200", "Predictability Too Low"), 6 to file("202612071200", "Potential Too Low"),
            7 to file("202612081200", "Potential Too Low"), 8 to file("202612091200", "Potential Too Low"))
        val http = object : Http {
            override suspend fun get(url: String): HttpResult {
                assertTrue(url.endsWith("otlk_prob.lyr.geojson"))
                return HttpResult(200, files.getValue(url.substringAfterLast("/day").first().digitToInt()).encodeToByteArray())
            }
        }
        val now = epochOf(2026, 12, 3, 22, 0, 0)
        val data = OutlookRepository(http).load(OutlookChoice(4, OutlookType.Probability), now)
        assertEquals(epochOf(2026, 12, 6, 12, 0, 0), data.valid)
        assertEquals("Predictability Too Low", data.note)
        assertFailsWith<RefsException> { OutlookRepository(http).load(OutlookChoice(8, OutlookType.Probability), now) }          // nothing issued reaches that date
    }

    @Test fun theOutlookDayFollowsTheValidTime() {
        val now = epochOf(2026, 10, 30, 17, 40, 0)                       // Day 1 is 12Z on the 30th to 12Z on the 31st
        assertEquals(epochOf(2026, 10, 30, 12, 0, 0), convectiveDayStart(now))
        assertEquals(epochOf(2026, 10, 30, 12, 0, 0), convectiveDayStart(epochOf(2026, 10, 30, 12, 0, 0)))
        assertEquals(epochOf(2026, 10, 29, 12, 0, 0), convectiveDayStart(epochOf(2026, 10, 30, 11, 59, 59)))
        fun day(type: OutlookType, y: Int, m: Int, d: Int, h: Int) = outlookChoiceFor(type, epochOf(y, m, d, h, 0, 0), now)
        assertEquals(OutlookChoice(1, OutlookType.Categorical), day(OutlookType.Categorical, 2026, 10, 30, 18))
        assertEquals(OutlookChoice(1, OutlookType.Categorical), outlookChoiceFor(OutlookType.Categorical, now, now))
        assertEquals(OutlookChoice(1, OutlookType.Categorical), day(OutlookType.Categorical, 2026, 10, 31, 11))        // still the 30th's convective day
        assertEquals(OutlookChoice(2, OutlookType.Categorical), day(OutlookType.Categorical, 2026, 10, 31, 12))
        assertEquals(OutlookChoice(2, OutlookType.Tornado), day(OutlookType.Tornado, 2026, 11, 1, 3))
        assertEquals(OutlookChoice(3, OutlookType.Categorical), day(OutlookType.Categorical, 2026, 11, 1, 12))
        assertEquals(OutlookChoice(3, OutlookType.Probability), day(OutlookType.Hail, 2026, 11, 1, 12))              // no hazard maps after Day 2
        assertEquals(OutlookChoice(4, OutlookType.Probability), day(OutlookType.Categorical, 2026, 11, 2, 12))
        assertEquals(OutlookChoice(8, OutlookType.Probability), day(OutlookType.Wind, 2026, 11, 6, 20))
        assertNull(day(OutlookType.Categorical, 2026, 11, 7, 12))                                                   // past Day 8
        assertNull(day(OutlookType.Categorical, 2026, 10, 30, 11))                                                  // before today's convective day
        // each day of a 11-day NBM run gets the day it falls in
        val days = (0..10).map { outlookChoiceFor(OutlookType.Categorical, now + it * 86400L, now)?.day }
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, null, null, null), days)
    }

    /** 2026-12-22 10:54Z: SPC's new Day 1 (from 12Z today) is out, and a frame at 21Z today is in it, not in Day 2. */
    @Test
    fun theNewSetBeforeTwelveZ() {
        val now = epochOf(2026, 12, 22, 10, 54, 0)
        val today = epochOf(2026, 12, 22, 21, 0, 0)
        assertEquals(1, outlookChoiceFor(OutlookType.Wind, today, now)?.day)
        val files = mapOf(1 to epochOf(2026, 12, 22, 12, 0, 0), 2 to epochOf(2026, 12, 23, 12, 0, 0))
        assertEquals(1, outlookChoiceFor(OutlookType.Wind, today, now) { files[it.day] }?.day)
        // a file that has not rolled yet (yesterday's numbers) is passed over for the next
        val old = mapOf(1 to epochOf(2026, 12, 21, 12, 0, 0), 2 to epochOf(2026, 12, 22, 12, 0, 0))
        assertEquals(2, outlookChoiceFor(OutlookType.Wind, today, now) { old[it.day] }?.day)
        // an 11Z frame belongs to the convective day that the current files no longer hold
        assertNull(outlookChoiceFor(OutlookType.Wind, epochOf(2026, 12, 22, 11, 0, 0), now) { files[it.day] })
        assertEquals(listOf(2, 1), outlookCandidates(OutlookType.Wind, today, now).map { it.day })
    }
}
