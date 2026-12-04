package simplemodelview

import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The rules every exported picture follows, in one place: how it is captioned and credited, which color bars it shows and how its lines are described.
 * A page only says what is on its picture.
 */

/** The caption under a picture's title: the page's own parts, then the data credit, set apart by three spaces (the picture breaks lines there). */
object ExportCaption {
    const val MRMS = "NOAA/NSSL MRMS"
    const val ANALYSIS = "NOAA/NWS surface analysis"
    const val SPC = "NOAA/NWS Storm Prediction Center"
    const val NBM = "NOAA/NWS National Blend of Models"
    const val GFS = "NOAA/NWS Global Forecast System"

    /** "Valid Thu 01 Oct 2026 18:45Z", with a [note] after it ("(+7 h)", "(analysis)"). */
    fun valid(epochSeconds: Long, note: String = ""): String = "Valid ${formatStamp(epochSeconds)}" + if (note.isEmpty()) "" else " $note"

    fun credit(sources: List<String>): String = "Data: ${sources.joinToString(", ")} (experimental viewer)"

    /** The caption: the [parts] that say something, in order, then the credit of [sources]. */
    fun header(sources: List<String>, vararg parts: String?): String = (parts.filterNotNull().filter { it.isNotBlank() } + credit(sources)).joinToString("   ")
}

/** A color bar of a picture: what it is called ([names] empty: the picture's own field, which the title names) and its colors. */
class KeyBar(val names: List<String>, val style: Style, val members: List<String> = emptyList(), val marks: List<Float> = emptyList())

/** True when every color of [small] is in [big] at the same value, in the same units and of the same kind: one bar reads for both. */
private fun reads(big: Style, small: Style): Boolean =
    big.kind == small.kind && big.kind != Kind.Paintball && big.units == small.units && big.top == small.top && small.stops.isNotEmpty() &&
        small.stops.withIndex().all { (i, s) ->
            val j = big.stops.indexOfFirst { abs(it.value - s.value) < 1e-6 && it.rgb == s.rgb }
            j >= 0 && (small.kind != Kind.Categorical || small.labels.getOrNull(i) == big.labels.getOrNull(j))
        }

/**
 * Layers that use the same colors and units share one bar (a bar cut off below a threshold counts as the whole scale's): it stands where the first of them stood,
 * shows the longer scale, and carries their names, or none when one of them is the picture's own field.
 */
fun combineKeys(bars: List<KeyBar>): List<KeyBar> {
    val out = ArrayList<KeyBar>()
    for (bar in bars) {
        if (bar.style.stops.isEmpty() && bar.style.kind != Kind.Paintball) continue
        val at = out.indexOfFirst { reads(it.style, bar.style) || reads(bar.style, it.style) }
        if (at < 0) { out += bar; continue }
        val had = out[at]
        val names = if (had.names.isEmpty() || bar.names.isEmpty()) emptyList() else (had.names + bar.names).distinct()
        out[at] = KeyBar(names, if (bar.style.stops.size > had.style.stops.size) bar.style else had.style, had.members, (had.marks + bar.marks).distinct())
    }
    return out
}

/** One set of lines on a picture: the ink they are drawn in, what they show, how they are spaced, and their units. */
data class LineDesc(val color: Int, val name: String, val spec: ContourSpec, val units: String)

/** One line of the key: the inks of the lines it describes, and the words. */
/** [dash]: a second color dashed over the first line (a flagged warning's outline). */
class LineEntry(val colors: List<Int>, val text: String, val dash: Int? = null)

object LineKeys {
    private fun number(v: Double) = if (abs(v - v.roundToInt()) < 1e-6) v.roundToInt().toString() else ((v * 10).roundToInt() / 10.0).toString()
    private fun unit(u: String) = when (u) { "F" -> " °F"; "C" -> " °C"; "%" -> "%"; "" -> ""; else -> " $u" }

    private fun heavier(line: LineDesc): String {
        val spec = line.spec
        val u = unit(line.units)
        return when {
            spec.boldEvery <= 0 -> ""
            spec.boldEvery >= 1000 -> "${number(spec.boldBase)}$u"
            else -> "every ${number(spec.boldEvery)}$u"
        }
    }

    /** A name inside a sentence: "Dewpoint" -> "dewpoint"; "RH" and "500 mb height" stay. */
    private fun inside(name: String) = if (name.length > 1 && name[0].isUpperCase() && name[1].isLowerCase()) name[0].lowercaseChar() + name.substring(1) else name

    private fun together(names: List<String>): String = when (names.size) {
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        else -> names.dropLast(1).joinToString(", ") + ", and " + names.last()
    }

    /**
     * The key of the lines: lines spaced alike (the same interval, units and labeling) are described once ("Temperature and dewpoint lines: every 10 °F"),
     * with the heavier line given once when they share it, else for each.
     */
    fun entries(lines: List<LineDesc>): List<LineEntry> = lines.distinct()
        .groupBy { Triple(it.spec.interval, it.units, it.spec.labelDivisor) to it.spec.fixed }
        .map { (spacing, group) ->
            val (interval, units, divisor) = spacing.first
            val names = group.map { it.name.removeSuffix(" lines") }
            val subject = if (group.size == 1) group[0].name else together(listOf(names[0]) + names.drop(1).map(::inside)) + " lines"
            val heavy = group.map(::heavier)
            val bold = when {
                heavy.all { it.isEmpty() } -> ""
                heavy.distinct().size == 1 -> ", ${heavy[0]} heavier"
                else -> "; heavier: " + group.indices.filter { heavy[it].isNotEmpty() }.joinToString(", ") { "${inside(names[it])} ${heavy[it]}" }
            }
            val labeled = if (divisor != 1.0) " (labeled in 1/${number(divisor)})" else ""
            spacing.second?.let { levels -> return@map LineEntry(group.map { it.color }.distinct(), "$subject: ${levels.joinToString(", ") { number(it) }}${unit(units)}") }
            LineEntry(group.map { it.color }.distinct(), "$subject: every ${number(interval)}${unit(units)}$bold$labeled")
        }
}
