package simplemodelview

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** Fixed-decimal text without platform formatting ("42.50"). */
fun fixed(value: Double, digits: Int): String {
    if (digits <= 0) return value.roundToLong().toString()
    val scale = 10.0.pow(digits)
    val scaled = (abs(value) * scale).roundToLong()
    val whole = scaled / scale.toLong()
    val frac = (scaled % scale.toLong()).toString().padStart(digits, '0')
    return (if (value < 0 && scaled != 0L) "-" else "") + "$whole.$frac"
}

/** The value of a cell as shown (stored * factor + offset); NaN when there is none. */
fun shownValue(style: Style, values: FloatArray, column: Int, row: Int, grid: Grid = Grid.REFS): Double {
    if (column !in 0 until grid.columns || row !in 0 until grid.rows || values.size < grid.cells) return Double.NaN
    val v = values[row * grid.columns + column]
    return if (v.isNaN()) Double.NaN else v * style.factor + style.offset
}

/** Text for the read-out at a grid cell: "39.10N 97.20W   42.5 dBZ", or "6 of 10 members: ..." for paintball products. */
fun readout(core: Core, product: Product, values: FloatArray, members: List<String>, column: Int, row: Int, trueFrameWinds: Boolean = false): String {
    val grid = product.grid
    if (column !in 0 until grid.columns || row !in 0 until grid.rows || values.size < grid.cells) return ""
    val (lat, lon) = core.gridToLatLon(grid, column.toDouble(), row.toDouble())    // a value sits on its whole-numbered position, as the map draws it
    val where = "${fixed(abs(lat), 2)}${if (lat >= 0) "N" else "S"} ${fixed(abs(lon), 2)}${if (lon < 0) "W" else "E"}   "
    val raw = values[row * grid.columns + column]
    if (raw.isNaN()) return where + "no data"
    val style = product.style
    if (style == WinterRadar.style) return where + "${fixed(WinterRadar.plain(raw).toDouble(), style.digits)} dBZ \u00B7 ${WinterRadar.familyOfValue(raw).label} (MRMS)"
    if (PaintballLines.isPaintballLines(product.id)) {
        val n = PaintballLines.memberTotal(values, members.size.takeIf { it > 0 } ?: 10)
        val count = Integer.bitCount(raw.toInt() and PaintballLines.MEMBER_BITS)
        // first what the lines show here (a member counts when it reaches the threshold anywhere near), then the members that reach it on this very cell
        val event = PaintballLines.spec(product.id)?.event.orEmpty()
        val near = PaintballLines.smoothedShareAt(values, grid.columns, grid.rows, n, column, row)
        return where + "${PaintballLines.NEIGHBORHOOD_KM}-km probability of $event: ${fixed(near.toDouble(), 0)}%" +
            "\nAt this spot: $count of $n members (${fixed(count * 100.0 / n, 0)}%)"
    }
    if (style.kind == Kind.Paintball) {
        val mask = raw.toInt() and PaintballLines.MEMBER_BITS
        val names = (0 until PaintballLines.MEMBER_SLOTS).filter { mask and (1 shl it) != 0 }.mapNotNull { (if (it < 10) members.getOrNull(it)?.let(Palettes::memberDisplayName) else PaintballLines.extraNames.getOrNull(it - 10)) }
        val count = (0 until PaintballLines.MEMBER_SLOTS).count { mask and (1 shl it) != 0 }
        return where + "$count of 10 members" + if (names.isEmpty()) "" else ": " + names.joinToString(", ")
    }
    if (WindProducts.planeLevel(product.id) == WindProducts.STACK && WindProducts.isStackFrame(values, grid.cells)) {
        val i = row * grid.columns + column
        val winds = WindProducts.stackLevels.indices.joinToString("   ") { k ->
            val u = values[grid.cells * WindProducts.stackU(k) + i]
            val v = values[grid.cells * WindProducts.stackV(k) + i]
            val from = (if (trueFrameWinds) WindProducts.fromDegrees(u, v) else WindProducts.compassDegrees(WindProducts.fromDegrees(u, v), lon))
            "${WindProducts.stackLevels[k]}: ${fixed(from, 0)}\u00B0 at ${fixed(WindProducts.speed(u, v).toDouble(), 0)} kt"
        }
        val height = values[grid.cells * WindProducts.HEIGHT + i]
        val colored = WindProducts.hasColorField(product.id)
        val temperature = if (colored) "${fixed(raw * style.factor + style.offset, style.digits)}${if (style.units.isEmpty()) "" else " " + style.units}   " else ""
        return where + temperature + winds + if (height.isNaN()) "" else "   500 mb height ${fixed(height.toDouble(), 0)} m"
    }
    if (WindProducts.isWind(product.id) && WindProducts.hasPlanes(values, grid.cells)) {
        val i = row * grid.columns + column
        val u = values[grid.cells * WindProducts.U + i]
        val v = values[grid.cells * WindProducts.V + i]
        val height = values[grid.cells * WindProducts.HEIGHT + i]
        val from = (if (trueFrameWinds) WindProducts.fromDegrees(u, v) else WindProducts.compassDegrees(WindProducts.fromDegrees(u, v), lon))
        val colored = WindProducts.hasColorField(product.id)      // (the first plane then holds that field, not the speed)
        val speed = if (colored) WindProducts.speed(u, v) else raw
        val temperature = if (colored) "${fixed(raw * style.factor + style.offset, style.digits)}${if (style.units.isEmpty()) "" else " " + style.units}   " else ""
        return where + temperature + "${fixed(from, 0)}\u00B0 ${WindProducts.compassName(from)} at ${fixed(speed.toDouble(), 0)} kt" +
            if (height.isNaN()) "" else "   height ${fixed(height.toDouble(), 0)} m"
    }
    val shown = raw * style.factor + style.offset
    if (style.kind == Kind.Categorical) {
        val i = style.stops.indexOfFirst { kotlin.math.abs(it.value - shown) < 0.5 }
        return where + (if (i >= 0) style.labels.getOrNull(i) ?: "code ${shown.toInt()}" else if (shown.toInt() == 0) "none" else "code ${shown.toInt()}")
    }
    return where + fixed(shown, style.digits) + if (style.units.isEmpty()) "" else " " + style.units
}

