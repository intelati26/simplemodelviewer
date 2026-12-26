package simplemodelview

import kotlin.math.abs
import kotlin.math.roundToInt

/** One time of the combined graph: temperature and dewpoint (F), total sky cover (%), wind and gust (mph). Any may be null where the source has none. */
class MeteoPoint(
    val t: Long, val tempF: Float?, val dewF: Float?, val sky: Float?, val windMph: Float?, val gustMph: Float?,
    val thunder: Float? = null,       // the chance of thunder (%) in the hour, from the NWS grid
    val pop: Float? = null,           // the chance of precipitation (%)
)

/** A day's highest or lowest temperature (F) as the National Blend's bulletin gives it: the 00Z column's 18-hour maximum and the 12Z column's minimum ([valid] is that column's time). */
class MeteoExtreme(val valid: Long, val value: Int, val high: Boolean)

/** Rain (or the liquid of snow) that fell in (start, end], in inches: an hour from the NWS grid, 12 or 24 hours from the extended bulletins. */
class MeteoRain(val start: Long, val end: Long, val inches: Float)

/**
 * The series behind the combined forecast graph: hourly from the NWS grid (the National Blend's own near-term guidance) and, past where the grid ends, the National Blend's
 * extended bulletins (12-hourly). [past] are the station's observed temperatures (F) of the last day, so the first 24 hours of the "difference from 24 hours earlier" have a base.
 */
/** Low, middle and high cloud cover (%) at a time, from the GFS at the place: a second reading, after the graph is up. Any may be null. */
class CloudLayers(val t: Long, val low: Float?, val mid: Float?, val high: Float?)

