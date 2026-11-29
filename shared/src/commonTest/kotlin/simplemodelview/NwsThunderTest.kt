package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NwsThunderTest {
    private val grid = parseNwsGrid("""{"properties":{"updateTime":"2026-11-29T10:00:00+00:00","probabilityOfThunder":{"values":[
        {"validTime":"2026-11-29T10:00:00+00:00/PT2H","value":2},
        {"validTime":"2026-11-29T12:00:00+00:00/PT1H","value":20},
        {"validTime":"2026-11-29T13:00:00+00:00/PT3H","value":55}]}}}""")!!
    private val now = isoToEpoch("2026-11-29T10:20:00+00:00")!!

    @Test fun hoursAreTheNextFullHoursUntilTheGridEnds() {
        val h = NwsThunder.hours(grid, now, 12)
        assertEquals(listOf(2.0, 2.0, 20.0, 55.0, 55.0, 55.0), h.map { it.percent })      // hours ending 11Z .. 16Z: the 10:00 value stands to 12:00 (two hours), the grid has nothing after 16Z
        assertEquals(isoToEpoch("2026-11-29T11:00:00+00:00"), h.first().valid)       // the hour that ends at 11Z
    }

    @Test fun noThunderElementMeansNoHours() {
        val none = parseNwsGrid("""{"properties":{"temperature":{"values":[{"validTime":"2026-11-29T10:00:00+00:00/PT2H","value":3}]}}}""")!!
        assertTrue(NwsThunder.hours(none, now).isEmpty())
    }

    @Test fun convectiveDayEndsAtTheNext12Z() {
        assertEquals(isoToEpoch("2026-11-29T12:00:00+00:00"), NwsThunder.convectiveDayEnd(isoToEpoch("2026-11-29T10:20:00+00:00")!!))
        assertEquals(isoToEpoch("2026-11-30T12:00:00+00:00"), NwsThunder.convectiveDayEnd(isoToEpoch("2026-11-29T12:00:00+00:00")!!))
    }

    @Test fun theNbmHourlyBulletinGivesTheChanceOfThunderPerHour() {
        val t = parseNbmTextBlock(" 086092 NBM  NBH GUIDANCE    11/28/2026  2300 UTC\n UTC  00 01 02 03 04\n TMP  69 69 69 69 69\n T01   0  3 12 40  7\n")!!
        val now = t.validTimes[1]
        assertEquals(listOf(12.0, 40.0, 7.0), NbmThunder.hours(t, now).map { it.percent })       // the hours after the 01Z column
        assertEquals(listOf(40.0), NbmThunder.hours(t, now, count = 2).drop(1).map { it.percent })
        assertTrue(NbmThunder.hours(parseNbmTextBlock(" 086092 NBM  NBH GUIDANCE    11/28/2026  2300 UTC\n UTC  00 01\n TMP  69 69\n")!!, now).isEmpty())
    }

    @Test fun theNwsGridGivesThePrecipitationHours() {
        val g = parseNwsGrid("""{"properties":{"probabilityOfPrecipitation":{"values":[
            {"validTime":"2026-11-29T10:00:00+00:00/PT2H","value":10},{"validTime":"2026-11-29T12:00:00+00:00/PT4H","value":70}]},
          "quantitativePrecipitation":{"values":[{"validTime":"2026-11-29T10:00:00+00:00/PT2H","value":0},{"validTime":"2026-11-29T12:00:00+00:00/PT4H","value":25.4}]},
          "snowfallAmount":{"values":[{"validTime":"2026-11-29T12:00:00+00:00/PT4H","value":254}]}}}""")!!
        val h = NwsPrecip.hours(g, isoToEpoch("2026-11-29T10:20:00+00:00")!!, 24)
        assertEquals(listOf(10, 10, 70, 70, 70, 70), h.map { it.chance })                // hours ending 11Z .. 16Z
        assertEquals(listOf(0, 0, 25, 25, 25, 25), h.map { it.hundredths })              // 25.4 mm (1 inch) over four hours: a quarter inch each
        assertEquals(listOf(0, 0, 25, 25, 25, 25), h.map { it.snowTenths })              // 254 mm (10 in) of snow over four hours: 2.5 in each
        assertEquals(100, h[2].snow)                                                      // the snow's water (a tenth of its depth: 25.4 mm) is all of the 25.4 mm the grid expects
        assertEquals(0, h[0].snow); assertEquals(100, h[0].rain)
        assertTrue(NwsPrecip.hours(parseNwsGrid("""{"properties":{"temperature":{"values":[{"validTime":"2026-11-29T10:00:00+00:00/PT2H","value":3}]}}}""")!!, 0).isEmpty())
    }

    private val list = """{"@graph":[
        {"@id":"https://api.weather.gov/products/a","wmoCollectiveId":"ACUS03"},
        {"@id":"https://api.weather.gov/products/b","wmoCollectiveId":"ACUS01"},
        {"@id":"https://api.weather.gov/products/c","wmoCollectiveId":"ACUS01"}]}"""

    @Test fun theNewestOfADayIsFound() {
        assertEquals("https://api.weather.gov/products/b", NwsProducts.newestLink(list, "ACUS01"))
        assertEquals(null, NwsProducts.newestLink(list, "ACUS48"))
        assertEquals(null, NwsProducts.newestLink("not json", "ACUS01"))
    }

    private val outlook = "ACUS01 KWNS 281952\nSWODY1\n\nDay 1 Convective Outlook\nNWS Storm Prediction Center Norman OK\n0150 PM CST Sat Nov 28 2026\n\nValid 282000Z - 291200Z\n\n...NO SEVERE THUNDERSTORM AREAS FORECAST...\n"

    private class Routes(val routes: Map<String, Pair<Int, String>>) : Http {
        val asked = ArrayList<String>()
        override suspend fun get(url: String): HttpResult { asked += url; val r = routes[url] ?: (404 to ""); return HttpResult(r.first, r.second.encodeToByteArray()) }
    }

    @Test fun theNwsIsAskedFirstAndTheMesonetOnlyAsBackup() = runTest {
        val product = """{"productText":${kotlinx.serialization.json.JsonPrimitive(outlook)}}"""
        val nws = Routes(mapOf(NwsProducts.typeUrl("SWO") to (200 to list), "https://api.weather.gov/products/b" to (200 to product)))
        assertEquals(outlook, SpcDiscussionText.fetch(nws, 1))
        assertTrue(nws.asked.none { "mesonet" in it })

        val down = Routes(mapOf(SpcDiscussionText.url(1) to (200 to outlook)))       // the NWS answers 404 for everything
        assertEquals(outlook, SpcDiscussionText.fetch(down, 1))
        assertTrue(down.asked.last().contains("mesonet"))
    }
}
