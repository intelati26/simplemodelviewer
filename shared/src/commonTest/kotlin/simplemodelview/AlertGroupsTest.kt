package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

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

    @Test fun groupsByRegion() {
        val groups = AlertGroups.group(listOf(item("Tornado Watch", area = "a"), item("Flood Warning", area = "b"), item("Flood Warning")), AlertGroups.By.Region) { it.area.ifEmpty { null } }
        assertEquals(setOf("a", "b", AlertGroups.NO_AREA), groups.map { it.title }.toSet())
        assertEquals("a", groups.last().title)          // a watch stands below warnings
    }
}
