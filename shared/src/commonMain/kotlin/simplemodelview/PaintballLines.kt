package simplemodelview

/**
 * Member probability contours: lines of the share of ensemble members at or above a threshold (composite reflectivity > 40 dBZ), smoothed over
 * a neighborhood. The frame of such a product is the member bit mask of the model's own paintball fields (bit k set where member k reaches the
 * threshold), so the read-out is the one those use; the lines are traced from the share of set bits.
 */
object PaintballLines {
    /** [source]: the member array it is made from; [threshold]: in that array's stored units; [event]: what a member has to reach, as the read-out names it. */
    class Spec(val id: String, val source: String, val threshold: Float, val event: String, val title: String,
               /** The store's own paintball array (a bit per member, SPC's percentile threshold per member), when the members' fields are not to be thresholded here. */
               val mask: String? = null, val hours: Int = 4, val percentile: String = "",
               /** SPC's own neighborhood probability for the same threshold (0 to 1): the lines of the default member set are drawn from it. */
               val field: String? = null)

    private fun uh(id: String, hours: Int, percentile: String): Spec {
        val window = if (hours == 4) "04h_max_overlap" else "24h_max_overlap12h"
        return Spec(id, "uh25_$window", Float.NaN, "UH\u00A0\u2265\u00A0${percentile}th\u00A0percentile",
            "2-5 km UH > $percentile percentile (${hours}-h Max), Member Probability Contours", mask = "uh25_${window}_pb_t>${percentile}p", hours = hours, percentile = "${percentile}p", field = "uh25_${window}_nmep_r013_t>${percentile}p")
    }

    /**
     * A paintball of the store (id = the paintball array's own name) that SPC's viewer draws with its 40-km neighborhood lines: the Paintball option of that product draws them too.
     * The store holds no member fields for these, so which members have no data is told from their last hours alone (see [pastReach]).
     */
    private fun withLines(id: String, field: String, hours: Int, event: String, title: String) =
        Spec(id, "", Float.NaN, event, title, mask = id, hours = hours, field = field)

    /** The updraft helicity lines are made from SPC's own percentile paintballs (99.85 and 99.95, 4 and 24 hours: the choices of SPC's viewer); there is no fixed-value one. */
    val specs = listOf(
        Spec("pbl_cref", "cref", 40f, "\u226540\u00A0dBZ", "Composite Reflectivity > 40 dBZ, Member Probability Contours", mask = "cref_pb_t040", hours = 1, field = "cref_nmep_r013_t040"),
        uh("pbl_uh25", 4, "99.85"), uh("pbl_uh25_p9995", 4, "99.95"), uh("pbl_uh25_24", 24, "99.85"), uh("pbl_uh25_24_p9995", 24, "99.95"),
        withLines("maxref1km_mucape_04h_max_overlap_pb_t>040", "maxref1km_mucape_04h_max_overlap_nmep_r013_t>040", 4, "reflectivity\u00A0\u2265\u00A040\u00A0dBZ", "4-h Max Reflectivity Paintball > 40 dBZ (where MUCAPE > 50 J/kg)"),
        withLines("maxref1km_mucape_24h_max_overlap12h_pb_t>040", "maxref1km_mucape_24h_max_overlap12h_nmep_r013_t>040", 24, "reflectivity\u00A0\u2265\u00A040\u00A0dBZ", "24-h Max Reflectivity Paintball > 40 dBZ (where MUCAPE > 50 J/kg)"),
        withLines("wmax_04h_max_overlap_pb_t020", "wmax_04h_max_overlap_nmep_r013_t020", 4, "updraft\u00A0\u2265\u00A020\u00A0m/s", "4-h Paintball Updraft Speed > 20 m/s"),
        withLines("wmax_24h_max_overlap12h_pb_t020", "wmax_24h_max_overlap12h_nmep_r013_t020", 24, "updraft\u00A0\u2265\u00A020\u00A0m/s", "24-h Paintball Updraft Speed > 20 m/s"),
        withLines("s10m_04h_max_overlap_pb_t030", "s10m_04h_max_overlap_nmep_r013_t030", 4, "10-m\u00A0wind\u00A0\u2265\u00A030\u00A0kt", "4-h Paintball 10-m Wind Speed > 30 kt"),
        withLines("s10m_24h_max_overlap12h_pb_t030", "s10m_24h_max_overlap12h_nmep_r013_t030", 24, "10-m\u00A0wind\u00A0\u2265\u00A030\u00A0kt", "24-h Paintball 10-m Wind Speed > 30 kt"),
    )

