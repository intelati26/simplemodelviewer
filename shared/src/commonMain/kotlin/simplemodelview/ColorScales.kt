package simplemodelview

/**
 * What the user chose for one color scale (from the color bar's popup): show only [low] and up and below [high] (null: the scale's own range), and
 * [safe]: the color-vision-safe colors in place of the standard ones (reflectivity only).
 */
data class ColorChoice(val low: Double? = null, val high: Double? = null, val safe: Boolean = false) {
    val isDefault: Boolean get() = low == null && high == null && !safe
}

/** The color bar's choices applied to a style; one choice per scale (every map drawn with the same scale shares it: MRMS, REFS, GFS... reflectivity). */
object ColorScales {
    /** The scale a style is drawn with (its units and the values of its stops), or null for one the choices do not apply to (categories, members). */
    fun key(style: Style): String? {
        if (style.kind != Kind.Banded && style.kind != Kind.Blended || style.stops.size < 2) return null
        // winter mode's keys hold the plain radar's numbers, but its map is drawn with all three families in one table, which no choice reaches
        if (WinterRadar.keys.any { it.second === style }) return null
        return "${style.units}|${style.stops.first().value}|${style.stops.last().value}|${style.stops.size}"
    }

    private val nws = MrmsCatalog.nwsReflectivity
    private val spc = Palettes.reflectivity.map { it.rgb }

    /** Reflectivity in the NWS's or SPC's standard colors, which the safe colors can replace. */
    fun safeAvailable(style: Style): Boolean =
        style.kind == Kind.Banded && style.units == "dBZ" && style.stops.map { it.rgb }.let { it == nws || it == spc || it == style.stops.map { s -> safeReflectivity(s.value) } }

    /**
     * Color-vision-safe reflectivity, one color per 5 dBZ from 5: light to dark blue to 30, a jump to bright yellow at 35 (where convection starts, told by
     * lightness alone), orange and red to 55, near black at 60, then grays to white. Checked with Machado et al. (2009)'s simulation of protanopia,
     * deuteranopia and tritanopia: neighboring bands stay at least 13 CIELAB units apart, any two bands at least 8 (5 and 75 dBZ, the faintest and strongest).
     */
    val SAFE_REFLECTIVITY = listOf(
        0xd6e6f2, 0xa9c8e6, 0x74a3d4, 0x4a7dbd, 0x2b57a0, 0x182f6e, 0xfde74c, 0xf5b13a, 0xe57627, 0xc4401c, 0x851616, 0x2e0606, 0x595959, 0xa3a3a3, 0xf2f2f2,
    )

    /** The safe color of the band starting at [dbz]: the 5 dBZ step's own color, halfway steps (SPC's 2.5 dBZ table) between it and the next, except across 35. */
    fun safeReflectivity(dbz: Double): Int {
        val t = ((dbz - 5.0) / 5.0).coerceIn(0.0, SAFE_REFLECTIVITY.size - 1.0)
        val i = t.toInt().coerceAtMost(SAFE_REFLECTIVITY.size - 1)
        val f = t - i
        if (f < 1e-6 || i + 1 >= SAFE_REFLECTIVITY.size) return SAFE_REFLECTIVITY[i]
        if (i == 5) return 0x10224f                     // 32.5: a darker blue, the yellow kept for 35 and up
        val a = SAFE_REFLECTIVITY[i]; val b = SAFE_REFLECTIVITY[i + 1]
        fun ch(s: Int) = (((a shr s) and 255) * (1 - f) + ((b shr s) and 255) * f + 0.5).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** [style] as [choice] has it: the range narrowed (never widened past the style's own [Style.hideBelow]) and the safe colors put in. */
    fun apply(style: Style, choice: ColorChoice?): Style {
        if (choice == null || choice.isDefault || key(style) == null) return style
        var s = style
        choice.low?.let { s = s.copy(hideBelow = maxOf(s.hideBelow, it)) }
        // a band starting at [high] or above is hidden: the core and the GPU hide what is above hideAbove, so it sits just under [high]
        choice.high?.let { s = s.copy(hideAbove = minOf(s.hideAbove, it - 1e-6)) }
        if (choice.safe && safeAvailable(style)) s = s.copy(stops = s.stops.map { Stop(it.value, safeReflectivity(it.value)) })
        return s
    }

    /** The prefs line of all the choices: `key=low;high;safe` per scale, one per line. */
    fun format(choices: Map<String, ColorChoice>): String = choices.filterValues { !it.isDefault }.entries.joinToString("\n") { (k, c) ->
        "$k=${c.low ?: ""};${c.high ?: ""};${if (c.safe) 1 else 0}"
    }

    fun parse(text: String): Map<String, ColorChoice> = text.lineSequence().mapNotNull { line ->
        val k = line.substringBeforeLast('=', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val p = line.substringAfterLast('=').split(';')
        if (p.size < 3) null else k to ColorChoice(p[0].toDoubleOrNull(), p[1].toDoubleOrNull(), p[2] == "1")
    }.toMap()
}
