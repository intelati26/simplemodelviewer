package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MeteogramTest {
    private val hour = 3600L
    private fun series(from: Long, hours: Int, temp: (Int) -> Float, rainHours: Map<Int, Float> = emptyMap()): Meteogram {
        val points = (0 until hours).map { MeteoPoint(from + it * hour, temp(it), temp(it) - 10, 50f, 10f, 20f) }
        val rain = rainHours.map { (h, inches) -> MeteoRain(from + h * hour, from + (h + 1) * hour, inches) }
        return Meteogram(from, from + hours * hour, points, rain)
    }

    @Test fun theTemperatureOfADayBeforeComesFromTheSeriesOrTheObservations() {
        val from = 1_800_000_000L / hour * hour
        val m = Meteogram(from, from + 48 * hour, (0 until 48).map { MeteoPoint(from + it * hour, 50f + it, null, null, null, null) }, emptyList(), listOf(from - 20 * hour to 41f))
        assertEquals(50f + 5, m.tempDayBefore(from + 29 * hour))            // 24 h earlier is inside the series: hour 5
        assertEquals(41f, m.tempDayBefore(from + 4 * hour))                 // before the series starts: the observation near that time
        assertEquals(null, m.tempDayBefore(from + 1 * hour))                // nothing observed near
    }

    @Test fun rainIsBinnedToTheLocalClockAndLongPeriodsAreSpread() {
        val from = 1_800_000_000L / (24 * hour) * 24 * hour            // a UTC midnight
        val m = Meteogram(from, from + 48 * hour, emptyList(), listOf(MeteoRain(from + 1 * hour, from + 2 * hour, 0.2f), MeteoRain(from + 2 * hour, from + 3 * hour, 0.1f), MeteoRain(from + 12 * hour, from + 24 * hour, 0.6f)))
        val bars = m.bars(from, from + 24 * hour, 6, 0)
        assertEquals(listOf(0f, 6f, 12f).map { it }.size, 3)
        assertEquals(0.3f, bars.first { it.start == from }.inches, 1e-5f)                        // the two hours fall in the first 6-hour bar
        assertEquals(0.3f, bars.first { it.start == from + 12 * hour }.inches, 1e-5f)            // the 12-hour 0.6 in is spread over two bars
        assertEquals(0.3f, bars.first { it.start == from + 18 * hour }.inches, 1e-5f)
        assertEquals(3, bars.size)
        val local = m.bars(from, from + 24 * hour, 6, -6 * 3600)                               // a zone six hours behind: bars start at 06Z, 12Z ...
        assertTrue(local.all { (it.start - from) % (6 * hour) == 0L })
    }

    @Test fun theSeriesIsBuiltFromTheGridAndTheExtendedBulletin() {
        val now = isoToEpoch("2026-11-29T15:20:00+00:00")!!
        val start = isoToEpoch("2026-11-29T15:00:00+00:00")!!
        fun interval(from: Long, hours: Long, v: Double) = NwsInterval(from, from + hours * hour, v)
        val grid = NwsGridData(now, mapOf(
            "temperature" to listOf(interval(start, 6, 10.0)),                         // 50 F for six hours
            "dewpoint" to listOf(interval(start, 6, 0.0)),
            "windSpeed" to listOf(interval(start, 6, 16.0)),
            "quantitativePrecipitation" to listOf(interval(start, 2, 5.08)),           // 5.08 mm over two hours: 0.1 in an hour
        ))
        val extended = PointTable("KXXX", listOf(
            PointColumn(start + 5 * hour, "NBE", mapOf(NbmTextElements.TEMP to 40)),            // inside the grid: ignored
            PointColumn(start + 12 * hour, "NBE", mapOf(NbmTextElements.TEMP to 44, NbmTextElements.QPF12 to 25, NbmTextElements.WIND to 10)),
        ))
        val m = assertNotNull(Meteogram.build(grid, extended, emptyList(), now))
        assertEquals(start, m.from)
        assertEquals(7, m.points.size)                                               // six hours, then the bulletin's column
        assertEquals(50f, m.points[0].tempF!!, 0.01f)
        assertEquals(32f, m.points[0].dewF!!, 0.01f)
        assertEquals(9.94f, m.points[0].windMph!!, 0.01f)
        assertEquals(0.1f, m.rain.first().inches, 1e-4f)
        assertEquals(44f, m.points.last().tempF!!, 0.01f)
        assertEquals(11.5f, m.points.last().windMph!!, 0.01f)
        assertEquals(6 * hour, m.rain.last().end - m.rain.last().start)         // the bulletin's 12 hours, cut to the six after the grid
        assertEquals(0.125f, m.rain.last().inches, 1e-4f)
        val (hi, lo, total) = m.summary(start, start + 6 * hour)
        assertEquals(50, hi); assertEquals(50, lo); assertEquals(0.2f, total, 1e-4f)
        assertEquals(null, Meteogram.build(NwsGridData(now, emptyMap()), null, emptyList(), now))
    }

    @Test fun aTwelveHourlySeriesReadsAsASmoothCurveThatNeverOvershoots() {
        val ts = listOf(0L, 12 * hour, 24 * hour, 36 * hour)
        val vs = listOf(40f, 60f, 45f, 55f)
        val at = (0..36 step 3).map { it * hour }
        val curve = Meteogram.smooth(ts, vs, at)
        assertEquals(vs, listOf(0, 4, 8, 12).map { curve[it] })                             // through every knot
        assertTrue(curve.all { it in 40f..60f })                                           // no swing past the knots
        assertTrue(curve[2] > 40f && curve[2] < 60f)                                       // and a point between two knots is between them
        assertEquals(listOf(7f, 7f), Meteogram.smooth(listOf(0L), listOf(7f), listOf(5L, 9L)))
    }

    @Test fun theGfsPrecipitationTypeIsTheFlagWithTheMost() {
        val rain = floatArrayOf(1f, 0f, 0.6f, 0f, 0f, Float.NaN)
        val frzr = floatArrayOf(0f, 0f, 0f, 0.8f, 0f, Float.NaN)
        val sleet = floatArrayOf(0f, 0f, 0f, 0f, 0.9f, Float.NaN)
        val snow = floatArrayOf(0f, 1f, 0.5f, 0f, 0f, Float.NaN)
        val code = PrecipType.combine(listOf(rain, frzr, sleet, snow))
        assertEquals(1f, code[0]); assertEquals(4f, code[1]); assertEquals(3f, code[2])       // rain, snow, and rain with snow (a mix)
        assertEquals(2f, code[3]); assertEquals(3f, code[4]); assertTrue(code[5].isNaN())     // freezing rain, ice pellets, no data
        assertEquals(0f, PrecipType.combine(List(4) { floatArrayOf(0.1f) })[0])               // too little of any: none
    }

    @Test fun theCloudLayersAreReadBetweenTheirReadings() {
        val from = 1_800_000_000L / hour * hour
        val m = Meteogram(from, from + 48 * hour, emptyList(), emptyList()).withClouds(listOf(CloudLayers(from + 6 * hour, 40f, 20f, 0f), CloudLayers(from, 0f, 0f, 100f)))
        val mid = assertNotNull(m.cloudsAt(from + 3 * hour))
        assertEquals(20f, mid.low!!, 1e-4f); assertEquals(10f, mid.mid!!, 1e-4f); assertEquals(50f, mid.high!!, 1e-4f)         // halfway between the two (readings sort by time)
        assertEquals(null, m.cloudsAt(from + 30 * hour))                                                                          // far past the last reading: none
        assertEquals(40f, m.cloudsAt(from + 8 * hour)!!.low!!, 1e-4f)                                                              // just past the end: the last reading
    }

    @Test fun vorticityFromAWindFieldHasTheRightSignAndSize() {
        // solid-body rotation counterclockwise about the middle (northern hemisphere cyclone): u = -w y, v = w x, relative vorticity 2 w everywhere
        val n = 41; val cell = 3000.0
        val w = 1.0e-4                                               // per second
        val knot = 0.514444
        val u = FloatArray(n * n); val v = FloatArray(n * n)
        for (r in 0 until n) for (c in 0 until n) {
            val x = (c - 20) * cell; val y = (r - 20) * cell
            u[r * n + c] = (-w * y / knot).toFloat(); v[r * n + c] = (w * x / knot).toFloat()
        }
        val zeta = Vorticity.absolute(u, v, n, n, cell, smoothing = 1) { _, _ -> 0.0 }        // (latitude 0: no Coriolis term)
        assertEquals(20f, zeta[20 * n + 20], 0.2f)                                             // 2 w = 2e-4 per second = 20 (10^-5 per second)
        val north = Vorticity.absolute(FloatArray(n * n), FloatArray(n * n), n, n, cell, smoothing = 1) { _, _ -> 90.0 }
        assertEquals(14.58f, north[20 * n + 20], 0.1f)                                         // f at the pole: 2 Omega = 1.458e-4
    }
}

