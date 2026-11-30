package simplemodelview

/** One hour of the NBM's precipitation forecast at a station: the hour ending at [valid] (epoch seconds), its chance (%), its amount in 1/100 inch (liquid) and the type shares (%). */
class HourPrecip(val valid: Long, val chance: Int, val hundredths: Int, val snowTenths: Int, val rain: Int, val snow: Int, val mix: Int) {
    val inches: Double get() = hundredths / 100.0
}

/** A stretch of hours whose chance reaches the line: when it starts and ends (the end of its last hour), its highest chance, its amount and what falls. */
class PrecipWindow(val start: Long, val end: Long, val peak: Int, val inches: Double, val snowInches: Double, val kind: String)

/**
 * The precipitation card's arithmetic, from the NBM's hourly bulletin (NBH: P01 chance of 0.01 in or more in the hour, Q01 the expected amount in 1/100 inch, S01 snow
 * in 1/10 inch, PRA / PSN / PZR / PPL the type shares): when the rain (or snow) comes, how likely it is and how much.
 */
object PrecipTiming {
    /** The hours at or over this chance (%) belong to a window of precipitation. */
    const val LINE = 30
    /** Chances from this (%) are "likely"; below it, "possible". */
    const val LIKELY = 60

    /** The hourly columns of an NBH table (hours without a chance are left out). */
    fun hours(t: NbmTextTable): List<HourPrecip> {
        val chance = t.values("P01"); val amount = t.values("Q01"); val snow = t.values("S01")
        val pra = t.values("PRA"); val psn = t.values("PSN"); val pzr = t.values("PZR"); val ppl = t.values("PPL")
        return t.validTimes.indices.mapNotNull { i ->
            val c = chance[i] ?: return@mapNotNull null
            HourPrecip(t.validTimes[i], c, amount[i] ?: 0, snow[i] ?: 0, pra[i] ?: 0, psn[i] ?: 0, (pzr[i] ?: 0) + (ppl[i] ?: 0))
        }
    }

    /** The hours from [now] on (the first hour ends after [now]), at most [count] of them. */
    fun upcoming(hours: List<HourPrecip>, now: Long, count: Int = 24): List<HourPrecip> = hours.sortedBy { it.valid }.filter { it.valid > now }.take(count)

    /** What a stretch of hours is mostly: "rain", "snow" or "mix" (freezing rain and sleet), by the type shares of its wettest hour. */
    fun kindOf(hours: List<HourPrecip>): String {
        val h = hours.maxByOrNull { it.hundredths * 100 + it.chance } ?: return "rain"
        return when {
            h.snow >= 50 && h.snow >= h.mix -> "snow"
            h.mix >= 40 -> "mix"
            h.snow + h.mix >= 50 -> "mix"
            else -> "rain"
        }
    }

    /** The windows of precipitation: runs of hours at or over [line], with a single hour under it between two kept in one. */
    fun windows(hours: List<HourPrecip>, line: Int = LINE): List<PrecipWindow> {
        val out = ArrayList<PrecipWindow>()
        var run = ArrayList<HourPrecip>()
        var dip = 0
        fun close() {
            if (run.isEmpty()) return
            while (run.isNotEmpty() && run.last().chance < line) run.removeAt(run.lastIndex)
            if (run.isNotEmpty()) out += PrecipWindow(run.first().valid - 3600, run.last().valid, run.maxOf { it.chance }, run.sumOf { it.inches }, run.sumOf { it.snowTenths } / 10.0, kindOf(run))
            run = ArrayList()
        }
        for (h in hours) {
            if (h.chance >= line) { run += h; dip = 0 }
            else if (run.isNotEmpty() && dip == 0) { run += h; dip = 1 }
            else { close(); dip = 0 }
        }
        close()
        return out
    }

    fun totalInches(hours: List<HourPrecip>): Double = hours.sumOf { it.inches }
    fun totalSnow(hours: List<HourPrecip>): Double = hours.sumOf { it.snowTenths } / 10.0

    /** "0.45 in", "1.2 in", "a trace" in the card's own style. */
    fun amount(inches: Double): String = when {
        inches < 0.01 -> "a trace"
        inches < 1.0 -> "${fixed(inches, 2)} in"
        else -> "${fixed(inches, 1)} in"
    }

    /** Every hour at a literal zero: no chance and no amount. */
    fun dry(hours: List<HourPrecip>): Boolean = hours.isNotEmpty() && hours.all { it.chance == 0 && it.hundredths == 0 && it.snowTenths == 0 }

    fun word(kind: String) = when (kind) { "snow" -> "Snow"; "mix" -> "Wintry mix"; else -> "Rain" }

    /** The headline: the first window ("Rain likely 3 pm to 9 pm, about 0.45 in") or that nothing is expected through the last hour. [clock] writes an hour in the user's own time. */
    fun headline(hours: List<HourPrecip>, windows: List<PrecipWindow>, now: Long, clock: (Long) -> String): String {
        val w = windows.firstOrNull()
        if (w == null) {
            val peak = hours.maxByOrNull { it.chance } ?: return "No precipitation forecast could be read"
            val last = hours.maxOf { it.valid }
            if (dry(hours)) return "No rain or snow through ${clock(last)}: 0% every hour"
            return "No rain expected through ${clock(last)} (highest chance ${peak.chance}% around ${clock(peak.valid)})"
        }
        val likely = if (w.peak >= LIKELY) "likely" else "possible"
        val span = when {
            w.end - w.start <= 3600 -> "around ${clock(w.end)}"
            w.start <= now -> "now until about ${clock(w.end)}"
            else -> "${clock(w.start)} to ${clock(w.end)}"
        }
        val amt = if (w.kind == "snow" && w.snowInches >= 0.1) "about ${fixed(w.snowInches, 1)} in of snow" else if (w.inches >= 0.01) "about ${amount(w.inches)}" else "light"
        return "${word(w.kind)} $likely $span, $amt"
    }
}
