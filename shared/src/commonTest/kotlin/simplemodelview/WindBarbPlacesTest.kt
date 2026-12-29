package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

/** Where the full (10 kt) and half (5 kt) barbs stand along the staff, worked by hand for a staff of 100: a full barb is 45 out and leans 13.5 away, the steps are 14. */
class WindBarbPlacesTest {
    private class Case(val name: String, val u: Float, val v: Float, val speed: Float, val lines: List<Float>)

    private val west = listOf(100f, 100f, 0f, 100f)          // the staff itself
    private val cases = listOf(
        Case("5 kt from the west: one half barb, a step in from the end", 5f, 0f, 5f, west + listOf(14f, 100f, 7.25f, 77.5f)),
        Case("25 kt from the west: two full, one half", 25f, 0f, 25f, west + listOf(0f, 100f, -13.5f, 55f, 14f, 100f, 0.5f, 55f, 28f, 100f, 21.25f, 77.5f)),
        Case("65 kt from the west: a full and a half behind the flag", 65f, 0f, 65f, west + listOf(21f, 100f, 7.5f, 55f, 35f, 100f, 28.25f, 77.5f)),
        Case("55 kt from the west: a half alone behind the flag", 55f, 0f, 55f, west + listOf(21f, 100f, 14.25f, 77.5f)),
        Case("15 kt from the south", 0f, 15f, 15f, listOf(100f, 100f, 100f, 200f, 100f, 200f, 55f, 213.5f, 100f, 186f, 77.5f, 192.75f)),
    )

    @Test fun everyBarbStandsInItsPlace() {
        for (c in cases) {
            val drawn = WindBarbs.glyph(100f, 100f, c.u, c.v, c.speed, 100f).lines.toList()
            assertEquals(c.lines.size, drawn.size, "${c.name}: $drawn")
            for (i in c.lines.indices) assertEquals(c.lines[i], drawn[i], 0.01f, "${c.name}, number $i: $drawn")
        }
    }
}
