package simplemodelview

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The fields of an AIFS wind picture come a few at a time, each its own, with the hour's index read once. */
class AifsDownloadTest {
    private val wanted = listOf(GfsMessage("HGT", "500 mb")) + listOf(850, 700, 500).flatMap { listOf(GfsMessage("UGRD", "$it mb"), GfsMessage("VGRD", "$it mb")) } + GfsMessage("DPT", "2 m above ground")
    private val names = listOf("gh" to "500", "u" to "850", "v" to "850", "u" to "700", "v" to "700", "u" to "500", "v" to "500", "2d" to null)
    private val file = NbmFile("aifs/0/6", 0L, 6 * 3600L, null, 0L, field = "gfs", bucketUrl = "")

    private class Server(val names: List<Pair<String, String?>>, val broken: Long = -1) : Http {
        var indexes = 0; var ranges = 0; var now = 0; var most = 0
        override suspend fun get(url: String): HttpResult {
            indexes++
            return HttpResult(200, names.withIndex().joinToString("\n") { (i, n) ->
                "{\"param\": \"${n.first}\", " + (n.second?.let { "\"levelist\": \"$it\", " } ?: "") + "\"_offset\": ${i * 10}, \"_length\": ${i + 1}}"
            }.encodeToByteArray())
        }
        override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult {
            ranges++; now++; most = maxOf(most, now); delay(100); now--
            return if (first == broken) HttpResult(503, ByteArray(0)) else HttpResult(206, ByteArray((lastInclusive - first + 1).toInt()))
        }
    }

    /** Gives a field whose one value is the length of its message, which names it. */
    private object LengthCore : Core by StubCore { override fun decodeGrib(message: ByteArray) = GridField(Grid(1, 1, 1), floatArrayOf(message.size.toFloat())) }

    @Test fun everyFieldIsItsOwnAndSeveralComeAtOnce() = runTest {
        val server = Server(names)
        val got = AifsSource(server, LengthCore).messages(file, wanted)
        assertEquals(wanted.map { it.key }.toSet(), got.keys)
        for ((i, m) in wanted.withIndex()) assertEquals((i + 1).toFloat(), got.getValue(m.key).values[0], m.key)
        assertEquals(1, server.indexes); assertEquals(8, server.ranges)
        assertTrue(server.most in 2..4, "${server.most} at once")
    }

    @Test fun whatIsKeptIsNotDownloadedAgain() = runTest {
        val server = Server(names); val source = AifsSource(server, LengthCore)
        source.messages(file, wanted.take(3)); source.messages(file, wanted)
        assertEquals(8, server.ranges)
    }

    @Test fun oneFieldThatDoesNotComeFailsTheWhole() = runTest {
        assertFailsWith<RefsException> { AifsSource(Server(names, broken = 40), LengthCore).messages(file, wanted) }
    }
}
