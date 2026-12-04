package simplemodelview

/**
 * Winter mode of the radar: the reflectivity picture colored by MRMS' precipitation type (rain, snow, hail). Both are put on one grid and
 * folded into one value per cell (the dBZ, plus an offset naming the family), so the renderer, the loops and the globe draw it as any other
 * field. The renderer never smooths between two families (core/src/raster.cpp).
 */
object WinterRadar {
    const val FLAG_ID = "PrecipFlag_00.00"

    /** Far above any dBZ, and the spread between families is what the renderer looks for. */
    const val SNOW = 1_000_000f
    const val HAIL = 2_000_000f

    private const val FLAG_SNOW = 3
    private const val FLAG_HAIL = 7

    enum class Family(val label: String, val offset: Float) { Rain("rain", 0f), Snow("snow", SNOW), Hail("hail", HAIL) }

    private val levels = (5..75 step 5).toList()
    private val rainColors = MrmsCatalog.nwsReflectivity
    private val snowColors = MrmsCatalog.ramp(levels.size, 0xcfeaff, 0x8cc4ff, 0x4a86f0, 0x2a4fc8, 0x1c2478)
    private val hailColors = MrmsCatalog.ramp(levels.size, 0xffc2f0, 0xff6ad5, 0xd0109a, 0x7a0a5c)

    private fun family(colors: List<Int>) = Style(Kind.Banded, bands(levels, colors), units = "dBZ", digits = 1)

    /** The color keys, one per family, in plain dBZ. */
    val keys: List<Pair<Family, Style>> = listOf(Family.Rain to family(rainColors), Family.Snow to family(snowColors), Family.Hail to family(hailColors))

    /** The style that draws folded values. */
    val style: Style = Style(
        Kind.Banded,
        keys.flatMap { (f, s) -> s.stops.map { Stop(it.value + f.offset, it.rgb) } },
        units = "dBZ", digits = 1,
    )

    /** Winter mode changes the observed reflectivity pictures only. */
    fun applies(product: MrmsProduct): Boolean = product.group == MrmsCatalog.REFLECTIVITY && product.analysisId == null && product.levels.isEmpty()

    /** The family of a PrecipFlag code; a missing or unknown one reads as rain (the plain radar colors). */
    fun familyOf(flag: Float): Family = if (flag.isNaN()) Family.Rain else when (Math.round(flag)) {
        FLAG_SNOW -> Family.Snow
        FLAG_HAIL -> Family.Hail
        else -> Family.Rain
    }

    /** Folds [flags] into [dbz] in place (both on the same grid). Snow or hail too weak to be drawn becomes "nothing". */
    fun fold(dbz: FloatArray, flags: FloatArray) {
        val weakest = levels.first()
        for (i in 0 until minOf(dbz.size, flags.size)) {
            val v = dbz[i]
            if (v.isNaN()) continue
            val f = familyOf(flags[i])
            if (f != Family.Rain) dbz[i] = if (v < weakest) Float.NaN else v + f.offset
        }
    }

    fun familyOfValue(v: Float): Family = if (v >= HAIL - 1000f) Family.Hail else if (v >= SNOW - 1000f) Family.Snow else Family.Rain

    /** A folded value as dBZ again. */
    fun plain(v: Float): Float = v - familyOfValue(v).offset
}
