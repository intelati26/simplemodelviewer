package io.github.intelati26.simplemodelview

import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test
import simplemodelview.MeteoExtreme
import simplemodelview.MeteoPoint

class MeteogramExtremesTest {
    private val zone = ZoneId.of("America/Chicago")

    /** Past the hourly grid the curve is smoothed hour by hour from 12-hourly samples: its afternoon peak falls short of the bulletin's high, which must be pulled through. */
    @Test fun aSmoothedTailIsPulledThroughTheBulletinHigh() {
        val start = java.time.ZonedDateTime.of(2026, 12, 26, 0, 0, 0, 0, zone).toEpochSecond()
        // hourly points: a cosine between 30 F at 6 am and 46 F at 6 pm (what smoothing 12-hourly samples gives)
        val points = (0..48).map { h ->
            val t = start + h * 3600L
            val temp = 38f - 8f * kotlin.math.cos(((h - 6) / 12.0) * Math.PI).toFloat()
            MeteoPoint(t, temp, null, null, null, null)
        }
        // the bulletin's 00Z column (6 pm CST) high of 55 on 12-26 (the 18 hours from 6 am to midnight local)
        val valid = java.time.ZonedDateTime.of(2026, 12, 27, 0, 0, 0, 0, java.time.ZoneOffset.UTC).toEpochSecond().let { it + 0L }
        val high = MeteoExtreme(valid, 55, true)
        val out = withBulletinExtremes(points, listOf(high), zone)
        val t = bulletinExtremeTime(valid, true, zone)
        assertTrue("the curve has a point at the high's hour with its number", out.any { it.t == t && abs(it.tempF!! - 55f) < 0.01f })
    }

    /** A curve that already reaches the bulletin's number (the hourly grid) is left alone. */
    @Test fun aCurveThatReachesTheHighIsLeftAlone() {
        val start = java.time.ZonedDateTime.of(2026, 12, 26, 0, 0, 0, 0, zone).toEpochSecond()
        val valid = java.time.ZonedDateTime.of(2026, 12, 27, 0, 0, 0, 0, java.time.ZoneOffset.UTC).toEpochSecond()
        val t = bulletinExtremeTime(valid, true, zone)
        val points = (0..48).map { h -> val x = start + h * 3600L; MeteoPoint(x, if (abs(x - t) < 3600) 55f else 40f, null, null, null, null) }
        val out = withBulletinExtremes(points, listOf(MeteoExtreme(valid, 55, true)), zone)
        assertTrue("no point added", out.size == points.size)
    }
}
