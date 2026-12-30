package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ProbSevere's storms come from the MRMS bucket on AWS, for any day it keeps; NOAA's own server only stands in. */
class StormFilesTest {
    private val storm = """{"features": [{"geometry": {"coordinates": [[[-97.0, 35.0], [-96.8, 35.0], [-96.8, 35.2], [-97.0, 35.0]]]},
        "models": {"probtor": {"PROB": "23"}, "probsevere": {"PROB": "61"}}, "properties": {"MOTION_EAST": "10.0", "MOTION_SOUTH": "0.0"}}]}"""

    /** A server with a file every two minutes from [first] to [last]. */
    private inner class Server(val first: Long, var last: Long, var awsDown: Boolean = false, val noaaDown: Boolean = false) : Http {
        val asked = ArrayList<String>()
        private val day = 86_400L
        private fun key(t: Long) = StormMotionRepository.fileName(t).let { "ProbSevere/${it.substring(16, 24)}/$it" }
        override suspend fun get(url: String): HttpResult {
            asked += url
            val aws = url.startsWith(StormMotionRepository.AWS)
            if (if (aws) awsDown else noaaDown) return HttpResult(503, ByteArray(0))
            if (url.endsWith(".json") && "list-type" !in url) return HttpResult(200, storm.encodeToByteArray())
            val times = (first..last step 120).toList()
            val text = if (aws) {
                val after = url.substringAfter("start-after="); val count = url.substringAfter("max-keys=").substringBefore('&').toInt()
                times.map(::key).filter { it > after }.take(count).joinToString("") { "<Key>$it</Key>" }
            } else times.filter { it > last - day }.joinToString("") { "<a href=\"${StormMotionRepository.fileName(it)}\">x</a>" }
            return HttpResult(200, text.encodeToByteArray())
        }
        fun lists() = asked.count { "list-type" in it }
    }

    private val midnight = epochOf(2026, 12, 30, 0, 0, 0)

    @Test fun aPastDayIsListedOnceAndReadFromAws() = runTest {
        val now = midnight + 40_000
        val server = Server(midnight - 5 * 86_400, now); val repo = StormMotionRepository(server); val files = StormFileList(repo)
        val at = midnight - 3 * 86_400 + 5_000
        assertFalse(files.looked(at))
        for (t in listOf(at, at + 7_200, at + 70_000, at - 4_990)) {
            val found = files.find(t, now)
            assertTrue(found != null && kotlin.math.abs(found - t) <= 60, "$t")
        }
        files.find(at, now + 9_999)
        assertEquals(1, server.lists(), "one listing for the whole day")
        repo.load(files.name(files.nearest(at)!!))
        assertTrue(server.asked.all { it.startsWith(StormMotionRepository.AWS) })
        assertTrue("/ProbSevere/20261227/MRMS_PROBSEVERE_20261227_" in server.asked.last(), server.asked.last())
    }

    @Test fun theNewestScansAreListedAsTheyCome() = runTest {
        var now = midnight + 40_000
        val server = Server(midnight - 86_400, now); val files = StormFileList(StormMotionRepository(server))
        val first = files.find(now, now)!!
        now += 30; server.last += 240
        assertEquals(first, files.find(now + 100, now), "not asked again within a minute")
        now += 240
        assertTrue(files.find(now, now)!! > first)
        assertEquals(2, server.lists())
        assertTrue(StormMotionRepository.fileName(first) in server.asked.last(), "only what came after the newest known")
    }

    @Test fun theLastScanBeforeMidnightServesTheFirstFrameAfterIt() = runTest {
        val server = Server(midnight - 86_400, midnight - 100)
        assertEquals(midnight - 120, StormFileList(StormMotionRepository(server)).find(midnight + 20, midnight + 60))
    }

    @Test fun aTimeWithNoFileIsLookedForAndNotAFailure() = runTest {
        val server = Server(midnight, midnight + 40_000); val files = StormFileList(StormMotionRepository(server))
        val at = midnight - 400 * 86_400L
        assertNull(files.find(at, midnight + 40_000)); assertTrue(files.looked(at))
    }

    @Test fun noaaStandsInWhenAwsDoesNotAnswer() = runTest {
        val now = midnight + 40_000
        val server = Server(midnight - 86_400, now, awsDown = true); val repo = StormMotionRepository(server); val files = StormFileList(repo)
        val found = files.find(now, now)!!
        assertEquals(1, repo.load(files.name(found)).size)
        assertTrue(server.asked.last().startsWith(StormMotionRepository.NOAA))
    }

    @Test fun anOldDayIsAnErrorWhenOnlyNoaaAnswers() = runTest {
        val now = midnight + 40_000
        val files = StormFileList(StormMotionRepository(Server(midnight - 9 * 86_400, now, awsDown = true)))
        assertFailsWith<RefsException> { files.find(midnight - 5 * 86_400, now) }
        assertFalse(files.looked(midnight - 5 * 86_400))
    }

    @Test fun neitherAnsweringIsAnErrorAndTheDayIsAskedAgain() = runTest {
        val now = midnight + 40_000
        val server = Server(midnight, now, awsDown = true, noaaDown = true); val files = StormFileList(StormMotionRepository(server))
        assertFailsWith<RefsException> { files.find(now, now) }
        assertFalse(files.looked(now), "a failure does not pass for a time without storms")
        server.awsDown = false
        assertTrue(files.find(now, now) != null)
    }

    @Test fun theChancesOfOlderFilesAreRead() {
        val s = parseStormTracks(storm).single()
        assertEquals(23, s.probTor); assertEquals(61, s.probSevere); assertNull(s.probHail)
    }
}
