package io.github.intelati26.simplemodelview

import org.junit.Assert.assertTrue
import org.junit.Test
import simplemodelview.Stop

class ColorBarTest {
    private val stops = (0 until 40).map { Stop(-40.0 + 4 * it, 0) }                  // the temperature bar: -40 to 116, every 4
    private val labels = stops.map { it.value.toInt().toString() }

    @Test fun theMarksAreShownAndNoStretchIsLongerThan15() {
        for (marks in listOf(listOf(24f, 50f), listOf(25f, 53f), listOf(-3f, 71f), listOf(48f, 50f))) {
            val numbers = markedLabels(stops, labels, 120.0, marks, every = 3, width = 340f)
            assertTrue("marks $marks", numbers.any { it.mark })
            val inOrder = numbers.sortedBy { it.value }                              // (two marks written as one cover from the first to the second)
            assertTrue("gaps for $marks: ${inOrder.map { it.text }}", inOrder.zipWithNext().all { (a, b) -> b.value - a.upTo <= 15.0 })
            for ((a, b) in numbers.zipWithNext()) assertTrue("overlap for $marks: ${a.text} ${b.text}", a.x + a.text.length * 6.2f <= b.x + 0.01f)
        }
    }
}
