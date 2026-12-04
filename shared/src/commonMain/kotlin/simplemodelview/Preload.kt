package simplemodelview

/**
 * The frames worth getting ready after [shown] is on screen, out of the frames [kept] by the time step (in order): the one ahead and the one behind, the side
 * of travel first ([forward]). At the first frame there is nothing behind, so two ahead; at the last, two behind.
 */
fun preloadFrames(kept: List<Int>, shown: Int, forward: Boolean = true): List<Int> {
    val after = kept.filter { it > shown }
    val before = kept.filter { it < shown }.reversed()
    return when {
        before.isEmpty() -> after.take(2)
        after.isEmpty() -> before.take(2)
        forward -> listOf(after.first(), before.first())
        else -> listOf(before.first(), after.first())
    }
}