    fun spec(id: String): Spec? = specs.firstOrNull { it.id == id }

    fun isPaintballLines(id: String) = spec(id) != null

    /** The percentages that get a line, and the color of each (also the bands of the color key). */
    val levels = listOf(10.0, 30.0, 50.0, 70.0, 90.0)
    val colors = listOf(0x0B4F9E, 0x0F6B1F, 0x8A6A00, 0xB04A00, 0x8E0B14)   // dark enough to read over the pastel member colors

    /** Each member counts where it reaches the threshold within this many cells (the 3-km grid: about 40 km), as in the model's neighborhood probabilities. */
    const val NEIGHBORHOOD = 13
    const val NEIGHBORHOOD_KM = 40

    /**
     * The share is then blurred: three box blurs of this half-width, about a Gaussian of 40 km (sigma 13.5 cells). That is SPC's own smoothing: measured against the neighborhood
     * probabilities in its store (the 06Z run of 2026-12-21, F45: reflectivity and 99.85p helicity), a box of 13 cells each way and then a Gaussian of 40 km over the members that are
     * there reproduces its field to within 0.04 (a half-width of 5 was off by up to 0.23).
     */
    const val BLUR_RADIUS = 13

    private class Held(val mask: FloatArray, val percent: FloatArray)
    private var held: List<Held> = emptyList()

    /** Remembers SPC's own neighborhood probability ([percent], 0 to 100) for the frame whose mask is [mask] (the last few frames: a compare shows two). */
    fun hold(mask: FloatArray, percent: FloatArray) { held = (listOf(Held(mask, percent)) + held).take(4) }

    private fun heldFor(mask: FloatArray): FloatArray? = held.firstOrNull { it.mask === mask }?.percent

    /** The field the lines are traced from: SPC's own where the frame has it (see [hold]), otherwise the neighborhood share of the members in [mask], blurred. */
    fun share(mask: FloatArray, cols: Int, rows: Int, members: Int): FloatArray = heldFor(mask) ?: blur(neighborhoodPercent(mask, cols, rows, members, NEIGHBORHOOD), cols, rows, BLUR_RADIUS)

    /** The MPAS outline colors: those of the members' cells (see Palettes.memberColors). */
    fun levelColor(level: Double): Int = if (level < 0) Palettes.memberColors[extraNames.getOrNull((-level).toInt() - 1 + MPAS_FIRST)] ?: 0 else colors[levels.indexOfFirst { it >= level - 1e-6 }.coerceAtLeast(0).coerceAtMost(colors.size - 1)]

    /**
     * The members of the store (bits 0 to 9); the extra members follow: REFS M04 from AWS (bit 10; SPC's store left it out, see docs/refs-products.md), then NSSL's MPAS runs,
     * MPAS-RN (bit 11) and MPAS-HT2 (bit 12). Bits 13 to 15 say on every cell that an extra member's field was there (one bit each, in the same order).
     */
    const val STORE_MEMBERS = 10
    val extraNames = listOf("REFS M04", "MPAS-RN", "MPAS-HT2")
    /** The first extra that is an MPAS run: the ones before it are REFS members. */
    const val MPAS_FIRST = 1
    /** The extras shown: M04 always, the MPAS runs when [mpas] (the Developer switch). */
    fun extrasShown(mpas: Boolean): List<String> = if (mpas) extraNames else extraNames.take(MPAS_FIRST)
    /** How many member bits there are (the colors a paintball needs). */
    const val MEMBER_SLOTS = 13
    const val PRESENT_FIRST = 13
    /** The bits that are members (the presence bits are not). */
    const val MEMBER_BITS = (1 shl MEMBER_SLOTS) - 1

    /** The bits of the members that count in [mask]: the store's [base] members and the extra ones whose presence bit is on the first cell that has data. */
    fun memberBits(mask: FloatArray, base: Int = STORE_MEMBERS): List<Int> {
        val first = mask.firstOrNull { !it.isNaN() }?.toInt() ?: 0
        val store = (0 until (if (first and NO_STORE != 0) 0 else base.coerceIn(1, STORE_MEMBERS))).filter { k -> absentable.indexOf(k).let { it < 0 || first and (1 shl (ABSENT_FIRST + it)) == 0 } }
        return store + extraNames.indices.filter { first and (1 shl (PRESENT_FIRST + it)) != 0 }.map { STORE_MEMBERS + it }
    }

