package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** LightningCast of a past date: the right scan, never another day's. */
class LightningArchiveTest {
    private val scan = epochOf(2026, 12, 25, 18, 1, 17)
    private fun answer(date: String, time: String) = """{"type":"FeatureCollection","features":[
        {"type":"Feature","geometry":{"type":"LineString","coordinates":[[-61.7,17.0],[-61.8,17.1],[-61.9,17.2]]},"properties":{"PROBABILITY":"10","RE_PRODUCT_DATE":"$date","RE_PRODUCT_TIME":"$time"}},
        {"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[-66.0,48.9],[-66.1,48.8],[-66.2,48.9],[-66.0,48.9]]]},"properties":{"PROBABILITY":"70","RE_PRODUCT_DATE":"$date","RE_PRODUCT_TIME":"$time"}}]}"""

    @Test fun theListGivesTheScanThatHadBegun() {
        val times = LightningArchive.parseTimes("""{"PLTGGOESEastRadC":["20261225.175617","20261225.180117","20261225.190117","bad"]}""")
        assertEquals(listOf(scan - 300, scan, scan + 3600), times)
        assertEquals(scan, LightningArchive.scanFor(times, scan)); assertEquals(scan, LightningArchive.scanFor(times, scan + 200)); assertEquals(scan - 300, LightningArchive.scanFor(times, scan - 1))
        assertNull(LightningArchive.scanFor(times, scan + 1800), "a gap is not filled with an older scan")
        assertNull(LightningArchive.scanFor(times, epochOf(2024, 5, 7, 2, 40, 0))); assertNull(LightningArchive.scanFor(emptyList(), scan))
    }

    @Test fun theAddressNamesTheScanWithAnUnderline() = assertTrue(LightningArchive.shapesUrl(scan).endsWith("PLTGGOESEastRadC_20261225_180117"))

    @Test fun linesAndRingsAreReadWithTheirChance() {
        val f = LightningArchive.parse(answer("20261225", "180117"), scan, mapOf(10 to 0x123456))
        assertEquals(scan, f.start); assertEquals(listOf(10, 70), f.contours.map { it.percent })
        assertEquals(listOf(0x123456, LightningArchive.colors[70]), f.contours.map { it.color })
        assertEquals(listOf(17.0, -61.7, 17.1, -61.8), f.contours[0].points.take(4))
    }

    @Test fun anotherScansAnswerIsAnError() { assertTrue(runCatching { LightningArchive.parse(answer("20261230", "101117"), scan) }.isFailure) }
}
