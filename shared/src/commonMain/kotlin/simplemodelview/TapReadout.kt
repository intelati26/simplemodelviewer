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
