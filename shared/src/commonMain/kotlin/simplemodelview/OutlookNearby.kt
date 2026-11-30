package simplemodelview

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt

/** The radius SPC's own chances are defined over (the chance of the event within 25 miles of a point); the "nearby" search looks this far around the place. */
const val NEARBY_MILES = 25.0

/** An outlook area found near a place: the area, how far its nearest edge is (miles), and the compass direction to it. */
class NearShape(val shape: OutlookShape, val miles: Double, val direction: String) {
    /** "Slight Risk 18 mi NW" */
    fun text(): String = "${shape.title} ${Math.round(miles)} mi $direction"
}

private const val MILES_PER_DEGREE = 69.0

private val COMPASS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

/** 8-point compass name of a bearing in degrees clockwise from north. */
fun compassName(bearing: Double): String = COMPASS[(((bearing % 360 + 360) % 360 + 22.5) / 45).toInt() % 8]

/**
 * The most severe area (a higher [OutlookShape.rank] than [aboveRank]) whose edge is within [miles] of the place, the nearest one among equals; null when none.
 * Distances are worked out on a flat plane around the place (longitude scaled by the cosine of latitude), which is accurate to well under a mile at this size.
 * A place inside an area is not "near" it: that is [outlookAt]'s job.
 */
fun nearestWithin(shapes: List<OutlookShape>, lat: Double, lon: Double, miles: Double = NEARBY_MILES, aboveRank: Int = Int.MIN_VALUE): NearShape? {
    val kx = cos(lat * PI / 180.0) * MILES_PER_DEGREE
    var best: NearShape? = null
    for (s in shapes) {
        if (s.hatched || s.rank <= aboveRank) continue
        var d2 = Double.MAX_VALUE; var dx = 0.0; var dy = 0.0
        for (rings in s.polygons) for (ring in rings) {
            val n = ring.size / 2
            for (i in 0 until n - 1) {
                // the segment from point i to i+1, relative to the place, in miles (x east, y north)
                val ax = (ring[2 * i + 1] - lon) * kx; val ay = (ring[2 * i] - lat) * MILES_PER_DEGREE
                val bx = (ring[2 * i + 3] - lon) * kx; val by = (ring[2 * i + 2] - lat) * MILES_PER_DEGREE
                val ex = bx - ax; val ey = by - ay
                val len2 = ex * ex + ey * ey
                val t = if (len2 == 0.0) 0.0 else (-(ax * ex + ay * ey) / len2).coerceIn(0.0, 1.0)
                val px = ax + t * ex; val py = ay + t * ey
                val dd = px * px + py * py
                if (dd < d2) { d2 = dd; dx = px; dy = py }
            }
        }
        val d = sqrt(d2)
        if (d > miles) continue
        val b = best
        if (b == null || s.rank > b.shape.rank || (s.rank == b.shape.rank && d < b.miles)) best = NearShape(s, d, compassName(atan2(dx, dy) * 180.0 / PI))
    }
    return best
}
