package simplemodelview

/** One file of SPC's machine-learning severe probabilities from GEFS: [product] (e.g. "severe_std") for the 24 hours ending [lead] hours after the run [run]. */
class SpcPostFile(val url: String, val run: Long, val lead: Int, val product: String) {
    /** The end of the 24-hour period the file covers, epoch seconds. */
    val end: Long get() = run + lead * 3600L
}

/**
 * SPC's `gefs_mlp` files on NOMADS (`spc_post/prod/spc_post.<date>/gefs_mlp/spc_post.t00z.gefsmlp_severe_std.f084.grib2`): the chance of severe weather (standard and significant)
 * in a 24-hour period, a day of the outlook (12Z to 12Z) per file, out to about 8.5 days. A small GRIB2 file (about 5 kB) on a latitude / longitude grid. Checked 2026-12-15:
 * `severe` has leads 084 to 204 of the 00Z run (072 to 192 of the 12Z run) in steps of 24 hours.
 */
object SpcPostMl {
    const val BASE = "https://nomads.ncep.noaa.gov/pub/data/nccf/com/spc_post/prod"

    /** The product of the GEFS thunder files (`gefsct`: the chance of a thunderstorm in 24 hours, f036 to f204 of the 00Z run, f024 to f192 of the 12Z), in place of the machine-learning ones. */
    const val THUNDER = "thunder"

    /** The folder of a product's files: the machine-learning probabilities are in `gefs_mlp`, the thunder chance in `gefsct`. */
    fun folder(product: String) = if (product == THUNDER) "gefsct" else "gefs_mlp"

    fun directory(date: String, product: String = "severe_std") = "$BASE/spc_post.$date/${folder(product)}/"

    /** The files of [product] in the listing (HTML) of a day's directory, [date] as yyyymmdd. */
    fun parse(listing: String, date: String, product: String): List<SpcPostFile> {
        val year = date.substring(0, 4).toInt(); val month = date.substring(4, 6).toInt(); val day = date.substring(6, 8).toInt()
        val name = if (product == THUNDER) "gefsct" else "gefsmlp_" + Regex.escape(product)
        val pattern = Regex("""spc_post\.t(\d\d)z\.$name\.f(\d{3})\.grib2""")
        return pattern.findAll(listing).map { it.groupValues }.distinct().map { (file, hour, lead) ->
            SpcPostFile(directory(date, product) + file, epochOf(year, month, day, hour.toInt(), 0, 0), lead.toInt(), product)
        }.toList()
    }

    /** The newest run's file whose 24 hours end at [dayEnd] (within an hour), or null. */
    fun pick(files: List<SpcPostFile>, dayEnd: Long): SpcPostFile? =
        files.filter { kotlin.math.abs(it.end - dayEnd) <= 3600L }.maxByOrNull { it.run }

    /**
     * The scale of the machine-learning probabilities (percent, from, color): SPC's own "Any Severe" levels and colors (5% brown, 15% orange, then 30% red, 45% magenta, 60% purple; the
     * Day 3 and Day 4-8 files say 8B4726 and FF9600), with two light first bands (1 and 2%: the owner finds 2% interesting) because the chances run low (a December day tops out near 2%).
     */
    val scale = listOf(1 to 0xDCEFDC, 2 to 0xA8D5A8, 5 to 0x8B4726, 15 to 0xFF9600, 30 to 0xFF0000, 45 to 0xFF00FF, 60 to 0x912CEE)

    /** The scale of the thunder chance (percent, from, color): yellow through orange and red to purple, every 10%. */
    val thunderScale = listOf(10 to 0xFFF176, 20 to 0xFFC107, 30 to 0xFF9800, 40 to 0xFF5722, 50 to 0xE53935, 60 to 0xD81B60, 70 to 0x8E24AA)

    fun scaleOf(product: String) = if (product == THUNDER) thunderScale else scale

    /** The outline colors of the overlay's levels (the machine-learning 1% line is a soft green and the 2% line SPC's green; the rest are SPC's Any Severe colors; the thunder levels use their own). */
    fun lineColor(percent: Int, product: String = "severe_std"): Int =
        if (product == THUNDER) thunderScale.lastOrNull { it.first <= percent }?.second ?: thunderScale.first().second else if (percent < 2) 0x66BB6A else if (percent < 5) 0x008B00 else scale.lastOrNull { it.first <= percent }?.second ?: scale.first().second

    /**
     * The areas of a probability grid as an outlook: one shape per level of the product's scale (the region where the chance is at least that), shaded, so the shades add up toward
     * the high centers. [values] is [columns] x [rows]; [place] gives the (latitude, longitude) of a fractional column and row.
     */
    fun outlookAt(product: String, values: FloatArray, columns: Int, rows: Int, run: Long, end: Long, place: (Double, Double) -> DoubleArray): OutlookData {
        val shapes = scaleOf(product).mapNotNull { (percent, _) ->
            val polygons = regionsAt(values, columns, rows, percent.toFloat(), place)
            if (polygons.isEmpty()) null else OutlookShape("$percent%", percent, lineColor(percent, product), polygons, shaded = true)
        }
        return OutlookData(shapes, run, end - 86400L, end)
    }

    /** [outlookAt] for a grid of regular latitude and longitude: row 0 at latitude [lat0] and column 0 at longitude [lon0], [dLat] and [dLon] apart. */
    fun outlook(values: FloatArray, columns: Int, rows: Int, lat0: Double, dLat: Double, lon0: Double, dLon: Double, run: Long, end: Long): OutlookData =
        outlookAt("severe_std", values, columns, rows, run, end) { x, y -> doubleArrayOf(lat0 + y * dLat, lon0 + x * dLon) }

