package io.github.intelati26.simplemodelview

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import simplemodelview.Grid
import simplemodelview.Kind
import simplemodelview.Product
import simplemodelview.Style
import simplemodelview.View

/** Which lines go on which map of a page. */
class PaneLinesTest {
    private fun view() = View("t", 0, 0, 10, 10, 1)
    private val v = view()
    private fun layer(ink: Int) = GpuLayer(FloatArray(4), ink, 1f)
    private fun lines(ink: Int, on: View = v) = LaidLines(on, listOf(layer(ink)), listOf(GpuTextLayer(emptyList(), 10f, ink, 0)))
    private fun full() = PaneLines().apply { contours = lines(1); field = lines(2); probability = lines(3); outlines = lines(4); barbs = lines(5) }
    private fun List<GpuLayer>.inks() = map { it.argb }.toSet()

    @Test fun everyKindIsOnThePagesOwnMap() {
        assertEquals(setOf(1, 2, 3, 4, 5), full().first(v).inks())
        assertEquals(listOf(1, 2, 3), full().labels(v).map { it.ink })
        assertEquals("the barbs are on top", 5, full().first(v).last().argb)
    }

    @Test fun clearingTheHelicityLinesKeepsTheProbabilityLines() {
        val own = full().apply { field = null }
        assertTrue(3 in own.first(v).inks())
        assertTrue(3 in own.labels(v).map { it.ink })
    }

    @Test fun theSecondMapNeverHasTheFirstOnesLines() {
        assertEquals("only the time's outlines are shared", setOf(4), full().second(v, null, null, null).inks())
        assertEquals(setOf(11, 12, 4, 15), full().second(v, lines(11), lines(12), lines(15)).inks())
    }

    @Test fun linesOfAnOlderPictureAreNotDrawn() {
        val next = view()                    // (equal, but another picture)
        assertTrue(full().first(next).isEmpty())
        assertTrue(full().labels(next).isEmpty())
        assertTrue(full().second(next, lines(11), null, null).isEmpty())
    }

    @Test fun clearedIsEmpty() = assertTrue(full().apply { clear() }.first(v).isEmpty())

    // ---- a shared difference ----

    private val grid = Grid(1, 2, 1)
    private fun pane(units: String, vararg x: Float) = Style(Kind.Banded, units = units).let { s -> PaneField(grid, x, Product("p", "P", "g", s, hasMembers = false, timeDimension = null, grid = grid)) }

    @Test fun aDifferenceIsMadeOrRefusedNeverThePlainField() = runBlocking {
        assertEquals(listOf(3f, -1f), differenceOf(pane("F", 5f, 1f), pane("F", 2f, 2f))!!.values.toList())
        assertThrows(NoSecondPane::class.java) { differenceOf(pane("F", 5f, 1f), pane("kt", 2f, 2f)) }
        assertNull("nothing at this time", differenceOf(pane("F", 5f, 1f), null))
    }

    @Test fun aFailedReadIsNotCalledNoData() {
        assertEquals("No Hail near this time to compare.", noSecond("Hail", "near this time", null))
        assertEquals("Hail could not be read: HTTP 503", noSecond("Hail", "near this time", Exception("HTTP 503")))
    }
}
