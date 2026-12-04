package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class SpacedFilesTest {
    private fun file(t: Long) = MrmsFile("k$t", t, null, 0L)

    @Test fun oneScanPerQuarterHourAndTheNewest() {
        val scans = (0L..3720L step 120L).map(::file)
        // (a tie between two scans goes to the earlier one)
        assertEquals(listOf(0L, 840L, 1800L, 2640L, 3600L, 3720L), spacedFiles(scans, 0L).map { it.validTime })
    }

    @Test fun aGapLeavesOutItsQuarterHour() {
        val scans = listOf(0L, 120L, 2700L).map(::file)
        assertEquals(listOf(0L, 2700L), spacedFiles(scans, 0L).map { it.validTime })
    }

    @Test fun nothingListedGivesNothing() = assertEquals(emptyList(), spacedFiles(emptyList(), 0L))
}
