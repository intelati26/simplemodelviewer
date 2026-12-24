package simplemodelview

/** The highest value of a field: in the part on screen ([here], null when nothing is drawn there) and [elsewhere] when that is clearly higher (null when it is not). */
data class FieldPeak(val here: Float?, val elsewhere: Float?) {
    /** "Highest on screen 58 dBZ, 71 elsewhere". */
    fun words(units: String): String = when {
        here == null -> "Nothing on screen; highest elsewhere ${whole(elsewhere!!)} $units"
        elsewhere == null -> "Highest on screen ${whole(here)} $units"
        else -> "Highest on screen ${whole(here)} $units, ${whole(elsewhere)} elsewhere"
    }
    private fun whole(v: Float) = kotlin.math.floor(v + 0.5f).toInt()       // (halves up, as the numbers on the bar are)
}

/**
 * The highest value of each block of [BLOCK] x [BLOCK] cells of a grid, so the peak of whatever part is on screen is found without reading every cell again after each pan.
 * [plain] turns a stored value into the number shown (the winter radar folds the precipitation type into its values).
 */
class BlockPeaks(values: FloatArray, private val columns: Int, private val rows: Int, plain: (Float) -> Float = { it }, keepGoing: () -> Unit = {}) {
    private val across = (columns + BLOCK - 1) / BLOCK
    private val down = (rows + BLOCK - 1) / BLOCK
    private val peaks = FloatArray(across * down) { Float.NEGATIVE_INFINITY }

    init {
        for (r in 0 until rows) {
            if (r % BLOCK == 0) keepGoing()
            val base = r / BLOCK * across
            for (c in 0 until columns) {
                val stored = values[r * columns + c]
                if (stored.isNaN()) continue
                val v = plain(stored)
                if (v > peaks[base + c / BLOCK]) peaks[base + c / BLOCK] = v
            }
        }
    }

    /**
     * The peak on screen and elsewhere. [visible] says whether a (fractional) column and row is on screen; it is asked of the blocks' middles, highest block first, so only a few
     * are asked when a storm is in view. Values under [floor] are not drawn and do not count; a peak elsewhere counts from [margin] above the one on screen.
     */
    fun peak(floor: Float, margin: Float, visible: (Double, Double) -> Boolean): FieldPeak? {
        val order = peaks.indices.filter { peaks[it] >= floor }.sortedByDescending { peaks[it] }
        if (order.isEmpty()) return null
        val top = peaks[order[0]]
        val seen = order.firstOrNull { i ->
            val c = i % across * BLOCK; val r = i / across * BLOCK
            visible((c + minOf(c + BLOCK, columns) - 1) / 2.0, (r + minOf(r + BLOCK, rows) - 1) / 2.0)
        }?.let { peaks[it] }
        return FieldPeak(seen, top.takeIf { seen == null || it >= seen + margin })
    }

    companion object { const val BLOCK = 8 }
}
