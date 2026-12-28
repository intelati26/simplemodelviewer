package simplemodelview

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The limits of rules, where one more or one less is a different answer. Found on 2026-12-28 by planting errors in the shared code one at a time: no test noticed these. */
class EdgesTest {
    @Test fun cpcAsksTheServiceOfThePeriod() {
        assertTrue("cpc_6_10_day_outlk" in Cpc.url(6, OutlookType.CpcTemp)); assertTrue("cpc_8_14_day_outlk" in Cpc.url(8, OutlookType.CpcTemp))
        assertTrue("MapServer/0/" in Cpc.url(6, OutlookType.CpcTemp)); assertTrue("MapServer/1/" in Cpc.url(6, OutlookType.CpcPrecip))
        assertEquals("6-10 day", Cpc.period(6)); assertEquals("8-14 day", Cpc.period(8))
        assertEquals(listOf(null, 6, 6, 8, 8, null), listOf(5, 6, 10, 11, 14, 15).map { Cpc.periodFor(it) })
    }

    @Test fun cpcColorsSayWhichWayItLeans() {
        fun rgb(c: Int) = Triple(c shr 16 and 255, c shr 8 and 255, c and 255)
        val (warmR, _, warmB) = rgb(Cpc.color(OutlookType.CpcTemp, true, 50)); val (coldR, _, coldB) = rgb(Cpc.color(OutlookType.CpcTemp, false, 50))
        assertTrue(warmR > warmB); assertTrue(coldB > coldR)
        val (wetR, wetG, _) = rgb(Cpc.color(OutlookType.CpcPrecip, true, 50)); val (dryR, dryG, _) = rgb(Cpc.color(OutlookType.CpcPrecip, false, 50))
        assertTrue(wetG > wetR); assertTrue(dryR > dryG)
    }

    @Test fun theRunBeforeOnTheFirstOfEachMonth() {
        for (month in 2..12) assertEquals(Cycle(2026, month - 1, Cycle.daysIn(2026, month - 1), 18), Cycle(2026, month, 1, 0).previous())
    }

    @Test fun legendNumbersKeepFewerDecimalsAsTheyGrow() {
        assertEquals(listOf(0.26, 1.3, 9.9, 10.0, 11.0), listOf(0.256, 1.26, 9.94, 10.4, 10.6).map { niceValue(it) })
        assertEquals(1.0, niceValue(1.26, integers = true))
    }

    @Test fun compassNamesMeetHalfwayAndCloseTheCircle() {
        assertEquals(listOf("N", "NE", "E", "NW", "N", "N", "NW", "S"), listOf(22.0, 23.0, 90.0, 337.0, 338.0, 360.0, -45.0, 540.0).map(::compassName))
    }

    @Test fun reportTimesMustBeTimes() {
        fun one(time: String) = parseStormReports("Time,Speed,Location,County,State,Lat,Lon,Comments\n$time,60,Here,There,TX,31.66,-94.49,x", 1_796_472_000L).size
        assertEquals(listOf(1, 0, 0, 0), listOf("2359", "2360", "2400", "935").map(::one))
    }

    @Test fun historyIsThinnedOnlyPastTheLimit() {
        val start = epochOf(2026, 11, 1, 0, 0, 0); val now = epochOf(2026, 11, 20, 0, 0, 0)
        fun frames(hours: Int) = AnalysisBuckets.historyFrames(start, start + (hours - 1) * 3600L, now, limit = 10)
        assertEquals(listOf(10, 6, 10, 7), listOf(10, 11, 20, 21).map { frames(it).size })
        assertEquals(3600L, frames(10).let { it[1].valid - it[0].valid })
    }

    @Test fun anEditedPlaceKeepsItsSpotWhenItTakesTheNameOfOneBefore() {
        val p = listOf("A", "B", "C", "D").mapIndexed { i, n -> Place(n, 30.0 + i, -90.0) }
        assertEquals(listOf("B", "A", "D"), editPlace(p, p[2], p[2].copy(name = "A")).map { it.name })
        assertEquals(listOf("X", "B", "C", "D"), editPlace(p, p[0], p[0].copy(name = "X")).map { it.name })
        assertEquals(listOf("A", "B", "C", "D", "E"), editPlace(p, Place("gone", 1.0, 1.0), Place("E", 2.0, 2.0)).map { it.name })
    }

    @Test fun aTapIsInsideAStormOfAnyNumberOfCorners() {
        for (corners in 3..8) {
            val ring = DoubleArray(corners * 2) { k -> val a = 2 * kotlin.math.PI * (k / 2) / corners + 0.1; if (k % 2 == 0) 35 + sin(a) else -97 + cos(a) }
            val storm = StormTrack(35.0, -97.0, 5.0, 5.0, outline = ring)
            assertTrue(storm.contains(35.0, -97.0), "$corners corners"); assertTrue(storm.contains(35.2, -97.1), "$corners corners")
            for ((lat, lon) in listOf(35.0 to -99.0, 35.0 to -95.0, 37.0 to -97.0, 33.0 to -97.0)) assertFalse(storm.contains(lat, lon), "$corners corners, $lat $lon")
        }
        assertFalse(StormTrack(35.0, -97.0, 5.0, 5.0, outline = doubleArrayOf(34.0, -98.0, 36.0, -96.0)).contains(35.0, -97.0))
    }

    @Test fun marchIsInItsOwnYear() {
        assertEquals(1_772_323_200L, epochOf(2026, 3, 1, 0, 0, 0)); assertEquals(1_835_478_000L, epochOf(2028, 2, 29, 23, 0, 0))
        for (month in 1..12) assertEquals(listOf(2026, month, 1, 5), civilFromEpoch(epochOf(2026, month, 1, 5, 0, 0)).take(4))
    }

