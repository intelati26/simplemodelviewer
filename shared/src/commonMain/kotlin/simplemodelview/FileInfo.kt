package simplemodelview

/**
 * What every map page says of the file on show, a line each: the clock, the [run], when the file came ([uploaded]) and how long ago, and its delay after [since] (the run's
 * time on a model page: "18Z+0:56"; the scan's on the radar, off the hour: "1 min"). [clock] writes a time the page's way. What is not known has no line.
 */
fun fileInfoLines(now: Long, run: String?, uploaded: Long?, since: Long?, clock: (Long) -> String): List<String> = listOfNotNull(
    "Now " + clock(now),
    run?.let { "Run $it" },
    uploaded?.let { "File " + clock(it) + " (" + formatAge(now - it) + " ago)" },
    if (uploaded != null && since != null) "File delay " + (if (since % 3600 == 0L) formatPlus(since, uploaded - since) else formatAge(uploaded - since)) else null,
)
