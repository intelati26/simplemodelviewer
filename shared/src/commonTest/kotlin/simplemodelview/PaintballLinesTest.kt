package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PaintballLinesTest {
    @Test fun maskHasOneBitPerMemberAtOrAboveTheThreshold() {
        val a = floatArrayOf(10f, 40f, Float.NaN)
        val b = floatArrayOf(45f, 39f, Float.NaN)
        val mask = PaintballLines.mask(listOf(a, b), 40f)
        assertEquals(2f, mask[0])          // only member 1
        assertEquals(1f, mask[1])          // only member 0
        assertTrue(mask[2].isNaN())        // no member has data
        val share = PaintballLines.percent(mask, 2)
        assertEquals(listOf(50f, 50f), share.take(2))
        assertEquals(100f, PaintballLines.percent(floatArrayOf(3f), 2)[0])
        assertTrue(share[2].isNaN())
    }

    @Test fun blurKeepsAFlatFieldAndSpreadsAPeak() {
        val flat = FloatArray(20 * 10) { 40f }
        assertTrue(PaintballLines.blur(flat, 20, 10, 3).all { kotlin.math.abs(it - 40f) < 1e-3f })
        val peak = FloatArray(21 * 21).also { it[10 * 21 + 10] = 100f }
        val soft = PaintballLines.blur(peak, 21, 21, 3)
        assertTrue(soft[10 * 21 + 10] < 100f && soft[10 * 21 + 13] > 0f)
        val gap = floatArrayOf(10f, Float.NaN, 10f)
        assertTrue(PaintballLines.blur(gap, 3, 1, 1)[1].isNaN())
    }

    @Test fun neighborhoodShareCountsAMemberWithinTheRadius() {
        val cols = 9
        val mask = FloatArray(cols) { 0f }
        mask[0] = 1f            // member 0 reaches the threshold in cell 0
        mask[8] = 2f            // member 1 in cell 8
        val share = PaintballLines.neighborhoodPercent(mask, cols, 1, 2, 2)
        assertEquals(50f, share[2])     // within 2 cells of member 0 only
        assertEquals(0f, share[4])      // too far from both
        assertEquals(50f, share[6])
    }

    @Test fun theShareAtACellIsThatOfTheWholeField() {
        val cols = 90; val rows = 70
        val mask = FloatArray(cols * rows) { i -> if (i % 97 == 0) 1f else if (i % 211 == 0) 6f else 0f }
        mask[5] = Float.NaN
        val whole = PaintballLines.blur(PaintballLines.neighborhoodPercent(mask, cols, rows, 10, PaintballLines.NEIGHBORHOOD), cols, rows, PaintballLines.BLUR_RADIUS)
        for ((c, r) in listOf(0 to 0, 45 to 35, 89 to 69, 30 to 2, 88 to 40))
            assertEquals(whole[r * cols + c], PaintballLines.smoothedShareAt(mask, cols, rows, 10, c, r), 0.01f)
        assertTrue(PaintballLines.smoothedShareAt(mask, cols, rows, 10, 5, 0).isNaN())
    }

    @Test fun specsAreFoundById() {
        assertEquals("cref", PaintballLines.spec("pbl_cref")?.source)
        assertEquals(null, PaintballLines.spec("cref"))
        assertEquals(Groups.STORM, Groups.of("pbl_uh25", false))
    }

    @Test fun discussionGraphicUrls() {
        assertEquals("https://www.spc.noaa.gov/products/md/mcd2437.png", discussionImageUrl("2437", spc = true))
        assertEquals("https://www.wpc.ncep.noaa.gov/metwatch/images/mcd0051.gif", discussionImageUrl("51", spc = false))
    }

    @Test fun spcsOwnProbabilityIsUsedForTheFrameItWasHeldFor() {
        val cols = 4; val rows = 4
        val mask = FloatArray(cols * rows).also { it[5] = 1f }
        val computed = PaintballLines.share(mask, cols, rows, 1)
        val spc = FloatArray(cols * rows) { 42f }
        PaintballLines.hold(mask, spc)
        assertTrue(spc === PaintballLines.share(mask, cols, rows, 1))
        assertEquals(42f, PaintballLines.smoothedShareAt(mask, cols, rows, 1, 1, 1))
        val other = mask.copyOf()                                                      // another frame is worked out from its members
        assertEquals(computed.toList(), PaintballLines.share(other, cols, rows, 1).toList())
    }

    @Test fun theMembersPastTheirLastHourAreTheOnesAskedAbout() {
        // measured on SPC's 06Z run of 2026-12-21, the 4-hour helicity windows (index t ends at hour t + 4): HRRR is there to index 47 and empty from 48, HRRR TL06 to 41 and from 42,
        // HRRR TL12 to 35 and from 36; the instant reflectivity (index t is hour t + 1) has the same indexes
        fun gone(member: Int, hour: Long, window: Int) = member in PaintballLines.pastReach(hour, window)
        for ((member, lastIndex) in listOf(0 to 47, 6 to 41, 8 to 35)) {
            assertEquals(false, gone(member, lastIndex + 4L, 4), "4-h member $member index $lastIndex")
            assertEquals(true, gone(member, lastIndex + 1 + 4L, 4), "4-h member $member index ${lastIndex + 1}")
            assertEquals(false, gone(member, lastIndex + 1L, 1), "instant member $member index $lastIndex")
            assertEquals(true, gone(member, lastIndex + 1 + 1L, 1), "instant member $member index ${lastIndex + 1}")
        }
        assertEquals(emptyList(), PaintballLines.pastReach(12, 1))                         // early: no member is asked about
        assertTrue(PaintballLines.EMPTY_CHUNK_BYTES in 249..16_999)                       // above an empty chunk (248), below the smallest one with data seen (17 000)
    }

    @Test fun aPaintballSpcDrawsWithItsLinesIsOneProductInTheCatalogUnderItsOwnName() {
        val zmeta = """
            {"metadata":{
             "wmax_04h_max_overlap_pb_t020/.zarray":{"shape":[57,1059,1799],"chunks":[1,1059,1799],"dtype":"<i4","fill_value":0,"compressor":{"id":"blosc"}},
             "wmax_04h_max_overlap_pb_t020/.zattrs":{"_ARRAY_DIMENSIONS":["valid_time_4h_overlap","y","x"]},
             "wmax_04h_max_overlap_nmep_r013_t020/.zarray":{"shape":[57,1059,1799],"chunks":[1,1059,1799],"dtype":"<f2","fill_value":"NaN","compressor":{"id":"blosc"}},
             "wmax_04h_max_overlap_nmep_r013_t020/.zattrs":{"_ARRAY_DIMENSIONS":["valid_time_4h_overlap","y","x"]}
            }}
        """.trimIndent()
        val products = Catalog.build(parseZMetadata(zmeta).values)
        val paintball = products.filter { it.id == "wmax_04h_max_overlap_pb_t020" }
        assertEquals(1, paintball.size)
        assertTrue(PaintballLines.isPaintballLines(paintball[0].id))
        assertEquals(Kind.Banded, paintball[0].style.kind)                                   // the lines' own style (the cells are the paintball itself)
        assertEquals("4-h Paintball Updraft Speed > 20 m/s", paintball[0].title)
        assertEquals(1, products.count { it.id == "wmax_04h_max_overlap_nmep_r013_t020" })   // the neighborhood field stays a product of its own
    }

    @Test fun extraMembersAddedToSpcsFieldGiveTheFieldOfAllTheMembers() {
        val cols = 90; val rows = 70; val cells = cols * rows
        fun blob(cx: Int, cy: Int, r: Int) = FloatArray(cells) { val x = it % cols - cx; val y = it / cols - cy; if (x * x + y * y <= r * r) 50f else 0f }
        val store = (0 until 10).map { blob(20 + 5 * it, 25 + 2 * it, 6 + it % 4) }
        val m04 = blob(45, 35, 9)
        val mpas = blob(50, 30, 7)
        val spcMask = PaintballLines.mask(store, 40f)
        val spc = PaintballLines.blur(PaintballLines.neighborhoodPercent(spcMask, cols, rows, 10, PaintballLines.NEIGHBORHOOD), cols, rows, PaintballLines.BLUR_RADIUS)
        for (which in listOf(PaintballLines.REFS_ONLY, PaintballLines.BOTH)) {
            val extras = if (which == PaintballLines.REFS_ONLY) listOf(m04) else listOf(m04, mpas)
            val whole = PaintballLines.mask(store, 40f, extras)
            val want = PaintballLines.blur(PaintballLines.neighborhoodPercent(whole, cols, rows, 10, PaintballLines.NEIGHBORHOOD), cols, rows, PaintballLines.BLUR_RADIUS)
            val added = PaintballLines.withExtras(spcMask, cells, listOf(m04, mpas), 40f, which)
            assertEquals(PaintballLines.memberBits(whole), PaintballLines.memberBits(added))
            val got = PaintballLines.addExtras(spc, added, cols, rows)
            assertTrue(want.indices.all { kotlin.math.abs(want[it] - got[it]) < 0.01f }, "which=$which")
            assertEquals(whole.toList(), added.toList())
        }
        val only = PaintballLines.withExtras(null, cells, listOf(m04, mpas), 40f, PaintballLines.MPAS_ONLY)          // the MPAS runs alone: M04 is left out
        assertEquals(listOf(PaintballLines.STORE_MEMBERS + 1), PaintballLines.memberBits(only))
    }
}
