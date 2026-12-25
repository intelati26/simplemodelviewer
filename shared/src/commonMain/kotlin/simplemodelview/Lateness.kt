package simplemodelview

/**
 * When a run is late. The times are after the run's start, measured 2026-12-23 over the eight to twelve runs before, with room added: REFS's hourly fields began
 * 1:55-2:11 and were complete 3:36-4:01; the calibrated severe probabilities came all at once at 4:10-4:40; HRRR's f01 came at 0:52-0:55, f18 at 1:12-1:25 and f48 at
 * 1:46-1:56; RRFS (00/06/12/18Z) began 1:20-1:56 and reached f84 at 2:48-3:28, the 18-hour runs began 1:18-1:21 and were complete 1:44-1:49.
 * Measured 2026-12-25: NBM's rendered files, all of a run within a minute or so, 0:44-1:20 after the hour (336 runs; four took more than 1:45); GFS (39 runs) f000 at
 * 3:30-3:40 and f384 at 5:10-5:37; the REFS member M04 (40 runs) first at 1:37-1:42 and complete at 3:38 or sooner for 00Z and 12Z, 1:13-1:20 and 3:03-3:14 for 06Z and 18Z.
 */
class Due(val first: Long, val done: Long)

private fun hm(h: Int, m: Int) = h * 3600L + m * 60L

object Lateness {
    val refs = Due(hm(2, 30), hm(4, 20))
    val refsSevere = hm(5, 0)

    /** A run of the National Blend arrives all at once. */
    val nbm = hm(1, 45)
    val gfs = Due(hm(3, 55), hm(5, 55))
    const val GFS_LAST = 384
    const val M04_LAST = 60

    /** The schedule of REFS's member M04, by the run's start: 00Z and 12Z take longer than 06Z and 18Z. */
    fun m04(run: Long): Due = if (run % (12 * 3600L) == 0L) Due(hm(2, 0), hm(4, 0)) else Due(hm(1, 40), hm(3, 35))

    /**
     * The first run after [newest] (the newest one there is) that should have begun by [now], or null when none is missing. Runs start every [stepHours]; [first]: the
     * deadline of a run's first files, seconds after its start (null: no such run).
     */
    fun notBegun(now: Long, stepHours: Int, newest: Long, first: (Long) -> Long?): Late? {
        val started = newestDue(now, stepHours, first) ?: return null
        var run = newest
        while (run < started) {
            run += stepHours * 3600L
            first(run)?.let { return Late(run, run + it) }
        }
        return null
    }

    /** The schedule of an hourly model's run at [hour] UTC; null when the run writes no hourly files. */
    fun hourly(model: HourlyModel, hour: Int): Due? = when {
        model == HourlyModel.HRRR -> if (hour % 6 == 0) Due(hm(1, 10), hm(2, 15)) else Due(hm(1, 10), hm(1, 35))
        hour % 6 == 0 -> Due(hm(2, 15), hm(3, 45))
        hour % 3 == 0 -> Due(hm(1, 40), hm(2, 10))
        else -> null
    }

    /** When a run's first files usually appear, seconds after its start (the middle of what was measured, no room added). */
    val refsUsualFirst = hm(2, 0)
    fun hourlyUsualFirst(model: HourlyModel, hour: Int): Long? = if (hourly(model, hour) == null) null else when {
        model == HourlyModel.HRRR -> hm(0, 55)
        hour % 6 == 0 -> hm(1, 40)
        else -> hm(1, 20)
    }

    /** The REFS run after the one that started at [newest]. */
    fun nextRefs(newest: Long): NextRun = (newest + 6 * 3600L).let { NextRun(it, it + refsUsualFirst, it + refs.first) }

    /**
     * The next run whose REFS member M04 (NOAA's AWS, ahead of SPC's store) is still to come, by the clock alone. Measured 2026-12-23 over 55 runs: its first hour was
     * posted 1:37-1:42 after a 00Z or 12Z start and 1:12-1:17 after a 06Z or 18Z one.
     */
    fun nextM04(now: Long): NextRun {
        fun long(run: Long) = run % (12 * 3600L) == 0L
        fun last(run: Long) = run + if (long(run)) hm(1, 42) else hm(1, 17)
        var run = now / (6 * 3600L) * (6 * 3600L) - 6 * 3600L
        while (last(run) <= now) run += 6 * 3600L
        return NextRun(run, run + if (long(run)) hm(1, 40) else hm(1, 15), last(run), "M04")
    }

    /** The run of [model] after the one that started at [newest] that writes hourly files. */
    fun nextHourly(model: HourlyModel, newest: Long): NextRun {
        var run = newest + 3600L
        while (hourly(model, (run % 86400 / 3600).toInt()) == null) run += 3600L
        val hour = (run % 86400 / 3600).toInt()
        return NextRun(run, run + hourlyUsualFirst(model, hour)!!, run + hourly(model, hour)!!.first)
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
data class Late(val run: Long, val due: Long, val posted: Int? = null, val total: Int = 0, val severe: Boolean = false, val what: String = "run") {
    /** "12Z run late: 34 of 60 h (due by 10:20 AM)"; [clock] writes a time the page's way. */
    fun text(clock: (Long) -> String): String {
        val z = (run % 86400 / 3600).toString().padStart(2, '0') + "Z"
        val what = if (severe) "$z severe probabilities late" else "$z $what late: " + if (posted == null) "nothing yet" else "$posted of $total h"
        return "$what (due by ${clock(due)})"
    }
}

/** The run that has not begun to arrive yet: when its first files are [expected], and when it counts as [late]. */
data class NextRun(val run: Long, val expected: Long, val late: Long, val what: String = "run") {
    /** "18Z run in ~25 min (usually 2:00 PM)"; null once it is late, which the late line says instead. [clock] writes a time the page's way. */
    fun text(now: Long, clock: (Long) -> String): String? {
        if (now >= late) return null
        val z = (run % 86400 / 3600).toString().padStart(2, '0') + "Z"
        val minutes = (expected - now + 59) / 60
        if (minutes <= 0) return "$z $what due any minute (usually ${clock(expected)})"
        val wait = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
        return "$z $what in ~$wait (usually ${clock(expected)})"
    }
}
