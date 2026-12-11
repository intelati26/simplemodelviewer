package simplemodelview

import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Where the globe is looking: the point at its center and the sphere's radius in pixels. */
data class GlobeCamera(val lat: Double, val lon: Double, val radius: Double) {
    /** Drags the surface under the finger: [dx] / [dy] pixels (right / down) turn the globe the other way. */
    fun dragged(dx: Double, dy: Double): GlobeCamera {
        val k = 180.0 / PI / radius
        val newLat = (lat + dy * k).coerceIn(-90.0, 90.0)       // as far as the poles
        val cosLat = maxOf(cos(lat * PI / 180.0), 0.2)            // near the poles a horizontal drag turns the globe faster
        var newLon = lon - dx * k / cosLat
        newLon = ((newLon + 540.0) % 360.0 + 360.0) % 360.0 - 180.0
        return copy(lat = newLat, lon = newLon)
    }

    fun zoomed(factor: Double, min: Double, max: Double) = copy(radius = (radius * factor).coerceIn(min, max))
}

/** Pixel position of a latitude / longitude on a globe drawn in a [width] x [height] buffer; null when it is on the far side. */
fun globeForward(cam: GlobeCamera, width: Int, height: Int, lat: Double, lon: Double): DoubleArray? {
    val phi = lat * PI / 180.0
    val phi0 = cam.lat * PI / 180.0
    val dl = (lon - cam.lon) * PI / 180.0
    val cosC = sin(phi0) * sin(phi) + cos(phi0) * cos(phi) * cos(dl)
    if (cosC <= 0.0) return null
    val x = cos(phi) * sin(dl)
    val y = cos(phi0) * sin(phi) - sin(phi0) * cos(phi) * cos(dl)
    return doubleArrayOf(width / 2.0 + x * cam.radius, height / 2.0 - y * cam.radius)
}

/**
 * [GlobeCamera.zoomed] about the fingers: what was under the pixel ([px], [py]) stays under it, as on the flat maps. Off the sphere (or where the globe cannot
 * turn that far, past a pole) it zooms about the middle.
 */
fun GlobeCamera.zoomedAt(factor: Double, minRadius: Double, maxRadius: Double, width: Int, height: Int, px: Double, py: Double): GlobeCamera {
    var cam = zoomed(factor, minRadius, maxRadius)
    if (cam.radius == radius) return cam
    val under = globeInverse(this, width, height, px, py) ?: return cam
    // the camera is turned until the place projects back to the pixel: Newton's method on its latitude and longitude
    val centered = cam
    val d = 1e-3 * 180.0 / PI / cam.radius * 100          // a small turn, about a tenth of a pixel
    repeat(12) {
        val p = globeForward(cam, width, height, under[0], under[1]) ?: return centered
        val ex = px - p[0]; val ey = py - p[1]
        if (abs(ex) < 0.05 && abs(ey) < 0.05) return cam
        val a = globeForward(cam.copy(lat = cam.lat + d), width, height, under[0], under[1]) ?: return centered
        val b = globeForward(cam.copy(lon = cam.lon + d), width, height, under[0], under[1]) ?: return centered
        val j11 = (a[0] - p[0]) / d; val j12 = (b[0] - p[0]) / d; val j21 = (a[1] - p[1]) / d; val j22 = (b[1] - p[1]) / d
        val det = j11 * j22 - j12 * j21
        if (abs(det) < 1e-9) return centered
        val dLat = (ex * j22 - ey * j12) / det
        val dLon = (ey * j11 - ex * j21) / det
        cam = cam.copy(lat = (cam.lat + dLat.coerceIn(-10.0, 10.0)).coerceIn(-90.0, 90.0), lon = ((cam.lon + dLon.coerceIn(-10.0, 10.0) + 540.0) % 360.0) - 180.0)
    }
    val p = globeForward(cam, width, height, under[0], under[1]) ?: return centered
    return if (abs(px - p[0]) < 3 && abs(py - p[1]) < 3) cam else centered
}

/** Latitude / longitude under a pixel; null when the pixel is outside the sphere. */
fun globeInverse(cam: GlobeCamera, width: Int, height: Int, px: Double, py: Double): DoubleArray? {
    val x = (px - width / 2.0) / cam.radius
    val y = (height / 2.0 - py) / cam.radius
    val rho = hypot(x, y)
    if (rho > 1.0) return null
    if (rho < 1e-12) return doubleArrayOf(cam.lat, cam.lon)
    val c = asin(rho)
    val phi0 = cam.lat * PI / 180.0
    val lat = asin(cos(c) * sin(phi0) + y * sin(c) * cos(phi0) / rho)
    val lon = cam.lon * PI / 180.0 + atan2(x * sin(c), rho * cos(phi0) * cos(c) - y * sin(phi0) * sin(c))
    val lonDeg = (((lon * 180.0 / PI + 540.0) % 360.0) + 360.0) % 360.0 - 180.0
    return doubleArrayOf(lat * 180.0 / PI, lonDeg)
}

/** Angular size of the sphere's visible cap from a camera [radius]: how many degrees the view spans edge to edge across [width]. */
fun globeSpanDegrees(radius: Double, width: Int): Double =
    if (width / 2.0 >= radius) 180.0 else 2 * acos(sqrt(1 - (width / 2.0 / radius).let { it * it })) * 180.0 / PI

/**
 * The footprint of a regional model's grid on the globe, so the globe can be kept on the data: [edge] is its outline as latitude, longitude pairs, [unitWidth] its width
 * on a unit sphere seen from its middle (0 to 2).
 */
class GlobeDomain(val unitWidth: Double, val edge: DoubleArray) {
    /** The smallest camera radius at which the grid's whole width still fills a screen [width] pixels across (farther out would show blank sides). */
    fun minRadius(width: Int) = width / unitWidth
}

/**
 * This camera kept on the data: at least as close as fits the grid's width to the screen; and moved so that, along each side, the grid covers the screen when it is
 * larger than the screen, and sits in the middle of it when it is smaller (a portrait phone shows landscape CONUS with an empty band above and below, equal).
 */
fun GlobeCamera.limitedTo(domain: GlobeDomain, width: Int, height: Int, top: Int = 0, bottom: Int = height): GlobeCamera {
    var cam = if (radius < domain.minRadius(width)) copy(radius = domain.minRadius(width)) else this
    // [top] and [bottom]: the part of the screen not under the page's controls (the globe is drawn full screen, the controls float over it)
    fun shift(lo: Double, hi: Double, from: Int, to: Int): Double = when {
        hi - lo >= to - from -> if (lo > from) from - lo else if (hi < to) to - hi else 0.0
        else -> (from + to) / 2.0 - (lo + hi) / 2.0
    }
    repeat(8) {
        var x0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var y1 = -Double.MAX_VALUE
        var i = 0
        while (i + 1 < domain.edge.size) {
            globeForward(cam, width, height, domain.edge[i], domain.edge[i + 1])?.let { p ->
                if (p[0] < x0) x0 = p[0]; if (p[0] > x1) x1 = p[0]; if (p[1] < y0) y0 = p[1]; if (p[1] > y1) y1 = p[1]
            }
            i += 2
        }
        if (x0 > x1) return cam
        val dx = shift(x0, x1, 0, width); val dy = shift(y0, y1, top, bottom)
        if (kotlin.math.abs(dx) < 0.5 && kotlin.math.abs(dy) < 0.5) return cam
        cam = cam.dragged(dx, dy)
    }
    return cam
}
