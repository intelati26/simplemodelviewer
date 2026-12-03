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

    /** One of the later outlook days for a place: its [name] ("Sun"), whether its map was [read], the chance [here] (null when no area covers the place) and whether it has an area [anywhere]. */
    class LaterDay(val name: String, val read: Boolean, val here: Int?, val anywhere: Boolean)

    /** Days 4 to 8 in one line. A day that could not be read is named as such and is never counted as having nothing. */
    fun laterDays(days: List<LaterDay>): String {
        val unread = days.filter { !it.read }
        if (days.isEmpty() || unread.size == days.size) return "Days 4–8 could not be read"
        val read = days.filter { it.read }
        val at = read.filter { it.here != null }
        val elsewhere = read.filter { it.anywhere }
        val line = when {
            at.isNotEmpty() -> "At your place: " + at.joinToString(", ") { "${it.here}% ${it.name}" }
            elsewhere.isNotEmpty() -> "Nothing at your place; areas elsewhere " + elsewhere.joinToString(", ") { it.name }
            unread.isEmpty() -> "No severe areas on any day through ${days.last().name}"
            else -> "No severe areas on " + read.joinToString(", ") { it.name }
        }
        return if (unread.isEmpty()) line else line + " · not read: " + unread.joinToString(", ") { it.name }
    }

    /** The day of the outlook for the saved-place card: "today", "tomorrow", "Friday"... [dayOfWeek] is 0 = Sunday for the day the outlook covers. */
    fun dayName(day: Int, dayOfWeek: Int): String = when (day) {
        1 -> "today"; 2 -> "tomorrow"
        else -> listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")[((dayOfWeek % 7) + 7) % 7]
    }
}
