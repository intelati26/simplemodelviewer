package simplemodelview

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/*
 * SKETCH (2026-12-19), not wired into the Compare screen or the record: the spatial-verification pieces the review of `CompareScore` asked for, written beside it so each can be
 * judged on its own before the record's scale changes. Same inputs as `CompareScore` (model and radar dBZ on one grid, NaN = not usable, no echo = a low number).
 *
 *  1. [obsEvents]: the event count of the RADAR alone, to decide which thresholds a run scores (today the larger of the two fields' counts decides, so one run's members can be
 *     scored on different threshold sets).
 *  2. [fss] / [fssCurve] / [usefulScale]: the fractions skill score at any radius and across radii, with the radar's event fraction f0; the smallest radius reaching 0.5 + f0 / 2
 *     (Roberts and Lean 2008) is the "useful scale", in cells.
 *  3. [matchedThreshold] and [placementFss]: the model's threshold chosen so the model has as many events as the radar (Roberts 2008's percentile threshold), so the score is
 *     of placement only; a model that runs wet or dry is no longer marked down for the amount (that is what frequency bias says).
 *  4. [sal]: the amplitude and location parts of SAL (Wernli et al. 2008) on a rain rate worked from the reflectivity; the structure part needs storm objects and is left out.
 */
object CompareSpatial {
    /** Events at or over a threshold in one field, over the cells both fields have. */
    class Fss(
        /** 1 - sum (Pm - Po)^2 / sum (Pm^2 + Po^2) over the neighborhoods; NaN when neither field has an event. */
        val fss: Double,
        /** The radar's event fraction over the usable cells (f0). */
        val obsFraction: Double,
        val obsEvents: Int,
        val modelEvents: Int,
    ) {
        /** Roberts and Lean's reference: half way between a no-skill and a perfect score for an event this common. */
        val useful: Double get() = 0.5 + obsFraction / 2
        val isUseful: Boolean get() = !fss.isNaN() && fss >= useful
    }

    /** The events of the radar alone: the count that should decide whether a threshold is scored for every member of a run. */
    fun obsEvents(model: FloatArray, obs: FloatArray, threshold: Double): Int {
        var n = 0
        for (i in obs.indices) if (!model[i].isNaN() && !obs[i].isNaN() && obs[i] >= threshold) n++
        return n
    }

    /** The integral images of one pair of thresholds, made once for all the radii asked of it. */
    private class Counts(model: FloatArray, obs: FloatArray, val columns: Int, val rows: Int, modelThreshold: Double, obsThreshold: Double) {
        val stride = columns + 1
        val usable = IntArray(stride * (rows + 1))
        val mEv = IntArray(stride * (rows + 1))
        val oEv = IntArray(stride * (rows + 1))
        val usableTotal: Int
        val modelTotal: Int
        val obsTotal: Int

        init {
            for (y in 0 until rows) {
                var ru = 0; var rm = 0; var ro = 0
                for (x in 0 until columns) {
                    val i = y * columns + x
                    val m = model[i]; val o = obs[i]
                    if (!m.isNaN() && !o.isNaN()) {
                        ru++
                        if (m >= modelThreshold) rm++
                        if (o >= obsThreshold) ro++
                    }
                    val at = (y + 1) * stride + (x + 1); val up = y * stride + (x + 1)
                    usable[at] = usable[up] + ru; mEv[at] = mEv[up] + rm; oEv[at] = oEv[up] + ro
                }
            }
            val end = rows * stride + columns
            usableTotal = usable[end]; modelTotal = mEv[end]; obsTotal = oEv[end]
        }

        fun fss(model: FloatArray, obs: FloatArray, radius: Int): Double {
            var num = 0.0; var den = 0.0
            for (y in 0 until rows) for (x in 0 until columns) {
                val i = y * columns + x
                if (model[i].isNaN() || obs[i].isNaN()) continue
                val xa = max(0, x - radius); val xb = min(columns, x + radius + 1)
                val ya = max(0, y - radius); val yb = min(rows, y + radius + 1)
                fun box(a: IntArray) = a[yb * stride + xb] - a[ya * stride + xb] - a[yb * stride + xa] + a[ya * stride + xa]
                val u = box(usable)
                if (u == 0) continue
                val pm = box(mEv).toDouble() / u; val po = box(oEv).toDouble() / u
                num += (pm - po) * (pm - po); den += pm * pm + po * po
            }
            return if (den == 0.0) Double.NaN else 1.0 - num / den
        }
    }

    /** The fractions skill score at [radius] cells; the model may use its own threshold ([modelThreshold], for [placementFss]). */
    fun fss(model: FloatArray, obs: FloatArray, columns: Int, rows: Int, threshold: Double, radius: Int, modelThreshold: Double = threshold): Fss {
        val c = Counts(model, obs, columns, rows, modelThreshold, threshold)
        return Fss(c.fss(model, obs, radius), if (c.usableTotal == 0) Double.NaN else c.obsTotal.toDouble() / c.usableTotal, c.obsTotal, c.modelTotal)
    }

