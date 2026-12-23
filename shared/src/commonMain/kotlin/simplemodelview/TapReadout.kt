// *****************************************************************************
// * This file is part of SPC REFS Mobile (derived from wxqt).  Licensed under the GNU General Public License v3.
// *****************************************************************************
package simplemodelview

/** One layer's value under a tap: the layer's product id, its short name ("1 h", "30 min", "T") and the value as text, or null where it has none. */
class TapValue(val id: String, val name: String, val value: String?)

/**
 * The radar page's tap read-out, a line to a kind: the place and the shown product with the surface analysis, then what [head] had on further lines (the outlook),
 * then rotation and hail by name, then the strike windows as one entry. A short name alone ("1 h", "15 min") does not say what it is.
 */
fun tapReadout(head: String, values: List<TapValue>): String {
    val first = head.substringBefore('\n')
    val rest = head.substringAfter('\n', "")
    val surface = values.filter { it.id.startsWith("surface_") }
    val strikes = values.filter { it.id.startsWith("NLDN_") }
    val others = values - surface.toSet() - strikes.toSet()
    val lines = ArrayList<String>()
    lines += (listOf(first) + surface.map { "${it.name}: ${it.value ?: "none"}" }).joinToString(SEPARATOR)
    if (rest.isNotEmpty()) lines += rest
    if (others.isNotEmpty()) lines += others.joinToString(SEPARATOR) { v ->
        val kind = when {
            v.id.startsWith("RotationTrack") -> "Rotation "
            v.id.startsWith("MESH") || v.id.startsWith("POSH") || v.id.startsWith("SHI") -> "Hail "
            else -> ""
        }
        // (a layer on its own is already called by its title)
        val name = if (v.name.firstOrNull()?.isDigit() == true) kind + v.name else v.name
        "$name: ${v.value ?: "none"}"
    }
    if (strikes.isNotEmpty()) {
        val seen = strikes.filter { it.value != null }
        // the widest window comes first (it is drawn first, under the others)
        lines += if (seen.isEmpty()) "Strikes: none within 8 km in ${strikes.first().name.removePrefix("CG ")}"
        else "Strikes: " + seen.joinToString(", ") { "${it.name} ${it.value}" }
    }
    return lines.joinToString("\n")
}

private const val SEPARATOR = "   · "

private const val LIGHTNING = "LightningCast: "
/** The chances of [stormReadout] by their short names; the feed is ProbSevere version 3, whose chance of any severe weather is PsV3. */
private val STORM_NAMES = listOf("Wind" to ShortNames.PROB_WIND, "Hail" to ShortNames.PROB_HAIL, "Tor" to ShortNames.PROB_TORNADO, "any" to ShortNames.PROBSEVERE)
/** How far a radar reads velocity, in km: past it the summary does not name one to open. */
private const val VELOCITY_KM = 230
private const val NO_STRIKES = "Strikes: none"

/** LightningCast's chance at a tap: the highest contour around it ([percent], null when it is inside none, the lowest being 10%) and the time of the scan. */
fun lightningReadout(percent: Int?, scan: String): String = LIGHTNING + (percent?.let { "$it%" } ?: "under 10%") + " next hour (scan $scan)"

/**
 * The further lines of a tap read-out ([details]: [stormReadout], [lightningReadout], [tapReadout]) as a summary: short names and values only, and the layers that have nothing
 * at the place together on one line (they still say so). A line it does not know stays as it is.
 */
fun shortReadout(details: String): String {
    val lines = ArrayList<String>()
    val values = ArrayList<String>()
    val empty = ArrayList<String>()
    for (line in details.split('\n').filter { it.isNotBlank() }) when {
        line.startsWith(LIGHTNING) -> values += "${ShortNames.LIGHTNINGCAST}: " + line.removePrefix(LIGHTNING).substringBefore(" next hour").replace("under ", "<")
        line.startsWith(NO_STRIKES) -> empty += "strikes"
        line.startsWith(STORM) -> {
            val chance = line.removePrefix(STORM).split(" \u00B7 ").associate { it.substringBeforeLast(' ') to it.substringAfterLast(' ') }
            lines += STORM_NAMES.mapNotNull { (long, short) -> chance[long]?.let { "$short $it" } }.joinToString(SEPARATOR)
        }
        line.startsWith(STORM_SHEAR) -> line.split(" \u00B7 ").firstOrNull { it.startsWith("open ") }
            ?.takeIf { (it.substringAfter('(', "").substringBefore(" km").toIntOrNull() ?: 0) <= VELOCITY_KM }?.let { values += it.substringBefore(" (") }
        else -> for (item in line.split(SEPARATOR)) {
            val short = shortProductTitle(item).removeSuffix(" x10^-3 /s")
            if (item.endsWith(": none")) empty += short.removeSuffix(": none") else values += short
        }
    }
    if (values.isNotEmpty()) lines += values.joinToString(SEPARATOR)
    if (empty.isNotEmpty()) lines += empty.joinToString(", ").replaceFirstChar { it.uppercase() } + ": none"
    return lines.joinToString("\n")
}
