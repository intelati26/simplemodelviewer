package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HourlyTest {

    private val idx = """
        1:0:d=2026120900:REFC:entire atmosphere:6 hour fcst:
        5:1189506:d=2026120900:VIS:surface:6 hour fcst:
        71:44770717:d=2026120900:TMP:2 m above ground:6 hour fcst:
        74:48742309:d=2026120900:DPT:2 m above ground:6 hour fcst:
        84:61609909:d=2026120900:APCP:surface:0-6 hour acc fcst:
        90:62115723:d=2026120900:APCP:surface:5-6 hour acc fcst:
        108:76167939:d=2026120900:CAPE:surface:6 hour fcst:
    """.trimIndent()

    @Test fun runNamesFollowTheBucket() {
        val run = HourlyRun(HourlyModel.HRRR, 1_796_774_400L)          // 2026-12-09 00Z
        assertEquals("20261209", run.day)
        assertEquals("hrrr.20261209/conus/hrrr.t00z.wrfsfcf06.grib2", run.key(6))
        assertEquals(48, run.maxLead)
        assertEquals(18, HourlyRun(HourlyModel.HRRR, run.epoch + 5 * 3600).maxLead)       // an hourly run goes out to 18 hours
        assertEquals(run.epoch + 6 * 3600, run.valid(6))
        assertEquals(run, HourlyRun.atOrBefore(HourlyModel.HRRR, run.epoch + 3599))
    }

    @Test fun rrfsRunsWriteHourlyOrOnlySubHourlyFiles() {
        val base = 1_796_774_400L
        val main = HourlyRun(HourlyModel.RRFS, base + 6 * 3600)
        assertEquals("rrfs.20261209/06/rrfs.t06z.2dfld.3km.f003.conus.grib2", main.key(3))
        assertEquals(84, main.maxLead)
        assertEquals("https://noaa-rrfs-ops-pds.s3.amazonaws.com/rrfs.20261209/06/rrfs.t06z.2dfld.3km.f", "${main.model.bucket}/${main.filesPrefix}")
        val third = HourlyRun(HourlyModel.RRFS, base + 9 * 3600)
        assertEquals(18, third.maxLead)
        assertEquals(0, third.firstLead)
        val off = HourlyRun(HourlyModel.RRFS, base + 17 * 3600)
        assertEquals("rrfs.20261209/17/rrfs.t17z.2dfld.3km.subh.f003.conus.grib2", off.key(3))
        assertEquals(1, off.firstLead)
        assertEquals("rrfs.20261209/17/rrfs.t17z.2dfld.3km.subh.f", off.filesPrefix)
        assertEquals("rrfs.20261209/06/rrfs.t06z.prslev.3km.f003.conus.grib2", main.pressureKey(3))
        assertNull(off.pressureKey(3))                                                      // the off-hour runs have no pressure levels
        assertEquals("hrrr.20261209/conus/hrrr.t17z.wrfprsf03.grib2", HourlyRun(HourlyModel.HRRR, base + 17 * 3600).pressureKey(3))
    }

    private fun product(model: HourlyModel, id: String) = HourlyCatalog.byId(model, id)!!
    private fun found(entries: List<GribIndexEntry>, model: HourlyModel, id: String, lead: Int) = findGfsMessage(entries, product(model, id).wanted.first(), lead)

    @Test fun messagesAreFoundByTheirIndexWords() {
        val entries = parseGribIndex(idx)
        assertEquals(44770717L to 48742308L, found(entries, HourlyModel.HRRR, "t2m_gfs", 6))
        assertEquals(62115723L to 76167938L, found(entries, HourlyModel.HRRR, "apcp1_hourly", 6))    // the hour's rain, not the total since the start
        assertEquals(61609909L to 62115722L, found(entries, HourlyModel.HRRR, "apcptot_gfs", 6))
        assertEquals(0L to 1189505L, found(entries, HourlyModel.HRRR, "refc_gfs", 6))
        assertNull(found(entries, HourlyModel.HRRR, "t2m_gfs", 7))
        assertNotNull(found(entries, HourlyModel.HRRR, "cape_gfs", 6))
    }

    @Test fun theListIsTheGfsSurfaceListWithTheModelsWords() {
        val rrfs = HourlyCatalog.products(HourlyModel.RRFS)
        assertEquals(rrfs.map { it.id }.toSet().size, rrfs.size)
        assertTrue("t2m_gfs" in rrfs.map { it.id } && "ptype_gfs" in rrfs.map { it.id } && "mucape_gfs" in rrfs.map { it.id })
        assertEquals("MSLET", product(HourlyModel.RRFS, "pmsl_gfs").message!!.variable)
        assertEquals("MSLMA", product(HourlyModel.HRRR, "pmsl_gfs").message!!.variable)
        assertEquals("entire atmosphere (considered as a single layer)", product(HourlyModel.RRFS, "refc_gfs").message!!.level)
        assertEquals("entire atmosphere", product(HourlyModel.HRRR, "refc_gfs").message!!.level)
    }

    @Test fun listingGivesTheHoursOfARun() {
        val xml = "<ListBucketResult><Contents><Key>hrrr.20261209/conus/hrrr.t00z.wrfsfcf00.grib2</Key><Size>140000000</Size></Contents>" +
            "<Contents><Key>hrrr.20261209/conus/hrrr.t00z.wrfsfcf00.grib2.idx</Key><Size>20000</Size></Contents>" +
            "<Contents><Key>hrrr.20261209/conus/hrrr.t00z.wrfsfcf01.grib2</Key><Size>150000000</Size></Contents></ListBucketResult>"
        assertEquals(listOf(0 to 140000000L, 1 to 150000000L), parseHourlyLeads(xml))
        val rrfs = "<Contents><Key>rrfs.20261209/06/rrfs.t06z.2dfld.3km.f002.conus.grib2</Key><Size>5</Size></Contents><Contents><Key>rrfs.20261209/06/rrfs.t06z.2dfld.3km.f002.conus.grib2.idx</Key><Size>5</Size></Contents>"
        assertEquals(listOf(2 to 5L), parseHourlyLeads(rrfs))
    }

    @Test fun gustIsInKnots() {
        assertEquals(19.44f, product(HourlyModel.HRRR, "gust_hourly").convert(10f), 1e-2f)
    }

    @Test fun theTenMeterWindIsTheSpeedOfItsComponentsInKnots() {
        val p = product(HourlyModel.HRRR, HourlyCatalog.WIND10)
        assertEquals(listOf("UGRD", "VGRD"), p.wanted.map { it.variable })
        assertEquals(9.72f, p.combine!!(listOf(floatArrayOf(3f), floatArrayOf(-4f)))[0], 1e-2f)
        assertTrue(HourlyCatalog.hasBarbs(HourlyCatalog.WIND10) && HourlyCatalog.hasBarbs("gust_hourly") && !HourlyCatalog.hasBarbs("t2m_gfs"))
    }

    @Test fun anOffHourRrfsRunHasOnlyWhatItsSubHourlyFilesHave() {
        val base = 1_796_774_400L
        val off = HourlyCatalog.products(HourlyRun(HourlyModel.RRFS, base + 17 * 3600))
        assertTrue(off.none { it.id == "apcp1_hourly" || it.id == "srh3_hourly" })
        assertEquals("UPHL", off.first { it.id == HourlyCatalog.UH25 }.message!!.variable)
        val main = HourlyCatalog.products(HourlyRun(HourlyModel.RRFS, base + 18 * 3600))
        assertEquals("MXUPHL", main.first { it.id == HourlyCatalog.UH25 }.message!!.variable)
        assertTrue(main.any { it.id == "srh3_hourly" })
    }

    @Test fun heightsAndWindsComeFromThePressureFile() {
        val products = HourlyCatalog.products(HourlyModel.HRRR)
        val wind = products.filter { it.pressureFile }
        assertEquals((HourlyCatalog.windLevels + WindProducts.STACK).flatMap { l -> WindProducts.colors.map { c -> WindProducts.id(l, c) } }, wind.map { it.id })
        // a color from the level's own file, one from the surface file
        val temp = wind.first { it.id == WindProducts.id(850, WindProducts.colors.first { c -> c.key == "tlev" }) }
        assertEquals(listOf("HGT", "UGRD", "VGRD", "TMP"), temp.wanted.map { it.variable })
        assertEquals("850 mb", temp.wanted.last().level)
        val t2m = wind.first { it.id == WindProducts.id(850, WindProducts.colors.first { c -> c.key == "t2m" }) }
        assertEquals("2 m above ground", t2m.wanted.last().level)
        val absv = wind.first { it.id == WindProducts.id(500, WindProducts.colors.first { c -> c.key == "absv" }) }
        assertEquals("ABSV", absv.wanted.last().variable)
        assertEquals("500 mb Height and Wind Barbs over Absolute vorticity", absv.title)
        // the stack: the 500 mb height, the u and v of 850, 700 and 500 mb, then the color (here the speed has none)
        val stack = wind.first { it.id == WindProducts.id(WindProducts.STACK) }
        assertEquals(listOf("HGT", "UGRD", "VGRD", "UGRD", "VGRD", "UGRD", "VGRD"), stack.wanted.map { it.variable })
        assertEquals(listOf("500 mb", "850 mb", "850 mb", "700 mb", "700 mb", "500 mb", "500 mb"), stack.wanted.map { it.level })
        val cellsS = 3
        val packed = stack.combine!!(listOf(FloatArray(cellsS) { 5500f }) + (1..6).map { j -> FloatArray(cellsS) { j.toFloat() } })
        assertEquals(cellsS * WindProducts.STACK_PLANES, packed.size)
        assertEquals(5500f, packed[WindProducts.HEIGHT * cellsS])
        assertEquals(1f * GfsCatalog.MS_TO_KNOTS, packed[WindProducts.stackU(0) * cellsS], 1e-4f)
        assertEquals(6f * GfsCatalog.MS_TO_KNOTS, packed[WindProducts.stackV(2) * cellsS], 1e-4f)
        val p925 = wind.first { it.id == WindProducts.id(925) }
        assertEquals(listOf("HGT", "UGRD", "VGRD"), p925.wanted.map { it.variable })
        assertTrue(p925.wanted.all { it.level == "925 mb" })
        // the planes of a wind product: speed, height, u, v (knots from m/s)
        val cells = 4
        val out = p925.combine!!(listOf(FloatArray(cells) { 3000f }, FloatArray(cells) { 10f }, FloatArray(cells) { 0f }))
        assertEquals(cells * WindProducts.PLANES, out.size)
        assertEquals(10f * GfsCatalog.MS_TO_KNOTS, out[WindProducts.SPEED * cells], 1e-4f)
        assertEquals(3000f, out[WindProducts.HEIGHT * cells])
        assertEquals(10f * GfsCatalog.MS_TO_KNOTS, out[WindProducts.U * cells], 1e-4f)
        // a run with no pressure-level files (an RRFS run with sub-hourly files only) has none of them
        val off = HourlyRun(HourlyModel.RRFS, 1797292800L + 3 * 3600L)
        if (!off.hasPressureFiles) assertTrue(HourlyCatalog.products(off).none { it.pressureFile })
        assertTrue(HourlyCatalog.products(HourlyRun(HourlyModel.HRRR, 1797292800L)).any { it.pressureFile })
    }

    @Test fun helicityLinesAreNeverDrawnAtZero() {
        // the instantaneous helicity wavers about 0 away from storms: no line there, and one ring each at 50 and 100 round a storm
        val n = 60
        val v = FloatArray(n * n) { i -> val c = i % n - 30; val r = i / n - 30; (if ((i % n / 5 + i / n / 5) % 2 == 0) 3f else -3f) + 140f * kotlin.math.exp(-(c * c + r * r) / 60f) }
        val grid = Grid(1, n, n)
        val lines = Contours.lines(v, grid, View("t", 0, 0, n, n, 1, 1, grid), Style(), HourlyCatalog.uhLines)
        assertEquals(listOf(50.0, 100.0), lines.map { it.level }.sorted())
        assertEquals(listOf(false, true), lines.sortedBy { it.level }.map { it.bold })
    }
}
