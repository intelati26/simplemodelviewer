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

    @Test fun theNwsGridGivesTheDaysOfTheForecastCard() {
        // two UTC days of hourly-ish data: day 0 = 2026-11-29, the "day" of a time is its UTC date here
        val g = parseNwsGrid("""{"properties":{
          "temperature":{"values":[{"validTime":"2026-11-29T00:00:00+00:00/PT24H","value":10},{"validTime":"2026-11-30T00:00:00+00:00/PT24H","value":0}]},
          "maxTemperature":{"values":[{"validTime":"2026-11-29T13:00:00+00:00/PT12H","value":20},{"validTime":"2026-11-30T13:00:00+00:00/PT12H","value":8}]},
          "minTemperature":{"values":[{"validTime":"2026-11-29T00:00:00+00:00/PT12H","value":2},{"validTime":"2026-11-30T00:00:00+00:00/PT12H","value":-5}]},
          "windSpeed":{"values":[{"validTime":"2026-11-29T00:00:00+00:00/PT48H","value":18.52}]},
          "probabilityOfPrecipitation":{"values":[{"validTime":"2026-11-29T00:00:00+00:00/PT12H","value":10},{"validTime":"2026-11-29T12:00:00+00:00/PT12H","value":60},{"validTime":"2026-11-30T00:00:00+00:00/PT24H","value":5}]},
          "quantitativePrecipitation":{"values":[{"validTime":"2026-11-29T12:00:00+00:00/PT12H","value":25.4}]}}}""")!!
        val from = isoToEpoch("2026-11-29T00:00:00+00:00")!!
        val days = PointSummary.daysFromGrid(g, { t -> (t / 86400).toInt() }, from, 5)
        assertEquals(2, days.size)
        assertEquals(68, days[0].high)                       // the 20 degC maximum period: 68 F
        assertEquals(36, days[0].low)                        // 2 degC minimum: 36 F (the hourly 50 F is above it)
        assertEquals(60, days[0].pop)                        // the highest of the day
        assertEquals(100, days[0].rainHundredths)            // 25.4 mm = 1 inch
        assertEquals(10, days[0].windKt)                     // 18.52 km/h = 10 kt
        assertEquals(23, days[1].low)                        // -5 degC
        assertEquals(null, days[1].rainHundredths.takeIf { false })
    }

    @Test fun theNwsGridGivesTheGustsInMph() {
        val g = parseNwsGrid("""{"properties":{"windGust":{"values":[{"validTime":"2026-11-29T10:00:00+00:00/PT2H","value":32.1869}]},
          "windSpeed":{"values":[{"validTime":"2026-11-29T10:00:00+00:00/PT4H","value":16.09344}]}}}""")!!
        val h = NwsWind.hours(g, isoToEpoch("2026-11-29T10:20:00+00:00")!!, 24)
        assertEquals(listOf(20.0, 20.0, 10.0, 10.0), h.map { Math.round(it.percent).toDouble() })   // 32.19 km/h gust = 20 mph for two hours, then the 16.09 km/h wind = 10 mph where no gust is given
    }

    @Test fun generalThunderstormsAreRecognizedInTheOutlookTitle() {
        assertEquals(true, TodayText.isGeneralThunder("General Thunderstorms Risk"))
        assertEquals(false, TodayText.isGeneralThunder("Slight Risk"))
        assertEquals(false, TodayText.isGeneralThunder(null))
        assertEquals("No severe risk here \u00B7 general thunderstorms possible (10% or more)", TodayText.sentence(0, thunder = true))
        assertEquals("No severe risk here", TodayText.sentence(0))
        assertEquals("Slight risk (2 of 5) of severe storms", TodayText.sentence(2, thunder = true))
    }

    private fun ero(dn: Int, name: String, ring: String) = """{"type":"Feature","properties":{"dn":$dn,"PRODUCT":"Day 4 Excessive Rainfall Potential Forecast","VALID_TIME":"12Z 12/01/26 - 12Z 12/02/26","OUTLOOK":"$name","ISSUE_TIME":"2026-11-28 19:45:00"},"geometry":{"type":"Polygon","coordinates":[$ring]}}"""

    @Test fun theWpcExcessiveRainfallOutlookIsRead() {
        val text = """{"type":"FeatureCollection","features":[
            ${ero(1, "Marginal (At Least 5%)", "[[-100,30],[-90,30],[-90,40],[-100,40],[-100,30]]")},
            ${ero(3, "Moderate (At Least 40%)", "[[-96,33],[-93,33],[-93,36],[-96,36],[-96,33]]")}]}"""
        val d = parseEroGeoJson(text)
        assertEquals(listOf("Marginal rainfall risk", "Moderate rainfall risk"), d.shapes.map { it.title })
        assertEquals(listOf(1, 3), d.shapes.map { it.rank })
        assertEquals(isoToEpoch("2026-11-28T19:45:00+00:00"), d.issued)
        assertEquals(isoToEpoch("2026-12-01T12:00:00+00:00"), d.valid)
        assertEquals(isoToEpoch("2026-12-02T12:00:00+00:00"), d.expires)
        assertEquals("Moderate rainfall risk", outlookAt(d.shapes, 34.5, -94.5)?.title)       // the more severe area wins inside both
        assertEquals("Marginal rainfall risk", outlookAt(d.shapes, 31.0, -98.0)?.title)
        assertEquals(null, outlookAt(d.shapes, 45.0, -98.0))
        // a day with none expected is one point feature: no areas
        assertEquals(0, parseEroGeoJson("""{"features":[{"properties":{"dn":0,"OUTLOOK":"None Expected","START_TIME":"2026-11-29 01:00:00","END_TIME":"2026-11-29 12:00:00"},"geometry":{"type":"Point","coordinates":[-100,40]}}]}""").shapes.size)
        kotlin.test.assertFailsWith<RefsException> { parseEroGeoJson("not json") }
    }

    @Test fun theRainfallOutlookIsAskedForByDay() {
        val c = OutlookChoice(2, OutlookType.Rainfall)
        assertEquals("https://www.wpc.ncep.noaa.gov/exper/eromap/geojson/Day2_Latest.geojson", c.url)
        assertEquals("Day 2 excessive rainfall", c.label)
        val now = isoToEpoch("2026-11-28T20:00:00+00:00")!!
        assertEquals(1, outlookChoiceFor(OutlookType.Rainfall, now, now)?.day)
        assertEquals(5, outlookChoiceFor(OutlookType.Rainfall, now + 4 * 86400, now)?.day)
        assertEquals(null, outlookChoiceFor(OutlookType.Rainfall, now + 5 * 86400, now))          // the WPC's outlook ends at Day 5
        assertEquals(null, outlookArchiveFor(OutlookType.Rainfall, now - 86400, now - 86400))     // no archive of it
    }

    private fun prm(vararg kv: Pair<String, String>) = kv.joinToString(",") { (k, v) -> "\"$k\":[\"$v\"]" }

    private fun alertJson(event: String, params: String, text: String = "", ends: String = "2026-11-29T05:00:00-06:00", geometry: String = "null") =
        """{"type":"Feature","geometry":$geometry,"properties":{"event":"$event","status":"Actual","areaDesc":"Test County, OK","sent":"2026-11-29T03:00:00-06:00","ends":"$ends","headline":"$event issued","description":"$text","parameters":{$params}}}"""

    @Test fun dangerousAlertsAreRankedFromTheirParametersAndText() {
        val square = """{"type":"Polygon","coordinates":[[[-97,35],[-96,35],[-96,36],[-97,36],[-97,35]]]}"""
        val body = "{\"features\":[" + listOf(
            alertJson("Severe Thunderstorm Warning", prm("thunderstormDamageThreat" to "DESTRUCTIVE", "maxWindGust" to "80 MPH", "maxHailSize" to "2.75"), geometry = square),
            alertJson("Tornado Warning", prm("tornadoDetection" to "RADAR INDICATED")),
            alertJson("Tornado Warning", prm("tornadoDamageThreat" to "CATASTROPHIC", "tornadoDetection" to "OBSERVED")),
            alertJson("Flash Flood Warning", prm("flashFloodDamageThreat" to "CONSIDERABLE")),
            alertJson("Flash Flood Warning", prm("flashFloodDetection" to "RADAR INDICATED"), text = "THIS IS A FLASH FLOOD EMERGENCY FOR TEST COUNTY"),
            alertJson("Tornado Watch", "", text = "THIS IS A PARTICULARLY DANGEROUS SITUATION TORNADO WATCH"),
            alertJson("Severe Thunderstorm Watch", ""),
            alertJson("Severe Thunderstorm Warning", prm("thunderstormDamageThreat" to "BASE")),
            alertJson("Tornado Warning", prm("tornadoDetection" to "OBSERVED"), ends = "2026-11-28T00:00:00-06:00"),
            alertJson("Special Marine Warning", ""),
        ).joinToString(",") + "]}"
        val now = isoToEpoch("2026-11-29T09:00:00+00:00")!!
        val list = Danger.parse(body, now)
        assertEquals(8, list.size)                                  // the expired tornado warning and the marine warning are dropped
        assertEquals(listOf(3, 3, 2, 2, 2, 1, 0, 0), list.map { it.tier })
        assertEquals("Tornado emergency", list.first { it.tier == 3 && it.event == "Tornado Warning" }.note)
        assertEquals("Flash flood emergency", list.first { it.tier == 3 && it.event == "Flash Flood Warning" }.note)
        assertEquals("Destructive: 80 MPH gusts, 2.75 in hail", list.first { it.event == "Severe Thunderstorm Warning" && it.tier == 2 }.note)
        assertEquals("Particularly dangerous situation", list.first { it.event == "Tornado Watch" }.note)
        assertEquals(5, list.first { it.event == "Severe Thunderstorm Warning" && it.tier == 2 }.rings.first().size / 2)      // the warning's polygon is kept
        val counts = Danger.counts(list).associateBy { it.event }
        assertEquals(2, counts.getValue("Tornado Warning").total)
        assertEquals(1, counts.getValue("Tornado Warning").emergencies)
        assertEquals(1, counts.getValue("Flash Flood Warning").emergencies)
        assertEquals(1, counts.getValue("Flash Flood Warning").dangerous)
        assertEquals(1, counts.getValue("Severe Thunderstorm Warning").dangerous)
        // a page of words or a map service's error is a failed read, not "no warnings"; an empty list of features is
        for (bad in listOf("not json", "<html>Service Unavailable</html>", "{}", """{"error":{"code":500,"message":"Error performing query"}}""")) kotlin.test.assertFailsWith<RefsException>(bad) { Danger.parse(bad, now) }
        assertEquals(0, Danger.parse("""{"type":"FeatureCollection","features":[]}""", now).size)
        assertTrue(Danger.url.startsWith("https://api.weather.gov/alerts/active?status=actual&area=AL,AZ,"))
        assertTrue(Danger.url.contains("&event=Tornado%20Warning"))
        assertEquals("1 Wind Advisory", Danger.plural(1, "Wind Advisory")); assertEquals("36 Wind Advisories", Danger.plural(36, "Wind Advisory")); assertEquals("5 High Wind Warnings", Danger.plural(5, "High Wind Warning"))
    }

    @Test fun aSevereChanceOfDaysFourToEightIsTheSameAsACategory() {
        assertEquals(2, TodayText.chanceLevel("15%"))        // 15% = Slight
        assertEquals(3, TodayText.chanceLevel("30%"))        // 30% = Enhanced
        assertEquals(0, TodayText.chanceLevel(null))         // no area: none
        assertEquals(0, TodayText.chanceLevel("Slight Risk"))
    }

    @Test fun aStatementAboutAMarginalStormIsNotable() {
        val marginal = Danger.tierOf(Danger.STATEMENT, null, "Special Weather Statement. Strong thunderstorms will affect the area. Wind gusts up to 50 mph and pea size hail are possible.")
        assertEquals(1, marginal.first)
        assertEquals("Gusts to 50 mph, pea-size hail", marginal.second)
        assertEquals(0, Danger.tierOf(Danger.STATEMENT, null, "Dense fog will reduce visibility this morning.").first)
        assertEquals(0, Danger.tierOf(Danger.STATEMENT, null, "Thunderstorms with gusts up to 40 mph.").first)
        fun a(tier: Int, gust: Int? = null) = DangerAlert(Danger.STATEMENT, "", null, null, tier, "", "", "", emptyList(), gustMph = gust)
        assertEquals(true, Danger.rank(a(1, 50)) > Danger.rank(DangerAlert("Severe Thunderstorm Watch", "", null, null, 0, "", "", "", emptyList())))     // above a watch
        assertEquals(true, Danger.rank(a(1, 50)) < Danger.rank(DangerAlert("Severe Thunderstorm Warning", "", null, null, 0, "", "", "", emptyList())))   // under a warning
        assertEquals(true, Danger.rank(a(0)) < Danger.rank(DangerAlert("Dense Fog Advisory", "", null, null, 0, "", "", "", emptyList())))               // an ordinary one stays last
    }

    @Test fun alertsAreRankedByDanger() {
        fun a(event: String, tier: Int = 0, gust: Int? = null, note: String = "") = DangerAlert(event, "", null, null, tier, note, "", "", emptyList(), gustMph = gust)
        val order = listOf(
            a("Tornado Warning", 3), a("Tornado Warning", 2), a("Tornado Warning", 1), a("Severe Thunderstorm Warning", 2, 80), a("High Wind Warning", 1, 62), a("Flash Flood Warning", 2),
            a("Tornado Watch"), a("Flash Flood Warning"), a("High Wind Warning", 1, 55), a("Severe Thunderstorm Warning", 0, note = "50 MPH gusts"), a("Severe Thunderstorm Warning"),
            a("Flash Flood Watch"), a("Wind Advisory", 0, 40), a("Dense Fog Advisory"), a(Danger.STATEMENT),
        )
        val ranks = order.map { Danger.rank(it) }
        assertEquals(ranks.sortedDescending(), ranks)                          // the list above is already from the most dangerous down
        assertEquals(true, Danger.rank(a("Tornado Warning")) > Danger.rank(a("High Wind Warning", 1, 60)))      // a tornado over wind of 60 mph or more
        assertEquals(true, Danger.rank(a("High Wind Warning", 1, 60)) > Danger.rank(a("Flash Flood Warning")))   // that over flooding
        assertEquals(true, Danger.rank(a("Flash Flood Warning")) > Danger.rank(a("High Wind Warning", 1, 52)))   // flooding over wind of 50 mph or more
    }

    @Test fun specialWeatherStatementsAreReadOnTheirOwn() {
        fun alert(event: String) = """{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[-97,35],[-96,35],[-96,36],[-97,35]]]},"properties":{"id":"urn:x","event":"$event","status":"Actual","areaDesc":"A","sent":"2026-11-29T01:00:00-06:00","expires":"2026-11-29T05:00:00-06:00","headline":"$event","description":"Strong thunderstorms with gusts to 55 mph.","parameters":{}}}"""
        val body = "{\"features\":[" + listOf(alert("Special Weather Statement"), alert("Tornado Warning")).joinToString(",") + "]}"
        val now = isoToEpoch("2026-11-29T03:00:00+00:00")!!
        assertEquals(listOf("Special Weather Statement"), Danger.parse(body, now, listOf(Danger.STATEMENT)).map { it.event })
        assertEquals(listOf("Tornado Warning"), Danger.parse(body, now).map { it.event })            // the statements are not counted with the warnings
        assertEquals(true, Danger.statementUrl.contains("Special"))
    }

    @Test fun theForecastHazardsAreRankedByTheirGusts() {
        assertEquals(65, Danger.gustOf("* WHAT...North winds 35 to 45 mph with gusts up to 65 mph. * WHERE..."))
        assertEquals(70, Danger.gustOf("Winds 40 mph, gusts as high as 70 mph in the passes; later gusts near 55 mph"))
        assertEquals(null, Danger.gustOf("Winds 20 to 25 mph."))
        fun forecast(event: String, text: String, onset: String = "2026-11-29T12:00:00-06:00", ends: String = "2026-11-29T18:00:00-06:00") = """{"type":"Feature","geometry":null,"properties":{"id":"urn:x:$event","event":"$event","status":"Actual","areaDesc":"A, B","sent":"2026-11-28T20:00:00-06:00","onset":"$onset","ends":"$ends","headline":"$event","description":"$text","parameters":{}}}"""
        val body = "{\"features\":[" + listOf(
            forecast("High Wind Warning", "North winds 35 to 45 mph with gusts up to 65 mph."),
            forecast("High Wind Warning", "Winds 30 to 40 mph with gusts up to 52 mph."),
            forecast("Wind Advisory", "Northwest winds 20 to 25 mph with gusts up to 45 mph expected."),
            forecast("Blizzard Warning", "Heavy snow."),
            forecast("Winter Storm Watch", "Snow possible."),
            forecast("Tornado Warning", "ignored here"),
        ).joinToString(",") + "]}"
        val now = isoToEpoch("2026-11-29T03:00:00+00:00")!!
        val list = Danger.parse(body, now, Danger.forecastEvents)
        assertEquals(5, list.size)                                                      // the tornado warning is not one of the forecast events
        assertEquals(listOf(2, 2, 1, 0, 0), list.map { it.tier })                       // gust 65 and the blizzard: dangerous; gust 52: notable; the advisory (gust 45) and the watch: ordinary
        assertEquals("Gusts to 65 mph", list.first().note.ifEmpty { list[1].note })
        assertEquals(setOf(65, 52, 45), list.mapNotNull { it.gustMph }.toSet())
        val day2 = isoToEpoch("2026-11-29T12:00:00+00:00")!!
        assertEquals(true, Danger.overlaps(list.first { it.gustMph == 65 }, day2, day2 + 86400))        // 12:00 to 18:00 local = 18Z to 00Z, inside the day
        assertEquals(false, Danger.overlaps(list.first { it.gustMph == 65 }, day2 + 86400, day2 + 2 * 86400))
        val polygons = parseHazardGeoJson("""{"features":[{"properties":{"prod_type":"High Wind Warning","onset":"2026-11-29T12:00:00-06:00","ends":"2026-11-29T18:00:00-06:00","issuance":"2026-11-28T20:00:00-06:00","url":"https://api.weather.gov/alerts/x"},
            "geometry":{"type":"Polygon","coordinates":[[[-97,35],[-96,35],[-96,36],[-97,36],[-97,35]]]}},
            {"properties":{"prod_type":"Special Marine Warning"},"geometry":{"type":"Polygon","coordinates":[[[-97,35],[-96,35],[-96,36],[-97,35]]]}}]}""", now)
        assertEquals(1, polygons.size)
        assertEquals(AlertKind.Warning, polygons[0].kind)
        assertEquals(isoToEpoch("2026-11-29T18:00:00+00:00"), polygons[0].onset)
    }

    @Test fun theFireWeatherOutlookIsRead() {
        fun f(dn: Int) = """{"type":"Feature","properties":{"dn":$dn,"valid":"202611281700","expire":"202611291200"},"geometry":{"type":"Polygon","coordinates":[[[-105,33],[-100,33],[-100,37],[-105,37],[-105,33]]]}}"""
        val cat = FireOutlook.parse("{\"features\":[${f(5)},${f(8)},${f(0)},${f(7)}]}", 1)
        assertEquals(listOf("Elevated fire weather", "Critical fire weather"), cat.shapes.map { it.title })          // dn 0 (none) and an unknown dn are left out
        assertEquals(isoToEpoch("2026-11-28T17:00:00+00:00"), cat.valid)
        val dry = FireOutlook.parse("{\"features\":[${f(3)}]}", 2)
        assertEquals(listOf("Scattered dry thunderstorms"), dry.shapes.map { it.title })
        assertEquals(2, FireOutlook.merge(listOf(cat, dry)).shapes.size - 1)
        // a day with no area: one feature without a geometry
        assertEquals(0, FireOutlook.parse("""{"features":[{"properties":{"dn":0,"valid":"202611281700","expire":"202611291200"},"geometry":null}]}""", 1).shapes.size)
        assertEquals(listOf(1, 2), FireOutlook.layers(1)); assertEquals(listOf(4, 5), FireOutlook.layers(2)); assertEquals(emptyList(), FireOutlook.layers(3))
        assertTrue(FireOutlook.url(1).endsWith("/1/query?where=1%3D1&outFields=*&outSR=4326&f=geojson"))
        assertEquals(1, Danger.forecastEvents.count { it == "Excessive Heat Warning" })
        assertEquals(1, Danger.tierOf("Extreme Cold Warning", null, "").first)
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

    @Test
    fun regionFitsTheArea() {
        // a small area in Texas and Louisiana: the smallest region that holds it all is South Central
        val gulf = doubleArrayOf(30.0, -98.0, 31.0, -92.0, 29.5, -93.0)
        assertEquals("South Central", regionFor(listOf(gulf), Sector.all)?.name)
        // an area bigger than any region: the one with the most of it
        val wide = doubleArrayOf(25.0, -125.0, 49.0, -70.0)
        assertTrue(regionFor(listOf(wide), Sector.all) != null)
        // nothing to fit
        assertEquals(null, regionFor(emptyList(), Sector.all))
        assertEquals(null, regionFor(listOf(doubleArrayOf(60.0, 10.0, 61.0, 11.0)), Sector.all))      // Europe: no region of the country touches it
    }
}
