package simplemodelview

import kotlin.math.abs

/**
 * REFS products that differ only in a few settings (a statistic, a duration, a threshold, a level) are one entry of the picker, the settings chosen on chips under the header:
 * the way the Winter amounts ([Amounts]) are folded, for the rest of the list. An entry knows how to read its settings out of a product's id; the chips offered are the
 * combinations the model makes, a change keeps what it can and takes the nearest otherwise.
 */
class FoldAxis(
    /** The settings in the order the chips list them; null: by number, smallest first. */
    val order: List<String>?,
    /** What the chip says for a setting. */
    val label: (String) -> String,
)

class FoldEntry(
    val id: String,
    val title: String,
    val axes: List<FoldAxis>,
    /** The product ids that open the entry first, best first (the first the run holds). */
    val defaults: List<String>,
    internal val parse: (String) -> List<String>?,
)

/** A product as an entry's settings. */
class Fold(val entry: FoldEntry, val id: String, val values: List<String>)

object Folds {
    private fun number(v: String): Double = v.removeSuffix("p").replace('p', '.').toDoubleOrNull() ?: 0.0
    private fun hours(v: String) = "$v h"
    private fun clean(v: String): String = v.removeSuffix("p").replace('p', '.').toDoubleOrNull()?.let { d -> if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString().trimEnd('0') } ?: v

    private val stats = FoldAxis(listOf("member", "mean", "smooth", "pmmean", "max", "max24", "min", "prob", "pb", "nmep", "lines")) { v ->
        when (v) {
            "member" -> "Member"; "mean" -> "Mean"; "smooth" -> "Smoothed mean"; "pmmean" -> "PM mean"; "max" -> "Max"; "max24" -> "24-h Max (mean)"; "min" -> "Min"
            "prob" -> "Probability"; "pb" -> "Paintball"; "nmep" -> "Probability"; "lines" -> "Lines"; else -> v
        }
    }
    private fun hoursAxis() = FoldAxis(null, ::hours)
    private fun valueAxis(unit: String, sign: String = ">") = FoldAxis(null) { v -> if (v.isEmpty()) "" else "$sign ${clean(v)}$unit" }

    /** Max, paintball and neighborhood probability over 4 or 24 hours (updraft speed, wind, reflectivity): `prefix_(04h_max_overlap|24h_max_overlap12h)_(max|pb_t..|nmep_r013_t..)`. */
    private fun windowed(id: String, title: String, prefix: String, unit: String, default: String, memberToo: Boolean = false, below: Boolean = false, longHour: String = "24h_max_overlap12h", shortHour: String = "04h_max_overlap"): FoldEntry {
        val re = Regex("^${Regex.escape(prefix)}_($shortHour|$longHour)(?:_(max|min)|_(pb|nmep_r013)_t([<>]?)(.+))?$")
        return FoldEntry(id, title, listOf(stats, hoursAxis(), valueAxis(unit, if (below) "<" else ">")), listOf(default)) { s ->
            val m = re.matchEntire(s) ?: return@FoldEntry null
            val hour = m.groupValues[1].substring(0, 2).trimStart('0').ifEmpty { "0" }
            val stat = when { m.groupValues[2].isNotEmpty() -> m.groupValues[2]; m.groupValues[3] == "pb" -> "pb"; m.groupValues[3].isNotEmpty() -> "nmep"; else -> if (memberToo) "member" else return@FoldEntry null }
            listOf(stat, hour, m.groupValues[5])
        }
    }

    /** One statistic (mean, max, min and perhaps a probability of a value): `prefix_(mean|max|min|prob_t>value)`. */
    private fun statistic(id: String, title: String, prefix: String, unit: String, default: String, withProbability: Boolean = false, variants: Map<String, String> = emptyMap()): FoldEntry {
        val re = Regex("^${Regex.escape(prefix)}_(mean|max|min|prob_t>(.+)${variants.keys.joinToString("") { "|" + Regex.escape(it) }})$")
        return FoldEntry(id, title, if (withProbability) listOf(stats, valueAxis(unit)) else listOf(stats), listOf(default)) { s ->
            val m = re.matchEntire(s) ?: return@FoldEntry null
            val stat = variants[m.groupValues[1]] ?: if (m.groupValues[1].startsWith("prob")) "prob" else m.groupValues[1]
            if (withProbability) listOf(stat, m.groupValues[2]) else if (stat == "prob") null else listOf(stat)
        }
    }

