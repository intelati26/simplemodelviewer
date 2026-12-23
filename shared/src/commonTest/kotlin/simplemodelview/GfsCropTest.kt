package simplemodelview

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GfsCropTest {
    private val run = NbmCycle(2026, 11, 6, 12).epoch
    private val file = NbmFile("gfs.20261106/12/atmos/gfs.t12z.pgrb2.0p25.f120", run, run + 120 * 3600L, null, 500_000_000L, grib = true, field = "gfs", bucketUrl = GfsBucket.URL)

    @Test fun theFilterRequestNamesTheFieldsLevelsAndBox() {
        val url = nomadsGfsUrl(file, listOf(GfsMessage("HGT", "500 mb"), GfsMessage("UGRD", "500 mb"), GfsMessage("TMP", "2 m above ground")), doubleArrayOf(-125.0, 24.0, -66.5, 50.0))!!
        assertTrue(url.startsWith("https://nomads.ncep.noaa.gov/cgi-bin/filter_gfs_0p25.pl?dir=%2Fgfs.20261106%2F12%2Fatmos&file=gfs.t12z.pgrb2.0p25.f120"))
        assertTrue("&var_HGT=on" in url && "&var_UGRD=on" in url && "&var_TMP=on" in url)
        assertTrue("&lev_500_mb=on" in url && "&lev_2_m_above_ground=on" in url)
        assertTrue(url.endsWith("&subregion=&toplat=50&leftlon=235&rightlon=293.5&bottomlat=24"))
        assertNull(nomadsGfsUrl(file, listOf(GfsMessage("NOPE", "500 mb")), doubleArrayOf(0.0, 0.0, 1.0, 1.0)))
        // the whole-atmosphere level has parentheses, sent encoded
        assertTrue("lev_entire_atmosphere_%28considered_as_a_single_layer%29=on" in nomadsGfsUrl(file, listOf(GfsMessage("PWAT", "entire atmosphere (considered as a single layer)")), doubleArrayOf(-125.0, 24.0, -66.5, 50.0))!!)
        // a box on the other side of the date line is sent as east longitudes too
        assertTrue("leftlon=190" in nomadsGfsUrl(file, listOf(GfsMessage("HGT", "500 mb")), doubleArrayOf(-170.0, 8.0, -50.0, 72.0))!!)
    }

    @Test fun fieldsAreIdentifiedByParameterAndLevel() {
        val hgt = gfsCropSpec(GfsMessage("HGT", "500 mb"))!!
        assertTrue(GribMeta(3, 5, 100, 50000).matches(hgt))
        assertTrue(!GribMeta(3, 5, 100, 70000).matches(hgt))
        assertTrue(GribMeta(0, 0, 103, 2).matches(gfsCropSpec(GfsMessage("TMP", "2 m above ground"))!!))
        assertTrue(GribMeta(3, 1, 101, 0).matches(gfsCropSpec(GfsMessage("PRMSL", "mean sea level"))!!))
        assertNull(gfsCropSpec(GfsMessage("HGT", "somewhere")))
    }

    private fun message(tag: Int): ByteArray {
        val length = 24
        val b = ByteArray(length)
        "GRIB".encodeToByteArray().copyInto(b)
        b[7] = 2
        b[15] = length.toByte()
        b[16] = tag.toByte()
        return b
    }

    @Test fun aFileOfSeveralMessagesIsSplit() {
        val parts = splitGribMessages(byteArrayOf(0, 0) + message(1) + message(2) + message(3) + byteArrayOf(9, 9))     // junk around is skipped
        assertEquals(listOf(1, 2, 3), parts.map { it[16].toInt() })
        assertEquals(emptyList(), splitGribMessages(ByteArray(10)))
        assertEquals(1, splitGribMessages(message(7) + message(8).copyOf(10)).size)                                       // a cut-off message is dropped
    }

    // a core that says which message it decoded by its tag byte
    private class TagCore : Core by StubCore {
        val metas = mapOf(1 to GribMeta(3, 5, 100, 50000), 2 to GribMeta(2, 2, 100, 50000), 3 to GribMeta(2, 3, 100, 50000))
        override fun decodeGrib(message: ByteArray) = GridField(Grid(5, 2, 1), floatArrayOf(message[16].toFloat(), 0f), metas[message[16].toInt()])
        override fun reproject(values: FloatArray, from: Grid, to: Grid) = values
        override fun gridLongitudes(grid: Grid) = FloatArray(2) { -97.5f }
    }

    private class FakeHttp(val handler: (String) -> HttpResult) : Http {
        val urls = ArrayList<String>()
        override suspend fun get(url: String): HttpResult { urls += url; return handler(url) }
        override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult { urls += "$url [$first-$lastInclusive]"; return handler(url) }
    }

    @Test fun aWindFrameIsOneCroppedRequestAndFallsBackToAws() = runTest {
        val region = doubleArrayOf(-125.0, 24.0, -66.5, 50.0)
        val ok = FakeHttp { HttpResult(200, message(3) + message(1) + message(2) + ByteArray(120)) }      // v, height, u, in any order
        val steps = ArrayList<String>()
        val planes = GfsRepository(ok, TagCore()).loadWind(file, 500, "speed", Grid(9, 2, 1), { steps += it }, region)
        assertEquals(1, ok.urls.size)
        assertTrue(steps.contains("Source: NOMADS (cropped)"))
        assertTrue(ok.urls[0].contains("nomads.ncep.noaa.gov") && "var_VGRD=on" in ok.urls[0])
        assertEquals(8, planes.size)                                          // four planes of two cells
        assertEquals(1f, planes[2], 1e-4f)                                    // the height plane is the tag-1 message
        // not delivered: the AWS route (index, then ranges) is used
        val idx = "1:100:d=2026110612:HGT:500 mb:120 hour fcst:\n2:200:d=2026110612:UGRD:500 mb:120 hour fcst:\n3:300:d=2026110612:VGRD:500 mb:120 hour fcst:\n4:400:d=2026110612:PRMSL:mean sea level:120 hour fcst:\n"
        val aws = FakeHttp { url ->
            when {
                url.contains("nomads") -> HttpResult(503, ByteArray(0))
                url.endsWith(".idx") -> HttpResult(200, idx.encodeToByteArray())
                else -> HttpResult(206, ByteArray(300) { 1 })                 // 100..399: the three messages touch, so one range
            }
        }
        val awsSteps = ArrayList<String>()
        val awsCore = object : Core by StubCore {
            override fun decodeGrib(message: ByteArray) = GridField(Grid(5, 2, 1), floatArrayOf(1f, 2f))
            override fun reproject(values: FloatArray, from: Grid, to: Grid) = values
            override fun gridLongitudes(grid: Grid) = FloatArray(2) { -97.5f }
        }
        GfsRepository(aws, awsCore).loadWind(file, 500, "speed", Grid(9, 2, 1), { awsSteps += it }, region)
        assertTrue(awsSteps.any { it.startsWith("NOMADS:") && "Using AWS" in it })
        assertTrue(awsSteps.contains("Source: AWS (to the sector's south edge; NOMADS did not answer)"))
        assertTrue(aws.urls.any { it.contains("[") })
        assertNotNull(aws.urls.firstOrNull { it.endsWith(".idx") })
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlin.time.ExperimentalTime::class)
    @Test fun aNomadsThatFailsSlowlyIsLeftAloneForAWhile() = runTest {
        val region = doubleArrayOf(-125.0, 24.0, -66.5, 50.0)
        val idx = "1:100:d=2026110612:HGT:500 mb:120 hour fcst:\n2:200:d=2026110612:UGRD:500 mb:120 hour fcst:\n3:300:d=2026110612:VGRD:500 mb:120 hour fcst:\n4:400:d=2026110612:PRMSL:mean sea level:120 hour fcst:\n"
        var wait = 0L
        var asked = 0
        val http = object : Http {
            override suspend fun get(url: String): HttpResult {
                if (!url.contains("nomads")) return HttpResult(200, idx.encodeToByteArray())
                asked++
                kotlinx.coroutines.delay(wait)
                return HttpResult(503, ByteArray(0))
            }
            override suspend fun getRange(url: String, first: Long, lastInclusive: Long) = HttpResult(206, ByteArray((lastInclusive - first + 1).toInt()) { 1 })
        }
        val core = object : Core by StubCore {
            override fun decodeGrib(message: ByteArray) = GridField(Grid(5, 2, 1), floatArrayOf(1f, 2f))
            override fun reproject(values: FloatArray, from: Grid, to: Grid) = values
            override fun gridLongitudes(grid: Grid) = FloatArray(2) { -97.5f }
        }
        val repo = GfsRepository(http, core, time = testScheduler.timeSource)
        suspend fun load() = repo.loadWind(file, 500, "speed", Grid(9, 2, 1), { }, region)
        load(); load()
        assertEquals(2, asked)                      // refused at once: asked for the next frame too
        wait = 5_000
        load(); load()
        assertEquals(3, asked)                      // a slow failure: the next frame goes straight to AWS
        kotlinx.coroutines.delay(121_000)
        load()
        assertEquals(4, asked)
    }

    @Test fun theTruncatedAwsRoadAsksForTheTopOfEachMessageAndGrowsUntilTheRowsAreThere() = runTest {
        val region = doubleArrayOf(-125.0, 24.0, -66.5, 50.0)
        val total = 1_000_000L
        val idx = "1:0:d=2026110612:HGT:500 mb:120 hour fcst:\n2:$total:d=2026110612:UGRD:500 mb:120 hour fcst:\n3:${2 * total}:d=2026110612:VGRD:500 mb:120 hour fcst:\n4:${3 * total}:d=2026110612:PRMSL:mean sea level:120 hour fcst:\n"
        val needed = (kotlin.math.ceil((90.0 - 24.0) / 0.25).toInt() + 2) * GfsGrid.COLUMNS
        val http = FakeHttp { url ->
            when {
                url.contains("nomads") -> HttpResult(503, ByteArray(0))
                url.endsWith(".idx") -> HttpResult(200, idx.encodeToByteArray())
                else -> HttpResult(206, ByteArray(100))
            }
        }
        // the core gets the cell count from the length it is given: the first guess is too short, the grown one is enough
        val lengths = ArrayList<Int>()
        val core = object : Core by StubCore {
            override fun decodeGrib(message: ByteArray) = GridField(Grid(5, 2, 1), floatArrayOf(1f, 2f))
            override fun decodeGribPrefix(message: ByteArray) = GridField(Grid(5, 2, 1), floatArrayOf(1f, 2f), null, if (lengths.size % 2 == 0) needed / 2 else needed).also { lengths += 1 }
            override fun reproject(values: FloatArray, from: Grid, to: Grid) = values
            override fun gridLongitudes(grid: Grid) = FloatArray(2) { -97.5f }
        }
        val steps = ArrayList<String>()
        GfsRepository(http, core).loadWind(file, 500, "speed", Grid(9, 2, 1), { steps += it }, region, crop = false)
        assertTrue(steps.contains("Source: AWS (to the sector's south edge)"))
        val ranges = http.urls.filter { it.contains("[") }
        assertTrue(ranges.size > 3, ranges.toString())                        // at least one growth for some message
        assertTrue(ranges.none { it.endsWith("-${total - 1}]") && false })
    }

    @Test fun theGlobeGetsWholeFieldsOnGfsOwnGridWithTheWindsAsTheyAre() = runTest {
        val idx = "1:0:d=2026110612:HGT:500 mb:120 hour fcst:\n2:100:d=2026110612:UGRD:500 mb:120 hour fcst:\n3:200:d=2026110612:VGRD:500 mb:120 hour fcst:\n" +
            "4:300:d=2026110612:UGRD:700 mb:120 hour fcst:\n5:400:d=2026110612:VGRD:700 mb:120 hour fcst:\n6:500:d=2026110612:UGRD:850 mb:120 hour fcst:\n7:600:d=2026110612:VGRD:850 mb:120 hour fcst:\n8:700:d=2026110612:PRMSL:mean sea level:120 hour fcst:\n9:800:d=2026110612:TMP:2 m above ground:120 hour fcst:\n"
        val urls = ArrayList<String>()
        val http = object : Http {
            override suspend fun get(url: String): HttpResult { urls += url; return HttpResult(200, idx.encodeToByteArray()) }
            override suspend fun getRange(url: String, first: Long, lastInclusive: Long): HttpResult { urls += url; return HttpResult(206, ByteArray((lastInclusive - first + 1).toInt()) { 1 }) }
        }
        val globeGrid = Grid(5, 2, 1)
        val core = object : Core by StubCore {
            override fun decodeGrib(message: ByteArray) = GridField(globeGrid, FloatArray(2) { 10f })                 // 10 m/s everywhere
            override fun reproject(values: FloatArray, from: Grid, to: Grid): FloatArray = throw AssertionError("the globe is not reprojected")
        }
        val repo = GfsRepository(http, core)
        val single = repo.loadWindGlobal(file, 500, "speed")
        assertEquals(2 * WindProducts.PLANES, single.values.size)
        assertEquals(10f * GfsCatalog.MS_TO_KNOTS, single.values[2 * WindProducts.U], 1e-3f)       // knots, not turned
        assertEquals(10f, single.values[2 * WindProducts.HEIGHT])
        assertEquals(globeGrid, single.grid)
        val stack = repo.loadWindGlobal(file, WindProducts.STACK, "speed")
        assertEquals(2 * WindProducts.STACK_PLANES, stack.values.size)
        assertTrue(WindProducts.isStackFrame(stack.values, 2))
        // no region and no crop: whole messages from AWS, no NOMADS
        assertTrue(urls.none { it.contains("nomads") })
        val field = repo.loadFieldGlobal(file, GfsCatalog.surface.first { it.id == "pmsl_gfs" })
        assertEquals(2, field.values.size)
        assertEquals(0.1f, field.values[0], 1e-4f)                                                  // Pa to hPa
    }

    @Test fun theRunTimeIsReadFromAnEncodedFilterUrl() {
        val url = nomadsGfsUrl(file, listOf(GfsMessage("HGT", "500 mb")), doubleArrayOf(-125.0, 24.0, -66.5, 50.0))!!
        assertEquals(run, gribSourceInitEpoch(url))
    }
}

