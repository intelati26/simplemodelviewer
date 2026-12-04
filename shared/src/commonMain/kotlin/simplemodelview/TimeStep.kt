package simplemodelview

/** The time steps offered for the arrows and loops of the model pages, in hours. */
val TIME_STEPS = listOf(1, 3, 6, 12, 24)

/**
 * The frames (indices into [valid], epoch seconds, in order) that a step of [hours] visits: the one at each multiple of the step in UTC (00, 06, 12 and
 * 18Z for 6 h), so different runs show the same moments. Where a multiple has no frame, the last one before it stands in; where the frames are already
 * further apart than the step, all of them are kept. The end of the series is left out when it is only a part of a step.
 */
fun stepIndices(valid: List<Long>, hours: Int): List<Int> {
    if (hours <= 1 || valid.size < 2) return valid.indices.toList()
    val span = hours * 3600L
    fun slot(t: Long) = (t + span - 1) / span
    val kept = valid.indices.filter { it == valid.lastIndex || slot(valid[it + 1]) != slot(valid[it]) }
    val partEnd = valid.last() % span != 0L && valid.last() - valid[valid.lastIndex - 1] < span
    return if (partEnd && kept.size > 1) kept.dropLast(1) else kept
}

/** True when a step of [hours] passes over nothing: an hour, or frames already as far apart as that. */
fun stepsEveryFrame(valid: List<Long>, hours: Int): Boolean = hours <= 1 || (valid.size > 1 && stepIndices(valid, hours).size == valid.size)

/** The next frame of [kept] before ([direction] below 0) or after [index], or null when there is none. */
fun stepNeighbor(kept: List<Int>, index: Int, direction: Int): Int? =
    if (direction < 0) kept.lastOrNull { it < index } else kept.firstOrNull { it > index }