    /** Set on every cell when only the MPAS runs are looked at (the store's members are dropped). */
    const val NO_STORE = 1 shl 16

    /**
     * The store's members that run out of hours before the others (HRRR 48 h, its older runs 42 and 36: [Palettes.memberReach]): their store indexes. When one has no data
     * at a time, bit [ABSENT_FIRST] + its place here is set on every cell, and the member is left out of the count (it would otherwise count as "below the threshold", which
     * lowers every probability after its last hour).
     */
    val absentable = listOf(0, 6, 8)
    /** The names of [absentable] in the store's member order (for their last hours, see [Palettes.memberReach]). */
    private val absentableNames = listOf("HRRR", "HRRR TL06", "HRRR TL12")

    /**
     * The members of [absentable] that are past their last hour at a frame of valid hour [hour] (forecast hours from the run) of a product whose frame is a maximum over [window] hours
     * (1 for an instant field): a window is still there while it starts at or before the member's last hour. Checked on SPC's store: HRRR TL06 (last hour 42) still had the 4-hour window
     * ending at hour 45 and none after it. These are the ones worth asking the server about; the others have data.
     */
    fun pastReach(hour: Long, window: Int): List<Int> = absentable.filterIndexed { j, _ ->
        val reach = Palettes.memberReach(absentableNames[j]) ?: return@filterIndexed false
        hour - (window - 1) > reach
    }

    /** A chunk this small (bytes) has no data: an empty one is 248 bytes, and the smallest one with data seen in five runs was 17 000. */
    const val EMPTY_CHUNK_BYTES = 2000L

    const val ABSENT_FIRST = 17
    const val ABSENT_BITS = 7 shl ABSENT_FIRST

    /**
     * The mask of a product whose paintball the store keeps (see [Spec.mask]): [stored] is that field (a bit per member, as this mask's own bits 0 to 9), and the members in
     * [absent] (their store indexes, from [absentable]) have no data at this time: they are left out of the count as in [mask].
     */
    fun fromStore(stored: FloatArray, absent: Collection<Int>): FloatArray {
        var bits = 0
        for ((j, k) in absentable.withIndex()) if (k in absent) bits = bits or (1 shl (ABSENT_FIRST + j))
        if (bits == 0) return stored
        return FloatArray(stored.size) { val v = stored[it]; if (v.isNaN()) v else (v.toInt() or bits).toFloat() }
    }

    /** How many members count in [mask] (see [memberBits]); at least one, so a share is never a division by nothing. */
    fun memberTotal(mask: FloatArray, base: Int = STORE_MEMBERS): Int = memberBits(mask, base).size.coerceAtLeast(1)

    /** Which members to look at: all, the REFS ones (the store's and M04), the MPAS runs only, or SPC REFS (the store's ten alone: what SPC's own REFS picture counts; the default). */
    const val BOTH = 0
    const val REFS_ONLY = 1
    const val MPAS_ONLY = 2
    const val SPC_ONLY = 3

    /** [which] as it can apply: with the MPAS runs off, "all" is REFS and "MPAS only" falls back to SPC REFS. */
    fun effective(which: Int, mpas: Boolean): Int = if (mpas) which else when (which) { BOTH -> REFS_ONLY; MPAS_ONLY -> SPC_ONLY; else -> which }

    /** The extra members (after the store's ten) that [which] looks at, for the legend and the "not counted" note. */
    fun extrasFor(which: Int, mpas: Boolean): List<String> = when (effective(which, mpas)) { SPC_ONLY -> emptyList(); REFS_ONLY -> extraNames.take(MPAS_FIRST); else -> extrasShown(mpas) }

    /** The members whose colors a legend shows for [which]: of the [store]'s own and the extra ones, only those the picture looks at. */
    fun legendNames(which: Int, mpas: Boolean, store: List<String>): List<String> = when (effective(which, mpas)) {
        MPAS_ONLY -> extraNames.drop(MPAS_FIRST)
        else -> store.take(STORE_MEMBERS) + extrasFor(which, mpas)
    }

