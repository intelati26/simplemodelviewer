package simplemodelview

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ContourEveryTest {
    @Test
    fun everyThirdCellPutsTheLinesWhereTheyWere() {
        val grid = Grid.REFS
        val view = View.whole(grid)
        // a sloping surface with a long wave in it, like a height field
        val z = FloatArray(grid.cells) { i ->
            val c = i % grid.columns; val r = i / grid.columns
            (5400.0 + r * 0.4 + 60.0 * kotlin.math.sin(c / 200.0)).toFloat()
        }
        val spec = ContourSpec(60.0)
        val full = Contours.lines(z, grid, view, Style(), spec)
        val coarse = Contours.lines(z, grid, view, Style(), spec, every = 3)
        assertEquals(full.map { it.level }.toSet(), coarse.map { it.level }.toSet())
        // each coarse point is within a few pixels of the full line of its level
        for (line in coarse) {
            val whole = full.filter { it.level == line.level }
            var k = 30
            while (k + 1 < line.points.size - 30) {
                val x = line.points[k]; val y = line.points[k + 1]
                val near = whole.minOf { w -> (0 until w.points.size / 2).minOf { j -> abs(w.points[2 * j] - x) + abs(w.points[2 * j + 1] - y) } }
                assertTrue(near < 6f * view.scale, "level ${line.level}: $near pixels off")
                k += 40
            }
        }
    }
}
