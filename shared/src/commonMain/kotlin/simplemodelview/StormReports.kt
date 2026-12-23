package simplemodelview

enum class ReportKind(val label: String) { Tornado("Tornado"), Wind("Wind"), Hail("Hail") }

/** One of SPC's storm reports. [magnitude] is as shown ("1.75 in", "60 mph", "EF1"), empty when the report does not say; [time] is the event's, epoch seconds. */
class StormReport(val kind: ReportKind, val time: Long, val magnitude: String, val place: String, val state: String, val lat: Double, val lon: Double, val comment: String) {
    /** "Hail 1.75 in · 00:35Z · Ravia, OK". */
    val headline: String get() = listOf(if (magnitude.isEmpty()) kind.label else "${kind.label} $magnitude", formatClock(time), "$place, $state").joinToString(" · ")
}

private const val REPORT_DAY = 86_400L
private const val REPORT_DAY_START = 12 * 3600L

/** The start (12Z) of the report day that holds [time]. */
fun reportDayStart(time: Long): Long = floorDiv(time - REPORT_DAY_START, REPORT_DAY) * REPORT_DAY + REPORT_DAY_START

/**
 * SPC's report file: three tables one after another, each headed by its own line (the second column names it: F_Scale, Speed, Size). The times are UTC "HHMM" of the
 * report day that begins at [dayStart]. A line that does not read is left out.
 */
fun parseStormReports(text: String, dayStart: Long): List<StormReport> {
    var kind: ReportKind? = null
    return text.lineSequence().mapNotNull { line ->
        val c = line.trim().split(",", limit = 8)
        if (c.size > 1 && c[0] == "Time") {
            kind = when (c[1]) { "F_Scale" -> ReportKind.Tornado; "Speed" -> ReportKind.Wind; "Size" -> ReportKind.Hail; else -> null }
            return@mapNotNull null
        }
        val k = kind ?: return@mapNotNull null
        if (c.size < 7) return@mapNotNull null
        val hhmm = c[0].takeIf { it.length == 4 }?.toIntOrNull()?.takeIf { it / 100 < 24 && it % 100 < 60 } ?: return@mapNotNull null
        val lat = c[5].toDoubleOrNull() ?: return@mapNotNull null
        val lon = c[6].toDoubleOrNull() ?: return@mapNotNull null
        val seconds = (hhmm / 100) * 3600L + (hhmm % 100) * 60L
        val time = dayStart - REPORT_DAY_START + seconds + if (seconds < REPORT_DAY_START) REPORT_DAY else 0
        val value = c[1].trim().takeUnless { it.isEmpty() || it == "UNK" }
        val magnitude = when {
            value == null -> ""
            k == ReportKind.Wind -> "$value mph"
            k == ReportKind.Hail -> value.toIntOrNull()?.let { "${it / 100}.${(it % 100).toString().padStart(2, '0')} in" } ?: value
            else -> value
        }
        StormReport(k, time, magnitude, c[2].trim(), c[4].trim(), lat, lon, c.getOrElse(7) { "" }.trim())
    }.toList()
}

/** SPC's report files over [http]: today's as it fills (unfiltered: every report as it arrives), or a past day's. */
class StormReportRepository(private val http: Http) {
    suspend fun load(dayStart: Long, now: Long): List<StormReport> {
        val name = if (dayStart == reportDayStart(now)) "today.csv" else civilFromEpoch(dayStart).let { d -> "${two(d[0] % 100)}${two(d[1])}${two(d[2])}_rpts.csv" }
        val result = http.get("https://www.spc.noaa.gov/climo/reports/$name")
        if (result.status != 200) throw RefsException("storm reports could not be read (HTTP ${result.status})")
        return reading { parseStormReports(result.body.decodeToString(), dayStart) }
    }

    private fun two(n: Int) = n.toString().padStart(2, '0')
}
