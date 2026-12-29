package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

/** The first quarter hour of a spaced loop is the first one at or after its start. */
class SpacedFilesStartTest {
    private fun chosen(since: Long) = spacedFiles(listOf(900L, 1800L, 2700L).map { MrmsFile("k$it", it, null, 0L) }, since).map { it.validTime }

    @Test fun aStartOnTheQuarterHourKeepsItAndOneJustAfterDoesNot() {
        assertEquals(listOf(900L, 1800L, 2700L), chosen(900L))
        assertEquals(listOf(1800L, 2700L), chosen(901L))
    }
}
