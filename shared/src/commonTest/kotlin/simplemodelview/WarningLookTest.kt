package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The radar map's warnings: the line is the type, the dashes the flag, and the ones to see first are wide; the archive's warnings carry the same flags as today's. */
class WarningLookTest {
    private val valid = epochOf(2024, 5, 7, 3, 0, 0)
    private fun shape(title: String, tag: String? = null, confirmed: Boolean = false) =
        AlertShape(AlertKind.Warning, title, AlertTypes.colorOf(title), listOf(doubleArrayOf(36.0, -96.0, 37.0, -96.0, 37.0, -95.0, 36.0, -96.0)), null, null, "", tag = tag, confirmed = confirmed)

    @Test fun aTornadoWarningIsAlwaysWideAndPinkSaysHowBad() {
        val radar = shape("Tornado Warning"); val seen = shape("Tornado Warning", confirmed = true)
        val considerable = shape("Tornado Warning", SvrTag.TORNADO_CONSIDERABLE); val emergency = shape("Tornado Warning", SvrTag.TORNADO_EMERGENCY, confirmed = true)
        assertTrue(listOf(radar, seen, considerable, emergency).all { WarningLook.wide(it) })
        assertEquals(listOf(null, WarningLook.PINK, WarningLook.PINK, null), listOf(radar, seen, considerable, emergency).map { WarningLook.dash(it) })
        assertEquals(listOf(0xFF0000, 0xFF0000, 0xFF0000, WarningLook.PINK), listOf(radar, seen, considerable, emergency).map { WarningLook.line(it) })
    }

    @Test fun considerableStormsKeepTheUsualWidth() {
        val svr = "Severe Thunderstorm Warning"
        assertTrue(WarningLook.wide(shape(svr, SvrTag.DESTRUCTIVE)) && WarningLook.wide(shape(svr, SvrTag.TORNADO)))
        assertFalse(WarningLook.wide(shape(svr, SvrTag.CONSIDERABLE)) || WarningLook.wide(shape(svr)))
        assertEquals(SvrTag.colors[SvrTag.CONSIDERABLE], WarningLook.dash(shape(svr, SvrTag.CONSIDERABLE)))
    }

    @Test fun floodsAreWideWhenFlaggedAndNeverDashed() {
        val ffw = "Flash Flood Warning"
        assertEquals(listOf(true, true, false), listOf(SvrTag.FLOOD_EMERGENCY, SvrTag.FLOOD_CONSIDERABLE, null).map { WarningLook.wide(shape(ffw, it)) })
        assertEquals(null, WarningLook.dash(shape(ffw, SvrTag.FLOOD_EMERGENCY))); assertEquals(0x8B0000, WarningLook.line(shape(ffw, SvrTag.FLOOD_EMERGENCY)))
    }

    private fun stood(ph: String, id: Int, tags: String, issue: String = "2024-05-07T02:35:00Z", expire: String = "2024-05-07T03:15:00Z") =
        """{"type":"Feature","properties":{"phenomena":"$ph","significance":"W","wfo":"TSA","eventid":$id,"issue":"$issue","expire_utc":"$expire","product_id":"202405070257-KTSA-WWUS54-SVSTSA",$tags},
            "geometry":{"type":"MultiPolygon","coordinates":[[[[-96,36],[-95,36],[-95,37],[-96,37],[-96,36]]]]}}"""
    private val stoodText = """{"type":"FeatureCollection","features":[
        ${stood("TO", 47, """"tornadotag":"OBSERVED","damagetag":"CONSIDERABLE","is_emergency":false""")},
        ${stood("TO", 48, """"tornadotag":"OBSERVED","damagetag":null,"is_emergency":false""")},
        ${stood("TO", 49, """"tornadotag":"OBSERVED","damagetag":"CATASTROPHIC","is_emergency":true""")},
        ${stood("TO", 50, """"tornadotag":"RADAR INDICATED","damagetag":null,"is_emergency":false""")},
        ${stood("SV", 51, """"tornadotag":"POSSIBLE","damagetag":"CONSIDERABLE","is_emergency":false""")},
        ${stood("SV", 52, """"tornadotag":null,"damagetag":"DESTRUCTIVE","is_emergency":false""")},
        ${stood("FF", 53, """"tornadotag":null,"damagetag":null,"floodtag_damage":"CONSIDERABLE","is_emergency":false""")},
        ${stood("SV", 54, """"tornadotag":null,"damagetag":null,"is_emergency":false""", expire = "2024-05-07T02:50:00Z")}]}"""
    private val issuedText = """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"ph_sig":"TO.W","phenomena":"TO","significance":"W","wfo":"TSA","eventid":47,
        "utc_issue":"2024-05-07T02:35:00Z","utc_expire":"2024-05-07T03:15:00Z","locations":"Osage [OK]","product_id":"x"},"geometry":{"type":"MultiPolygon","coordinates":[[[[-96,36],[-95,36],[-95,37],[-96,36]]]]}}]}"""

    @Test fun theArchivesFlagsAreReadAsTodaysAre() {
        val shapes = AlertArchive.parseInForce(stoodText, valid)
        assertEquals(listOf(SvrTag.TORNADO_CONSIDERABLE, null, SvrTag.TORNADO_EMERGENCY, null, SvrTag.TORNADO, SvrTag.DESTRUCTIVE, SvrTag.FLOOD_CONSIDERABLE), shapes.map { it.tag })     // the last has expired
        assertEquals(listOf(true, true, false), shapes.map { it.confirmed }.let { listOf(it[0], it[1], it[3]) })
    }

    private fun repository(stood: HttpResult, issued: HttpResult) = AlertsRepository(object : Http { override suspend fun get(url: String) = if ("sbw.geojson" in url) stood else issued })
    private fun ok(text: String) = HttpResult(200, text.encodeToByteArray())

    @Test fun aPastFrameHasFlagsAndPlacesAndEitherListDoesAlone() = kotlinx.coroutines.test.runTest {
        val both = repository(ok(stoodText), ok(issuedText)).archived(valid, setOf(AlertKind.Warning))
        assertEquals(7, both.size); assertEquals("Osage [OK]", both.first().summary)
        assertEquals(7, repository(ok(stoodText), HttpResult(500, ByteArray(0))).archived(valid, setOf(AlertKind.Warning)).size)
        assertEquals(listOf("Osage [OK]"), repository(HttpResult(500, ByteArray(0)), ok(issuedText)).archived(valid, setOf(AlertKind.Warning)).map { it.summary })
    }

    @Test fun theKeyNamesWhatThePinkMeans() {
        val entries = AlertKeys.entries(listOf(shape("Tornado Warning", confirmed = true), shape("Tornado Warning", SvrTag.TORNADO_EMERGENCY)))
        assertEquals(listOf("Tornado Warning", "Tornado emergency", "tornado confirmed, or considerable damage threat"), entries.map { it.text })
        assertEquals(WarningLook.PINK, entries[1].colors.single()); assertEquals(WarningLook.PINK, entries[2].dash)
    }
}
