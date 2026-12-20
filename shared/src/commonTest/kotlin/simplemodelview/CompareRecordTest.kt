package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CompareRecordTest {
    private val a = RunRecord("2026-12-10 06Z", listOf(1, 2, 3, 4), listOf("HRRR" to 0.26, "RRFS" to 0.24, "HRRR TL06" to 0.22, "REFS M02" to 0.20))
    private val b = RunRecord("2026-12-10 12Z", listOf(1, 2, 3), listOf("HRRR" to 0.29, "REFS M03" to 0.25, "RRFS" to 0.24, "REFS M05" to 0.24))

    @Test fun aRecordReadsBackAsWritten() {
        val text = CompareRecord.format(listOf(a, b))
        assertEquals(listOf(a, b), CompareRecord.parse(text))
        assertEquals(emptyList(), CompareRecord.parse(null))
        assertEquals(emptyList(), CompareRecord.parse("garbage\n|1|\nrun|1|x=nope"))
    }

    @Test fun aRunScoredAgainReplacesItsLineAndOnlyTheNewestAreKept() {
        val again = b.copy(scores = listOf("RRFS" to 0.3))
        assertEquals(listOf(a, again), CompareRecord.add(listOf(a, b), again))
        val many = (0 until CompareRecord.KEEP + 5).fold(emptyList<RunRecord>()) { acc, i -> CompareRecord.add(acc, a.copy(run = "run " + i.toString().padStart(3, '0'))) }
        assertEquals(CompareRecord.KEEP, many.size)
        assertEquals("run 005", many.first().run)
    }

    @Test fun theSummaryCountsRunsMeansFirstsAndTopThrees() {
        val s = CompareRecord.summary(listOf(a, b)).associateBy { it.name }
        assertEquals(2, s.getValue("HRRR").runs)
        assertEquals(0.275, s.getValue("HRRR").mean, 1e-9)
        assertEquals(2, s.getValue("HRRR").firsts)
        assertEquals(2, s.getValue("RRFS").topThree)
        assertEquals(0, s.getValue("REFS M05").topThree)
        assertEquals("HRRR", CompareRecord.summary(listOf(a, b)).first().name)
        assertEquals(1, CompareRecord.summary(listOf(a, b), lastRuns = 1).first().runs)
    }

    @Test fun placementAndBiasAreKeptOnALineAndOldLinesStillRead() {
        val run = RunRecord("2026-12-19 06Z", listOf(1, 2, 3, 4), listOf("HRRR" to 0.31, "RRFS" to 0.28), mapOf("HRRR" to MemberDetail(0.52, 1.4), "RRFS" to MemberDetail(Double.NaN, 0.8)))
        val text = CompareRecord.format(listOf(run))
        assertEquals("2026-12-19 06Z|1,2,3,4|HRRR=0.31/0.52/1.4;RRFS=0.28/x/0.8", text)
        val back = CompareRecord.parse(text + "\n2026-12-10 06Z|1,2|HRRR=0.2;RRFS=0.1").let { it }
        assertEquals(2, back.size)
        assertEquals(0.52, back[0].detail["HRRR"]!!.placement, 1e-9)
        assertTrue(back[0].detail["RRFS"]!!.placement.isNaN() && back[0].detail["RRFS"]!!.bias == 0.8)
        assertTrue(back[1].detail.isEmpty() && back[1].scores.size == 2)
        val summary = CompareRecord.summary(back).first { it.name == "HRRR" }
        assertEquals(0.52, summary.placement, 1e-9)        // only the run that has one counts
        assertEquals(1.4, summary.bias, 1e-9)
        assertEquals(0.31, summary.meanWherePlaced, 1e-9)   // the score of the run that has a placement, not of the older one
        assertEquals(1, summary.placedRuns)
    }

    @Test fun linesFromBeforePlacementAreOldAndCanBeDropped() {
        val old = RunRecord("2026-12-10 06Z", listOf(1, 2), listOf("HRRR" to 0.2))
        val fresh = RunRecord("2026-12-19 06Z", listOf(1, 2), listOf("HRRR" to 0.3), mapOf("HRRR" to MemberDetail(0.3, 1.0)))
        assertTrue(CompareRecord.isOld(old) && !CompareRecord.isOld(fresh))
        assertEquals(listOf(fresh), CompareRecord.withoutOld(listOf(old, fresh)))
    }
}
