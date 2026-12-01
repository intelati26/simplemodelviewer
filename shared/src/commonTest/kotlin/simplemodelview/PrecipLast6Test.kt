package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PrecipLast6Test {
    private val run = NbmCycle(2026, 11, 6, 12).epoch

    private fun file(lead: Int) = NbmFile("gfs.20261106/12/atmos/gfs.t12z.pgrb2.0p25.f${lead.toString().padStart(3, '0')}", run, run + lead * 3600L, null, 1, grib = true, field = "gfs", bucketUrl = GfsBucket.URL)

    private val repo = GfsRepository(object : Http {
        override suspend fun get(url: String): HttpResult {
            val key = url.substringAfter("prefix=")
            return HttpResult(200, "<ListBucketResult><Contents><Key>$key</Key><LastModified>2026-11-06T18:00:00.000Z</LastModified><Size>500</Size></Contents></ListBucketResult>".encodeToByteArray())
        }
    }, StubCore)

    /** A run raining 1 unit an hour: its total at hour N is N, and the file's own amount since the last 6-hour mark is N minus that mark. */
    private suspend fun last6(lead: Int): Float = repo.precipitationLast6(file(lead), "gfs") { f, p ->
        val h = f.leadHours
        floatArrayOf(if (p.id == "apcp6_gfs") (h - (if (h % 6 == 0) h - 6 else h - h % 6)).toFloat() else h.toFloat())
    }[0]

    @Test fun alwaysSixHoursOnceThereAreSix() = runTest {
        for (lead in listOf(6, 7, 9, 11, 12, 120, 123, 126)) assertEquals(6f, last6(lead), "hour $lead")
    }

    @Test fun theFirstHoursOfARunGiveWhatThereIs() = runTest {
        assertEquals(3f, last6(3))
    }

    @Test fun theLabel() {
        assertEquals("Precipitation, last 6 h", GfsCatalog.surfaceById("apcp6_gfs")!!.title)
    }
}
