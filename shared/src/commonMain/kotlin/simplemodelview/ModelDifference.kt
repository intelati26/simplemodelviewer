package simplemodelview

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * The difference of two model fields on one grid (the compare's "1 minus 2"), the Compare page's model-minus-radar picture made general: a subtraction cell for
 * cell, shown on diverging bands (blues where 1 is lower, reds where it is higher, gray near zero) sized to how far the two differ.
 */
object ModelDifference {
    /** [a] minus [b]; null when they are not on one grid (their sizes differ). A cell with no value in either has none. */
    fun values(a: FloatArray, b: FloatArray): FloatArray? =
        if (a.size != b.size) null else FloatArray(a.size) { val x = a[it]; val y = b[it]; if (x.isNaN() || y.isNaN()) Float.NaN else x - y }

    /** Whether two styles show the same quantity in the same units (so that their difference means something). */
    fun comparable(a: Style, b: Style): Boolean =
        a.units == b.units && a.factor == b.factor && a.offset == b.offset && a.kind != Kind.Paintball && b.kind != Kind.Paintball && a.kind != Kind.Categorical && b.kind != Kind.Categorical

    /** A step of 1, 2 or 5 times a power of ten at or above [x]. */
    internal fun niceStep(x: Double): Double {
        if (!(x > 0.0) || x.isInfinite()) return 1.0
        val e = floor(log10(x))
        val m = x / 10.0.pow(e)
        return (if (m <= 1.0) 1.0 else if (m <= 2.0) 2.0 else if (m <= 5.0) 5.0 else 10.0) * 10.0.pow(e)
    }

    /** The bands for [diff] (stored units), shown in [base]'s units: the darkest ends begin at about the 98th percentile of the differences. */
    fun style(base: Style, diff: FloatArray): Style {
        val shown = ArrayList<Double>()
        val step = maxOf(1, diff.size / 20000)
        var i = 0
        while (i < diff.size) { val d = diff[i]; if (!d.isNaN()) shown += abs(d.toDouble() * base.factor); i += step }
        shown.sort()
        val p98 = if (shown.isEmpty()) 1.0 else shown[((shown.size - 1) * 0.98).toInt()]
        val unit = niceStep(p98 / 4.0)
        val edges = listOf(-6.0, -4.0, -3.0, -2.0, -1.0, -0.5, 0.5, 1.0, 2.0, 3.0, 4.0)
        val colors = listOf(0x08306b, 0x2171b5, 0x4292c6, 0x6baed6, 0x9ecae1, 0xf0f0f0, 0xfcae91, 0xfb6a4a, 0xef3b2c, 0xcb181d, 0x99000d)
        return Style(
            Kind.Banded, edges.zip(colors) { k, c -> Stop(k * unit, c) }, factor = base.factor, offset = 0.0, units = base.units, digits = base.digits,
            top = 6.0 * unit, under = colors.first(), over = colors.last(),
        )
    }
}
