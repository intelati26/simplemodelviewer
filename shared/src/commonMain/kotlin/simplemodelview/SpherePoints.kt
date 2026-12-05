// *****************************************************************************
// * This file is part of SPC REFS Mobile (derived from wxqt).  Licensed under the GNU General Public License v3.
// *****************************************************************************
package simplemodelview

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Places kept as directions from the Earth's center (x toward 0°N 0°E, y toward 0°N 90°E, z toward the north pole), so that putting them on a globe or polar picture
 * is a few multiplications each, with no trigonometry per point: a whole globe's contour lines are hundreds of thousands of points, projected again for every view.
 * The answers are those of [globeForward] and [Polar.forward].
 */
object SpherePoints {
    fun put(lat: Double, lon: Double, into: FloatArray, at: Int) {
        val phi = lat * PI / 180.0
        val lambda = lon * PI / 180.0
        val c = cos(phi)
        into[at] = (c * cos(lambda)).toFloat()
        into[at + 1] = (c * sin(lambda)).toFloat()
        into[at + 2] = sin(phi).toFloat()
    }

    /** One view of the sphere. [project] writes the pixel of the point at [points]`[at]` to [out]`[to]` and `[to + 1]`; false (nothing written) when it is not in view. */
    fun interface View {
        fun project(points: FloatArray, at: Int, out: FloatArray, to: Int): Boolean
    }

    fun globe(cam: GlobeCamera, width: Int, height: Int): View {
        val sin0 = sin(cam.lat * PI / 180.0)
        val cos0 = cos(cam.lat * PI / 180.0)
        val sinL = sin(cam.lon * PI / 180.0)
        val cosL = cos(cam.lon * PI / 180.0)
        val cx = width / 2.0
        val cy = height / 2.0
        val radius = cam.radius
        return View { p, at, out, to ->
            val a = p[at] * cosL + p[at + 1] * sinL           // toward the center meridian
            val z = p[at + 2].toDouble()
            if (sin0 * z + cos0 * a <= 0.0) false else {       // the far side
                out[to] = (cx + (p[at + 1] * cosL - p[at] * sinL) * radius).toFloat()
                out[to + 1] = (cy - (cos0 * z - sin0 * a) * radius).toFloat()
                true
            }
        }
    }

    fun polar(cam: PolarCamera, width: Int, height: Int): View {
        val sinL = sin(cam.lon * PI / 180.0)
        val cosL = cos(cam.lon * PI / 180.0)
        val cx = width / 2.0
        val cy = height / 2.0
        val sign = if (cam.north) 1.0 else -1.0
        val edgeColat = (90.0 - cam.edgeLat) * PI / 180.0
        val k = cam.radius / tan(edgeColat / 2)
        val lowest = cos(edgeColat) - 1e-7
        return View { p, at, out, to ->
            val z = sign * p[at + 2]
            if (z < lowest) false else {
                // tan(colatitude / 2) = cos(lat) / (1 + sin(lat) toward this pole)
                val scale = k / (1 + z)
                out[to] = (cx + (p[at + 1] * cosL - p[at] * sinL) * scale).toFloat()
                out[to + 1] = (cy + sign * (p[at] * cosL + p[at + 1] * sinL) * scale).toFloat()
                true
            }
        }
    }
}