    private const val STORE_BITS = (1 shl STORE_MEMBERS) - 1

    /** [mask] with only the members of [which] left in it (the same mask when [which] is [BOTH]). */
    fun select(mask: FloatArray, which: Int): FloatArray {
        val m04 = (1 shl STORE_MEMBERS) or (1 shl PRESENT_FIRST)                     // (REFS M04's bit and its presence bit)
        val mpas = ((3 shl (STORE_MEMBERS + MPAS_FIRST)) or (3 shl (PRESENT_FIRST + MPAS_FIRST)))
        return when (which) {
            REFS_ONLY -> FloatArray(mask.size) { val m = mask[it]; if (m.isNaN()) m else (m.toInt() and (STORE_BITS or m04 or ABSENT_BITS)).toFloat() }
            SPC_ONLY -> FloatArray(mask.size) { val m = mask[it]; if (m.isNaN()) m else (m.toInt() and (STORE_BITS or ABSENT_BITS)).toFloat() }
            MPAS_ONLY -> FloatArray(mask.size) { val m = mask[it]; if (m.isNaN()) m else ((m.toInt() and mpas) or NO_STORE).toFloat() }
            else -> mask
        }
    }

    /**
     * The edge of each MPAS run's cells (a line around where the member reaches the threshold), as lines of level -1 (MPAS-RN) and -2 (MPAS-HT2) in [view]'s pixels, so the painters
     * can draw them over the paintball in the run's color.
     */
    fun outlines(mask: FloatArray, grid: Grid, view: View): List<ContourLine> {
        if (mask.size < grid.cells) return emptyList()
        val out = ArrayList<ContourLine>()
        for (k in MPAS_FIRST until extraNames.size) {
            val bit = 1 shl (STORE_MEMBERS + k)
            if (mask.none { !it.isNaN() && it.toInt() and bit != 0 }) continue
            val cells = FloatArray(mask.size) { val m = mask[it]; if (m.isNaN()) Float.NaN else if (m.toInt() and bit != 0) 1f else 0f }
            for (c in Contours.lines(cells, grid, view, Style(), ContourSpec(1.0), smoothing = 1, levelsOverride = listOf(0.5)))
                out += ContourLine(-1.0 - (k - MPAS_FIRST), false, c.points, "", -1, c.closed)
        }
        return out
    }

    /**
     * Folds the members' fields into the bit mask: bit k set where member k is at or above [threshold]; NaN where no member has data. [extra] are the extra members' fields
     * ([extraNames]; null where one is not there): they take bits 10 to 12, and a field that is there marks every cell, so the share is over the members that were there.
     */
    fun mask(fields: List<FloatArray>, threshold: Float, extra: List<FloatArray?> = emptyList()): FloatArray {
        val cells = fields.firstOrNull()?.size ?: return FloatArray(0)
        val out = FloatArray(cells)
        val any = BooleanArray(cells)
        val there = BooleanArray(fields.size)
        for ((k, f) in fields.withIndex()) {
            if (f.size < cells) continue
            for (i in 0 until cells) {
                val v = f[i]
                if (v.isNaN()) continue
                there[k] = true
                any[i] = true
                if (v >= threshold) out[i] = (out[i].toInt() or (1 shl k)).toFloat()
            }
        }
        for ((k, f) in extra.withIndex().take(extraNames.size)) {
            if (f == null || f.size < cells) continue
            for (i in 0 until cells) {
                val v = f[i]
                if (!v.isNaN()) any[i] = true
                if (any[i]) out[i] = (out[i].toInt() or (1 shl (PRESENT_FIRST + k)) or (if (!v.isNaN() && v >= threshold) 1 shl (STORE_MEMBERS + k) else 0)).toFloat()
            }
        }
        var absent = 0
        for ((j, k) in absentable.withIndex()) if (k < fields.size && !there[k] && there.any { it }) absent = absent or (1 shl (ABSENT_FIRST + j))
        for (i in 0 until cells) if (!any[i]) out[i] = Float.NaN else if (absent != 0) out[i] = (out[i].toInt() or absent).toFloat()
        return out
    }

