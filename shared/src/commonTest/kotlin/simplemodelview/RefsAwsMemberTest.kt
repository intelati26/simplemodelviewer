package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RefsAwsMemberTest {
    private val cycle = Cycle(2026, 12, 20, 18)
    private val idx = "1:0:d=2026122018:REFC:entire atmosphere (considered as a single layer):6 hour fcst:ENS=+4\n2:615175:d=2026122018:VIS:surface:6 hour fcst:ENS=+4\n"

    private class Fake(val handler: (String, Long?) -> HttpResult) : Http {
        val asked = ArrayList<String>()
        override suspend fun get(url: String): HttpResult { asked += url; return handler(url, null) }
        override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult { asked += "$url@$first-$lastInclusive"; return handler(url, first) }
    }

    private class GridCore(val cells: Int) : Core by StubCore {
        override fun decodeGrib(bytes: ByteArray) = GridField(Grid(0, cells, 1), FloatArray(cells) { 41f })
    }

    @Test fun theFileNameIsTheMembersThreeKilometerConusFile() {
        val m = RefsAwsMember(Fake { _, _ -> HttpResult(404, ByteArray(0)) }, StubCore)
        assertEquals("https://noaa-rrfs-ops-pds.s3.amazonaws.com/rrfsens.20261220/18/m004/rrfs.t18z.m004.2dfldnomads.3km.f006.conus.grib2", m.url(cycle, 4, 6))
    }

    @Test fun theFirstMessageIsReadByItsByteRangeFromTheIndex() = runTest {
        val http = Fake { url, first -> if (url.endsWith(".idx")) HttpResult(200, idx.encodeToByteArray()) else HttpResult(206, ByteArray(10) { 1 }) }
        val m = RefsAwsMember(http, GridCore(RefsAwsMember.REFS_CELLS))
        assertNotNull(m.compositeReflectivity(cycle, 4, 6))
        assertEquals(true, http.asked.any { it.endsWith("@0-615174") })
        m.compositeReflectivity(cycle, 4, 6)                         // the second look is from the cache
        assertEquals(2, http.asked.size)
    }

    @Test fun theFourHourMaximumIsTheLargestOfItsHours() = runTest {
        val byHour = mapOf(3 to 10f, 4 to 80f, 5 to Float.NaN, 6 to 20f)
        val index = "1:0:d=2026122018:MXUPHL:5000-2000 m above ground:0-1 hour max fcst:\n2:900:d=2026122018:TMP:surface:1 hour fcst:"
        val http = Fake { url, _ -> if (url.endsWith(".idx")) HttpResult(200, index.encodeToByteArray()) else HttpResult(206, ByteArray(10) { Regex("f0(\\d\\d)").find(url)!!.groupValues[1].toInt().toByte() }) }
        val core = object : Core by StubCore {
            override fun decodeGrib(bytes: ByteArray) = GridField(Grid(0, RefsAwsMember.REFS_CELLS, 1), FloatArray(RefsAwsMember.REFS_CELLS) { i -> if (i == 1) bytes[0].toFloat() else byHour.getValue(bytes[0].toInt()) })
        }
        val max = assertNotNull(RefsAwsMember(http, core).maxHelicity4h(cycle, 4, 6))
        assertEquals(80f, max[0]); assertEquals(6f, max[1])
        assertNull(RefsAwsMember(http, core).maxHelicity4h(cycle, 4, 3))
    }

    @Test fun aMissingHourIsNotAskedForAgainUntilTheWaitIsOver() = runTest {
        var clock = 1000L
        val http = Fake { _, _ -> HttpResult(404, ByteArray(0)) }
        val m = RefsAwsMember(http, StubCore, now = { clock })
        assertNull(m.compositeReflectivity(cycle, 4, 6)); assertEquals(1, http.asked.size)
        assertNull(m.compositeReflectivity(cycle, 4, 6)); assertEquals(1, http.asked.size)          // remembered
        clock += RefsAwsMember.MISS_WAIT + 1
        assertNull(m.compositeReflectivity(cycle, 4, 6)); assertEquals(2, http.asked.size)          // asked again
    }

    @Test fun aFailedReadIsLeftAloneForAShortWhileAndAnotherGridIsRefused() = runTest {
        var clock = 0L
        val boom = Fake { _, _ -> throw IllegalStateException("offline") }
        val a = RefsAwsMember(boom, StubCore, now = { clock })
        assertNull(a.compositeReflectivity(cycle, 4, 6)); assertNull(a.compositeReflectivity(cycle, 4, 6)); assertEquals(1, boom.asked.size)
        val other = Fake { url, _ -> if (url.endsWith(".idx")) HttpResult(200, idx.encodeToByteArray()) else HttpResult(206, ByteArray(10) { 1 }) }
        assertNull(RefsAwsMember(other, GridCore(100)).compositeReflectivity(cycle, 4, 6))
        assertNull(RefsAwsMember(other, GridCore(RefsAwsMember.REFS_CELLS)).compositeReflectivity(cycle, 4, 61))          // past the run's 60 hours
    }
}

class MemberAbsentTest {
    private val nan = Float.NaN
    @Test fun aStoreMemberThatRanOutOfHoursIsLeftOutOfTheCount() {
        // ten store members, three cells; HRRR (0) and its -12h run (8) have no data at this hour; member 1 reaches the threshold on cell 0
        val fields = List(10) { k -> if (k == 0 || k == 8) floatArrayOf(nan, nan, nan) else if (k == 1) floatArrayOf(50f, 10f, 10f) else floatArrayOf(10f, 10f, 10f) }
        val mask = PaintballLines.mask(fields, 40f)
        assertEquals(8, PaintballLines.memberTotal(mask))
        assertEquals(100f / 8, PaintballLines.percent(mask, 10)[0], 0.01f)          // one of eight, not one of ten
        assertEquals(listOf("HRRR", "HRRR TL12"), PaintballLines.missing(mask, listOf("HRRR", "RRFS", "REFS M01", "REFS M02", "REFS M03", "REFS M05", "HRRR TL06", "RRFS TL06", "HRRR TL12", "RRFS TL12"), emptyList()))
        // the REFS view keeps that: M04 counts, the absent ones still do not
        val refs = PaintballLines.select(PaintballLines.mask(fields, 40f, listOf(floatArrayOf(45f, 0f, 0f))), PaintballLines.REFS_ONLY)
        assertEquals(9, PaintballLines.memberTotal(refs))
    }

    @Test fun nothingIsMissingWhenEveryMemberIsThere() {
        val fields = List(10) { floatArrayOf(10f, 50f) }
        val mask = PaintballLines.mask(fields, 40f, listOf(floatArrayOf(1f, 1f)))
        assertEquals(11, PaintballLines.memberTotal(mask))
        assertEquals(emptyList(), PaintballLines.missing(mask, List(10) { "m$it" }, listOf("REFS M04")))
        assertEquals(listOf("REFS M04"), PaintballLines.missing(PaintballLines.mask(fields, 40f), List(10) { "m$it" }, listOf("REFS M04")))
    }
}
