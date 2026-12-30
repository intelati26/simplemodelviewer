package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The outlook maps come from the NWS map server while it is up to date, and the warnings from the NWS alerts list when the map server cannot give them. */
class NwsMapsTest {
    private val now = epochOf(2026, 12, 30, 13, 0, 0)
    private val square = """{"type":"Polygon","coordinates":[[[-100,30],[-90,30],[-90,40],[-100,40],[-100,30]]]}"""
    private val none = """{"type":"FeatureCollection","features":[]}"""

    private class Web(val answer: (String) -> String?) : Http {
        val asked = ArrayList<String>()
        override suspend fun get(url: String): HttpResult { asked += url; return answer(url)?.let { HttpResult(200, it.encodeToByteArray()) } ?: HttpResult(503, ByteArray(0)) }
    }

    /** One area, in the map server's lower case or in SPC's own capitals. */
    private fun area(label: String, dn: Int, issue: String, own: Boolean = false): String {
        val props = """"dn":$dn,"valid":"202612301200","expire":"202612311200","issue":"$issue","label":"$label","label2":"$label area"""".let { if (own) it.replace(Regex("\"(dn|valid|expire|issue|label2?)\":")) { m -> m.value.uppercase() } else it }
        return """{"features":[{"type":"Feature","geometry":$square,"properties":{$props,"stroke":"#005500","fill":"#66A366"}}]}"""
    }
    private fun list(collective: String, at: String) = """{"@graph":[{"@id":"x","wmoCollectiveId":"$collective","issuingOffice":"KWNS","issuanceTime":"$at"}]}"""
    private fun layerOf(url: String, service: String) = if (url.startsWith(service)) url.removePrefix("$service/").substringBefore('/').toInt() else null
    private val category = OutlookChoice(1, OutlookType.Categorical)

    private fun severe(layers: Map<Int, String>, text: String?, own: String? = null) = Web { url ->
        layerOf(url, NwsOutlooks.SPC)?.let { return@Web layers[it] }
        if (url.endsWith("/types/SWO")) text?.let { list("ACUS01", it) } else if ("spc.noaa.gov" in url) own else null
    }

    @Test fun anUpToDateMapComesFromTheNws() = runTest {
        val http = severe(mapOf(1 to area("MRGL", 3, "202612301245")), "2026-12-30T12:52:00+00:00")
        val data = OutlookRepository(http).load(category, now)
        assertEquals("MRGL area", data.shapes.single().title); assertEquals(2, data.shapes.single().rank); assertEquals(epochOf(2026, 12, 30, 12, 45, 0), data.issued)
        assertTrue(http.asked.none { "spc.noaa.gov" in it })
    }

    @Test fun aMapBehindTheNewestTextGivesWayToSpc() = runTest {
        val behind = mapOf(1 to area("MRGL", 3, "202612300545")); val own = area("ENH", 5, "202612301245", own = true)
        assertEquals("ENH area", OutlookRepository(severe(behind, "2026-12-30T12:52:00+00:00", own)).load(category, now).shapes.single().title)
        assertEquals("ENH area", OutlookRepository(severe(behind, null, own)).load(category, now).shapes.single().title, "the texts did not answer: not known to be up to date")
        assertEquals("MRGL area", OutlookRepository(severe(behind, "2026-12-30T12:52:00+00:00")).load(category, now).shapes.single().title, "better than none when SPC does not answer")
    }

    @Test fun yesterdaysMapIsNeverShown() = runTest {
        val late = epochOf(2026, 12, 31, 13, 0, 0)
        assertFailsWith<RefsException> { OutlookRepository(severe(mapOf(1 to area("MRGL", 3, "202612301245")), "2026-12-30T12:52:00+00:00")).load(category, late) }
    }

    @Test fun aHazardWithoutAnAreaTakesItsTimesFromTheCategoricalMap() = runTest {
        val hail = OutlookChoice(1, OutlookType.Hail)
        val quiet = OutlookRepository(severe(mapOf(1 to area("MRGL", 3, "202612301245"), 4 to none, 5 to none), "2026-12-30T12:52:00+00:00")).load(hail, now)
        assertEquals(0, quiet.shapes.size); assertEquals(epochOf(2026, 12, 30, 12, 0, 0), quiet.valid)
        // nothing at all in any layer says nothing: SPC is asked, and its silence is an error
        assertFailsWith<RefsException> { OutlookRepository(severe(mapOf(1 to none, 4 to none, 5 to none), "2026-12-30T12:52:00+00:00")).load(hail, now) }
        // one of the two layers gone
        assertFailsWith<RefsException> { OutlookRepository(severe(mapOf(1 to area("MRGL", 3, "202612301245"), 5 to none), "2026-12-30T12:52:00+00:00")).load(hail, now) }
    }

    @Test fun aHazardsIntensityGroupIsHatchedOverItsChances() = runTest {
        val http = severe(mapOf(2 to area("CIG1", 1, "202612301245"), 3 to area("0.10", 10, "202612301245")), "2026-12-30T12:52:00+00:00")
        val shapes = OutlookRepository(http).load(OutlookChoice(1, OutlookType.Tornado), now).shapes
        assertEquals(listOf(10 to false, 1001 to true), shapes.map { it.rank to it.hatched })
    }

    @Test fun rainForTodayMustCoverNow() = runTest {
        fun rain(name: String, from: String, to: String) = """{"features":[{"geometry":$square,"properties":{"dn":1,"outlook":"$name","issue_time":"2026-12-30 07:41:00","valid_time":"$from - $to"}}]}"""
        val today = OutlookChoice(1, OutlookType.Rainfall)
        val http = Web { url ->
            if (layerOf(url, NwsOutlooks.WPC) == 0) rain("Marginal", "12Z 12/30/26", "12Z 12/31/26")
            else if (url.endsWith("/types/QPF")) list("FOUS30", "2026-12-30T07:43:00+00:00")
            else if ("wpc.ncep.noaa.gov" in url) rain("Marginal", "01Z 12/30/26", "12Z 12/30/26") else null
        }
        assertEquals(epochOf(2026, 12, 30, 12, 0, 0), OutlookRepository(http).load(today, now).valid)
        assertTrue(http.asked.none { "wpc.ncep.noaa.gov" in it })
        assertEquals(epochOf(2026, 12, 30, 1, 0, 0), OutlookRepository(http).load(today, epochOf(2026, 12, 30, 8, 0, 0)).valid, "before 12Z the NWS already has the next day")
    }

    @Test fun theLaterDaysStandInByTheirDate() = runTest {
        fun speck(day: Int) = """{"features":[{"geometry":$square,"properties":{"dn":0,"valid":null,"label":null,"idp_source":"day${day}otlk_20261229_2130_prob"}}]}"""
        val http = Web { url -> layerOf(url, NwsOutlooks.SPC)?.let { speck(it - 17) } }
        val data = OutlookRepository(http).load(OutlookChoice(4, OutlookType.Probability), now)
        assertEquals(epochOf(2027, 1, 2, 12, 0, 0), data.valid, "yesterday's Day 5"); assertEquals(0, data.shapes.size); assertNull(data.note)
        assertFailsWith<RefsException> { OutlookRepository(http).load(OutlookChoice(8, OutlookType.Probability), now) }
    }

    // ---- warnings ----

    private fun alert(event: String, id: String, outline: Boolean, more: String = "") = """{"geometry":${if (outline) square else "null"},"properties":{"id":"$id","event":"$event","status":"Actual",""" +
        """"sent":"2026-12-30T12:30:00+00:00","expires":"2026-12-30T13:30:00+00:00","parameters":{$more}}}"""
    private fun features(vararg f: String) = """{"features":[${f.joinToString(",")}]}"""
    private fun alerts(list: String?, watches: String? = null) =
        Web { url -> if ("watch_warn_adv" in url) null else if (url.startsWith("https://api.weather.gov/alerts/active")) list else if ("spc_watch_outline" in url) watches else null }

    @Test fun theAlertsListStandsInForTheMapService() = runTest {
        val list = features(alert("Tornado Warning", "urn:1", true, "\"tornadoDamageThreat\":[\"CONSIDERABLE\"]"), alert("Flood Advisory", "urn:2", true))
        val missing = ArrayList<String>()
        val shapes = AlertsRepository(alerts(list), LastAlerts()).warningsAndWatches(now) { missing += it }
        assertEquals(listOf("Tornado Warning", "Flood Advisory"), shapes.map { it.title }); assertEquals(SvrTag.TORNADO_CONSIDERABLE, shapes[0].tag)
        assertEquals("https://api.weather.gov/alerts/urn:1", shapes[0].detailUrl); assertEquals(epochOf(2026, 12, 30, 13, 30, 0), shapes[0].expires)
        assertEquals(emptyList(), missing)
    }

    @Test fun theAlertsListStandsInWhenTheMapServiceAnswersWithNothing() = runTest {
        val list = features(alert("Tornado Warning", "urn:1", true)); val last = LastAlerts()
        var up = true
        val http = Web { url -> if ("watch_warn_adv" in url) none else if (up) list else null }
        assertEquals(listOf("Tornado Warning"), AlertsRepository(http, last).warningsAndWatches(now).map { it.title })
        // the list gone as well: an error, not a clear map
        up = false
        assertFailsWith<RefsException> { AlertsRepository(http, last).warningsAndWatches(now) }
    }

    @Test fun whatHasNoOutlineInTheListIsNamed() = runTest {
        val list = features(alert("Tornado Watch", "urn:1", false), alert("Special Weather Statement", "urn:2", false), alert("Flood Warning", "urn:3", true))
        val missing = ArrayList<String>()
        assertEquals(listOf("Flood Warning"), AlertsRepository(alerts(list), LastAlerts()).warningsAndWatches(now) { missing += it }.map { it.title })
        assertEquals(setOf("Tornado Watch", "Special Weather Statement"), missing.toSet())
    }

    @Test fun neitherAnsweringIsAnErrorAndAnEmptyListIsNoAnswer() = runTest {
        assertFailsWith<RefsException> { AlertsRepository(alerts(null), LastAlerts()).warningsAndWatches(now) }
        assertFailsWith<RefsException> { AlertsRepository(alerts(none), LastAlerts()).warningsAndWatches(now) }
    }
}
