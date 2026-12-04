package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class AlertKeysTest {
    private fun shape(kind: AlertKind, title: String, lat: Double, tag: String? = null) =
        AlertShape(kind, title, AlertTypes.colorOf(title), listOf(doubleArrayOf(lat, -90.0, lat + 1, -90.0, lat + 1, -89.0, lat, -90.0)), null, null, "", tag = tag)

    @Test
    fun eachKindOnceWarningsFirstThenTheFlags() {
        val entries = AlertKeys.entries(
            listOf(
                shape(AlertKind.Watch, "Tornado Watch 12", 33.0), shape(AlertKind.Warning, "Severe Thunderstorm Warning", 33.0, SvrTag.CONSIDERABLE),
                shape(AlertKind.Warning, "Severe Thunderstorm Warning", 34.0), shape(AlertKind.Warning, "Tornado Warning", 33.0),
            ),
        )
        assertEquals(listOf("Tornado Warning", "Severe Thunderstorm Warning", "Tornado Watch", "SVR-CON: considerable severe thunderstorm"), entries.map { it.text })
        assertEquals(SvrTag.colors[SvrTag.CONSIDERABLE], entries.last().dash)
    }

    @Test
    fun onlyWhatIsOnThePicture() {
        val shapes = listOf(shape(AlertKind.Warning, "Tornado Warning", 33.0), shape(AlertKind.Warning, "Flash Flood Warning", 45.0))
        assertEquals(listOf("Tornado Warning"), AlertKeys.entries(shapes, doubleArrayOf(-95.0, 25.0, -80.0, 37.0)).map { it.text })
    }
}
