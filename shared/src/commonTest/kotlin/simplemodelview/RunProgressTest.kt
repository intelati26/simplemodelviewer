package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunProgressTest {
    private val now12 = Cycle(2026, 10, 1, 12)
    private val before = Cycle(2026, 10, 1, 6)

    /** Two runs of six hourly times. [files] says when each hour's file of a run was written (absent: not there). */
    private class RunsHttp(val files: Map<Cycle, Map<Int, Long>>) : Http {
        val ranged = mutableListOf<String>()
        private fun cycleOf(url: String) = files.keys.first { url.startsWith(it.storeUrl + "/") }
        override suspend fun get(url: String): HttpResult {
            if (files.keys.none { url.startsWith(it.storeUrl + "/") }) return HttpResult(404, ByteArray(0))
            if (url.endsWith("/.zmetadata")) return HttpResult(200, """{"metadata":{
              "cref_max/.zarray":{"shape":[6,1059,1799],"chunks":[1,1059,1799],"dtype":"<f4","fill_value":"NaN","compressor":{"id":"blosc"}},
              "cref_max/.zattrs":{"_ARRAY_DIMENSIONS":["valid_time","y","x"],"units":"dBz"},
              "valid_time/.zarray":{"shape":[6],"chunks":[1],"dtype":"<i8","fill_value":0,"compressor":null}}}""".encodeToByteArray())
            val index = url.substringAfter("/valid_time/", "").toIntOrNull() ?: return HttpResult(404, ByteArray(0))
            val time = cycleOf(url).epochSeconds + (index + 1) * 3600L
            return HttpResult(200, ByteArray(8) { (time shr (8 * it)).toByte() })
        }
        override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult {
            ranged += url
            val time = files.getValue(cycleOf(url))[url.substringAfter("/cref_max/").substringBefore('.').toInt()]
            return if (time == null) HttpResult(404, ByteArray(0)) else HttpResult(206, ByteArray(1), time)
        }
    }

    private val earlier = (0..5).associateWith { 10_000L + it * 600 }          // ten minutes an hour

    private suspend fun progress(files: Map<Int, Long>, now: Long): RunProgress? {
        val repo = RefsRepository(RunsHttp(mapOf(now12 to files, before to earlier)), StubCore)
        return repo.runProgress(repo.open(now12), repo.open(before), "cref_max", now)
    }

    @Test fun expectsTheEndByTheEarlierRunsPace() = runTest {
        // the third hour came at 50 000 (a late start); the run before took another 30 minutes from there
        val p = progress(mapOf(0 to 48_800L, 1 to 49_400L, 2 to 50_000L), 50_100)!!
        assertEquals(3, p.posted)
        assertEquals(6, p.total)
        assertEquals(50_000L, p.lastFile)
        assertEquals(51_800L, p.expectedDone)
        assertFalse(p.complete)
    }

    @Test fun aQuietRunHasNoExpectedEnd() = runTest {
        val p = progress(mapOf(0 to 50_000L), 50_000 + 31 * 60)!!
        assertEquals(1, p.posted)
        assertNull(p.expectedDone)
    }

    @Test fun aFullRunWasDoneAtItsLastFile() = runTest {
        val p = progress((0..5).associateWith { 50_000L + it }, 50_100)!!
        assertTrue(p.complete)
        assertEquals(50_005L, p.lastFile)
        assertNull(p.expectedDone)
    }

    @Test fun anOldRunIsReadFromItsNewestFile() = runTest {
        val repo = RefsRepository(RunsHttp(mapOf(before to earlier - 5)), StubCore)      // (the last hour never came)
        val p = repo.finishedRun(repo.open(before), "cref_max")!!
        assertTrue(p.complete)
        assertEquals(5, p.posted)
        assertEquals(earlier.getValue(4), p.lastFile)
    }

    /** SPC's server makes each file before it writes it: one that is still empty (seen 2026-12-28) is an hour that is not there yet, not a broken run. */
    @Test fun anHourStillBeingWrittenIsNotThereYet() = runTest {
        var writing = 4
        val inner = RunsHttp(mapOf(now12 to (0..5).associateWith { 50_000L + it }))
        val http = object : Http {
            private fun unwritten(url: String) = url.endsWith("/valid_time/$writing") || "/cref_max/$writing." in url
            override suspend fun get(url: String) = if (unwritten(url)) HttpResult(200, ByteArray(0), 50_000L) else inner.get(url)
            override suspend fun getRange(url: String, first: Long, lastInclusive: Long) = if (unwritten(url)) HttpResult(200, ByteArray(0), 50_000L) else inner.getRange(url, first, lastInclusive)
        }
        val repo = RefsRepository(http, StubCore)
        val store = repo.open(now12); val product = store.products.single()
        assertEquals((1..4).map { now12.epochSeconds + it * 3600L }, repo.validTimes(store, product))      // the hours before it are there to use
        assertNull(repo.frameWritten(store, product, 4))
        assertNull(repo.readFrameTimed(store, product, 4, 0).fileTime)
        writing = -1
        assertEquals(6, repo.validTimes(store, product).size)                                              // and the short list was not kept
        assertEquals(50_004L, repo.frameWritten(store, product, 4))
    }

    @Test fun nothingThereSaysNothing() = runTest { assertNull(progress(emptyMap(), 50_100)) }
}
