package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MrmsHistoryTest {
    private val product = MrmsCatalog.byId("MergedReflectivityQCComposite_00.50")!!
    private val day = NbmCycle(2026, 11, 1, 0).epoch

    /** A bucket holding a scan 40 seconds after every even minute: the listing answers from `start-after`, `max-keys` names. */
    private fun bucket(listings: MutableList<String>) = object : Http {
        override suspend fun get(url: String): HttpResult {
            listings += url
            val after = mrmsValidTime(url.substringAfter("start-after="))!!
            val count = url.substringAfter("max-keys=").substringBefore("&").toInt()
            val first = (after - 40) / 120 * 120 + 40 + 120
            val body = (0 until count).joinToString("") { k ->
                val c = civilFromEpoch(first + k * 120L)
                fun two(n: Int) = n.toString().padStart(2, '0')
                "<Contents><Key>CONUS/${product.directory}/x/MRMS_${product.directory}_${c[0]}${two(c[1])}${two(c[2])}-${two(c[3])}${two(c[4])}${two(c[5])}.grib2.gz</Key><Size>1</Size></Contents>"
            }
            return HttpResult(200, "<ListBucketResult>$body</ListBucketResult>".encodeToByteArray())
        }
    }

    @Test fun theNearestScanComesFromOneSmallListing() = runTest {
        val seen = ArrayList<String>()
        val file = MrmsRepository(bucket(seen), StubCore).fileNear(product, day + 3600, 600)!!
        assertTrue(kotlin.math.abs(file.validTime - (day + 3600)) <= 60)
        assertEquals(1, seen.size)
    }

    @Test fun historyIsOneFrameAnHourThinnedToTheLimit() = runTest {
        val seen = ArrayList<String>()
        val repo = MrmsRepository(bucket(seen), StubCore)
        val dayOfFrames = repo.listHistory(product, day, day + 23 * 3600, day + 90 * 86400L)
        assertEquals(24, dayOfFrames.size)
        val month = repo.listHistory(product, day, day + 30 * 86400L - 3600, day + 90 * 86400L)
        assertEquals(240, month.size)
        assertEquals(3 * 3600L, (month[1].validTime - month[0].validTime + 60) / 3600 * 3600)
    }

    @Test fun anAnalysisFieldNeedsNoListing() = runTest {
        val seen = ArrayList<String>()
        val repo = MrmsRepository(bucket(seen), StubCore)
        val analysis = MrmsCatalog.byId("ANL_vis_anl")!!
        assertEquals(24, repo.listHistory(analysis, day, day + 23 * 3600, day + 90 * 86400L).size)
        assertNull(repo.fileNear(analysis, day + 450 + 3600, 100))
        assertTrue(seen.isEmpty())
    }

    @Test fun aWindowIsEveryScanBetweenTwoTimes() = runTest {
        val seen = ArrayList<String>()
        val repo = MrmsRepository(bucket(seen), StubCore)
        val files = repo.listWindow(product, day + 3600, day + 3600 + 20 * 120, day + 90 * 86400L)
        assertTrue(files.size in 20..22 && files.zipWithNext().all { (a, b) -> b.validTime - a.validTime == 120L })
        assertTrue(files.first().validTime >= day + 3600 - 120 && files.last().validTime <= day + 3600 + 20 * 120)
        assertEquals(1, seen.size)
    }
}