    // (made once: a product name is tried against all of them, many times over)
    private val pattern1 = Regex("^qpf_(\\d\\d)h_acc(?:_overlap12h)?_(prob|nmep_r013)_t>(.+)$")
    private val pattern2 = Regex("^qpf_(\\d\\d)h_acc(?:_overlap12h)?(?:_(mean|pmmean|max))?$")
    private val pattern3 = Regex("^maxref1km(?:_mucape)?_(04h_max_overlap|24h_max_overlap12h)_(max|pb_t>040|nmep_r013_t>040)$")
    private val pattern4 = Regex("^rh2m_s10m_prob_t<(\\d+)_t>(\\d+)$")
    private val pattern5 = Regex("^bliz_prob_t<(.+?)_t>(.+?)_t>(.+)$")
    private val pattern6 = Regex("^cld_(low|mid|high|total)_mean$")
    private val pattern7 = Regex("^(gust|s10m_01h_max)_(mean|max|min)$")
    private val pattern8 = Regex("^srh(01|03)_mean$")

    val entries: List<FoldEntry> = listOf(
        FoldEntry("fold-qpf-prob", "QPF Probability",
            listOf(FoldAxis(listOf("prob", "nmep")) { if (it == "prob") "Ensemble" else "Neighborhood" }, hoursAxis(), valueAxis(" in")),
            listOf("qpf_06h_acc_prob_t>0p010", "qpf_01h_acc_prob_t>0p010")) { s ->
            val m = pattern1.matchEntire(s) ?: return@FoldEntry null
            listOf(if (m.groupValues[2] == "prob") "prob" else "nmep", m.groupValues[1].trimStart('0').ifEmpty { "0" }, m.groupValues[3])
        },
        FoldEntry("fold-qpf-amount", "QPF Amount", listOf(stats, hoursAxis()), listOf("qpf_06h_acc_mean", "qpf_01h_acc_mean")) { s ->
            val m = pattern2.matchEntire(s) ?: return@FoldEntry null
            listOf(m.groupValues[2].ifEmpty { "member" }, m.groupValues[1].trimStart('0').ifEmpty { "0" })
        },
        FoldEntry("fold-cref", "Composite Reflectivity", listOf(stats), listOf("cref_max", "cref")) { s ->
            when (s) { "cref" -> listOf("member"); "cref_max" -> listOf("max"); else -> null }
        },
        FoldEntry("fold-cref-prob", "Reflectivity > 40 dBZ Probability",
            listOf(FoldAxis(listOf("pb", "nmep", "lines")) { when (it) { "pb" -> "Ensemble"; "nmep" -> "Neighborhood"; else -> "Paintball + neighborhood" } }),
            listOf("pbl_cref", "cref_nmep_r013_t040", "cref_pb_t040")) { s ->
            when (s) { "cref_pb_t040" -> listOf("pb"); "cref_nmep_r013_t040" -> listOf("nmep"); "pbl_cref" -> listOf("lines"); else -> null }
        },
        FoldEntry("fold-maxref", "4-h and 24-h Max Reflectivity", listOf(stats, hoursAxis()), listOf("maxref1km_04h_max_overlap_max")) { s ->
            val m = pattern3.matchEntire(s) ?: return@FoldEntry null
            listOf(when { m.groupValues[2] == "max" -> "max"; m.groupValues[2].startsWith("pb") -> "pb"; else -> "nmep" }, m.groupValues[1].substring(0, 2).trimStart('0'))
        },
        windowed("fold-uh25", "2-5 km Updraft Helicity", "uh25", " pct", "uh25_04h_max_overlap_max", memberToo = true).let { base ->
            // (the app's member-probability lines, made from the store's percentile paintballs, are one more kind of this entry)
            FoldEntry(base.id, base.title, listOf(stats, hoursAxis(), FoldAxis(null) { v -> if (v.isEmpty()) "" else "> ${clean(v)} pct" }), base.defaults) { s ->
                PaintballLines.spec(s)?.takeIf { it.id.startsWith("pbl_uh") }?.let { listOf("lines", it.hours.toString(), it.percentile) } ?: base.parse(s)
            }
        },
        windowed("fold-uh25min", "2-5 km Min Updraft Helicity", "uh25min", " m²/s²", "uh25min_04h_min_overlap_min", memberToo = true, below = true, longHour = "24h_min_overlap12h", shortHour = "04h_min_overlap"),
        windowed("fold-wmax", "Max Updraft Speed", "wmax", " m/s", "wmax_04h_max_overlap_max"),
        windowed("fold-s10m", "Max 10-m Wind where Reflectivity > 20 dBZ", "s10m", " kt", "s10m_04h_max_overlap_max"),
        FoldEntry("fold-gust", "10-m Gusts and 1-h Max Wind", listOf(FoldAxis(listOf("gust", "wind")) { if (it == "gust") "Gust" else "1-h max wind" }, stats), listOf("gust_max", "s10m_01h_max_max")) { s ->
            pattern7.matchEntire(s)?.let { listOf(if (it.groupValues[1] == "gust") "gust" else "wind", it.groupValues[2]) }
        },
        FoldEntry("fold-srh", "Storm-Relative Helicity (ensemble mean)", listOf(FoldAxis(listOf("01", "03")) { "0-${it.removePrefix("0")} km" }), listOf("srh01_mean", "srh03_mean")) { s ->
            pattern8.matchEntire(s)?.let { listOf(it.groupValues[1]) }
        },
        FoldEntry("fold-pwat", "Precipitable Water", listOf(FoldAxis(listOf("mean", "prob")) { if (it == "mean") "Mean" else "Chance of 0.5-0.8 in" }), listOf("pwat_mean")) { s ->
            when (s) { "pwat_mean" -> listOf("mean"); "pwat_prob_t>0p500_t<0p800" -> listOf("prob"); else -> null }
        },
        statistic("fold-rh", "2-m Relative Humidity", "rh2m", "", "rh2m_min"),
        statistic("fold-fosberg", "Fosberg Index", "fosberg", "", "fosberg_max", withProbability = true),
        statistic("fold-sbcape", "Surface-Based CAPE", "sbcape", " J/kg", "sbcape_mean", withProbability = true, variants = mapOf("smooth_mean" to "smooth")),
        statistic("fold-stp", "Fixed-Layer Significant Tornado Parameter", "stp_fixed", "", "stp_fixed_mean", withProbability = true, variants = mapOf("24h_max_overlap12h_mean" to "max24")),
        FoldEntry("fold-rhwind", "Wind and Humidity Probability", listOf(FoldAxis(null) { "RH < $it%" }, FoldAxis(null) { "Wind > $it mph" }), listOf("rh2m_s10m_prob_t<020_t>015")) { s ->
            pattern4.matchEntire(s)?.let { listOf(it.groupValues[1].trimStart('0'), it.groupValues[2].trimStart('0')) }
        },
        FoldEntry("fold-bliz", "Blizzard Probability", listOf(FoldAxis(null) { v -> v.split("|").let { (a, b, c) -> "< ${clean(a)} \u00B7 > ${clean(b)} \u00B7 > ${clean(c)}" } }), listOf("bliz_prob_t<0p250_t>035_t>0p010")) { s ->
            pattern5.matchEntire(s)?.let { listOf("${it.groupValues[1]}|${it.groupValues[2]}|${it.groupValues[3]}") }
        },
        FoldEntry("fold-cloud", "Cloud Cover",
            listOf(FoldAxis(listOf("low", "mid", "high", "total")) { when (it) { "low" -> "Low"; "mid" -> "Mid"; "high" -> "High"; else -> "Total (approx.)" } }), listOf("cld_total_mean", "cld_low_mean")) { s ->
            pattern6.matchEntire(s)?.let { listOf(it.groupValues[1]) }
        },
    )
    // the 1-hour UH maximum has its own name (uh25_01h_max_max): one more pattern for the same entry
    private val uh1h = Regex("^uh25_01h_max_max$")

