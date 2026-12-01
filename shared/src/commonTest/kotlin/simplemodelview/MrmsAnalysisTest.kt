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
}