class Meteogram(
    val from: Long, val until: Long, val points: List<MeteoPoint>, val rain: List<MeteoRain>, val past: List<Pair<Long, Float>> = emptyList(),
    val clouds: List<CloudLayers> = emptyList(),
    /** The left edge of the graph: local midnight when the station's observations fill the hours since then (they are the first points, temperature only), else [from]. */
    val start: Long = from,
    /** The bulletin's own daily highs and lows (all its columns, also those the hourly grid covers): what the Extended page shows in its Hi / Lo row. */
    val extremes: List<MeteoExtreme> = emptyList(),
) {
    /** The same series with the cloud layers of the GFS added. */
    fun withClouds(layers: List<CloudLayers>) = Meteogram(from, until, points, rain, past, layers.sortedBy { it.t }, start, extremes)

    /** The same series with the graph's left edge at [edge] (the widget keeps it at local midnight, so the day stays put and only the now bar moves). */
    fun withStart(edge: Long) = Meteogram(from, until, points, rain, past, clouds, edge, extremes)

    /** The layers at [t], between the two readings around it (the nearest one when [t] is past an end by less than [slack] seconds); null when there are none. */
    fun cloudsAt(t: Long, slack: Long = 5 * 3600L): CloudLayers? {
        val before = clouds.lastOrNull { it.t <= t }; val after = clouds.firstOrNull { it.t >= t }
        fun mix(a: Float?, b: Float?, f: Float) = if (a != null && b != null) a + (b - a) * f else a ?: b
        if (before != null && after != null) {
            if (after.t == before.t) return before
            if (after.t - before.t > 14 * 3600L) return null
            val f = (t - before.t).toFloat() / (after.t - before.t)
            return CloudLayers(t, mix(before.low, after.low, f), mix(before.mid, after.mid, f), mix(before.high, after.high, f))
        }
        return listOfNotNull(before, after).minByOrNull { kotlin.math.abs(it.t - t) }?.takeIf { kotlin.math.abs(it.t - t) <= slack }
    }

    /** The temperature at [t]: between the two points around it, or the one point nearest (within [slack] seconds) when [t] is at an end; null when there is none. */
    fun tempAt(t: Long, slack: Long = 5400): Float? {
        val warm = points.filter { it.tempF != null }
        val before = warm.lastOrNull { it.t <= t }; val after = warm.firstOrNull { it.t >= t }
        if (before != null && after != null) {
            if (after.t == before.t) return before.tempF
            if (after.t - before.t <= 14 * 3600L) return before.tempF!! + (after.tempF!! - before.tempF!!) * ((t - before.t).toFloat() / (after.t - before.t))
        }
        return listOfNotNull(before, after).minByOrNull { abs(it.t - t) }?.takeIf { abs(it.t - t) <= slack }?.tempF
    }

    /** The temperature a day before [t]: the series itself when it reaches back that far, else the observations. */
    fun tempDayBefore(t: Long): Float? {
        val ago = t - 86400L
        if (ago >= points.first().t) return tempAt(ago)
        return past.minByOrNull { abs(it.first - ago) }?.takeIf { abs(it.first - ago) <= 5400 }?.second
    }

    /**
     * The rain in bars of [periodHours] hours between [start] and [end], the bars aligned to the local clock ([offsetSeconds] is the zone's offset from UTC). A rain interval that
     * spans bars (12 hours across 3-hour bars) is spread evenly over them; one that is shorter is summed into its bar. Bars with none are left out.
     */
    fun bars(start: Long, end: Long, periodHours: Int, offsetSeconds: Int): List<MeteoRain> {
        val width = periodHours * 3600L
        val sums = java.util.TreeMap<Long, Float>()
        for (r in rain) {
            if (r.end <= start || r.start >= end || r.inches <= 0f) continue
            val span = (r.end - r.start).toFloat()
            var cursor = r.start
            while (cursor < r.end) {
                val bin = Math.floorDiv(cursor + offsetSeconds, width) * width - offsetSeconds
                val stop = minOf(r.end, bin + width)
                sums[bin] = (sums[bin] ?: 0f) + r.inches * (stop - cursor) / span
                cursor = stop
            }
        }
        return sums.entries.filter { it.key + width > start && it.key < end }.map { MeteoRain(it.key, it.key + width, it.value) }
    }

    /**
     * The rain at the resolution the data really has: each rain interval overlapping (start, end) as it came (an hour, 6 hours of the NWS grid, 12 of the bulletins), with
     * neighbours of the same rate merged (the grid spreads a 6-hour amount evenly over its hours, which would otherwise be six identical thin bars). Bars with none are left out.
     */
    fun nativeBars(start: Long, end: Long): List<MeteoRain> {
        val out = ArrayList<MeteoRain>()
        for (r in rain.sortedBy { it.start }) {
            if (r.end <= start || r.start >= end || r.inches <= 0f) continue
            val last = out.lastOrNull()
            fun perHour(b: MeteoRain) = b.inches * 3600f / (b.end - b.start)
            if (last != null && last.end == r.start && abs(perHour(last) - perHour(r)) < 0.0005f) out[out.lastIndex] = MeteoRain(last.start, r.end, last.inches + r.inches)
            else out += r
        }
        return out
    }

    /** The warmest and coolest temperature (F) between [a] and [b], and the rain (in) that falls in the span; null temperatures where there are none. */
    fun summary(a: Long, b: Long): Triple<Int?, Int?, Float> {
        val temps = points.filter { it.t in a..b }.mapNotNull { it.tempF }
        val total = rain.sumOf { r -> if (r.end <= a || r.start >= b) 0.0 else (r.inches * (minOf(r.end, b) - maxOf(r.start, a)).toDouble() / (r.end - r.start)) }.toFloat()
        return Triple(temps.maxOrNull()?.roundToInt(), temps.minOrNull()?.roundToInt(), total)
    }

    companion object {
        /**
         * A smooth curve through the knots ([ts] ascending, [vs]) read at the times [at]: monotone cubic (Fritsch-Carlson), so it never swings above or below the knots, and a
         * 12-hourly bulletin reads as a curve instead of a zigzag. Times outside the knots give the end value.
         */
        fun smooth(ts: List<Long>, vs: List<Float>, at: List<Long>): List<Float> {
            val n = ts.size
            if (n == 0) return at.map { Float.NaN }
            if (n == 1) return at.map { vs[0] }
            val d = FloatArray(n - 1) { (vs[it + 1] - vs[it]) / (ts[it + 1] - ts[it]).toFloat() }
            val m = FloatArray(n)
            m[0] = d[0]; m[n - 1] = d[n - 2]
            for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
            for (i in 0 until n - 1) {
                if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
                val a = m[i] / d[i]; val b = m[i + 1] / d[i]
                val h = a * a + b * b
                if (h > 9f) { val k = 3f / kotlin.math.sqrt(h); m[i] = k * a * d[i]; m[i + 1] = k * b * d[i] }
            }
            return at.map { t ->
                if (t <= ts[0]) return@map vs[0]
                if (t >= ts[n - 1]) return@map vs[n - 1]
                var i = ts.indexOfLast { it <= t }.coerceAtMost(n - 2)
                val h = (ts[i + 1] - ts[i]).toFloat(); val x = (t - ts[i]) / h
                val x2 = x * x; val x3 = x2 * x
                (2 * x3 - 3 * x2 + 1) * vs[i] + (x3 - 2 * x2 + x) * h * m[i] + (-2 * x3 + 3 * x2) * vs[i + 1] + (x3 - x2) * h * m[i + 1]
            }
        }

        /** Past [gridEnd] the bulletins have a column every 12 hours: the points are read off a smooth curve through them every three hours (the last grid hour is a knot too, so the curve joins on). */
        private fun withSmoothedTail(points: List<MeteoPoint>, gridEnd: Long): List<MeteoPoint> {
            val tail = points.filter { it.t > gridEnd }
            val lastGrid = points.lastOrNull { it.t <= gridEnd }
            if (tail.size < 2 || lastGrid == null) return points
            val step = 3 * 3600L
            val knots = listOf(lastGrid) + tail
            val at = generateSequence(lastGrid.t + step) { it + step }.takeWhile { it < tail.last().t }.toList()
            fun col(value: (MeteoPoint) -> Float?): List<Float?> {
                val have = knots.filter { value(it) != null }
                if (have.size < 2) return at.map { null }
                val s = smooth(have.map { it.t }, have.map { value(it)!! }, at)
                return s
            }
            val temp = col { it.tempF }; val dew = col { it.dewF }; val sky = col { it.sky }; val wind = col { it.windMph }; val gust = col { it.gustMph }
            val filled = at.indices.map { i -> MeteoPoint(at[i], temp[i], dew[i], sky[i]?.coerceIn(0f, 100f), wind[i], gust[i]) }
            return (points.filter { it.t <= gridEnd } + (filled + tail).sortedBy { it.t })
        }

        private fun f(c: Double) = (c * 9 / 5 + 32).toFloat()
        private fun mph(kmh: Double) = (kmh * 0.621371).toFloat()

        /**
         * The series from the NWS [grid] hour by hour from [now] to where its temperature ends, then [extended] (the bulletins' table, 12-hourly) past that. [extended] may be null.
         * [observed] are (time, F) pairs of the last day.
         */
        fun build(grid: NwsGridData, extended: PointTable?, observed: List<Pair<Long, Float>>, now: Long, dayStart: Long? = null): Meteogram? {
            val temps = grid.elements["temperature"].orEmpty()
            if (temps.isEmpty()) return null
            val from = now / 3600 * 3600
            val gridEnd = temps.maxOf { it.end }
            if (gridEnd <= from + 3600) return null
            val points = ArrayList<MeteoPoint>()
            val rain = ArrayList<MeteoRain>()
            var t = from
            while (t < gridEnd) {
                val mid = t + 1800
                points += MeteoPoint(t, grid.valueAt("temperature", mid)?.let(::f), grid.valueAt("dewpoint", mid)?.let(::f), grid.valueAt("skyCover", mid)?.toFloat(),
                    grid.valueAt("windSpeed", mid)?.let(::mph), grid.valueAt("windGust", mid)?.let(::mph),
                    grid.valueAt(NwsThunder.ELEMENT, mid)?.toFloat(), grid.valueAt("probabilityOfPrecipitation", mid)?.toFloat())
                NwsPrecip.per(grid, "quantitativePrecipitation", mid)?.let { mm -> rain += MeteoRain(t, t + 3600, (mm / 25.4).toFloat()) }
                t += 3600
            }
            // the bulletin's highs (00Z columns) and lows (12Z), from every column, also the ones before the grid's end
            val extremes = extended?.columns.orEmpty().mapNotNull { c ->
                val value = c.value(NbmTextElements.MAX_MIN) ?: return@mapNotNull null
                when (pointHourLabel(c)) { "00Z" -> MeteoExtreme(c.valid, value, true); "12Z" -> MeteoExtreme(c.valid, value, false); else -> null }
            }
            var until = gridEnd
            for (c in extended?.columns.orEmpty()) {
                if (c.valid <= until) continue
                fun v(code: String) = c.value(code)?.toFloat()
                points += MeteoPoint(c.valid, v(NbmTextElements.TEMP), v(NbmTextElements.DEW), v(NbmTextElements.SKY),
                    v(NbmTextElements.WIND)?.let { it * 1.15078f }, v(NbmTextElements.GUST)?.let { it * 1.15078f })
                val (hours, hundredths) = c.value(NbmTextElements.QPF12)?.let { 12 to it } ?: c.value(NbmTextElements.QPF24)?.let { 24 to it } ?: (0 to 0)
                if (hours > 0 && hundredths > 0) {
                    // the part of the period the grid already covers (hour by hour) is left to the grid: the bulletin's amount is cut to what is after it
                    val begin = maxOf(c.valid - hours * 3600L, until)
                    if (begin < c.valid) rain += MeteoRain(begin, c.valid, hundredths / 100f * (c.valid - begin) / (hours * 3600f))
                }
                until = c.valid
            }
            // the day so far: the observed temperatures from local midnight to the first forecast hour lead the series (nothing else is known for them)
            val today = if (dayStart == null || dayStart >= from) emptyList() else observed.filter { it.first in dayStart until from }.sortedBy { it.first }.map { MeteoPoint(it.first, it.second, null, null, null, null) }
            val series = today + withSmoothedTail(points, gridEnd)
            return Meteogram(from, until, series, rain, observed, start = if (today.isEmpty()) from else dayStart!!, extremes = extremes)
        }
    }
}
