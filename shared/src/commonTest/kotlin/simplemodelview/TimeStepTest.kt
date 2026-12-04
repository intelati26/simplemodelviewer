package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimeStepTest {
    private fun hours(vararg h: Int) = h.map { it * 3600L }
    private val hourly = (0..24).map { it * 3600L }

    @Test fun oneHourKeepsEverything() = assertEquals(hourly.indices.toList(), stepIndices(hourly, 1))

    @Test fun keepsTheMultiplesOfTheStep() = assertEquals(listOf(0, 6, 12, 18, 24), stepIndices(hourly, 6))

    @Test fun linesUpOnValidTimeWhateverTheFirstFrame() = assertEquals(listOf(5, 11), stepIndices((1..14).map { it * 3600L }, 6))

    @Test fun coarserFramesAreAllKept() = assertEquals(listOf(0, 1, 2, 3), stepIndices(hours(2, 8, 14, 20), 3))

    @Test fun neighbors() {
        val kept = listOf(0, 6, 12)
        assertEquals(6, stepNeighbor(kept, 3, 1))
        assertEquals(0, stepNeighbor(kept, 3, -1))
        assertNull(stepNeighbor(kept, 12, 1))
    }
}
