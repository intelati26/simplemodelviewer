package simplemodelview

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A station's last day: the Aviation Weather Center first, Iowa State only when it does not answer. */
class StationReportsTest {
    private val awc = """[{"icaoId": "KOKC", "obsTime": 1794999120, "temp": 5, "dewp": 1.7, "wdir": 160, "wspd": 7, "rawOb": "METAR KOKC 181052Z 16007KT", "lat": 35.3843, "lon": -97.6003}]"""
    private val iem = "station,valid,tmpf,dwpf,sknt,drct,gust,metar\n" +
        "OKC,2026-11-18 10:50,M,M,8.00,160.00,M,KOKC 181050Z AUTO 16008KT\n" +
        "OKC,2026-11-18 10:52,41.00,35.60,7.00,160.00,18.00,KOKC 181052Z 16007G18KT 05/02\n"
    private val now = epochOf(2026, 11, 18, 11, 0, 0)

    /** Null: no connection. */
    private class TwoHttp(val awc: HttpResult?, val iem: HttpResult?) : Http {
        val asked = ArrayList<String>()
        override suspend fun get(url: String): HttpResult {
            asked += url
            return (if ("aviationweather.gov" in url) awc else iem) ?: throw RefsException("no answer")
        }
    }

    private fun ok(text: String) = HttpResult(200, text.encodeToByteArray())

    @Test fun iowaStateIsNotAskedWhenTheAviationWeatherCenterAnswers() = runTest {
        for (answer in listOf(awc, "[]")) {
            val http = TwoHttp(ok(answer), ok(iem))
            val list = MetarRepository(http) { it }.history("KOKC", 24, now)
            assertEquals(if (answer == "[]") 0 else 1, list.size)
            assertTrue(list.none { it.fromIem })
            assertTrue("aviationweather.gov" in http.asked.single())
        }
    }

    @Test fun iowaStateStandsInWithTheSameReports() = runTest {
        for (down in listOf(null, HttpResult(503, ByteArray(0)))) {
            val report = MetarRepository(TwoHttp(down, ok(iem))) { it }.history("KOKC", 24, now).single()
            assertTrue(report.fromIem)
            assertEquals(epochOf(2026, 11, 18, 10, 52, 0), report.time)
            assertEquals(5.0, report.tempC!!, 0.01); assertEquals(2.0, report.dewC!!, 0.01)
            assertEquals(7, report.windKt); assertEquals(18, report.gustKt); assertEquals(160, report.windDir)
            assertEquals("KOKC 181052Z 16007G18KT 05/02", report.raw)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aSilentServerIsNotWaitedForLong() = runTest {
        val http = object : Http {
            override suspend fun get(url: String): HttpResult {
                if ("aviationweather.gov" in url) kotlinx.coroutines.delay(60_000)
                return ok(iem)
            }
        }
        assertTrue(MetarRepository(http) { it }.history("KOKC", 24, now).single().fromIem)
        assertEquals(MetarRepository.AWC_WAIT_MS, currentTime)
    }

    @Test fun itsReportsAreNotPutOnTheMap() = runTest {
        val repo = MetarRepository(TwoHttp(null, ok(iem))) { it }
        repo.history("KOKC", 24, now)
        assertEquals(emptyList(), repo.at(now, -180.0, -90.0, 180.0, 90.0))
    }

    @Test fun noAnswerFromEitherIsAnError() = runTest {
        for (refused in listOf(null, ok("Too many requests from your IP address, slow down."), HttpResult(429, ByteArray(0)))) {
            assertFailsWith<RefsException> { MetarRepository(TwoHttp(null, refused)) { it }.history("KOKC", 24, now) }
        }
    }

    @Test fun thePageOfAStation() {
        assertEquals("https://www.weather.gov/wrh/timeseries?site=KOKC", MetarFeed.stationPage("KOKC"))
        assertTrue(MetarFeed.stationPage("PANC") != null)
        assertEquals(null, MetarFeed.stationPage("CYYZ")); assertEquals(null, MetarFeed.stationPage("EGLL"))
    }
}
