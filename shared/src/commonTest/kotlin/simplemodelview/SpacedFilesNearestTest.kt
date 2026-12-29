package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

/** The scan chosen for a quarter hour is the nearest one wherever it stands in the list. */
class SpacedFilesNearestTest {
    private fun chosen(vararg times: Long) = spacedFiles(times.map { MrmsFile("k$it", it, null, 0L) }, 1L).map { it.validTime }

    @Test fun theFirstScanListed() = assertEquals(listOf(860L, 1800L), chosen(860L, 1000L, 1800L))

    @Test fun aScanInTheMiddleOnEitherSide() {
        assertEquals(listOf(890L, 1800L), chosen(700L, 890L, 1000L, 1800L))
        assertEquals(listOf(910L, 1800L), chosen(700L, 910L, 1000L, 1800L))
    }
}
