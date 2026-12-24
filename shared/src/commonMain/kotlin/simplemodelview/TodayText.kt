package simplemodelview

/** The plain-language side of the Today screen: SPC's category as a number and a sentence, and the hazard chances at a place. */
object TodayText {
    /** 0 general thunder or none, 1 Marginal ... 5 High: SPC's five levels. */
    fun level(title: String?): Int = when {
        title == null -> 0
        title.contains("Marginal", true) -> 1
        title.contains("Slight", true) -> 2
        title.contains("Enhanced", true) -> 3
        title.contains("Moderate", true) -> 4
        title.contains("High", true) -> 5
        else -> 0
    }

    /** Days 4 to 8 give a chance of severe weather within 25 miles (15% or 30%, the only levels SPC draws), not a category: 15% is the same as a Slight risk, 30% as an Enhanced one. */
    fun chanceLevel(title: String?): Int = when (val p = percent(title)) { null -> 0; in 30..100 -> 3; in 15..29 -> 2; else -> if (p > 0) 1 else 0 }

    fun levelName(level: Int) = when (level) { 1 -> "Marginal"; 2 -> "Slight"; 3 -> "Enhanced"; 4 -> "Moderate"; 5 -> "High"; else -> "No" }

    /** "Slight risk (2 of 5) of severe storms" / "No severe risk here". */
    fun sentence(level: Int, whenText: String = "", thunder: Boolean = false): String =
        if (level <= 0) "No severe risk here" + (if (thunder) " \u00B7 general thunderstorms possible (10% or more)" else "") + whenText else "${levelName(level)} risk ($level of 5) of severe storms$whenText"

    /** Whether the categorical area at the place is SPC's general-thunderstorm area (a 10% chance of lightning or more, below any severe level). */
    fun isGeneralThunder(title: String?): Boolean = title?.contains("General Thunder", true) == true

    /** "2% Tornado Risk" -> 2; null when the title carries no percent. */
    fun percent(title: String?): Int? = title?.let { Regex("""(\d+)\s*%""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** The hazard with the highest chance (a tie goes to tornado, then wind, then hail) and its percent; null when every chance is zero or unknown. */
    fun topThreat(tornado: Int?, wind: Int?, hail: Int?): Pair<String, Int>? =
        listOf("Tornado" to tornado, "Wind" to wind, "Hail" to hail).filter { (it.second ?: 0) > 0 }.maxByOrNull { it.second ?: 0 }?.let { it.first to (it.second ?: 0) }

    /** "Hail is the top threat here (15%)". */
    fun topThreatLine(top: Pair<String, Int>?): String? = top?.let { (name, p) -> (if (name == "Wind") "Damaging wind" else name) + " is the top threat here ($p%)" }

    /** One of the later outlook days for a place: its [name] ("Sun"), whether its map was [read], the chance [here] (null when no area covers the place), whether it has an area [anywhere], and SPC's [note] where it draws none. */
    class LaterDay(val name: String, val read: Boolean, val here: Int?, val anywhere: Boolean, val note: String? = null)

    /** The GEFS machine-learning severe chance in words: "GEFS 3%", "GEFS <1%"; null when it could not be read. */
    fun gefsChance(percent: Double?): String? = percent?.let { if (it < 1.0) "GEFS <1%" else "GEFS ${kotlin.math.round(it).toInt()}%" }

    /** The highest GEFS chance (1% or more) of the days on which SPC draws nothing at the place, as "GEFS up to 3% (Tue)"; [days] are (name, SPC's chance here, GEFS's). */
    fun gefsTop(days: List<Triple<String, Int?, Double?>>): String? =
        days.filter { it.second == null && (it.third ?: 0.0) >= 1.0 }.maxByOrNull { it.third!! }?.let { "GEFS up to ${kotlin.math.round(it.third!!).toInt()}% (${it.first})" }

    /** Days 4 to 8 in one line. A day that could not be read is named as such and is never counted as having nothing. */
    fun laterDays(days: List<LaterDay>): String {
        val unread = days.filter { !it.read }
        if (days.isEmpty() || unread.size == days.size) return "Days 4–8 could not be read"
        val read = days.filter { it.read }
        val at = read.filter { it.here != null }
        val elsewhere = read.filter { it.anywhere }
        // an area away from the place is said too, whether or not another day reaches the place
        val away = elsewhere.filter { it.here == null }.joinToString(", ") { it.name }
        val line = when {
            at.isNotEmpty() -> "At your place: " + at.joinToString(", ") { "${it.here}% ${it.name}" } + if (away.isEmpty()) "" else " · 15% or more elsewhere: $away"
            away.isNotEmpty() -> "Nothing at your place; 15% or more elsewhere: $away"
            read.all { it.note != null } -> null
            else -> "No 15% area on " + read.filter { it.note == null }.joinToString(", ") { it.name }
        }
        // SPC's own words for the days it will not draw, and the days there is no map for
        val notes = read.filter { it.note != null }.groupBy { it.note!!.lowercase() }.map { (note, d) -> "$note: " + d.joinToString(", ") { it.name } }
        val missing = if (unread.isEmpty()) null else "not available: " + unread.joinToString(", ") { it.name }
        return (listOfNotNull(line) + notes + listOfNotNull(missing)).joinToString(" · ").replaceFirstChar { it.uppercase() }
    }

    /** The day of the outlook for the saved-place card: "today", "tomorrow", "Friday"... [dayOfWeek] is 0 = Sunday for the day the outlook covers. */
    fun dayName(day: Int, dayOfWeek: Int): String = when (day) {
        1 -> "today"; 2 -> "tomorrow"
        else -> listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")[((dayOfWeek % 7) + 7) % 7]
    }
}