    @Test fun alertsAreRankedByTheirGustsAndTiers() {
        fun rank(event: String, tier: Int = 0, gust: Int? = null, note: String = "") = Danger.rank(DangerAlert(event, "", null, null, tier, note, "", "", emptyList(), gustMph = gust))
        val inOrder = listOf(
            rank("Tornado Warning", 3), rank("Tornado Warning", 2), rank("Tornado Warning"), rank("Extreme Wind Warning"), rank("Severe Thunderstorm Warning", gust = 60), rank("Flash Flood Warning", 2),
            rank("Tornado Watch", 2), rank("Tornado Watch"), rank("Flash Flood Warning"), rank("Severe Thunderstorm Warning", gust = 50), rank("Severe Thunderstorm Warning", gust = 49), rank("Severe Thunderstorm Watch"),
        )
        assertEquals(inOrder.sortedDescending(), inOrder); assertEquals(inOrder.size, inOrder.toSet().size)
        assertEquals(rank("Severe Thunderstorm Warning", gust = 60), rank("Severe Thunderstorm Warning", tier = 2))
        assertEquals(rank("High Wind Warning", gust = 60), rank("Severe Thunderstorm Warning", gust = 60))
    }

    /** The fractions skill score written out plainly: the share of cells at or over the threshold in the square around each cell. */
    private fun plainFss(m: FloatArray, o: FloatArray, w: Int, h: Int, at: Float, radius: Int): Double {
        var num = 0.0; var den = 0.0
        for (y in 0 until h) for (x in 0 until w) {
            if (m[y * w + x].isNaN() || o[y * w + x].isNaN()) continue
            var n = 0; var a = 0; var b = 0
            for (yy in y - radius..y + radius) for (xx in x - radius..x + radius) {
                if (yy !in 0 until h || xx !in 0 until w) continue
                val i = yy * w + xx
                if (m[i].isNaN() || o[i].isNaN()) continue
                n++; if (m[i] >= at) a++; if (o[i] >= at) b++
            }
            val p = a.toDouble() / n; val q = b.toDouble() / n
            num += (p - q) * (p - q); den += p * p + q * q
        }
        return 1 - num / den
    }

    @Test fun theNeighborhoodScoreIsTheOneWrittenOutPlainly() {
        val w = 23; val h = 17; val r = kotlin.random.Random(4)
        val m = FloatArray(w * h) { if (r.nextInt(15) == 0) Float.NaN else r.nextFloat() * 60 }; val o = FloatArray(w * h) { if (r.nextInt(15) == 0) Float.NaN else r.nextFloat() * 60 }
        for (radius in 0..4) {
            val plain = plainFss(m, o, w, h, 40f, radius)
            assertEquals(plain, CompareScore.score(m, o, w, h, fssThreshold = 40.0, fssRadius = radius).fss, 1e-9, "radius $radius")
            assertEquals(plain, CompareSpatial.fss(m, o, w, h, 40.0, radius).fss, 1e-9, "radius $radius")
        }
    }

    @Test fun guidanceSaysThePeriodItIsFor() {
        val now = epochOf(2026, 12, 28, 6, 0, 0); val valid = epochOf(2026, 12, 28, 18, 0, 0)
        assertEquals("${formatClock(valid - 4 * 3600, now)} to ${formatClock(valid, now)}", RefsGuidance.Tornado4.span(valid, now))
        assertEquals("${formatClock(valid, now)} to 12Z", RefsGuidance.ThunderDay.span(valid, now))
    }

    @Test fun aDiscussionOverNewYearEndsInJanuary() {
        val now = epochOf(2026, 12, 31, 23, 0, 0)
        assertEquals(epochOf(2026, 12, 31, 22, 30, 0) to epochOf(2027, 1, 1, 0, 30, 0), parseValidRange("Valid 312230Z - 010030Z", now))
        assertEquals(epochOf(2027, 1, 1, 0, 30, 0) to epochOf(2027, 1, 1, 2, 0, 0), parseValidRange("Valid 010030Z - 010200Z", now))
        assertEquals(epochOf(2026, 12, 31, 23, 0, 0) to epochOf(2027, 1, 1, 1, 0, 0), parseValidRange("Valid 312300Z - 010100Z", epochOf(2027, 1, 1, 0, 10, 0)))
    }

    @Test fun windWarningsGrowSeriousWithTheirGusts() {
        fun tier(event: String, gust: Int) = Danger.tierOf(event, null, "North winds 30 to 40 mph with gusts up to $gust mph expected.").first
        assertEquals(listOf(0, 1, 1, 2), listOf(49, 50, 57, 58).map { tier("Wind Advisory", it) })
        assertEquals(listOf(1, 1, 2), listOf(49, 50, 58).map { tier("High Wind Warning", it) })
    }

    @Test fun skyAndPrecipitationWordsChangeAtTheirLimits() {
        assertEquals(listOf("Clear", "Partly cloudy", "Partly cloudy", "Mostly cloudy", "Mostly cloudy", "Cloudy"), listOf(24, 25, 49, 50, 79, 80).map { PointSummary.skyWords(it) })
        fun kind(rain: Int, snow: Int, mix: Int) = PrecipTiming.kindOf(listOf(HourPrecip(0L, 80, 10, 0, rain, snow, mix)))
        assertEquals(listOf("snow", "rain", "mix", "mix", "mix", "rain"), listOf(kind(50, 50, 0), kind(51, 49, 0), kind(60, 0, 40), kind(0, 50, 51), kind(50, 25, 25), kind(51, 25, 24)))
    }
}