/** Products with no color table get a rainbow spanning the picture's own range. */
fun withAutoStops(style: Style, values: FloatArray): Style {
    if (style.fit && style.stops.isNotEmpty()) return fitToData(style, values)
    if (style.kind == Kind.Paintball || style.stops.isNotEmpty()) return style
    var lo = Double.MAX_VALUE
    var hi = -Double.MAX_VALUE
    for (v in values) {
        if (!v.isFinite()) continue
        val shown = v * style.factor + style.offset
        if (shown < lo) lo = shown
        if (shown > hi) hi = shown
    }
    if (lo > hi) return style
    if (hi - lo < 1e-9) hi = lo + 1.0
    return style.copy(stops = Palettes.rainbow(lo, hi))
}

/** The steps a fitted table's last level is rounded up to, so two pictures of similar size share one table (and so one set of colors). */
private val FIT_TOPS = listOf(1.0, 2.0, 3.0, 4.0, 6.0, 8.0, 10.0, 12.0, 15.0, 18.0, 24.0, 30.0, 36.0, 48.0, 60.0, 72.0, 96.0, 120.0)

/**
 * A table that fits the data: the bottom level stays where it is (a dusting is still told), the last level goes to the picture's largest shown value rounded up, and the
 * levels between are squeezed (or stretched) in proportion, so a 3-inch storm and a 20-inch one each use the whole range of colors.
 */
fun fitToData(style: Style, values: FloatArray): Style {
    val bottom = style.stops.first().value
    val top = style.top ?: style.stops.last().value
    var hi = -Double.MAX_VALUE
    for (v in values) { if (!v.isFinite()) continue; val shown = v * style.factor + style.offset; if (shown > hi) hi = shown }
    if (hi <= bottom || top <= bottom) return style
    val reach = FIT_TOPS.firstOrNull { it >= hi } ?: hi
    if (reach <= bottom) return style
    val k = (reach - bottom) / (top - bottom)
    fun squeeze(v: Double) = kotlin.math.round((bottom + (v - bottom) * k) * 100) / 100.0
    return style.copy(stops = style.stops.map { it.copy(value = squeeze(it.value)) }, top = reach)
}
