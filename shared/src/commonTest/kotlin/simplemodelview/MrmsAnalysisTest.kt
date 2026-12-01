package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MrmsAnalysisTest {
    @Test fun everyAnalysisFieldIsARadarPageProduct() {
        val products = MrmsCatalog.all.filter { it.analysisId != null }
        assertEquals(AnalysisCatalog.all.map { it.id }, products.map { it.analysisId })
        assertTrue(products.all { it.group == MrmsCatalog.ANALYSIS && it.cadenceMinutes == 15 })
        assertEquals(Quantity.Temperature, MrmsCatalog.byId("ANL_t2m_anl")!!.quantity)
        assertEquals(Quantity.None, MrmsCatalog.byId("ANL_vis_anl")!!.quantity)
    }

    @Test fun itsFilesAreTheQuarterHoursUpToTheNewestAnalysis() = runTest {
        val newest = NbmCycle(2026, 12, 1, 6).epoch
        val http = object : Http {                                           // only the 06:00 analysis and before are posted
            override suspend fun get(url: String) = HttpResult(if (url.contains("t0600z")) 200 else 404, ByteArray(0))
        }
        val repo = MrmsRepository(http, StubCore, AnalysisRepository(http, StubCore))
        val files = repo.listFiles(MrmsCatalog.byId("ANL_vis_anl")!!, newest + 20 * 60)
        assertEquals(newest, files.last().validTime)
        assertTrue(files.size == 12 && files.zipWithNext().all { (a, b) -> b.validTime - a.validTime == 900L })
        repo.prefetch(files.last())                                          // nothing to download ahead, and no error
    }

    @Test fun aWindowAroundAPickedTimeUsesQuarterHoursOnlyWhereTheRapidUpdateExists() = runTest {
        val http = object : Http { override suspend fun get(url: String) = HttpResult(404, ByteArray(0)) }
        val repo = MrmsRepository(http, StubCore, AnalysisRepository(http, StubCore))
        val field = MrmsCatalog.byId("ANL_vis_anl")!!
        val day = NbmCycle(2024, 6, 1, 0).epoch                                // long past: nothing is posted-or-not to look up
        val rapid = repo.listWindow(field, day + 3600 - 450, day + 2 * 3600 + 450, day + 90 * 86400L)
        assertEquals(listOf(0L, 900L, 1800L, 2700L, 3600L).map { day + 3600 + it }, rapid.map { it.validTime })
        val before = NbmCycle(2016, 6, 1, 0).epoch                             // before 2017-12-13: whole hours only
        val hourly = repo.listWindow(field, before + 1800, before + 3 * 3600 + 100, before + 90 * 86400L)
        assertEquals(listOf(1L, 2L, 3L).map { before + it * 3600 }, hourly.map { it.validTime })
        val first = repo.listWindow(field, AnalysisBuckets.FIRST_RTMA - 5 * 3600, AnalysisBuckets.FIRST_RTMA + 3600, AnalysisBuckets.FIRST_RTMA + 90 * 86400L)
        assertTrue(first.all { it.validTime >= AnalysisBuckets.FIRST_RTMA })   // nothing earlier than the archive
    }

    @Test fun theStepsOfThePickerAreTheOnesTheCadenceDivides() {
        assertEquals(listOf(2, 4, 10, 30, 60, 360, 1440), timeSteps(2))
        assertEquals(listOf(15, 30, 60, 360, 1440), timeSteps(15))
        assertEquals(listOf(10, 15, 30, 60, 360, 1440), timeSteps(5).filter { it != 5 })
        assertEquals(listOf(60, 360, 1440), timeSteps(60))
    }

    @Test fun aMissingAnalysisIsReplacedByTheClosestPostedOne() = runTest {
        val posted = NbmCycle(2024, 6, 1, 6).epoch
        val have = setOf(posted, posted + 1800).map { AnalysisBuckets.urls(AnalysisSource.RU, it).first() + ".idx" }.toSet()
        val http = object : Http { override suspend fun get(url: String) = HttpResult(if (url in have) 200 else 404, ByteArray(0)) }
        val repo = MrmsRepository(http, StubCore, AnalysisRepository(http, StubCore))
        val now = posted + 90 * 86400L
        assertEquals(posted, repo.closestAnalysis(posted, now))                    // there: itself
        assertEquals(posted, repo.closestAnalysis(posted + 900, now))              // a quarter hour from two: the earlier
        assertEquals(posted + 1800, repo.closestAnalysis(posted + 1800 + 900 + 900, now))
        assertEquals(null, repo.closestAnalysis(posted + 20 * 3600L, now))          // nothing within two hours
    }
}
