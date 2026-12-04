package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class PreloadTest {
    private val kept = listOf(0, 3, 6, 9)

    @Test
    fun oneEachSideInTheDirectionOfTravel() {
        assertEquals(listOf(6, 0), preloadFrames(kept, 3, forward = true))
        assertEquals(listOf(0, 6), preloadFrames(kept, 3, forward = false))
        assertEquals(listOf(6, 3), preloadFrames(kept, 4))          // a frame between the steps
    }

    @Test
    fun twoOneWayAtTheEnds() {
        assertEquals(listOf(3, 6), preloadFrames(kept, 0))
        assertEquals(listOf(6, 3), preloadFrames(kept, 9))
        assertEquals(emptyList(), preloadFrames(listOf(0), 0))
    }
}
