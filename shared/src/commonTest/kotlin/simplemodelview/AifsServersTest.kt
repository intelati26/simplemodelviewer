package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

/** A server that turns requests away is asked once, then left for last until it has had its rest. */
class AifsServersTest {
    private val fields = listOf("gh" to "HGT", "u" to "UGRD", "v" to "VGRD")
    private val first = AifsOpenData.bases[0]
    private fun hour(lead: Int) = NbmFile("aifs/0/$lead", 0L, lead * 3600L, null, 0L, field = "gfs", bucketUrl = "")
    private val wanted = fields.map { GfsMessage(it.second, "500 mb") }

    /** Answers with [status] at the servers in [down]: the index too, or the fields only. */
    private inner class Servers(var down: Set<String>, val status: Int = 503, val indexToo: Boolean = true) : Http {
        val asked = ArrayList<String>()
        private fun at(url: String) = AifsOpenData.bases.first { url.startsWith(it) }.also { asked += it }
        override suspend fun get(url: String): HttpResult =
            if (at(url) in down && indexToo) HttpResult(status, ByteArray(0))
            else HttpResult(200, fields.withIndex().joinToString("\n") { (i, f) -> "{\"param\": \"${f.first}\", \"levelist\": \"500\", \"_offset\": ${i * 10}, \"_length\": 5}" }.encodeToByteArray())
        override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult =
            if (at(url) in down) HttpResult(status, ByteArray(0)) else HttpResult(206, ByteArray(5))
    }

    private object OneCell : Core by StubCore { override fun decodeGrib(message: ByteArray) = GridField(Grid(1, 1, 1), floatArrayOf(1f)) }

    @Test fun aBusyServerIsAskedOnceForAllTheFieldsAndHours() = runTest {
        for (indexToo in listOf(true, false)) for (status in listOf(503, 429, 0)) {
            val http = Servers(setOf(first), status, indexToo); val source = AifsSource(http, OneCell, clock = TestTimeSource())
            assertEquals(3, source.messages(hour(6), wanted).size)
            source.messages(hour(12), wanted)
            assertEquals(if (indexToo) 1 else 2, http.asked.count { it == first }, "index too: $indexToo, HTTP $status")
        }
    }

    @Test fun afterItsRestItIsAskedFirstAgain() = runTest {
        val clock = TestTimeSource()
        val http = Servers(setOf(first)); val source = AifsSource(http, OneCell, clock = clock)
        source.messages(hour(6), wanted)
        http.down = emptySet(); http.asked.clear()
        clock += 4.minutes; source.messages(hour(12), wanted)
        assertEquals(0, http.asked.count { it == first })
        clock += 2.minutes; http.asked.clear(); source.messages(hour(18), wanted)
        assertEquals(setOf(first), http.asked.toSet())
    }

    @Test fun aRestingServerIsStillAskedWhenTheOthersFail() = runTest {
        val http = Servers(setOf(first)); val source = AifsSource(http, OneCell, clock = TestTimeSource())
        source.messages(hour(6), wanted)
        http.down = AifsOpenData.bases.toSet() - first
        assertEquals(3, source.messages(hour(12), wanted).size)
    }

    @Test fun aFileThatIsNotThereYetDoesNotRestTheServer() = runTest {
        val http = Servers(setOf(first), status = 404); val source = AifsSource(http, OneCell, clock = TestTimeSource())
        source.messages(hour(6), wanted)
        http.down = emptySet(); http.asked.clear()
        source.messages(hour(12), wanted)
        assertEquals(setOf(first), http.asked.toSet())
    }
}