class MeteogramNativeBarsTest {
    private val h = 3600L
    @Test fun sixHourAmountsStayOneBarAndTheHourlyShapeIsKept() {
        // 0.3 in spread evenly over six hours (as the grid gives it), then a separate heavier hour, then a 12-hour bulletin amount
        val rain = (0 until 6).map { MeteoRain(it * h, (it + 1) * h, 0.05f) } + MeteoRain(6 * h, 7 * h, 0.2f) + MeteoRain(24 * h, 36 * h, 0.6f)
        val m = Meteogram(0, 48 * h, emptyList(), rain)
        val bars = m.nativeBars(0, 48 * h)
        assertEquals(listOf(0L to 6 * h, 6 * h to 7 * h, 24 * h to 36 * h), bars.map { it.start to it.end })
        assertEquals(0.3f, bars[0].inches, 0.001f)
        assertEquals(0.6f, bars[2].inches, 0.001f)
    }
}

class MeteogramDayStartTest {
    private val h = 3600L
    @Test fun theDaySoFarLeadsTheSeriesFromMidnight() {
        val midnight = 100 * 86400L
        val now = midnight + 15 * h + 600
        val from = now / 3600 * 3600
        val grid = NwsGridData(now, mapOf("temperature" to listOf(NwsInterval(from, from + 6 * h, 10.0))))
        val observed = (0..14).map { midnight + it * h + 900 to (40f + it) } + (midnight - 3 * h to 30f)       // the last one is yesterday: not drawn
        val m = assertNotNull(Meteogram.build(grid, null, observed, now, midnight))
        assertEquals(midnight, m.start)
        assertEquals(from, m.from)
        assertEquals(15 + 6, m.points.size)
        assertEquals(40f, m.points.first().tempF!!, 0.01f)
        assertEquals(null, m.points.first().dewF)
        assertEquals(from, assertNotNull(Meteogram.build(grid, null, emptyList(), now, midnight)).start)         // no observations: starts at the first forecast hour
    }
}