    private val byId = entries.associateBy { it.id }

    /** [id] as an entry's settings, or null for a product that is not folded. */
    fun parse(id: String): Fold? {
        if (uh1h.matches(id)) return entries.first { it.id == "fold-uh25" }.let { Fold(it, id, listOf("max", "1", "")) }
        for (e in entries) e.parse(id)?.let { return Fold(e, id, it) }
        return null
    }

    fun entryOf(chooserId: String): FoldEntry? = byId[chooserId]

    /** The picker's entry for a product id, or null. */
    fun chooserId(id: String): String? = parse(id)?.entry?.id

    private val curatedKnown: List<Fold> by lazy { curatedList.mapNotNull { parse(it.first) } }

    /** Every folded product the model makes (the curated list and the ids the run on hand has): the choices to offer, the ones the run holds being enabled. */
    fun known(held: Collection<String>): List<Fold> = (curatedKnown + held.mapNotNull(::parse)).distinctBy { it.id }

    private fun order(axis: FoldAxis, v: String): Double = axis.order?.indexOf(v)?.toDouble()?.takeIf { it >= 0 } ?: if (axis.order == null) number(v) else 1e9

    /** How far [b] is from [a] on the axes from [from] on: the first axis that differs counts most; a number by how far it is, a name as 1. */
    private fun distance(entry: FoldEntry, a: List<String>, b: List<String>, from: Int): List<Double> =
        (from until entry.axes.size).map { k -> if (a[k] == b[k]) 0.0 else if (entry.axes[k].order == null) abs(number(a[k]) - number(b[k])) + 1e-6 else 1.0 }