    /** The score at each of [radii] (cells; ascending), from one set of integral images. */
    fun fssCurve(model: FloatArray, obs: FloatArray, columns: Int, rows: Int, threshold: Double, radii: IntArray, modelThreshold: Double = threshold): List<Fss> {
        val c = Counts(model, obs, columns, rows, modelThreshold, threshold)
        val f0 = if (c.usableTotal == 0) Double.NaN else c.obsTotal.toDouble() / c.usableTotal
        return radii.map { Fss(c.fss(model, obs, it), f0, c.obsTotal, c.modelTotal) }
    }

    /** The smallest of [radii] whose score is useful (see [Fss.useful]), or -1 when none is: the scale, in cells, at which the model's placement can be trusted. */
    fun usefulScale(curve: List<Fss>, radii: IntArray): Int {
        for (k in curve.indices) if (curve[k].isUseful) return radii[k]
        return -1
    }

    private const val BIN = 0.1
    private const val FLOOR = -30.0
    private const val BINS = 1300   // -30 to 100 dBZ

    /**
     * For each of [thresholds], the model value that has as many cells at or over it as the radar has at or over that threshold (over the cells both fields have, inside [region]
     * when given: first column, first row, last column, last row, inclusive; [columns] is the grid's width): the percentile threshold. +Infinity when the radar has no event,
     * -Infinity when the model has fewer cells with any value than the radar has events. One pass over the field into a histogram of 0.1 dBZ, so nothing is sorted.
     */
    fun matchedThresholds(model: FloatArray, obs: FloatArray, thresholds: DoubleArray, region: IntArray? = null, columns: Int = 0): DoubleArray {
        val hist = IntArray(BINS + 1)
        val events = IntArray(thresholds.size)
        fun take(i: Int) {
            val m = model[i]; val o = obs[i]
            if (m.isNaN() || o.isNaN()) return
            for (k in thresholds.indices) if (o >= thresholds[k]) events[k]++
            hist[((m - FLOOR) / BIN).toInt().coerceIn(0, BINS)]++
        }
        if (region == null) for (i in model.indices) take(i)
        else {
            val rows = model.size / columns
            val c0 = region[0].coerceIn(0, columns - 1); val r0 = region[1].coerceIn(0, rows - 1)
            for (y in r0..region[3].coerceIn(r0, rows - 1)) for (x in c0..region[2].coerceIn(c0, columns - 1)) take(y * columns + x)
        }
        return DoubleArray(thresholds.size) { k ->
            if (events[k] == 0) return@DoubleArray Double.POSITIVE_INFINITY
            var seen = 0
            for (b in BINS downTo 0) { seen += hist[b]; if (seen >= events[k]) return@DoubleArray FLOOR + b * BIN }
            Double.NEGATIVE_INFINITY
        }
    }

    /** [matchedThresholds] for one threshold over the whole grid. */
    fun matchedThreshold(model: FloatArray, obs: FloatArray, threshold: Double): Double = matchedThresholds(model, obs, doubleArrayOf(threshold))[0]

    /** The score of placement alone: the model judged at the threshold that gives it the radar's number of events. [Fss.modelEvents] shows how close the match came (ties make it exceed). */
    fun placementFss(model: FloatArray, obs: FloatArray, columns: Int, rows: Int, threshold: Double, radius: Int): Pair<Fss, Double> {
        val t = matchedThreshold(model, obs, threshold)
        return fss(model, obs, columns, rows, threshold, radius, t) to t
    }

    /** The amplitude (-2 to 2; 0 the same amount of rain, positive the model has more) and the location (0 to 1; the centers of mass apart, over the grid's diagonal) of SAL. */
    class Sal(val amplitude: Double, val location: Double)

    /** Marshall-Palmer rain rate in mm/h from dBZ (Z = 200 R^1.6), the dBZ capped at 53 (hail's echo is not rain); 0 under [minDbz]. */
    fun rainRate(dbz: Float, minDbz: Double): Double =
        if (dbz.isNaN() || dbz < minDbz) 0.0 else ((10.0.pow(min(dbz.toDouble(), 53.0) / 10.0)) / 200.0).pow(1.0 / 1.6)

    /** SAL's A and L1 over the cells both fields have; null when either field has no rain there. */
    fun sal(model: FloatArray, obs: FloatArray, columns: Int, rows: Int, minDbz: Double = CompareScore.ECHO_DBZ): Sal? {
        var cells = 0
        var sm = 0.0; var so = 0.0
        var mx = 0.0; var my = 0.0; var ox = 0.0; var oy = 0.0
        for (y in 0 until rows) for (x in 0 until columns) {
            val i = y * columns + x
            if (model[i].isNaN() || obs[i].isNaN()) continue
            cells++
            val rm = rainRate(model[i], minDbz); val ro = rainRate(obs[i], minDbz)
            sm += rm; so += ro
            mx += rm * x; my += rm * y; ox += ro * x; oy += ro * y
        }
        if (cells == 0 || sm == 0.0 || so == 0.0) return null
        val dm = sm / cells; val dobs = so / cells
        val amplitude = (dm - dobs) / (0.5 * (dm + dobs))
        val d = hypot((columns - 1).toDouble(), (rows - 1).toDouble())
        return Sal(amplitude, hypot(mx / sm - ox / so, my / sm - oy / so) / d)
    }
}
