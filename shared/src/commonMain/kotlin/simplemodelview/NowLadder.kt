package simplemodelview

/**
 * The decision tree of Today's "Now" card, a pure function of what has been read: its steps in order, the first that holds wins. A null input has not been read (or is
 * too old to use); the tree never calls a place clear while one is missing.
 */
object NowLadder {
    const val PREPARE_PERCENT = 10.0
    const val DAY_PERCENT = 40.0

    enum class State { WARNING, ACTIVE, PASSING, PREPARE, OUTLOOK, CLEAR, UNKNOWN }

    /** A warning or watch covering the place: its event name and the time it ends, already worded. */
    class Alert(val event: String, val until: String?)

    class Inputs(
        val warnings: List<Alert>?,                 // warnings covering the place, most dangerous first
        val watches: List<Alert>?,
        val lightning: Boolean?,                    // within 20 km in the last 15 minutes
        val lightningBefore: Boolean?,              // within 20 km in the last 30 minutes
        val hours: List<HourChance>?,               // the 1-hour thunder chances ahead (valid = the end of the hour)
        val fullDay: Double?,                       // the chance for the rest of the convective day
    )

    /** One step of the tree: [holds] null when it cannot be told. */
    class Step(val question: String, val holds: Boolean?)

    class Result(val state: State, val summary: String, val steps: List<Step>)

    fun decide(i: Inputs, now: Long, clock: (Long) -> String): Result {
        // tornado, then flash flood, then severe thunderstorm, whatever their other measures of danger
        val ordered = i.warnings.orEmpty().sortedBy { precedence(it.event) }
        val warning = ordered.firstOrNull()
        val passing = when { i.lightning == true -> false; i.lightning == null || i.lightningBefore == null -> null; else -> i.lightningBefore }
        val ahead = i.hours?.filter { it.valid > now }?.takeIf { it.isNotEmpty() }
        val first = ahead?.firstOrNull { it.percent >= PREPARE_PERCENT }
        val prepare = ahead?.let { first != null }
        val watch = i.watches?.firstOrNull()
        val day = i.fullDay?.let { it >= DAY_PERCENT }
        val outlook = when { watch != null || day == true -> true; i.watches == null || day == null -> null; else -> false }
        val steps = listOf(
            Step("A warning covers you", i.warnings?.isNotEmpty()),
            Step("Lightning within 20 km now", i.lightning),
            Step("Lightning nearby in the last 30 minutes", if (i.lightning == true) null else passing),
            Step("1-hour thunder chance 10% or more", prepare),
            Step("A watch, or rest-of-day thunder chance 40% or more", outlook),
        )
        fun result(state: State, summary: String) = Result(state, summary, steps)
        fun ends(a: Alert) = a.event + (a.until?.let { " until $it" } ?: "")
        return when {
            warning != null -> result(State.WARNING, warned(warning, ordered, ::ends))
            i.lightning == true -> result(State.ACTIVE, "Lightning within 20 km. Stay indoors.")
            passing == true -> result(State.PASSING, "Lightning mostly done, wind still possible.")
            first != null -> result(State.PREPARE, "Thunder possible " + (if (first.valid - 3600 <= now) "now." else "from about ${clock(first.valid - 3600)}."))
            watch != null -> result(State.OUTLOOK, ends(watch) + ".")
            day == true -> result(State.OUTLOOK, "Thunder possible later today.")
            steps.any { it.holds == null } -> result(State.UNKNOWN, "Not enough current data to say.")
            else -> result(State.CLEAR, "No warning or nearby lightning; thunder unlikely.")
        }
    }

    private fun precedence(event: String) = when { event.startsWith("Tornado") -> 0; event.startsWith("Flash Flood") -> 1; else -> 2 }

    /** One summary for all the warnings: the highest owns it and a different second hazard is joined to it, never a second card. */
    private fun warned(top: Alert, all: List<Alert>, ends: (Alert) -> String): String {
        val other = all.firstOrNull { it.event != top.event } ?: return ends(top) + ". " + action(top.event)
        val flood = top.event.startsWith("Flash Flood") || other.event.startsWith("Flash Flood")
        val shelter = top.event.startsWith("Tornado")
        val act = if (shelter && flood) "Take cover on the lowest dry level." else action(top.event)
        return ends(top) + ", and " + ends(other) + ". " + act
    }

    private fun action(event: String) = when {
        event.startsWith("Tornado") -> "Take cover now."
        event.startsWith("Flash Flood") -> "Stay out of water; get to higher ground."
        else -> "Get indoors."
    }
}