    private fun lexicographic(): Comparator<List<Double>> = Comparator { x, y ->
        for (i in x.indices) { val c = x[i].compareTo(y[i]); if (c != 0) return@Comparator c }
        0
    }

    /** The product to show for [entry] when it opens: [lastUsed] if the run holds it, else the first default the run holds, else the first it holds. */
    fun open(entry: FoldEntry, held: Collection<String>, lastUsed: String? = null): String? {
        val ids = held.filter { parse(it)?.entry === entry }
        if (ids.isEmpty()) return null
        lastUsed?.takeIf { it in ids }?.let { return it }
        return entry.defaults.firstOrNull { it in ids } ?: ids.minByOrNull { id -> parse(id)!!.values.mapIndexed { k, v -> order(entry.axes[k], v) }.fold(0.0) { acc, d -> acc * 1000 + d } }
    }

    /** The choices of axis [axis] for [now]: the settings the entry has with the same earlier settings, in order. */
    fun choices(now: Fold, axis: Int, all: List<Fold>): List<String> =
        all.filter { it.entry === now.entry && (0 until axis).all { k -> it.values[k] == now.values[k] } }.map { it.values[axis] }.distinct().sortedBy { order(now.entry.axes[axis], it) }

    /** [now] with axis [axis] set to [value]: the same earlier settings, and the nearest later ones the model makes. Null when there is none. */
    fun change(now: Fold, axis: Int, value: String, all: List<Fold>): Fold? =
        all.filter { it.entry === now.entry && (0 until axis).all { k -> it.values[k] == now.values[k] } && it.values[axis] == value }
            .minWithOrNull(compareBy(lexicographic()) { distance(now.entry, now.values, it.values, axis + 1) })

    /** The picker's list with each folded entry once, where its first product was. */
    fun foldPicker(products: List<Product>): List<Product> {
        val listed = HashSet<String>()
        return products.mapNotNull { p ->
            val f = parse(p.id) ?: return@mapNotNull p
            if (listed.add(f.entry.id)) p.copy(id = f.entry.id, title = f.entry.title) else null
        }
    }

    /** A list of ids (favorites) with the folded products replaced by their entries. */
    fun foldIds(ids: Set<String>): Set<String> = ids.map { if (it == "fold-s10m-1h") "fold-gust" else chooserId(it) ?: it }.toSet()      // (the 1-h wind had an entry of its own until 2026-12-24)
}

/** Total cloud cover, worked out from the model's low, middle and high cover (it makes no total): the layers taken as overlapping at random, 1 - (1 - low)(1 - mid)(1 - high). Approximate. */
object CloudTotal {
    const val ID = "cld_total_mean"
    val sources = listOf("cld_low_mean", "cld_mid_mean", "cld_high_mean")

    /** The layers' percentages (0 to 100) as the total; NaN where a layer has none. */
    fun total(low: FloatArray, mid: FloatArray, high: FloatArray): FloatArray = FloatArray(low.size) { i ->
        val l = low[i]; val m = mid[i]; val h = high[i]
        if (l.isNaN() || m.isNaN() || h.isNaN()) Float.NaN else (100f * (1f - (1f - l / 100f) * (1f - m / 100f) * (1f - h / 100f))).coerceIn(0f, 100f)
    }
}
