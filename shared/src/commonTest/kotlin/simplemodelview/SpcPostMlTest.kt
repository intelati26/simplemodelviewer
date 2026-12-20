package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpcPostMlTest {
    private val listing = """<a href="spc_post.t00z.gefsmlp_severe_std.f084.grib2">x</a> <a href="spc_post.t00z.gefsmlp_severe_std.f108.grib2">x</a>
        <a href="spc_post.t12z.gefsmlp_severe_std.f072.grib2">x</a> <a href="spc_post.t00z.gefsmlp_severe_sig.f084.grib2">x</a> <a href="spc_post.t00z.gefsmlp_hail_std.f036.grib2">x</a>"""

    @Test fun parsesOnlyTheProductAndTheRunTimes() {
        val files = SpcPostMl.parse(listing, "20261214", "severe_std")
        assertEquals(listOf(84, 108, 72), files.map { it.lead })
        assertEquals(epochOf(2026, 12, 14, 12, 0, 0), files[2].run)
        assertEquals("https://nomads.ncep.noaa.gov/pub/data/nccf/com/spc_post/prod/spc_post.20261214/gefs_mlp/spc_post.t00z.gefsmlp_severe_std.f084.grib2", files[0].url)
    }

    @Test fun picksTheNewestRunWhoseDayEndsWhenTheDayDoes() {
        val files = SpcPostMl.parse(listing, "20261214", "severe_std")
        val end = epochOf(2026, 12, 17, 12, 0, 0)          // 00Z run + 84 h and 12Z run + 72 h
        assertEquals(epochOf(2026, 12, 14, 12, 0, 0), SpcPostMl.pick(files, end)?.run)
        assertNull(SpcPostMl.pick(files, epochOf(2026, 12, 25, 12, 0, 0)))
    }

    private fun grid(rows: List<String>): FloatArray = rows.reversed().flatMap { r -> r.map { if (it == '.') 0f else (it - '0').toFloat() } }.toFloatArray()

    @Test fun oneBumpIsOneRingAroundIt() {
        val g = grid(listOf(".....", ".555.", ".555.", "....."))
        val polygons = SpcPostMl.regions(g, 5, 4, 5f, 0.0, 1.0, 0.0, 1.0)
        assertEquals(1, polygons.size)
        assertEquals(1, polygons[0].size)                       // no hole
        val ring = polygons[0][0]
        assertEquals(ring[0], ring[ring.size - 2]); assertEquals(ring[1], ring[ring.size - 1])      // closed
        // a cell exactly at the level puts the ring on its center: the box of the ring is the box of the cells' centers
        val lats = (ring.indices step 2).map { ring[it] }; val lons = (ring.indices step 2).map { ring[it + 1] }
        assertEquals(1.0, lats.min()); assertEquals(2.0, lats.max()); assertEquals(1.0, lons.min()); assertEquals(3.0, lons.max())
    }

    @Test fun aLowCenterIsAHoleOfItsRing() {
        val g = grid(listOf(".......", ".55555.", ".5...5.", ".55555.", "......."))
        val polygons = SpcPostMl.regions(g, 7, 5, 5f, 0.0, 1.0, 0.0, 1.0)
        assertEquals(1, polygons.size)
        assertEquals(2, polygons[0].size)                       // the outer ring and the hole
    }

    @Test fun twoSeparateBumpsAreTwoPolygons() {
        val g = grid(listOf("5...5"))
        assertEquals(2, SpcPostMl.regions(g, 5, 1, 5f, 0.0, 1.0, 0.0, 1.0).size)
    }

    @Test fun nothingAboveTheLevelGivesNoShape() {
        val data = SpcPostMl.outlook(FloatArray(20) { 0.5f }, 5, 4, 0.0, 1.0, 0.0, 1.0, 0L, 86400L)
        assertEquals(0, data.shapes.size)
        val bump = SpcPostMl.outlook(grid(listOf(".....", ".333.", ".....")), 5, 3, 0.0, 1.0, 0.0, 1.0, 0L, 86400L)
        assertEquals(listOf("1%", "2%"), bump.shapes.map { it.title })      // 3% reaches the 1% and 2% levels, not 5%
    }

    @Test fun thunderFilesAreInTheirOwnFolderAndNamed() {
        val listing = """<a href="spc_post.t00z.gefsct.f036.grib2">x</a> <a href="spc_post.t00z.gefsct.f204.grib2">x</a> <a href="spc_post.t12z.gefsct.f024.grib2">x</a> <a href="spc_post.t00z.gefsmlp_severe_std.f084.grib2">x</a>"""
        val files = SpcPostMl.parse(listing, "20261215", SpcPostMl.THUNDER)
        assertEquals(listOf(36, 204, 24), files.map { it.lead })
        assertEquals("https://nomads.ncep.noaa.gov/pub/data/nccf/com/spc_post/prod/spc_post.20261215/gefsct/spc_post.t00z.gefsct.f036.grib2", files[0].url)
        assertEquals(epochOf(2026, 12, 16, 12, 0, 0), SpcPostMl.pick(files, epochOf(2026, 12, 16, 12, 0, 0))?.end)       // 00Z + 36 h and 12Z + 24 h both end at 12Z the next day: the newest run
        assertEquals(epochOf(2026, 12, 15, 12, 0, 0), SpcPostMl.pick(files, epochOf(2026, 12, 16, 12, 0, 0))?.run)
    }

    @Test fun anyGridCanBeTracedThroughAPlaceFunction() {
        // a grid whose cells are not evenly spaced in latitude and longitude (here: the longitude doubles with the column): the rings follow the function
        val g = grid(listOf(".....", ".555.", ".555.", "....."))
        val polygons = SpcPostMl.regionsAt(g, 5, 4, 5f) { x, y -> doubleArrayOf(y * 1.0, x * x) }
        val ring = polygons[0][0]
        val lons = (ring.indices step 2).map { ring[it + 1] }
        assertEquals(1.0, lons.min()); assertEquals(9.0, lons.max())        // columns 1 and 3 at x * x
        // the thunder levels: 10% steps, a 35% region reaches the 10, 20 and 30% shapes
        val data = SpcPostMl.outlookAt(SpcPostMl.THUNDER, FloatArray(9) { if (it == 4) 35f else 0f }, 3, 3, 0L, 86400L) { x, y -> doubleArrayOf(y, x) }
        assertEquals(listOf("10%", "20%", "30%"), data.shapes.map { it.title })
    }

    @Test fun theMachineLearningLevelsAreSpcsAnySevereScale() {
        assertEquals(listOf(1, 2, 5, 15, 30, 45, 60), SpcPostMl.scale.map { it.first })
        assertEquals(0x8B4726, SpcPostMl.lineColor(5))
        assertEquals(0xFF9600, SpcPostMl.lineColor(15))
        assertEquals(0xFF0000, SpcPostMl.lineColor(30))
    }
}
