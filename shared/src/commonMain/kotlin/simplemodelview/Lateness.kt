package simplemodelview

/**
 * When a run is late. The times are after the run's start, measured 2026-12-23 over the eight to twelve runs before, with room added: REFS's hourly fields began
 * 1:55-2:11 and were complete 3:36-4:01; the calibrated severe probabilities came all at once at 4:10-4:40; HRRR's f01 came at 0:52-0:55, f18 at 1:12-1:25 and f48 at
 * 1:46-1:56; RRFS (00/06/12/18Z) began 1:20-1:56 and reached f84 at 2:48-3:28, the 18-hour runs began 1:18-1:21 and were complete 1:44-1:49.
 */
class Due(val first: Long, val done: Long)

private fun hm(h: Int, m: Int) = h * 3600L + m * 60L

object Lateness {
    val refs = Due(hm(2, 30), hm(4, 20))
    val refsSevere = hm(5, 0)

    /** The schedule of an hourly model's run at [hour] UTC; null when the run writes no hourly files. */
    fun hourly(model: HourlyModel, hour: Int): Due? = when {
        model == HourlyModel.HRRR -> if (hour % 6 == 0) Due(hm(1, 10), hm(2, 15)) else Due(hm(1, 10), hm(1, 35))
        hour % 6 == 0 -> Due(hm(2, 15), hm(3, 45))
        hour % 3 == 0 -> Due(hm(1, 40), hm(2, 10))
        else -> null
    }

    /** The newest run start at or before [now], on a clock of [stepHours], whose [deadline] (seconds after its start; null: no such run) has passed. */
    fun newestDue(now: Long, stepHours: Int, deadline: (Long) -> Long?): Long? {
        val step = stepHours * 3600L
        var run = now / step * step
        repeat(48 / stepHours) {
            val after = deadline(run)
            if (after != null && run + after <= now) return run
            run -= step
        }
        return null
    }
}

/** A run that is late: not begun ([posted] null), stopped part way ([posted] of [total] hours), or without its calibrated severe probabilities ([severe]). */
data class Late(val run: Long, val due: Long, val posted: Int? = null, val total: Int = 0, val severe: Boolean = false) {
    /** "12Z run late: 34 of 60 h (due by 10:20 AM)"; [clock] writes a time the page's way. */
    fun text(clock: (Long) -> String): String {
        val z = (run % 86400 / 3600).toString().padStart(2, '0') + "Z"
        val what = if (severe) "$z severe probabilities late" else "$z run late: " + if (posted == null) "nothing yet" else "$posted of $total h"
        return "$what (due by ${clock(due)})"
    }
}
