package simplemodelview

/** Days since 1970-01-01 of a civil date (proleptic Gregorian). */
internal fun daysFromCivil(year: Int, month: Int, day: Int): Long {
    val y = if (month <= 2) year - 1 else year
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era.toLong() * 146097 + doe - 719468
}

val Cycle.epochSeconds: Long get() = daysFromCivil(year, month, day) * 86400L + hour * 3600L

/** "Thu 01 Oct 21Z" for an epoch second count (UTC). */
fun formatUtc(epochSeconds: Long): String {
    val days = floorDiv(epochSeconds, 86400L)
    val secs = floorMod(epochSeconds, 86400L)
    val weekday = listOf("Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed")[floorMod(days, 7L).toInt()]
    // civil from days (Howard Hinnant)
    val z = days + 719468
    val era = floorDiv(z, 146097L)
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
    val monthName = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[m - 1]
    val hour = (secs / 3600).toInt()
    return "$weekday ${d.toString().padStart(2, '0')} $monthName ${hour.toString().padStart(2, '0')}Z"
}

/** The full time for an exported picture, which is read later: "Thu 01 Oct 2026 18:45Z" ([formatUtc] gives neither the year nor the minutes). */
fun formatStamp(epochSeconds: Long): String {
    val secs = floorMod(epochSeconds, 86400L)
    val day = formatUtc(epochSeconds).substringBeforeLast(' ')
    return "$day ${civilFromEpoch(epochSeconds)[0]} ${two((secs / 3600).toInt())}:${two((secs % 3600 / 60).toInt())}Z"
}

internal fun floorDiv(a: Long, b: Long): Long { val q = a / b; return if ((a % b != 0L) && ((a < 0) != (b < 0))) q - 1 else q }
internal fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b

private fun two(n: Int) = n.toString().padStart(2, '0')

/** The steps (minutes) the time picker moves a time by, for a product with a scan every [cadenceMinutes]: its own cadence and the usual 2 min to 1 day that it divides. */
fun timeSteps(cadenceMinutes: Int): List<Int> =
    (listOf(cadenceMinutes) + listOf(2, 4, 10, 15, 30, 60, 360, 1440)).filter { it >= cadenceMinutes && it % cadenceMinutes == 0 }.distinct().sorted()

/** "19:56Z" for an epoch second count (UTC). When [now] is given and the date differs from today's, the date is added: "10-01 19:56Z". */
fun formatClock(epochSeconds: Long, now: Long? = null): String {
    val secs = floorMod(epochSeconds, 86400L)
    val clock = "${two((secs / 3600).toInt())}:${two((secs % 3600 / 60).toInt())}Z"
    if (now == null || floorDiv(epochSeconds, 86400L) == floorDiv(now, 86400L)) return clock
    val z = floorDiv(epochSeconds, 86400L) + 719468            // civil date from days (Howard Hinnant)
    val era = floorDiv(z, 146097L)
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
    return "${two(month)}-${two(day)} $clock"
}

/** "4 h 04 min", "12 min" or "<1 min" for a span in seconds (never negative). */
fun formatAge(seconds: Long): String {
    val s = maxOf(seconds, 0L)
    val h = s / 3600
    val m = s % 3600 / 60
    return when {
        h >= 48 -> "${h / 24} d ${h % 24} h"                // (an old frame picked from the history)
        h > 0 -> "$h h ${two(m.toInt())} min"
        m > 0 -> "$m min"
        else -> "<1 min"
    }
}

/**
 * "13Z+1:05": [deltaSeconds] after (or, negative, before) the UTC hour of [baseEpochSeconds]. Used for how long after a frame's valid time
 * its file appeared ("13Z+1:05"; "10Z-36:51" when the file was uploaded before a future valid time) and after a run's cycle time ("12Z+4:36").
 */
fun formatPlus(baseEpochSeconds: Long, deltaSeconds: Long): String {
    val hour = (floorMod(baseEpochSeconds, 86400L) / 3600).toInt()
    val d = kotlin.math.abs(deltaSeconds)
    return "${two(hour)}Z${if (deltaSeconds < 0) "-" else "+"}${d / 3600}:${two((d % 3600 / 60).toInt())}"
}
