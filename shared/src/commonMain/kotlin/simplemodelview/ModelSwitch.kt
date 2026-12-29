package simplemodelview

/** What the GFS page shows of either model: the field, and for the heights and winds ("hw") their level and color. */
data class ModelPick(val product: String, val level: Int, val color: String)

/** Going between GFS and AIFS on one page, to compare the two: the same field at the same time, as near as the other model has them. */
object ModelSwitch {
    const val HEIGHTS_AND_WINDS = "hw"

    /**
     * The other model's field for [shown]: the one of the same name; for AIFS's plain heights and temperatures of a level, the GFS's heights and winds there; or [stored], what
     * that model showed last, when it has no such field. AIFS has fewer levels and colors: a missing one becomes 500 mb, the 2-m dewpoint for the 2-m relative humidity, or the wind speed.
     */
    fun counterpart(shown: ModelPick, toAifs: Boolean, stored: ModelPick): ModelPick {
        val twin = when {
            shown.product == HEIGHTS_AND_WINDS -> shown
            toAifs -> (shown.product.removeSuffix("_gfs") + "_aifs").takeIf { id -> AifsCatalog.products.any { it.id == id } }?.let { shown.copy(product = it) }
            else -> (shown.product.removeSuffix("_aifs") + "_gfs").takeIf { GfsCatalog.surfaceById(it) != null }?.let { shown.copy(product = it) } ?: onLevel(shown)
        } ?: stored
        if (!toAifs) return twin
        val level = twin.level.takeIf { AifsOpenData.has(it, "speed") } ?: 500
        return twin.copy(level = level, color = (if (twin.color == "rh2m") "td2m" else twin.color).takeIf { AifsOpenData.has(level, it) } ?: "speed")
    }

    /** "z500_aifs" and "t850_aifs" as the heights and winds of that level, the temperature in color for the second. */
    private fun onLevel(shown: ModelPick): ModelPick? {
        val (kind, level) = Regex("([zt])(\\d+)_aifs").matchEntire(shown.product)?.destructured ?: return null
        if (level.toInt() !in GfsCatalog.levels) return null
        return ModelPick(HEIGHTS_AND_WINDS, level.toInt(), if (kind == "t") "tlev" else "speed")
    }

    /** The frame of [valid] (epoch seconds, in order) nearest [wanted]; the earlier of two as near, null when there is none. */
    fun nearest(valid: List<Long>, wanted: Long): Int? = valid.indices.minByOrNull { kotlin.math.abs(valid[it] - wanted) }

    /** What to say when the other model has nothing within half an hour of [wanted] and [got] is shown, in the words of [clock]; null when the times match. */
    fun note(model: String, wanted: Long, got: Long, clock: (Long) -> String): String? =
        if (kotlin.math.abs(got - wanted) <= 1800) null else "$model has no ${clock(wanted)}: showing ${clock(got)}, its nearest."
}
