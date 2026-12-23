// *****************************************************************************
// * This file is part of SPC REFS Mobile (derived from wxqt).  Licensed under the GNU General Public License v3.
// *****************************************************************************
package simplemodelview

/**
 * Every short name the app uses, in one place: a button, a card's summary, the map's key and the layers panel all take theirs from here, so a thing is never called two ways.
 * The full name stays where there is room to choose or read it (the pickers, a card's full text).
 */
object ShortNames {
    const val LIGHTNINGCAST = "LCast"
    /** ProbSevere version 3, and its chance of any severe weather. */
    const val PROBSEVERE = "PsV3"
    const val PROB_WIND = "ProbW"
    const val PROB_HAIL = "ProbH"
    const val PROB_TORNADO = "ProbTor"

    /** Parts of the radar products' titles, replaced in this order (a longer one before one it contains). */
    val products = listOf(
        "3D Differential Reflectivity, ZDR (by height)," to "ZDR", "3D Correlation Coefficient, RhoHV (by height)," to "CC", " (by height)," to "",
        "Composite Reflectivity" to "Comp. Refl.", "Reflectivity" to "Refl.", "(raw, no QC)" to "(raw)", " (lowest tilt)" to "", "Lowest Altitude" to "Lowest Alt.",
        "Rotation Track, " to "Rot. ", " (0-2 km)" to "", "Azimuthal Shear" to "Shear",
        "Hail Size (MESH)" to "MESH", "Hail Swath, " to "Hail ", "Vertically Integrated Liquid" to "VIL", "Vertically Integrated Ice" to "VII",
        "Cloud-to-Ground Lightning, " to "CG Ltg ", "Probability of" to "Prob.", "Rainfall" to "Rain", "Precipitation" to "Precip.",
        "(radar only)" to "(radar)", " (multi-sensor, best)" to "", "(multi-sensor, quicker)" to "(quick)", " (high resolution)" to " (hi-res)",
        "Rotation " to "Rot. ",
    )

    /** Watches, warnings and discussions on a card's summary. One not listed keeps its full title. */
    val alerts = mapOf(
        "Tornado Warning" to "TOR", "Severe Thunderstorm Warning" to "SVR", "Flash Flood Warning" to "FFlood", "Extreme Wind Warning" to "EWind",
        "Snow Squall Warning" to "Squall", "Special Weather Statement" to "SPS", "Special Marine Warning" to "Marine", "Dust Storm Warning" to "Dust",
        "Tornado Watch" to "TWatch", "Severe Thunderstorm Watch" to "SvrWatch", "Flash Flood Watch" to "FFWatch",
    )

    /** SPC's and WPC's own abbreviations of the risk areas, by how the area's title begins. */
    val risks = listOf("General Thunder" to "TSTM", "Marginal" to "MRGL", "Slight" to "SLGT", "Enhanced" to "ENH", "Moderate" to "MDT", "High" to "HIGH")
}

/** An alert's title as short as a card's summary wants it: a watch keeps its number, a discussion drops "SPC". */
fun shortAlertTitle(title: String): String =
    ShortNames.alerts.entries.firstOrNull { title == it.key || title.startsWith(it.key + " ") }?.let { it.value + title.removePrefix(it.key) } ?: title.removePrefix("SPC ").removePrefix("WPC ")

/** A radar product's title cut down for a button or a row's end ("Comp. Refl."); the picker and the callout's full text keep the full one. */
fun shortProductTitle(title: String): String = ShortNames.products.fold(title) { t, (long, short) -> t.replace(long, short) }.replace(Regex(" \\([0-9.]+ kft\\)"), "").trim()

/** An area's name as short as the map's key can have it: SPC's own abbreviations, or just the percent of a probability. */
fun outlookShortTitle(title: String): String =
    Regex("^\\d+%").find(title)?.value ?: ShortNames.risks.firstOrNull { title.startsWith(it.first) }?.second ?: title
