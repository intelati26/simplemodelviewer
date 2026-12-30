package simplemodelview

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The archive's outlines are put where the live feed has them. The pairs are the same corners of the scan of December 30, 2026 10:26Z in the archive and in the feed (longitude, latitude). */
class LightningParallaxTest {
    private val pairs = listOf(
        listOf(-73.023, 19.237) to listOf(-73.027, 19.203), listOf(-69.487, 43.44) to listOf(-69.507, 43.343),
        listOf(-58.212, 42.687) to listOf(-58.273, 42.594), listOf(-115.954, 43.404) to listOf(-115.761, 43.307), listOf(-124.761, 46.136) to listOf(-124.446, 46.029),
    )
    private fun km(lat: Double, lon: Double, to: List<Double>) = hypot((lon - to[0]) * 111 * cos(to[1] * PI / 180), (lat - to[1]) * 111)

    @Test fun cornersLandWhereTheFeedHasThem() {
        for ((archive, feed) in pairs) {
            val at = LightningArchive.underCloud(archive[1], archive[0]); val off = km(at[0], at[1], feed)
            assertTrue(off < (if (feed[0] > -100) 0.5 else 3.0), "$feed is $off km off"); assertTrue(off < km(archive[1], archive[0], feed) / 5)
        }
    }

    @Test fun aScanReadFromTheArchiveIsMoved() = kotlinx.coroutines.test.runTest {
        val start = epochOf(2026, 12, 30, 10, 26, 17)
        val text = """{"features":[{"geometry":{"type":"LineString","coordinates":[[-69.487,43.44],[-69.4,43.5]]},"properties":{"PROBABILITY":"10","RE_PRODUCT_DATE":"20261230","RE_PRODUCT_TIME":"102617"}}]}"""
        val c = LightningArchiveRepository(object : Http { override suspend fun get(url: String) = HttpResult(200, text.encodeToByteArray()) }).scan(start, emptyMap()).contours.single()
        assertEquals(10, c.percent); assertTrue(km(c.points[0], c.points[1], listOf(-69.507, 43.343)) < 0.5)
    }
}
