package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