    /** Whether the extra member [k] ([extraNames]) is looked at for [which]: M04 is a REFS member, the others are MPAS runs. */
    private fun looksAt(which: Int, k: Int): Boolean = when (which) { REFS_ONLY -> k < MPAS_FIRST; MPAS_ONLY -> k >= MPAS_FIRST; SPC_ONLY -> false; else -> true }

    /**
     * The mask of a frame from the store's own paintball ([stored], null when the set has no store member: MPAS only) with the extra members of [which] added from their fields
     * ([extra], as in [mask]); where neither has data it is NaN. The store's absent-member bits are kept.
     */
    fun withExtras(stored: FloatArray?, cells: Int, extra: List<FloatArray?>, threshold: Float, which: Int): FloatArray {
        val first = stored?.firstOrNull { !it.isNaN() }?.toInt()
        val frame = if (first == null) NO_STORE else first and ABSENT_BITS            // (the same on every cell)
        val there = extraNames.indices.map { k -> looksAt(which, k) && extra.getOrNull(k)?.let { it.size >= cells } == true }
        return FloatArray(cells) { i ->
            val base = stored?.getOrNull(i)?.takeIf { !it.isNaN() }
            var bits = (base?.toInt() ?: 0) and STORE_BITS or frame
            var any = base != null
            for (k in extraNames.indices) {
                if (!there[k]) continue
                val v = extra[k]!![i]
                bits = bits or (1 shl (PRESENT_FIRST + k))
                if (!v.isNaN()) { any = true; if (v >= threshold) bits = bits or (1 shl (STORE_MEMBERS + k)) }
            }
            if (any) bits.toFloat() else Float.NaN
        }
    }

    /**
     * SPC's own neighborhood probability ([spc], percent, over the store members that count in [mask]) with the extra members of [mask] added: the 40-km Gaussian of a mean is the mean of
     * the 40-km Gaussians, so the field of the extras alone is made as for any member set and the two are weighted by how many members each has. [spc] alone when there are no extras.
     */
    fun addExtras(spc: FloatArray, mask: FloatArray, cols: Int, rows: Int): FloatArray {
        val bits = memberBits(mask)
        val store = bits.count { it < STORE_MEMBERS }
        val extras = bits.size - store
        if (extras == 0 || spc.size < mask.size) return spc
        val only = FloatArray(mask.size) { val m = mask[it]; if (m.isNaN()) m else ((m.toInt() and EXTRA_BITS) or NO_STORE).toFloat() }
        val extra = blur(neighborhoodPercent(only, cols, rows, STORE_MEMBERS, NEIGHBORHOOD), cols, rows, BLUR_RADIUS)
        return FloatArray(spc.size) { val e = extra[it]; if (e.isNaN()) spc[it] else (store * spc[it] + extras * e) / (store + extras) }
    }

    private const val EXTRA_BITS = (7 shl STORE_MEMBERS) or (7 shl PRESENT_FIRST)

    /** The members [mask] does not count, by name: the store's ([storeNames], those that ran out of hours) and the extras of [shown] that were not there; empty when all are counted. */
    fun missing(mask: FloatArray, storeNames: List<String>, shown: List<String>): List<String> {
        if (mask.none { !it.isNaN() }) return emptyList()
        val counted = memberBits(mask).toSet()
        return storeNames.take(STORE_MEMBERS).filterIndexed { k, _ -> k !in counted } + shown.filter { extraNames.indexOf(it).let { k -> k >= 0 && STORE_MEMBERS + k !in counted } }
    }

    /**
     * The neighborhood share: for each of the [members] members, the cells within [radius] cells (a square) of one where its bit is set count as
     * set; the share of members that count is the result, in percent (NaN where [mask] is NaN).
     */
    fun neighborhoodPercent(mask: FloatArray, cols: Int, rows: Int, members: Int, radius: Int): FloatArray {
        val bits = memberBits(mask, members)
        val n = bits.size.coerceAtLeast(1)
        val total = IntArray(mask.size)
        val flag = IntArray(mask.size)
        val tmp = IntArray(mask.size)
        for (k in bits) {
            for (i in mask.indices) { val m = mask[i]; flag[i] = if (!m.isNaN() && m.toInt() and (1 shl k) != 0) 1 else 0 }
            for (r in 0 until rows) {                                    // along the rows: how many set cells within the radius
                val base = r * cols
                var sum = 0
                for (c in 0..minOf(radius, cols - 1)) sum += flag[base + c]
                for (c in 0 until cols) {
                    tmp[base + c] = sum
                    if (c + radius + 1 <= cols - 1) sum += flag[base + c + radius + 1]
                    if (c - radius >= 0) sum -= flag[base + c - radius]
                }
            }
            for (c in 0 until cols) {                                    // then down the columns
                var sum = 0
                for (r in 0..minOf(radius, rows - 1)) sum += tmp[r * cols + c]
                for (r in 0 until rows) {
                    if (sum > 0) total[r * cols + c] += 1
                    if (r + radius + 1 <= rows - 1) sum += tmp[(r + radius + 1) * cols + c]
                    if (r - radius >= 0) sum -= tmp[(r - radius) * cols + c]
                }
            }
        }
        return FloatArray(mask.size) { if (mask[it].isNaN()) Float.NaN else total[it] * 100f / n }
    }