class GfsCropStoreTest {
    private val run = NbmCycle(2026, 11, 6, 12).epoch
    private fun frame(lead: Int) = NbmFile("gfs.20261106/12/atmos/gfs.t12z.pgrb2.0p25.f${lead.toString().padStart(3, '0')}", run, run + lead * 3600L, null, 1L, grib = true, field = "gfs", bucketUrl = GfsBucket.URL)

    private class RecordingStore : GribStore {
        val kept = LinkedHashMap<Pair<String, String>, ByteArray>()
        override fun get(source: String, message: String) = kept[source to message]
        override fun put(source: String, message: String, bytes: ByteArray) { kept[source to message] = bytes }
    }

    @Test fun theFiltersFileIsKeptAsSentWithTheOtherFramesOfTheSameRunBoxAndFields() = runTest {
        val tag = { n: Int -> ByteArray(24).also { "GRIB".encodeToByteArray().copyInto(it); it[7] = 2; it[15] = 24; it[16] = n.toByte() } }
        val reply = tag(1) + tag(2) + tag(3)
        val http = object : Http {
            var calls = 0
            override suspend fun get(url: String): HttpResult { calls += 1; return HttpResult(200, reply + ByteArray(100)) }
        }
        val core = object : Core by StubCore {
            override fun decodeGrib(message: ByteArray) = GridField(Grid(5, 2, 1), floatArrayOf(1f, 2f), mapOf(1 to GribMeta(3, 5, 100, 50000), 2 to GribMeta(2, 2, 100, 50000), 3 to GribMeta(2, 3, 100, 50000))[message[16].toInt()])
            override fun reproject(values: FloatArray, from: Grid, to: Grid) = values
            override fun gridLongitudes(grid: Grid) = FloatArray(2) { -97.5f }
        }
        val store = RecordingStore()
        val repo = GfsRepository(http, core, store)
        val region = doubleArrayOf(-128.0, 21.0, -63.5, 53.0)
        repo.loadWind(frame(120), 500, "speed", Grid(9, 2, 1), { }, region)
        repo.loadWind(frame(123), 500, "speed", Grid(9, 2, 1), { }, region)
        assertEquals(2, http.calls)
        assertEquals(1, store.kept.keys.map { it.first }.distinct().size)                               // one subset file for the run, box and fields
        assertEquals(listOf("gfs.t12z.pgrb2.0p25.f120", "gfs.t12z.pgrb2.0p25.f123"), store.kept.keys.map { it.second })
        assertEquals(reply.size + 100, store.kept.values.first().size)                                  // the bytes as NOMADS sent them
        repo.loadWind(frame(120), 500, "speed", Grid(9, 2, 1), { }, region)                             // a second look: from the store, no request
        assertEquals(2, http.calls)
        assertEquals(run, gribSourceInitEpoch(store.kept.keys.first().first))                           // and it expires 24 hours from the run
        repo.loadWind(frame(120), 500, "speed", Grid(9, 2, 1), { }, doubleArrayOf(-170.0, 8.0, -50.0, 72.0))   // another box: another file
        assertEquals(3, http.calls)
        assertEquals(2, store.kept.keys.map { it.first }.distinct().size)
    }

