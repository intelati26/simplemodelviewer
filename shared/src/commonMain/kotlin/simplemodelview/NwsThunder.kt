package simplemodelview

/**
 * The thunder chance of a place from the NWS gridded forecast (`probabilityOfThunder`, percent, hourly to a few hours and coarser later): no model layer is downloaded for
 * it, only the place's own grid forecast that the Extended page reads anyway.
 */
object NwsThunder {
    const val ELEMENT = "probabilityOfThunder"

    /**
     * The chance for each of the next [count] hours after [now], as [HourChance] (valid = the end of the hour, as the model's hours are). Stops where the grid has no value any more;
     * empty when the grid has no thunder element at all.
     */
    fun hours(grid: NwsGridData, now: Long, count: Int = 12): List<HourChance> {
        if (grid.elements[ELEMENT].isNullOrEmpty()) return emptyList()
        val firstEnd = (now / 3600 + 1) * 3600
        val out = ArrayList<HourChance>()
        for (i in 0 until count) {
            val end = firstEnd + i * 3600L
            val v = grid.valueAt(ELEMENT, end - 1800) ?: break
            out += HourChance(end, v)
        }
        return out
    }

    /** The end of the convective day that [now] is in: the next 12 UTC. */
    fun convectiveDayEnd(now: Long): Long = ((now - 12 * 3600) / 86400 + 1) * 86400 + 12 * 3600
}

/** The thunder chance from the NBM's hourly bulletin (NBH row `T01`: the chance of thunder in the hour ending at each column, percent). */
object NbmThunder {
    const val ROW = "T01"

    /** The hours after [now] (the first ends after it), at most [count], from an NBH table; empty when the table has no thunder row. */
    fun hours(t: NbmTextTable, now: Long, count: Int = 24): List<HourChance> {
        val chance = t.values(ROW)
        return t.validTimes.indices.mapNotNull { i -> chance[i]?.let { HourChance(t.validTimes[i], it.toDouble()) } }.sortedBy { it.valid }.filter { it.valid > now }.take(count)
    }
}

/**
 * The precipitation forecast of a place from the NWS grid, as the card's hours: `probabilityOfPrecipitation` (the chance for its period: hourly near, longer blocks later, so a long
 * block gives every hour in it the same chance), `quantitativePrecipitation` (mm, spread evenly over the hours of its period), `snowfallAmount` (mm, as 1/10 inch) and
 * `iceAccumulation`. The type shares are worked out from those: snow's share is its water (a tenth of the snow's depth) over the liquid forecast, any ice makes the hour a mix.
 */
object NwsPrecip {
    /** The value of an amount element (mm) in force at [t], spread evenly over the hours of its period (per hour). */
    internal fun per(grid: NwsGridData, element: String, t: Long): Double? {
        val i = grid.elements[element]?.firstOrNull { t >= it.start && t < it.end } ?: return null
        val hours = ((i.end - i.start) / 3600.0).coerceAtLeast(1.0)
        return i.value / hours
    }

    /** The hours after [now] (the first ends after it), at most [count]; empty when the grid has no chance of precipitation. */
    fun hours(grid: NwsGridData, now: Long, count: Int = 24): List<HourPrecip> {
        if (grid.elements["probabilityOfPrecipitation"].isNullOrEmpty()) return emptyList()
        val firstEnd = (now / 3600 + 1) * 3600
        val out = ArrayList<HourPrecip>()
        for (i in 0 until count) {
            val end = firstEnd + i * 3600L
            val mid = end - 1800
            val chance = grid.valueAt("probabilityOfPrecipitation", mid) ?: break
            val liquid = per(grid, "quantitativePrecipitation", mid) ?: 0.0               // mm in this hour
            val snowMm = per(grid, "snowfallAmount", mid) ?: 0.0
            val ice = (per(grid, "iceAccumulation", mid) ?: 0.0) > 0.0
            val snowShare = if (snowMm > 0.0) (100.0 * (snowMm / 10.0) / maxOf(liquid, snowMm / 10.0, 0.01)).coerceIn(0.0, 100.0) else 0.0
            val mix = if (ice) 100 - snowShare.toInt() else 0
            val rain = (100 - snowShare.toInt() - mix).coerceAtLeast(0)
            out += HourPrecip(end, chance.toInt(), (liquid / 25.4 * 100).toInt(), (snowMm / 2.54).toInt(), rain, snowShare.toInt(), mix)
        }
        return out
    }
}

/** The gust forecast of a place from the NWS grid (`windGust`, km/h, in mph here; the wind speed where no gust is given): the hours after [now], at most [count], as [HourChance] (the value is mph). */
object NwsWind {
    fun hours(grid: NwsGridData, now: Long, count: Int = 24): List<HourChance> {
        if (grid.elements["windGust"].isNullOrEmpty() && grid.elements["windSpeed"].isNullOrEmpty()) return emptyList()
        val firstEnd = (now / 3600 + 1) * 3600
        val out = ArrayList<HourChance>()
        for (i in 0 until count) {
            val end = firstEnd + i * 3600L
            val kmh = grid.valueAt("windGust", end - 1800) ?: grid.valueAt("windSpeed", end - 1800) ?: break
            out += HourChance(end, kmh / 1.609344)
        }
        return out
    }
}