    /**
     * The regions of a grid where the value is at least [threshold], as polygons (the outer ring, then the rings of its holes; every ring lat0, lon0, lat1, lon1, ... and closed):
     * marching squares over the cell centers, with a ring of "nothing" around the grid so every region closes. Cells with no value (NaN) count as below.
     */
    fun regions(values: FloatArray, columns: Int, rows: Int, threshold: Float, lat0: Double, dLat: Double, lon0: Double, dLon: Double): List<List<DoubleArray>> =
        regionsAt(values, columns, rows, threshold) { x, y -> doubleArrayOf(lat0 + y * dLat, lon0 + x * dLon) }

    /** [regions] for any grid: [place] gives the (latitude, longitude) of a fractional column and row (a Lambert grid's cells are not evenly spaced in latitude and longitude). */
    fun regionsAt(values: FloatArray, columns: Int, rows: Int, threshold: Float, place: (Double, Double) -> DoubleArray): List<List<DoubleArray>> {
        fun at(x: Int, y: Int): Float = if (x in 0 until columns && y in 0 until rows) values[y * columns + x] else Float.NEGATIVE_INFINITY
        fun inside(x: Int, y: Int) = at(x, y) >= threshold
        val width = columns + 3
        // an edge crossing is named by its edge: horizontal (x, y) to (x + 1, y) is 2 * key, vertical (x, y) to (x, y + 1) is 2 * key + 1
        fun h(x: Int, y: Int) = 2 * ((y + 1) * width + (x + 1))
        fun v(x: Int, y: Int) = 2 * ((y + 1) * width + (x + 1)) + 1
        val next = HashMap<Int, Int>()
        for (cy in -1 until rows) for (cx in -1 until columns) {
            val a = inside(cx, cy); val b = inside(cx + 1, cy); val c = inside(cx + 1, cy + 1); val d = inside(cx, cy + 1)
            val bits = (if (a) 1 else 0) or (if (b) 2 else 0) or (if (c) 4 else 0) or (if (d) 8 else 0)
            if (bits == 0 || bits == 15) continue
            val e0 = h(cx, cy); val e2 = h(cx, cy + 1); val e3 = v(cx, cy); val e1 = v(cx + 1, cy)       // bottom, top, left, right (the inside lies on the left of each segment)
            fun seg(from: Int, to: Int) { next[from] = to }
            when (bits) {
                1 -> seg(e0, e3); 14 -> seg(e3, e0)
                2 -> seg(e1, e0); 13 -> seg(e0, e1)
                4 -> seg(e2, e1); 11 -> seg(e1, e2)
                8 -> seg(e3, e2); 7 -> seg(e2, e3)
                3 -> seg(e1, e3); 12 -> seg(e3, e1)
                6 -> seg(e2, e0); 9 -> seg(e0, e2)
                5, 10 -> {
                    val center = (at(cx, cy).coerceAtLeast(-1e9f) + at(cx + 1, cy).coerceAtLeast(-1e9f) + at(cx + 1, cy + 1).coerceAtLeast(-1e9f) + at(cx, cy + 1).coerceAtLeast(-1e9f)) / 4f >= threshold
                    if (bits == 5) { if (center) { seg(e0, e1); seg(e2, e3) } else { seg(e0, e3); seg(e2, e1) } }
                    else { if (center) { seg(e3, e0); seg(e1, e2) } else { seg(e1, e0); seg(e3, e2) } }
                }
            }
        }
        // where an edge is crossed: in proportion to the two values, in the middle where one is the border's "nothing"
        fun point(edge: Int): DoubleArray {
            val vertical = edge % 2 == 1
            val key = edge / 2
            val x = key % width - 1; val y = key / width - 1
            val (x2, y2) = if (vertical) x to y + 1 else x + 1 to y
            val va = at(x, y); val vb = at(x2, y2)
            val f = if (va.isInfinite() || vb.isInfinite() || va == vb) 0.5 else ((threshold - va) / (vb - va)).toDouble().coerceIn(0.0, 1.0)
            val px = x + (x2 - x) * f; val py = y + (y2 - y) * f
            return place(px, py)
        }
        val seen = HashSet<Int>()
        val rings = ArrayList<DoubleArray>()
        for (start in next.keys) {
            if (start in seen) continue
            val chain = ArrayList<Int>()
            var at = start
            while (at !in seen) { seen += at; chain += at; at = next[at] ?: break }
            if (chain.size < 3 || next[chain.last()] != start) continue
            val ring = DoubleArray((chain.size + 1) * 2)
            chain.forEachIndexed { i, e -> val p = point(e); ring[2 * i] = p[0]; ring[2 * i + 1] = p[1] }
            ring[ring.size - 2] = ring[0]; ring[ring.size - 1] = ring[1]
            rings += ring
        }
        // inside on the left: an outer ring runs counterclockwise (positive area in lon, lat), a hole clockwise
        fun area(r: DoubleArray): Double { var s = 0.0; var i = 0; while (i + 3 < r.size) { s += r[i + 1] * r[i + 2] - r[i + 3] * r[i]; i += 2 }; return s / 2 }
        val outers = rings.filter { area(it) > 0 }
        val holes = rings.filter { area(it) < 0 }
        val polygons = outers.map { arrayListOf(it) }
        for (hole in holes) {
            val owner = outers.indices.filter { pointInRing(hole[0], hole[1], outers[it]) }.minByOrNull { area(outers[it]) } ?: continue
            polygons[owner] += hole
        }
        return polygons
    }
}