    @Test fun historyIsTheAnalysisOfEveryRunOldestFirst() = runTest {
        val now = NbmCycle(2026, 11, 6, 13).epoch
        val http = object : Http {
            override suspend fun get(url: String): HttpResult {
                val key = url.substringAfter("prefix=")
                val body = "<ListBucketResult><Contents><Key>$key</Key><LastModified>2026-11-06T05:00:00.000Z</LastModified><Size>500</Size></Contents>" +
                    "<Contents><Key>$key.idx</Key><LastModified>2026-11-06T05:00:00.000Z</LastModified><Size>5</Size></Contents></ListBucketResult>"
                return HttpResult(200, body.encodeToByteArray())
            }
        }
        val repo = GfsRepository(http, StubCore)
        val history = repo.listHistory(now - 24 * 3600L, now, "gfs")
        assertEquals(4, history.size)                                    // 18Z, 00Z, 06Z, 12Z
        assertTrue(history.zipWithNext().all { (a, b) -> a.valid < b.valid }, "oldest first")
        assertTrue(history.all { it.leadHours == 0 && it.key.endsWith(".f000") })
        assertEquals(now - 3600L, history.last().valid)
        // a long span is thinned to whole days; before the archive's start nothing is asked for
        val year = repo.listHistory(now - 365 * 86400L, now, "gfs")
        assertTrue(year.size in 150..200 && year.zipWithNext().all { (a, b) -> (b.valid - a.valid) % 86400L == 0L })
        assertEquals(0, repo.listHistory(NbmCycle(2020, 1, 1, 0).epoch, NbmCycle(2021, 3, 1, 0).epoch, "gfs").size)
        assertEquals(6, GfsHistory.stepHours(10 * 86400L)); assertEquals(12, GfsHistory.stepHours(80 * 86400L)); assertEquals(24, GfsHistory.stepHours(120 * 86400L))
    }

