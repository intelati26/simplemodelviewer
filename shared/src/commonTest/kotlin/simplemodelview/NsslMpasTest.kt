package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NsslMpasTest {
    private fun header(name: String, size: Int): ByteArray {
        val h = ByteArray(512)
        name.encodeToByteArray().copyInto(h)
        val sizeText = size.toString(8).padStart(11, '0')
        sizeText.encodeToByteArray().copyInto(h, 124)
        return h
    }

    /** A tar of the NSSL kind: a folder, empty `_ready` files, then files in no hour order. */
    private fun tar(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ArrayList<Byte>()
        fun add(b: ByteArray) { out.addAll(b.toList()) }
        add(header("./2026121712/", 0))
        add(header("./2026121712/mpasrn_nssl_2026121712f07.grib2_ready", 0))
        for ((name, data) in files) {
            add(header("./2026121712/$name", data.size))
            add(data); add(ByteArray((512 - data.size % 512) % 512))
        }
        add(ByteArray(1024))
        return out.toByteArray()
    }

    private class FakeTarHttp(val url: String, val bytes: ByteArray) : Http {
        var requests = 0
        override suspend fun get(url: String) = HttpResult(404, ByteArray(0))
        override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult {
            requests++
            if (url != this.url) return HttpResult(404, ByteArray(0))
            if (first >= bytes.size) return HttpResult(416, ByteArray(0))
            return HttpResult(206, bytes.copyOfRange(first.toInt(), minOf(lastInclusive + 1, bytes.size.toLong()).toInt()))
        }
    }

    private class MemoryIndex : TarIndexStore {
        val files = HashMap<String, String>()
        override fun read(key: String) = files[key]
        override fun write(key: String, text: String) { files[key] = text }
    }

    private val cycle = Cycle(2026, 12, 17, 12)

    @Test fun namesAndUrlsAreTheOnesNsslUses() {
        assertEquals("https://data.nssl.noaa.gov/thredds/fileServer/FRDD/NSSL-MPAS/2026/26121712_mpasrn.tar", NsslMpas.tarUrl(MpasModel.RN, cycle))
        assertEquals("https://data.nssl.noaa.gov/thredds/fileServer/FRDD/NSSL-MPAS/2026/26121712_mpasht2.tar", NsslMpas.tarUrl(MpasModel.HT2, cycle))
        assertEquals("mpasrn_nssl_2026121712f24.grib2.gz", NsslMpas.memberName(MpasModel.RN, cycle, 24))
        assertEquals("mpasht2_nssl_2026121712f03.grib2.gz", NsslMpas.memberName(MpasModel.HT2, cycle, 3))
    }

    @Test fun theRecentRunsAreTheZeroAndTwelveZOnes() {
        val now = epochOf(2026, 12, 18, 18, 30, 0)
        val runs = NsslMpas.recentRuns(now, days = 2)
        assertEquals(listOf("2026-12-18 12Z", "2026-12-18 00Z", "2026-12-17 12Z", "2026-12-17 00Z"), runs.map { it.label })
        assertTrue(runs.all { NsslMpas.isRun(it) })
    }

    @Test fun aHeaderGivesItsNameAndSizeAndABlockOfZerosIsTheEnd() {
        val h = parseTarHeader(header("a/b/mpasrn_nssl_2026121712f24.grib2.gz", 89_301_992))!!
        assertEquals("a/b/mpasrn_nssl_2026121712f24.grib2.gz", h.name); assertEquals(89_301_992L, h.size)
        assertNull(parseTarHeader(ByteArray(512)))
        val absurd = header("x", 0).also { "77777777777".encodeToByteArray().copyInto(it, 124) }
        assertNull(parseTarHeader(absurd))          // 8 GB claimed: not believed
    }

    @Test fun aFileOutOfOrderIsFoundByWalkingAndTheWalkIsKept() = runTest {
        val a = ByteArray(700) { 1 }; val b = ByteArray(5) { 2 }; val c = ByteArray(1300) { 3 }
        val data = tar("mpasrn_nssl_2026121712f74.grib2.gz" to a, "mpasrn_nssl_2026121712f23.grib2.gz" to b, "mpasrn_nssl_2026121712f64.grib2.gz" to c)
        val http = FakeTarHttp("t", data); val store = MemoryIndex()
        val walker = TarWalker(http, "t", store, "t.tar")
        val f23 = assertNotNull(walker.find("mpasrn_nssl_2026121712f23.grib2.gz"))
        assertEquals(5L, f23.size)
        assertEquals(2.toByte(), data[f23.offset.toInt()])
        val before = http.requests
        // the same walker, and a new one reading the kept index, find what was seen without a request
        assertNotNull(walker.find("mpasrn_nssl_2026121712f74.grib2.gz")); assertEquals(before, http.requests)
        val again = TarWalker(http, "t", store, "t.tar")
        assertNotNull(again.find("mpasrn_nssl_2026121712f23.grib2.gz")); assertEquals(before, http.requests)
        // a later file resumes from where the walk stopped, and one the tar does not have walks to the end once
        assertNotNull(again.find("mpasrn_nssl_2026121712f64.grib2.gz"))
        assertNull(again.find("mpasrn_nssl_2026121712f99.grib2.gz"))
        val ended = http.requests
        assertNull(again.find("mpasrn_nssl_2026121712f98.grib2.gz")); assertEquals(ended, http.requests)
    }

    @Test fun aTarThatIsNotPostedHasNothingAndKeepsNothing() = runTest {
        val http = FakeTarHttp("other", ByteArray(0)); val store = MemoryIndex()
        assertNull(TarWalker(http, "missing", store, "m.tar").find("x"))
        assertTrue(store.files.isEmpty())
    }

    // ---- GRIB messages ----

    private fun message(discipline: Int, category: Int, number: Int, levelType: Int, extra: Int): ByteArray {
        val s1 = ByteArray(21).also { it[3] = 21; it[4] = 1 }
        val s3 = ByteArray(72).also { it[3] = 72; it[4] = 3 }
        val s4 = ByteArray(34).also { it[3] = 34; it[4] = 4; it[9] = category.toByte(); it[10] = number.toByte(); it[22] = levelType.toByte() }
        val s7 = ByteArray(5 + extra).also { val l = it.size; it[3] = (l and 255).toByte(); it[2] = ((l shr 8) and 255).toByte(); it[4] = 7 }
        val total = 16 + s1.size + s3.size + s4.size + s7.size + 4
        val m = ByteArray(total)
        "GRIB".encodeToByteArray().copyInto(m); m[6] = discipline.toByte(); m[7] = 2
        var l = total.toLong(); for (k in 15 downTo 8) { m[k] = (l and 255).toByte(); l = l shr 8 }
        var at = 16
        for (s in listOf(s1, s3, s4, s7)) { s.copyInto(m, at); at += s.size }
        "7777".encodeToByteArray().copyInto(m, at)
        return m
    }

    @Test fun theWantedMessageIsFoundByStepOverTheOnesBefore() {
        val first = message(0, 3, 1, 101, 3000); val refc = message(0, 16, 196, 10, 500); val third = message(0, 16, 3, 3, 100)
        val stream = first + refc + third
        val found = findGribMessage(stream, 0, 16, 196, 10)
        assertTrue(found is GribFind.Found)
        assertEquals(refc.size, found.message.size)
        assertEquals(0, found.message.indices.count { found.message[it] != refc[it] })
    }

    @Test fun aStreamCutShortSaysHowMuchMoreIsNeeded() {
        val first = message(0, 3, 1, 101, 3000); val refc = message(0, 16, 196, 10, 500)
        val stream = first + refc
        val cut = stream.copyOf(first.size + 200)
        val need = findGribMessage(cut, 0, 16, 196, 10)
        assertTrue(need is GribFind.NeedMore); assertEquals(stream.size.toLong(), need.bytes)
        assertTrue(findGribMessage(stream.copyOf(10), 0, 16, 196, 10) is GribFind.NeedMore)
    }

    @Test fun aMessageThatIsNotThereOrNotGribIsNotFound() {
        val stream = message(0, 3, 1, 101, 30) + message(0, 16, 3, 3, 30)
        assertTrue(findGribMessage(stream, 0, 16, 196, 10, maxMessages = 2) is GribFind.NotFound)
        assertTrue(findGribMessage(ByteArray(64) { 7 }, 0, 16, 196, 10) is GribFind.NotFound)
    }

    @Test fun theSourceReadsAHourThroughTheTarAndKeepsTheMessage() = runTest {
        val refc = message(0, 16, 196, 10, 500)
        val plain = message(0, 3, 1, 101, 3000) + refc + message(0, 16, 3, 3, 100)
        val name = NsslMpas.memberName(MpasModel.RN, cycle, 24)
        val url = NsslMpas.tarUrl(MpasModel.RN, cycle)
        // the "gzip" of the test is the identity, and the core hands back a field the size of the REFS grid
        val http = FakeTarHttp(url, tar("mpasrn_nssl_2026121712f74.grib2.gz" to ByteArray(9), name to plain))
        val core = object : Core by StubCore {
            override fun decodeGrib(message: ByteArray) = GridField(Grid.REFS, FloatArray(Grid.REFS.cells) { 7f })
        }
        val store = MemoryGribStore()
        val source = MpasSource(http, core, MemoryIndex(), store) { it }
        val values = assertNotNull(source.compositeReflectivity(MpasModel.RN, cycle, 24))
        assertEquals(Grid.REFS.cells, values.size)
        assertEquals(refc.size, store.get(url, "REFC f24")!!.size)
        val requests = http.requests
        assertNotNull(source.compositeReflectivity(MpasModel.RN, cycle, 24)); assertEquals(requests, http.requests)         // from the kept message: no request
        assertNull(source.compositeReflectivity(MpasModel.RN, cycle, 3))          // an hour the tar does not have
    }

    @Test fun mpasScoresJoinTheRunsLineInRankOrderAndAreReplacedByALaterScoring() {
        val line = RunRecord("2026-12-17 12Z", listOf(1, 2, 3, 4), listOf("m1" to 0.4, "m2" to 0.2))
        val joined = CompareRecord.withScores(listOf(line), "2026-12-17 12Z", listOf(9), listOf("MPAS-RN" to 0.3, "MPAS-HT2" to Double.NaN))
        assertEquals(listOf("m1", "MPAS-RN", "m2"), joined.single().scores.map { it.first })
        assertEquals(listOf(1, 2, 3, 4), joined.single().hours)
        val again = CompareRecord.withScores(joined, "2026-12-17 12Z", listOf(9), listOf("MPAS-RN" to 0.5))
        assertEquals(listOf("MPAS-RN", "m1", "m2"), again.single().scores.map { it.first })
        val fresh = CompareRecord.withScores(emptyList(), "2026-12-17 00Z", listOf(1, 2, 3, 4), listOf("MPAS-RN" to 0.3))
        assertEquals(listOf(1, 2, 3, 4), fresh.single().hours)
        assertEquals(joined, CompareRecord.withScores(joined, "2026-12-17 12Z", listOf(1), emptyList()))
    }

    @Test fun theLastRunsAreTheNewestOnesThatMayBePosted() {
        val now = epochOf(2026, 12, 18, 18, 30, 0)
        assertEquals(listOf("2026-12-18 00Z", "2026-12-17 12Z", "2026-12-17 00Z"), NsslMpas.lastRuns(now, 3).map { it.label })
        assertEquals(30, NsslMpas.lastRuns(now, 30).size)
    }

    @Test fun mpasRunsJoinTheMaskAsTwoMoreMembersAndTheShareIsOverThoseThatWereThere() {
        val nan = Float.NaN
        val store = listOf(floatArrayOf(50f, 10f, nan), floatArrayOf(10f, 10f, nan))          // two store members: the first reaches 40 on cell 0
        val rn = floatArrayOf(45f, 45f, 45f)
        val withRn = PaintballLines.mask(store, 40f, listOf(null, rn, null))          // (the extras: REFS M04, MPAS-RN, MPAS-HT2)
        assertEquals(listOf(0, 1, 11), PaintballLines.memberBits(withRn, 2))
        assertEquals(3, PaintballLines.memberTotal(withRn, 2))
        assertEquals(100f * 2 / 3, PaintballLines.percent(withRn, 2)[0], 0.01f)          // member 0 and MPAS-RN of three
        assertEquals(100f / 3, PaintballLines.percent(withRn, 2)[1], 0.01f)
        assertEquals(100f / 3, PaintballLines.percent(withRn, 2)[2], 0.01f)          // only MPAS has data on cell 2
        // no MPAS: the mask is what it was, with no presence bits
        val without = PaintballLines.mask(store, 40f)
        assertEquals(2, PaintballLines.memberTotal(without, 2)); assertEquals(1f, without[0])
        // both runs
        val both = PaintballLines.mask(store, 40f, listOf(null, rn, floatArrayOf(0f, 0f, 0f)))
        assertEquals(4, PaintballLines.memberTotal(both, 2))
    }

    @Test fun theViewKeepsBothTheStoresMembersOrTheMpasRunsAlone() {
        val store = listOf(floatArrayOf(50f, 10f), floatArrayOf(10f, 50f))
        val mask = PaintballLines.mask(store, 40f, listOf(null, floatArrayOf(45f, 45f), floatArrayOf(0f, 0f)))
        assertEquals(4, PaintballLines.memberTotal(mask, 2))
        val refs = PaintballLines.select(mask, PaintballLines.REFS_ONLY)
        assertEquals(2, PaintballLines.memberTotal(refs, 2)); assertEquals(50f, PaintballLines.percent(refs, 2)[0])
        val mpas = PaintballLines.select(mask, PaintballLines.MPAS_ONLY)
        assertEquals(2, PaintballLines.memberTotal(mpas, 2))
        assertEquals(50f, PaintballLines.percent(mpas, 2)[0]); assertEquals(50f, PaintballLines.percent(mpas, 2)[1])
        assertTrue(mask === PaintballLines.select(mask, PaintballLines.BOTH))
        // MPAS alone with no MPAS there: no share, but no division by nothing
        val none = PaintballLines.select(PaintballLines.mask(store, 40f), PaintballLines.MPAS_ONLY)
        assertEquals(0f, PaintballLines.percent(none, 2)[0])
    }

    @Test fun theStoredPaintballKeepsItsBitsAndLeavesAbsentMembersOutOfTheCount() {
        val stored = floatArrayOf(1f, 3f, 0f, Float.NaN)                              // members 0 and 1 over their percentile in the second cell
        assertTrue(stored === PaintballLines.fromStore(stored, emptyList()))
        val m = PaintballLines.fromStore(stored, listOf(6))                           // HRRR TL06 has no data at this time
        assertEquals(1f + (1 shl PaintballLines.ABSENT_FIRST + 1), m[0])
        assertTrue(m[3].isNaN())
        assertEquals(9, PaintballLines.memberTotal(m))
        assertEquals(listOf("pbl_cref", "pbl_uh25", "pbl_uh25_p9995", "pbl_uh25_24", "pbl_uh25_24_p9995"), PaintballLines.specs.map { it.id }.take(5))
        assertEquals("uh25_24h_max_overlap12h_pb_t>99.95p", PaintballLines.spec("pbl_uh25_24_p9995")!!.mask)
    }

    @Test fun spcRefsIsTheStoresTenAloneAndTheDefault() {
        val store = listOf(floatArrayOf(50f, 10f), floatArrayOf(10f, 10f))
        val all = PaintballLines.mask(store, 40f, listOf(floatArrayOf(0f, 0f), floatArrayOf(45f, 45f), floatArrayOf(0f, 0f)))
        val spc = PaintballLines.select(all, PaintballLines.SPC_ONLY)
        assertEquals(listOf(0, 1), PaintballLines.memberBits(spc, 2))                       // M04 and the MPAS runs are not counted
        assertEquals(50f, PaintballLines.percent(spc, 2)[0])
        // with the MPAS runs off, "all" is REFS and "MPAS only" is SPC REFS
        assertEquals(PaintballLines.REFS_ONLY, PaintballLines.effective(PaintballLines.BOTH, false))
        assertEquals(PaintballLines.SPC_ONLY, PaintballLines.effective(PaintballLines.MPAS_ONLY, false))
        assertEquals(PaintballLines.MPAS_ONLY, PaintballLines.effective(PaintballLines.MPAS_ONLY, true))
        assertEquals(emptyList(), PaintballLines.extrasFor(PaintballLines.SPC_ONLY, true))
        assertEquals(listOf("REFS M04"), PaintballLines.extrasFor(PaintballLines.REFS_ONLY, true))
        assertEquals(listOf("REFS M04"), PaintballLines.extrasFor(PaintballLines.BOTH, false))
    }

    @Test fun refsMemberFourIsAnExtraThatCountsAsRefsAndNotAsMpas() {
        val store = listOf(floatArrayOf(50f, 10f), floatArrayOf(10f, 10f))
        val m04 = floatArrayOf(45f, 0f)
        val all = PaintballLines.mask(store, 40f, listOf(m04, floatArrayOf(45f, 45f), floatArrayOf(0f, 0f)))
        assertEquals(listOf(0, 1, 10, 11, 12), PaintballLines.memberBits(all, 2))
        assertEquals(5, PaintballLines.memberTotal(all, 2))
        val refs = PaintballLines.select(all, PaintballLines.REFS_ONLY)
        assertEquals(listOf(0, 1, 10), PaintballLines.memberBits(refs, 2))
        assertEquals(100f * 2 / 3, PaintballLines.percent(refs, 2)[0], 0.01f)          // member 0 and M04 of three
        val mpas = PaintballLines.select(all, PaintballLines.MPAS_ONLY)
        assertEquals(listOf(11, 12), PaintballLines.memberBits(mpas, 2))
        assertEquals(listOf("REFS M04"), PaintballLines.extrasShown(false))
        // M04 missing: the share is over the members that were there
        val gone = PaintballLines.mask(store, 40f, listOf(null, null, null))
        assertEquals(2, PaintballLines.memberTotal(gone, 2))
    }

    @Test fun theDayWindowIsTheEightThreeHourlyTimesOrNothing() {
        val start = epochOf(2026, 12, 17, 12, 0, 0)
        val times = (0..30).map { start + it * 3600L }
        val steps = windowTimeIndices(CompareWindow.Day, start, times, start + 30 * 3600L)
        assertEquals(listOf(3, 6, 9, 12, 15, 18, 21, 24), steps)
        assertEquals(emptyList(), windowTimeIndices(CompareWindow.Day, start, times, start + 20 * 3600L))          // the radar has not reached f24
        assertEquals(emptyList(), windowTimeIndices(CompareWindow.Day, start, times.filter { it != start + 9 * 3600L }, start + 30 * 3600L))          // a time is missing
        assertEquals(listOf(0, 1, 2, 3), windowTimeIndices(CompareWindow.Early, start, times, start + 30 * 3600L))
    }

    // ---- the runs as models of the hourly page ----

    @Test fun anMpasRunOffersTheStormsAndItsOwnHours() {
        val start = cycleStart(cycle)
        val rn = HourlyRun(HourlyModel.MPAS_RN, start); val ht2 = HourlyRun(HourlyModel.MPAS_HT2, start)
        assertEquals(84, rn.maxLead); assertEquals(48, ht2.maxLead)
        assertEquals("mpasht2_nssl_2026121712f03.grib2.gz", ht2.key(3))
        val ids = HourlyCatalog.products(ht2).map { it.id }
        assertEquals(listOf("refc_gfs", HourlyCatalog.COMPOSITE_UH, HourlyCatalog.UH25, "uh03_hourly", "wmax_hourly", "wmin_hourly"), ids)
        assertEquals(ids, HourlyCatalog.products(rn).map { it.id })
        // each names a field the reader knows, except the reflectivity (read from the start of the file)
        for (p in HourlyCatalog.products(rn).filter { !it.id.startsWith("refc") }) assertTrue(MpasField.entries.any { it.id == p.wanted.single().tag }, p.id)
        // a downdraft is shown as a speed
        assertEquals(12f, HourlyCatalog.byId(HourlyModel.MPAS_RN, "wmin_hourly")!!.convert(-12f))
    }

    @Test fun noaasModelsAreAsTheyWereAndNoScheduleIsHeldAgainstMpas() {
        assertEquals(listOf(HourlyModel.HRRR, HourlyModel.RRFS), HourlyModel.noaa)
        assertEquals(HourlyModel.RRFS, HourlyModel.HRRR.beside); assertEquals(HourlyModel.HRRR, HourlyModel.RRFS.beside); assertEquals(HourlyModel.HRRR, HourlyModel.MPAS_RN.beside)
        assertNull(Lateness.hourly(HourlyModel.MPAS_HT2, 0))
    }

    @Test fun onlyPostedRunsAreListedNewestFirst() = runTest {
        val posted = listOf(Cycle(2026, 12, 18, 0), Cycle(2026, 12, 17, 12)).map { NsslMpas.tarUrl(MpasModel.HT2, it) }
        val http = object : Http {
            override suspend fun get(url: String) = HttpResult(404, ByteArray(0))
            override suspend fun getRange(url: String, first: Long, lastInclusive: Long) = if (url in posted) HttpResult(206, ByteArray(1)) else HttpResult(404, ByteArray(0))
        }
        val source = MpasSource(http, StubCore, MemoryIndex(), null) { it }
        val runs = HourlyRepository(http, StubCore, mpas = source).listRuns(HourlyModel.MPAS_HT2, epochOf(2026, 12, 18, 23, 0, 0))
        assertEquals(listOf("MPAS-HT2 20261218 00Z", "MPAS-HT2 20261217 12Z"), runs.map { it.label })
    }
}

class MemberReachTest {
    @kotlin.test.Test fun theMenuSaysHowFarEachMemberGoes() {
        kotlin.test.assertEquals("HRRR  ·  to f48", Palettes.memberMenuName("HRRR"))
        kotlin.test.assertEquals("HRRR -6h  ·  to f42", Palettes.memberMenuName("HRRR TL06"))
        kotlin.test.assertEquals("HRRR -12h  ·  to f36", Palettes.memberMenuName("HRRR TL12"))
        kotlin.test.assertEquals("RRFS Ctl  ·  to f60", Palettes.memberMenuName("RRFS"))
        kotlin.test.assertEquals("REFS M04  ·  to f60", Palettes.memberMenuName("REFS M04"))
        kotlin.test.assertEquals("MPAS-RN  ·  to f84 (page shows 60)", Palettes.memberMenuName("MPAS-RN"))
        kotlin.test.assertEquals("Mystery", Palettes.memberMenuName("Mystery"))
    }
}
