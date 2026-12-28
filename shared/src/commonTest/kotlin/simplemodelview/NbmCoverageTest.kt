package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NbmCoverageTest {
    @Test fun stepsAreGroupedIntoSegments() {
        val leads = (1..48).toList() + (51..189 step 3).toList() + (195..261 step 6).toList()
        val s = NbmCoverage.segments(leads)
        assertEquals(listOf(Triple(1, 48, 1), Triple(51, 189, 3), Triple(195, 261, 6)), s.map { Triple(it.first, it.last, it.step) })
        assertEquals("hourly to +48 h, 3-hourly to +189 h, 6-hourly to +261 h", NbmCoverage.describe(s))
    }

    @Test fun aLateStartAndASingleStepAreSaid() {
        assertEquals("+9 to +261 h, 6-hourly", NbmCoverage.describe(NbmCoverage.parse("9-261/6")))
        assertEquals("+27 to +267 h, daily", NbmCoverage.describe(NbmCoverage.parse("27-267/24")))
        assertEquals("only +33 h", NbmCoverage.describe(NbmCoverage.parse("33")))
        assertEquals("from +27 h: 6-hourly to +81 h, 12-hourly to +261 h", NbmCoverage.describe(NbmCoverage.parse("27-81/6,93-261/12")))
        assertEquals("", NbmCoverage.describe(emptyList()))
    }

    @Test fun theTableHasTheFieldsOfTheCatalog() {
        // every catalog field that the bucket had on the day the table was made says when it is there
        val known = NbmCatalog.all.count { NbmCoverage.usual(it.id) != null }
        assertTrue(known > NbmCatalog.all.size * 0.9, "$known of ${NbmCatalog.all.size}")
        assertNotNull(NbmCoverage.usual("tstm01"))
        assertEquals("+1 to about +100 h, hourly", NbmCoverage.usual("qpf01"))
        assertEquals("every run", NbmCoverage.runs("qpf01"))
        assertEquals("01, 07, 13 and 19Z runs only", NbmCoverage.runs("snowamt24"))   // the 24, 48 and 72 h snow come with the 01, 07, 13 and 19Z runs
        assertEquals("00, 06, 12 and 18Z runs only", NbmCoverage.runs("tempp10"))
        assertTrue(NbmCoverage.onRun("tempp10", 12) && !NbmCoverage.onRun("tempp10", 13) && NbmCoverage.onRun("snowamt24", 19) && NbmCoverage.onRun("temp", 5))
    }

    @Test fun theShortNoteSaysOnlyWhatIsUnusual() {
        assertEquals(null, NbmCoverage.brief("temp"))                       // every run, the full length
        assertEquals("00/06/12/18Z runs", NbmCoverage.brief("tempp10"))
        assertEquals("to +36 h", NbmCoverage.brief("tstm01"))
        assertEquals("daily", NbmCoverage.brief("maxt"))
        assertEquals("01/07/13/19Z runs", NbmCoverage.brief("snowamt24"))
        assertEquals(null, NbmCoverage.brief("not_a_field"))
    }

    @Test fun aFieldOfSomeRunsIsLookedForOnThoseRuns() {
        // 12Z down to 00Z: while 12Z is arriving, 06Z is the seventh run back
        val cycles = (12 downTo 0).map { NbmCycle(2026, 12, 28, it) }
        assertEquals(listOf(12, 6, 0), NbmCoverage.runsWith("probrhlte20wspdgte15", cycles).map { it.hour })
        assertEquals(listOf(7, 1), NbmCoverage.runsWith("snowamt24", cycles).map { it.hour })
        assertEquals(cycles, NbmCoverage.runsWith("temp", cycles))
        assertEquals(listOf(6, 12, 12, 6), listOf("temp", "probrhlte20wspdgte15", "snowamt24", "not_a_field").map(NbmCoverage::staleHours))
        assertEquals(cycles, NbmCoverage.runsWith("not_a_field", cycles))
        assertEquals(cycles.subList(1, 4), NbmCoverage.runsWith("tempp10", cycles.subList(1, 4)))       // none of the right hour: all, not nothing
    }

    private fun longerOf(id: String): String? = NbmCatalog.all.first { it.id == id }.let { p -> NbmCoverage.longer(NbmCatalog.familyOf(p), p)?.id }

    @Test fun anEarlyFieldPointsToTheLongerWindowOfItsFamily() {
        assertEquals("qpf06", longerOf("qpf01"))
        assertEquals("pop06", longerOf("pop01"))
        assertEquals("tstm06", longerOf("tstm01"))             // the 3 h chance stops at +84 h, the 6 h one goes to +192 h
        assertEquals("snowamt06", longerOf("snowamt01"))
        assertEquals("snow06p50", longerOf("snow01p50"))       // the same percentile
        assertEquals(null, longerOf("temp"))
        assertEquals(null, longerOf("qpf06total"))
    }

    @Test fun aFamilyIsMarkedOnlyWhenAllItsFieldsAreUnusual() {
        assertTrue(NbmCoverage.limited(listOf("tempp10", "tstm01")))
        assertTrue(!NbmCoverage.limited(listOf("tempp10", "temp")))
        assertTrue(!NbmCoverage.limited(emptyList()))
    }
}
