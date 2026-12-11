package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AlertGroupsTest {
    private fun item(event: String, tier: Int = 0, kind: AlertGroups.Kind = AlertGroups.Kind.Alert, note: String = "", area: String = "") =
        AlertGroups.Item(DangerAlert(event, area, null, null, tier, note, "", "", emptyList()), kind)

    @Test fun groupsByHazardWithSeverityInside() {
        val items = listOf(item("Flash Flood Warning"), item("Tornado Watch"), item("Tornado Warning"), item("Tornado Warning", tier = 3),
            item("MD 12", kind = AlertGroups.Kind.Discussion, note = "Severe potential"), item("Severe Thunderstorm Warning"))
        val groups = AlertGroups.group(items, AlertGroups.By.Hazard) { null }
        assertEquals(listOf("Tornado", "Severe thunderstorm", "Flooding"), groups.map { it.title }.sortedBy { listOf("Tornado", "Severe thunderstorm", "Flooding").indexOf(it) })
        assertEquals("Tornado", groups.first().title)
        assertEquals(listOf(true, false, false), groups.map { it.open })
        assertEquals(listOf(3, 0, 0), groups.first().items.map { it.alert.tier })
        assertEquals("2 warnings, 1 watch", groups.first().counts)
        assertEquals("1 warning, 1 discussion", groups.first { it.title == "Severe thunderstorm" }.counts)
    }

    @Test fun severeWarningsSortByTag() {
        val svr = "Severe Thunderstorm Warning"
        val items = listOf(item(svr, note = "70 MPH gusts"), item(svr, tier = 1, note = "Considerable"), item(svr, note = Danger.TORNADO_POSSIBLE), item(svr, tier = 2, note = "Destructive"))
        val group = AlertGroups.group(items, AlertGroups.By.Hazard) { null }.single()
        assertEquals(listOf("Destructive", Danger.TORNADO_POSSIBLE, "Considerable", "70 MPH gusts"), group.items.map { it.alert.note })
        assertEquals(true, group.open)
        val (tier, note) = Danger.tierOf(svr, kotlinx.serialization.json.Json.parseToJsonElement("""{"tornadoDetection":["POSSIBLE"]}""") as kotlinx.serialization.json.JsonObject, "")
        assertEquals(0 to Danger.TORNADO_POSSIBLE, tier to note)
    }

    @Test fun outlinesTakeTheFlagOfTheirAlert() {
        val alert = DangerAlert("Severe Thunderstorm Warning", "", null, null, 0, Danger.TORNADO_POSSIBLE, "", "", emptyList(), id = "urn:oid:1")
        val shape = AlertShape(AlertKind.Warning, "Severe Thunderstorm Warning", 0xFFA500, emptyList(), null, null, "", "https://api.weather.gov/alerts/urn:oid:1")
        assertEquals(SvrTag.TORNADO, SvrTag.apply(listOf(shape), listOf(alert)).single().tag)
        assertEquals(null, SvrTag.apply(listOf(shape), emptyList()).single().tag)
    }

    @Test fun discussionsStandBelowTaggedWarningsAndAboveTheRest() {
        val items = listOf(item("Tornado Watch"), item("Tornado Warning"), item("MD 12", kind = AlertGroups.Kind.Discussion, note = "Tornado potential"), item("Tornado Warning", tier = 2))
        val group = AlertGroups.group(items, AlertGroups.By.Hazard) { null }.single()
        assertEquals(listOf("Tornado Warning", "MD 12", "Tornado Warning", "Tornado Watch"), group.items.map { it.alert.event })
        assertEquals("2 warnings, 1 watch, 1 discussion", group.counts)
    }

    @Test fun groupsByRegion() {
        val groups = AlertGroups.group(listOf(item("Tornado Watch", area = "a"), item("Flood Warning", area = "b"), item("Flood Warning")), AlertGroups.By.Region) { it.area.ifEmpty { null } }
        assertEquals(setOf("a", "b", AlertGroups.NO_AREA), groups.map { it.title }.toSet())
        assertEquals("a", groups.last().title)          // a watch stands below warnings
    }

    @Test
    fun dustAndFloodAreDrawnAndFiltered() {
        assertEquals(AlertKind.Warning, AlertTypes.kindOf("Dust Storm Warning"))
        assertEquals(AlertKind.Warning, AlertTypes.kindOf("Flood Advisory"))
        // every chip stands for drawn types, and the floods start left out
        for ((_, types) in AlertTypes.filterChips) for (t in types) assertTrue(t in AlertTypes.warnings, t)
        assertTrue(AlertTypes.warnings.keys.all { t -> AlertTypes.filterChips.any { t in it.second } })
        assertEquals(setOf("Flood Warning", "Flood Advisory"), AlertTypes.hiddenByDefault)
        // floods and dust advisories go under the storm warnings
        val shape = { t: String -> AlertShape(AlertKind.Warning, t, 0, emptyList(), null, null, "") }
        assertEquals(listOf("Flood Warning", "Tornado Warning"), AlertTypes.drawOrder(listOf(shape("Tornado Warning"), shape("Flood Warning"))).map { it.title })
    }
}
