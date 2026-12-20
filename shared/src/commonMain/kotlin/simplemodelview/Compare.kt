package simplemodelview

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * Model against radar: how well a model reflectivity field matches the radar's, on one grid. Fields are dBZ in the same cells; NaN is "not usable"
 * (outside the radar's coverage, or a missing chunk) and leaves a cell out. A radar cell with no echo carries a low number (below every threshold), not NaN.
 */

/** Scores of one field against another: hits / misses / false alarms at each threshold, and the neighborhood score at the headline threshold. */
class MatchScore(
    val thresholds: DoubleArray,
    /** Critical success index per threshold, hits / (hits + misses + false alarms); NaN when neither field has a cell at or over it. */
    val csi: DoubleArray,
    /** Frequency bias per threshold, (hits + false alarms) / (hits + misses): over 1 the model has too much, under 1 too little; NaN when the radar has none. */
    val bias: DoubleArray,
    /** Fractions skill score at the headline threshold: 1 is a perfect match at the neighborhood scale, 0 none; NaN when neither field has an event. */
    val fss: Double,
    /** Mean absolute dBZ difference over the cells where either field is at least [CompareScore.ECHO_DBZ]; NaN when there are none. */
    val meanAbsError: Double,
    val cells: Int,
    /** True when the entry had no frame at a time the radar covers: it counts as 0 (see [CompareScore.missing]). */
    val missing: Boolean = false,
    /** The fractions skill score at each of [thresholds] (same neighborhood); NaN where too few cells of either field reach it to say. */
    val fssAt: DoubleArray = DoubleArray(thresholds.size) { Double.NaN },
    /** The same score with each threshold's model cutoff set so the model has as many events as the radar (placement only, see [CompareSpatial.matchedThresholds]); NaN where [fssAt] is. */
    val placementAt: DoubleArray = DoubleArray(thresholds.size) { Double.NaN },
) {
    /** [combined] over [placementAt]: how well the model's echo is placed once its amount is matched to the radar's; NaN when no threshold counts. */
    val placement: Double get() = weighted(placementAt)

    /** The frequency bias at 35 dBZ (convection): over 1 the model has more echo than the radar, under 1 less; NaN when the radar has fewer than [CompareScore.MIN_EVENTS] cells there (a ratio of a handful is noise). */
    val biasConvective: Double get() = thresholds.indices.firstOrNull { thresholds[it] == CompareScore.HEADLINE_DBZ }?.let { if (fssAt[it].isNaN()) Double.NaN else bias[it] } ?: Double.NaN

    private fun weighted(values: DoubleArray): Double {
        if (missing) return 0.0
        var sum = 0.0; var weights = 0.0
        for (k in values.indices) { val v = values[k]; if (!v.isNaN()) { val w = CompareScore.WEIGHTS.getOrElse(k) { 0.0 }; sum += w * v; weights += w } }
        return if (weights == 0.0) Double.NaN else sum / weights
    }

    /**
     * The combined score: the neighborhood scores at every threshold, weighted ([CompareScore.WEIGHTS]: the rain area, convection, the cores), over the thresholds that
     * have enough echo to say; 0 for a missing frame, NaN when no threshold has.
     */
    val combined: Double get() = weighted(fssAt)
}

object CompareScore {
    val THRESHOLDS = doubleArrayOf(10.0, 20.0, 30.0, 35.0, 45.0)
    const val HEADLINE_DBZ = 35.0
    /** 10 cells of 3 km: 30 km. */
    const val HEADLINE_RADIUS = 10
    const val ECHO_DBZ = 10.0
    /** The weights of the combined score at [THRESHOLDS] (10, 20, 30, 35, 45 dBZ), 1-1-1-2-1 of 6 (owner, 2026-12-18): light snow and rain count as much as the cores, 35 dBZ (convection) twice. */
    val WEIGHTS = doubleArrayOf(1.0 / 6, 1.0 / 6, 1.0 / 6, 2.0 / 6, 1.0 / 6)
    /** A threshold that fewer cells than this reach in the RADAR is left out of the combined score for every member alike (a handful of cells would swing it; the model's own count must not decide, or a model with stray cells would be scored on more thresholds than the others). */
    const val MIN_EVENTS = 25

    /** The score of an entry with no frame at a time the radar covers (a run that starts later, a member not written yet): 0, not left out, so it cannot rank higher by missing an hour. */
    fun missing(): MatchScore = MatchScore(THRESHOLDS.copyOf(), DoubleArray(THRESHOLDS.size) { Double.NaN }, DoubleArray(THRESHOLDS.size) { Double.NaN }, 0.0, Double.NaN, 0, missing = true)

    /** Model minus radar where either is an echo (at least [minDbz]) and both are usable; NaN elsewhere. */
    fun difference(model: FloatArray, obs: FloatArray, minDbz: Double = ECHO_DBZ): FloatArray = FloatArray(model.size) {
        val m = model[it]; val o = obs[it]
        if (m.isNaN() || o.isNaN() || (m < minDbz && o < minDbz)) Float.NaN else m - o
    }

    /**
     * Scores [model] against [obs] over a [columns] x [rows] grid. [region] (first column, first row, last column, last row, inclusive) limits it to a part
     * of the grid (what is on screen); null is all of it.
     */
    fun score(
        model: FloatArray, obs: FloatArray, columns: Int, rows: Int, region: IntArray? = null,
        thresholds: DoubleArray = THRESHOLDS, fssThreshold: Double = HEADLINE_DBZ, fssRadius: Int = HEADLINE_RADIUS,
    ): MatchScore {
        val scratch = Scratch()          // (the integral images, three arrays of a grid's size: made once for all the thresholds, not once for each)
        val head = scoreAt(model, obs, columns, rows, region, thresholds, fssThreshold, fssRadius, fssThreshold, scratch)
        // the neighborhood score at every threshold, for the combined score (the headline's own when it is one of them); a threshold the radar has too few cells at is left out
        val fssAt = DoubleArray(thresholds.size) { k ->
            val (fss, events) = if (thresholds[k] == fssThreshold) head.fss to head.headEvents else fssOnly(model, obs, columns, rows, region, thresholds[k], thresholds[k], fssRadius, scratch)
            if (events < MIN_EVENTS) Double.NaN else fss
        }
        // placement only: the same, with the model's cutoff moved to where it has as many cells as the radar (never below the echo floor: no-echo cells are not events)
        val matched = CompareSpatial.matchedThresholds(model, obs, thresholds, region, columns)
        val placementAt = DoubleArray(thresholds.size) { k ->
            if (fssAt[k].isNaN()) Double.NaN else fssOnly(model, obs, columns, rows, region, thresholds[k], max(matched[k], ECHO_DBZ), fssRadius, scratch).first
        }
        return MatchScore(head.score.thresholds, head.score.csi, head.score.bias, head.fss, head.score.meanAbsError, head.score.cells, fssAt = fssAt, placementAt = placementAt)
    }

    /** The three integral images of a score, kept for the next threshold of the same score (a whole-country grid makes each about 7.6 MB: a score once made 20 times that and ran a phone out of memory). */
    private class Scratch {
        var usable = IntArray(0); var mEv = IntArray(0); var oEv = IntArray(0)
        fun take(size: Int) {
            if (usable.size < size) { usable = IntArray(size); mEv = IntArray(size); oEv = IntArray(size) }
            else { java.util.Arrays.fill(usable, 0, size, 0); java.util.Arrays.fill(mEv, 0, size, 0); java.util.Arrays.fill(oEv, 0, size, 0) }
        }
    }

    private class Head(val score: MatchScore, val fss: Double, val headEvents: Int)


    /** The neighborhood score of [model] (events at [modelThreshold]) against [obs] (events at [threshold]), with the radar's event count. */
    private fun fssOnly(model: FloatArray, obs: FloatArray, columns: Int, rows: Int, region: IntArray?, threshold: Double, modelThreshold: Double, radius: Int, scratch: Scratch): Pair<Double, Int> {
        val h = scoreAt(model, obs, columns, rows, region, doubleArrayOf(), threshold, radius, modelThreshold, scratch)
        return h.fss to h.headEvents
    }

    private fun scoreAt(
        model: FloatArray, obs: FloatArray, columns: Int, rows: Int, region: IntArray?,
        thresholds: DoubleArray, fssThreshold: Double, fssRadius: Int, modelThreshold: Double, scratch: Scratch = Scratch(),
    ): Head {
        val c0 = region?.get(0)?.coerceIn(0, columns - 1) ?: 0
        val r0 = region?.get(1)?.coerceIn(0, rows - 1) ?: 0
        val c1 = region?.get(2)?.coerceIn(c0, columns - 1) ?: (columns - 1)
        val r1 = region?.get(3)?.coerceIn(r0, rows - 1) ?: (rows - 1)
        val w = c1 - c0 + 1; val h = r1 - r0 + 1
        val n = thresholds.size
        val hits = IntArray(n); val misses = IntArray(n); val falseAlarms = IntArray(n)
        var cells = 0; var errSum = 0.0; var errCount = 0
        // integral images over the region: usable cells, model events, radar events (at the headline threshold)
        val stride = w + 1
        scratch.take(stride * (h + 1))
        val usable = scratch.usable; val mEv = scratch.mEv; val oEv = scratch.oEv
        for (y in 0 until h) {
            var rowUsable = 0; var rowM = 0; var rowO = 0
            for (x in 0 until w) {
                val i = (r0 + y) * columns + (c0 + x)
                val m = model[i]; val o = obs[i]
                if (!m.isNaN() && !o.isNaN()) {
                    cells++
                    rowUsable++
                    if (m >= modelThreshold) rowM++
                    if (o >= fssThreshold) rowO++
                    for (k in 0 until n) {
                        val mm = m >= thresholds[k]; val oo = o >= thresholds[k]
                        if (mm && oo) hits[k]++ else if (oo) misses[k]++ else if (mm) falseAlarms[k]++
                    }
                    if (m >= ECHO_DBZ || o >= ECHO_DBZ) { errSum += abs(m - o); errCount++ }
                }
                val at = (y + 1) * stride + (x + 1)
                usable[at] = usable[y * stride + (x + 1)] + rowUsable
                mEv[at] = mEv[y * stride + (x + 1)] + rowM
                oEv[at] = oEv[y * stride + (x + 1)] + rowO
            }
        }
        var num = 0.0; var den = 0.0
        for (y in 0 until h) for (x in 0 until w) {
            val i = (r0 + y) * columns + (c0 + x)
            if (model[i].isNaN() || obs[i].isNaN()) continue
            val xa = max(0, x - fssRadius); val xb = min(w, x + fssRadius + 1)
            val ya = max(0, y - fssRadius); val yb = min(h, y + fssRadius + 1)
            fun box(a: IntArray) = a[yb * stride + xb] - a[ya * stride + xb] - a[yb * stride + xa] + a[ya * stride + xa]
            val u = box(usable)
            if (u == 0) continue
            val pm = box(mEv).toDouble() / u; val po = box(oEv).toDouble() / u
            num += (pm - po) * (pm - po); den += pm * pm + po * po
        }
        // the event counts over the region: the integral images' last corner
        val mTotal = mEv[h * stride + w]; val oTotal = oEv[h * stride + w]
        return Head(MatchScore(
            thresholds.copyOf(),
            DoubleArray(n) { val d = hits[it] + misses[it] + falseAlarms[it]; if (d == 0) Double.NaN else hits[it].toDouble() / d },
            DoubleArray(n) { val d = hits[it] + misses[it]; if (d == 0) Double.NaN else (hits[it] + falseAlarms[it]).toDouble() / d },
            if (den == 0.0) Double.NaN else 1.0 - num / den,
            if (errCount == 0) Double.NaN else errSum / errCount,
            cells,
        ), if (den == 0.0) Double.NaN else 1.0 - num / den, oTotal)
    }
}

/** One member's scores at each of the early valid times scored (null where its frame was not there). */
class MemberRank(val name: String, val index: Int, val scores: List<MatchScore?>) {
    /** The headline: the mean combined score (10, 20, 30, 35 and 45 dBZ, see [MatchScore.combined]) over the times that have one; NaN when none do (a quiet map). */
    val headline: Double get() = scores.mapNotNull { it?.combined }.filter { !it.isNaN() }.let { if (it.isEmpty()) Double.NaN else it.average() }

    /** The mean placement-only score (see [MatchScore.placement]) over the times that have one. */
    val placementHeadline: Double get() = scores.mapNotNull { it?.placement }.filter { !it.isNaN() }.let { if (it.isEmpty()) Double.NaN else it.average() }

    /** The frequency bias at 35 dBZ over the times the radar had convection: the geometric mean (a ratio: twice too much and half as much average to right), each time held to 0.05-20. */
    val biasHeadline: Double get() = scores.mapNotNull { it?.biasConvective }.filter { !it.isNaN() }.let { b -> if (b.isEmpty()) Double.NaN else kotlin.math.exp(b.map { kotlin.math.ln(it.coerceIn(0.05, 20.0)) }.average()) }
}

/** Members best first (NaN headlines last, in member order). */
fun rankMembers(ranks: List<MemberRank>): List<MemberRank> =
    ranks.sortedWith(compareBy<MemberRank> { it.headline.isNaN() }.thenByDescending { if (it.headline.isNaN()) 0.0 else it.headline }.thenBy { it.index })

/** Index of the time nearest [target]; -1 when there are no times. */
fun nearestTimeIndex(times: List<Long>, target: Long): Int =
    if (times.isEmpty()) -1 else times.indices.minByOrNull { abs(times[it] - target) }!!

/** How many of a run's first hours the comparison scores. */
const val EARLY_HOURS = 4

/** The first [count] time steps of a run that radar already covers: at or after the run's start, no later than the newest radar frame (a few minutes of slack). */
fun earlyTimeIndices(runStart: Long, times: List<Long>, latestRadar: Long, count: Int = EARLY_HOURS): List<Int> =
    times.indices.filter { times[it] >= runStart && times[it] <= latestRadar + 300 }.take(count)

/**
 * The span of a run the record scores: its first four hours (the default comparison), or its first day sampled every third hour (f03 to f24, eight times: the
 * whole of a day for a third of the cost). Each has its own record, since means over different hours cannot be put side by side.
 */
enum class CompareWindow(val keySuffix: String, val title: String, val hours: List<Int>?) {
    Early("", "First 4 h", null),
    Day("_day", "0-24 h", listOf(3, 6, 9, 12, 15, 18, 21, 24)),
}

/** The time steps of [window] for a run: the first [EARLY_HOURS] radar covers, or the whole day's hours (all of them, else none: a part of a day is not that window). */
fun windowTimeIndices(window: CompareWindow, runStart: Long, times: List<Long>, latestRadar: Long): List<Int> {
    val hours = window.hours ?: return earlyTimeIndices(runStart, times, latestRadar)
    val steps = hours.map { h -> times.indexOf(runStart + h * 3600L) }
    return if (steps.any { it < 0 } || runStart + hours.last() * 3600L > latestRadar + 300) emptyList() else steps
}

/** When a run starts (epoch seconds). */
fun cycleStart(c: Cycle): Long = epochOf(c.year, c.month, c.day, c.hour, 0, 0)

/** Diverging dBZ-difference bands (model minus radar): reds where the model is too high, blues too low, nothing near zero. */
val differenceStyle: Style = run {
    val edges = listOf(-60, -40, -30, -20, -10, -5, 5, 10, 20, 30, 40)
    val colors = listOf(0x08306b, 0x2171b5, 0x4292c6, 0x6baed6, 0x9ecae1, 0xf0f0f0, 0xfcae91, 0xfb6a4a, 0xef3b2c, 0xcb181d, 0x99000d)
    Style(Kind.Banded, edges.zip(colors) { v, c -> Stop(v.toDouble(), c) }, top = 100.0, units = "dBZ", digits = 0)
}
