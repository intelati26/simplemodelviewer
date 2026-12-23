package simplemodelview

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SharedHttpTest {
    /** Answers with the [statuses] in turn (the last one from then on), each after a second. */
    private class Server(private vararg val statuses: Int) : Http {
        var asked = 0
        var ended = 0
        override suspend fun get(url: String): HttpResult {
            val status = statuses[minOf(asked++, statuses.size - 1)]
            delay(1000)
            ended++
            return HttpResult(status, url.encodeToByteArray())
        }
        override suspend fun getRange(url: String, first: Long, lastInclusive: Long) = get("$url $first $lastInclusive")
    }

    private fun TestScope.shared(server: Http) = SharedHttp(server, CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))

    @Test fun theSameRequestAtOnceIsOneDownload() = runTest {
        val server = Server(200)
        val http = shared(server)
        val both = listOf(async { http.getRange("a", 0, 9) }, async { delay(500); http.getRange("a", 0, 9) })
        both.forEach { assertEquals("a 0 9", it.await().body.decodeToString()) }
        assertEquals(1, server.asked)
        http.getRange("a", 0, 9)          // (over: asked again)
        listOf(async { http.getRange("a", 0, 5) }, async { http.getRange("a", 0, 6) }).forEach { it.await() }   // (other parts of the file are other requests)
        assertEquals(4, server.asked)
    }

    @Test fun whatNobodyWaitsForIsStopped() = runTest {
        val server = object : Http {
            var ended = 0
            override suspend fun get(url: String): HttpResult { delay(10_000); ended++; return HttpResult(200, ByteArray(0)) }
        }
        val http = shared(server)
        val job = launch { http.get("a") }
        advanceTimeBy(100)
        job.cancel()
        advanceUntilIdle()
        assertEquals(0, server.ended)
        assertEquals(200, http.get("a").status)
    }

    @Test fun aPreloadGivenUpForTheSameFrameIsKept() = runTest {
        val server = Server(200)
        val http = shared(server)
        val preload = launch { http.get("a") }
        advanceTimeBy(600)
        preload.cancel()
        advanceTimeBy(200)
        assertEquals(200, http.get("a").status)
        advanceUntilIdle()
        assertEquals(1, server.asked)
        assertEquals(1, server.ended)
    }

    @Test fun oneOfTwoLeavingDoesNotStopTheOther() = runTest {
        val server = object : Http {
            override suspend fun get(url: String): HttpResult { delay(10_000); return HttpResult(200, ByteArray(0)) }
        }
        val http = shared(server)
        val stays = async { http.get("a") }
        val leaves = launch { http.get("a") }
        advanceTimeBy(100)
        leaves.cancel()
        assertEquals(200, stays.await().status)
    }

    @Test fun aFailureThatMayPassIsTriedAgain() = runTest {
        for ((statuses, answer, asked) in listOf(
            Triple(intArrayOf(503, 200), 200, 2), Triple(intArrayOf(503), 503, 3), Triple(intArrayOf(0, 200), 200, 2), Triple(intArrayOf(0), 0, 2),
            Triple(intArrayOf(404), 404, 1), Triple(intArrayOf(403), 403, 1), Triple(intArrayOf(206), 206, 1))) {
            val server = Server(*statuses)
            assertEquals(answer, shared(server).get("a").status)
            assertEquals(asked, server.asked)
        }
    }
}