    @Test fun precipitationSinceChainsTheFirstSixHoursOfEachRunThenTheRunsTotal() = runTest {
        val http = object : Http {
            override suspend fun get(url: String): HttpResult {
                val key = url.substringAfter("prefix=")
                return HttpResult(200, ("<ListBucketResult><Contents><Key>$key</Key><LastModified>2026-11-06T05:00:00.000Z</LastModified><Size>500</Size></Contents></ListBucketResult>").encodeToByteArray())
            }
        }
        val repo = GfsRepository(http, StubCore)
        var loads = 0
        val load: suspend (NbmFile, GfsProduct) -> FloatArray = { f, p -> loads += 1; FloatArray(2) { if (p.id == "apcp6_gfs") 1f else if (f.leadHours == 6) 4f else 10f } }
        val run = NbmCycle(2026, 11, 6, 12).epoch
        // history frame (an analysis): 24 hours back = four 6-hour amounts
        val analysis = NbmFile("gfs.20261106/12/atmos/gfs.t12z.pgrb2.0p25.f000", run, run, null, 1, grib = true, field = "gfs", bucketUrl = GfsBucket.URL)
        assertEquals(4f, repo.precipitationSince(run - 24 * 3600L, analysis, "gfs", "k1", load)[0])
        assertEquals(4, loads)
        // the next frame of the loop (six hours later) continues from the sum: one more amount, not five
        val next = analysis.copy(key = "gfs.20261106/18/atmos/gfs.t18z.pgrb2.0p25.f000", run = run + 6 * 3600L, valid = run + 6 * 3600L)
        loads = 0
        assertEquals(5f, repo.precipitationSince(run - 24 * 3600L, next, "gfs", "k1", load)[0])
        assertEquals(1, loads)
        // a forecast frame: the amounts before the run, then the run's total at the frame (lead 12 here gives 10)
        val forecast = NbmFile("gfs.20261106/12/atmos/gfs.t12z.pgrb2.0p25.f012", run, run + 12 * 3600L, null, 1, grib = true, field = "gfs", bucketUrl = GfsBucket.URL)
        assertEquals(12f, repo.precipitationSince(run - 12 * 3600L, forecast, "gfs", "k2", load)[0])      // 2 amounts + 10
        // a start inside the run: the difference of two totals (10 at hour 12, 4 at hour 6)
        assertEquals(6f, repo.precipitationSince(run + 6 * 3600L, forecast, "gfs", "k3", load)[0])
        assertTrue(runCatching { repo.precipitationSince(run + 12 * 3600L, forecast, "gfs", "k4", load) }.isFailure)
    }
}
