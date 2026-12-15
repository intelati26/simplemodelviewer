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
}
