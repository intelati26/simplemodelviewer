package simplemodelview

/**
 * A wind kept small, for a loop: the two components in tenths of a knot, two bytes each, where the planes the barbs are drawn from take sixteen bytes a cell.
 * A radar loop goes round the same few analyses, and unpacking one again each time it came by stopped the picture.
 */
class PackedWind private constructor(private val cells: Int, private val u: ShortArray, private val v: ShortArray) {
    /** How many bytes it holds. */
    val bytes: Int get() = 4 * cells

    /** The wind as planes again (the wind products' layout, knots); missing where it was. */
    fun planes(): FloatArray {
        val out = FloatArray(cells * WindProducts.PLANES) { Float.NaN }
        for (i in 0 until cells) {
            if (u[i] == MISSING || v[i] == MISSING) continue
            out[cells * WindProducts.U + i] = u[i] / 10f
            out[cells * WindProducts.V + i] = v[i] / 10f
        }
        return out
    }

    companion object {
        private const val MISSING = Short.MIN_VALUE

        /** The wind of [east] and [north] (knots), one value a cell. */
        fun of(east: FloatArray, north: FloatArray): PackedWind {
            require(east.size == north.size) { "a wind needs both components for every cell" }
            return PackedWind(east.size, pack(east), pack(north))
        }

        private fun pack(x: FloatArray) = ShortArray(x.size) { i ->
            val t = x[i]
            if (t.isNaN()) MISSING else kotlin.math.round(t * 10f).coerceIn(-32767f, 32767f).toInt().toShort()
        }
    }
}