    /**
     * The value of the field the lines are traced from (the neighborhood share, blurred) at one cell, in percent. Only the part of the grid that
     * reaches the cell is worked out, so it is quick enough for a tap.
     */
    fun smoothedShareAt(mask: FloatArray, cols: Int, rows: Int, members: Int, column: Int, row: Int): Float {
        heldFor(mask)?.let { return if (mask.getOrNull(row * cols + column)?.isNaN() == true) Float.NaN else it[row * cols + column] }
        val reach = NEIGHBORHOOD + 3 * BLUR_RADIUS               // (three blur passes)
        val left = maxOf(0, column - reach)
        val top = maxOf(0, row - reach)
        val width = minOf(cols - 1, column + reach) - left + 1
        val height = minOf(rows - 1, row + reach) - top + 1
        val part = FloatArray(width * height) { mask[(top + it / width) * cols + left + it % width] }
        val share = blur(neighborhoodPercent(part, width, height, members, NEIGHBORHOOD), width, height, BLUR_RADIUS)
        return share[(row - top) * width + column - left]
    }

    /** The share of the [members] members set in each cell of a [mask], in percent (NaN stays NaN). */
    fun percent(mask: FloatArray, members: Int, into: FloatArray = FloatArray(mask.size)): FloatArray {
        val n = memberTotal(mask, members)
        for (i in mask.indices) {
            val m = mask[i]
            into[i] = if (m.isNaN()) Float.NaN else Integer.bitCount(m.toInt() and MEMBER_BITS) * 100f / n
        }
        return into
    }

    /**
     * [values] blurred by [passes] separable box blurs of half-width [radius] (about a Gaussian of sigma radius * 1.0 cells for 3 passes), edges averaging
     * what is there. NaN cells count as 0 while blurring and are NaN again afterwards.
     */
    fun blur(values: FloatArray, cols: Int, rows: Int, radius: Int, passes: Int = 3): FloatArray {
        if (radius <= 0 || values.size < cols * rows) return values
        var cur = FloatArray(values.size) { if (values[it].isNaN()) 0f else values[it] }
        var tmp = FloatArray(values.size)
        repeat(passes) {
            for (r in 0 until rows) {                                    // along the rows
                val base = r * cols
                var sum = 0.0
                for (c in 0..minOf(radius, cols - 1)) sum += cur[base + c]
                for (c in 0 until cols) {
                    val lo = maxOf(0, c - radius)
                    val hi = minOf(cols - 1, c + radius)
                    tmp[base + c] = (sum / (hi - lo + 1)).toFloat()
                    if (c + radius + 1 <= cols - 1) sum += cur[base + c + radius + 1]
                    if (c - radius >= 0) sum -= cur[base + c - radius]
                }
            }
            for (c in 0 until cols) {                                    // then down the columns
                var sum = 0.0
                for (r in 0..minOf(radius, rows - 1)) sum += tmp[r * cols + c]
                for (r in 0 until rows) {
                    val lo = maxOf(0, r - radius)
                    val hi = minOf(rows - 1, r + radius)
                    cur[r * cols + c] = (sum / (hi - lo + 1)).toFloat()
                    if (r + radius + 1 <= rows - 1) sum += tmp[(r + radius + 1) * cols + c]
                    if (r - radius >= 0) sum -= tmp[(r - radius) * cols + c]
                }
            }
        }
        for (i in values.indices) if (values[i].isNaN()) cur[i] = Float.NaN
        return cur
    }
}
