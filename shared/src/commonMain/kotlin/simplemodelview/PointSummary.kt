package simplemodelview

/** One local day of the NBM forecast at a station, in the bulletins' units (F, knots, percent, hundredths and tenths of an inch). Null where the bulletins have nothing for it. */
class PointDay(
    val day: Int, val firstValid: Long, val high: Int?, val low: Int?, val pop: Int?, val windKt: Int?, val gustKt: Int?,
    val sky: Int?, val rainHundredths: Int?, val snowTenths: Int?, val thunder: Int?,
)

object PointSummary {
    /** The sky in words, from the mean cloud cover (%). */
    fun skyWords(sky: Int?): String? = when {
        sky == null -> null
        sky < 25 -> "Clear"
        sky < 50 -> "Partly cloudy"
        sky < 80 -> "Mostly cloudy"
        else -> "Cloudy"
    }

    /**
     * The table's columns gathered by local day ([dayOf] turns a valid time into the place's day number; columns before [from] are left out) for the first [maxDays] days.
     * A day's high and low come from its temperature columns and the bulletins' own 18-hour maximum (reported at 00Z: the afternoon before) and minimum (12Z: the morning).
     */
    fun days(table: PointTable, dayOf: (Long) -> Int, from: Long, maxDays: Int = 5): List<PointDay> {
        class Acc(val day: Int, val first: Long) {
            val temps = ArrayList<Int>(); val highs = ArrayList<Int>(); val lows = ArrayList<Int>()
            val pops = ArrayList<Int>(); val winds = ArrayList<Int>(); val gusts = ArrayList<Int>(); val skies = ArrayList<Int>()
            var rain: Int? = null; var snow: Int? = null; val thunders = ArrayList<Int>()
        }
        val byDay = LinkedHashMap<Int, Acc>()
        fun acc(day: Int, t: Long) = byDay.getOrPut(day) { Acc(day, t) }
        for (c in table.columns) {
            if (c.valid < from) continue
            val a = acc(dayOf(c.valid), c.valid)
            c.value(NbmTextElements.TEMP)?.let { a.temps += it }
            c.value(NbmTextElements.SKY)?.let { a.skies += it }
            c.value(NbmTextElements.WIND)?.let { a.winds += it }
            c.value(NbmTextElements.GUST)?.let { a.gusts += it }
            (c.value(NbmTextElements.POP12) ?: c.value("P06"))?.let { a.pops += it }
            (c.value(NbmTextElements.THUNDER12) ?: c.value("T06"))?.let { a.thunders += it }
            (c.value(NbmTextElements.QPF12) ?: c.value("Q06"))?.let { a.rain = (a.rain ?: 0) + it }
            c.value(NbmTextElements.SNOW12)?.let { a.snow = (a.snow ?: 0) + it }
            c.value(NbmTextElements.MAX_MIN)?.let { v ->
                when (pointHourLabel(c)) {
                    "00Z" -> acc(dayOf(c.valid - 3 * 3600L), c.valid).highs += v      // the maximum of the afternoon that just ended
                    "12Z" -> a.lows += v
                }
            }
        }
        return byDay.values.sortedBy { it.day }.take(maxDays).map { a ->
            PointDay(
                a.day, a.first, (a.temps + a.highs).maxOrNull(), (a.temps + a.lows).minOrNull(), a.pops.maxOrNull(), a.winds.maxOrNull(), a.gusts.maxOrNull(),
                a.skies.takeIf { it.isNotEmpty() }?.average()?.toInt(), a.rain, a.snow, a.thunders.maxOrNull(),
            )
        }
    }

    private fun f(c: Double) = Math.round(c * 9.0 / 5.0 + 32.0).toInt()
    private fun kt(kmh: Double) = Math.round(kmh / 1.852).toInt()

    /**
     * The same days from the NWS gridded forecast (api.weather.gov): one sample an hour from [from] (the grid's units: degC, km/h, mm), gathered by local day ([dayOf]) for the
     * first [maxDays] days. A day's high and low are those of the grid's own maximum and minimum periods and of the hourly temperatures; the chance of precipitation and of
     * thunder is the highest of the day, the amounts are the day's totals.
     */
    fun daysFromGrid(grid: NwsGridData, dayOf: (Long) -> Int, from: Long, maxDays: Int = 5): List<PointDay> {
        class Acc(val day: Int, val first: Long) {
            val temps = ArrayList<Int>(); val highs = ArrayList<Int>(); val lows = ArrayList<Int>()
            val pops = ArrayList<Int>(); val winds = ArrayList<Int>(); val gusts = ArrayList<Int>(); val skies = ArrayList<Int>(); val thunders = ArrayList<Int>()
            var rain = 0.0; var snow = 0.0; var hasRain = false; var hasSnow = false
        }
        val byDay = LinkedHashMap<Int, Acc>()
        fun acc(day: Int, t: Long) = byDay.getOrPut(day) { Acc(day, t) }
        val start = from / 3600 * 3600
        for (i in 0 until 8 * 24) {
            val t = start + i * 3600L
            val a = acc(dayOf(t), t)
            grid.valueAt("temperature", t)?.let { a.temps += f(it) }
            grid.valueAt("skyCover", t)?.let { a.skies += it.toInt() }
            grid.valueAt("windSpeed", t)?.let { a.winds += kt(it) }
            grid.valueAt("windGust", t)?.let { a.gusts += kt(it) }
            grid.valueAt("probabilityOfPrecipitation", t)?.let { a.pops += it.toInt() }
            grid.valueAt(NwsThunder.ELEMENT, t)?.let { a.thunders += it.toInt() }
            NwsPrecip.per(grid, "quantitativePrecipitation", t)?.let { a.rain += it; a.hasRain = true }
            NwsPrecip.per(grid, "snowfallAmount", t)?.let { a.snow += it; a.hasSnow = true }
        }
        // the grid's own maximum and minimum periods (a day's afternoon, a night): put on the local day of their middle
        for (i in grid.elements["maxTemperature"].orEmpty()) if (i.end > from) acc(dayOf((i.start + i.end) / 2), i.start).highs += f(i.value)
        for (i in grid.elements["minTemperature"].orEmpty()) if (i.end > from) acc(dayOf((i.start + i.end) / 2), i.start).lows += f(i.value)
        return byDay.values.sortedBy { it.day }.filter { it.temps.isNotEmpty() || it.highs.isNotEmpty() }.take(maxDays).map { a ->
            PointDay(
                a.day, a.first, (a.temps + a.highs).maxOrNull(), (a.temps + a.lows).minOrNull(), a.pops.maxOrNull(), a.winds.maxOrNull(), a.gusts.maxOrNull(),
                a.skies.takeIf { it.isNotEmpty() }?.average()?.toInt(), if (a.hasRain) Math.round(a.rain / 25.4 * 100).toInt() else null,
                if (a.hasSnow) Math.round(a.snow / 2.54).toInt() else null, a.thunders.maxOrNull(),
            )
        }
    }
}
