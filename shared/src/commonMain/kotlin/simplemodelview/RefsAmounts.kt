package simplemodelview

import kotlin.math.abs

/** What an amount is: the REFS winter amounts, each a family of products told apart by statistic, duration and (for a probability) value. */
enum class AmountFamily(val label: String, internal val prefix: String) {
    Snow("Snowfall", "snow"),
    FreezingRain("Freezing Rain QPF", "frzr_qpf"),
    Ice("FRAM Ice Accretion", "frzr_fram"),
}

/** The statistic of a product: the chance of an amount, or the ensemble's mean, its probability-matched mean (PM) or its maximum. */
enum class AmountStat(val chip: String, internal val key: String) {
    Mean("Mean", "mean"), PmMean("PM mean", "pmmean"), Max("Max", "max"), Probability("Probability", "prob");

    val isProbability: Boolean get() = this == Probability
}

/** One product of the family: [value] is the threshold of a probability as the id spells it ("004", "0p060"), null for the others. */
data class Amount(val family: AmountFamily, val stat: AmountStat, val hours: Int, val value: String?) {
    /** The picker's entry for this product: a family's probabilities are one entry, its amounts (mean, PM mean, maximum) another. */
    val chooserId: String get() = Amounts.chooserId(family, stat.isProbability)

    val id: String get() = "${family.prefix}_${if (hours < 10) "0$hours" else "$hours"}h_acc${if (hours == 24) "_overlap12h" else ""}_${if (value != null) "prob_t>$value" else stat.key}"

    /** What the field shows, in a sentence: "Chance of 8 in or more of snowfall in 12 hours", "Ensemble mean snowfall over 12 hours". */
    val sentence: String get() {
        val what = when (family) { AmountFamily.Snow -> "snowfall"; AmountFamily.FreezingRain -> "freezing rain"; AmountFamily.Ice -> "ice accretion" }
        val span = if (hours == 1) "1 hour" else "$hours hours"
        return when (stat) {
            AmountStat.Probability -> "Chance of $valueLabel in or more of $what in $span"
            AmountStat.Mean -> "Ensemble mean $what over $span"
            AmountStat.PmMean -> "Probability-matched mean (PM) $what over $span"
            AmountStat.Max -> "Heaviest member's $what over $span"
        }
    }

    /** The threshold as read on a chip: "4", "0.06". */
    val valueLabel: String? get() = value?.replace('p', '.')?.toDoubleOrNull()?.let { v -> if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString().trimEnd('0') }
}

object Amounts {
    private val pattern = Regex("^(snow|frzr_qpf|frzr_fram)_(\\d\\d)h_acc(?:_overlap12h)?_(mean|max|pmmean|prob_t>(.+))$")

    /** The product [id] as an amount, or null for any other product. */
    fun parse(id: String): Amount? {
        val m = pattern.matchEntire(id) ?: return null
        val family = AmountFamily.entries.first { it.prefix == m.groupValues[1] }
        val kind = m.groupValues[3]
        val stat = if (kind.startsWith("prob")) AmountStat.Probability else AmountStat.entries.first { it.key == kind }
        return Amount(family, stat, m.groupValues[2].toInt(), m.groups[4]?.value)
    }

    fun chooserId(family: AmountFamily, probability: Boolean) = "amt-${family.name.lowercase()}-${if (probability) "prob" else "amount"}"

    fun ofChooser(id: String): Pair<AmountFamily, Boolean>? =
        AmountFamily.entries.flatMap { f -> listOf(true, false).map { f to it } }.firstOrNull { (f, p) -> chooserId(f, p) == id }

    fun chooserTitle(family: AmountFamily, probability: Boolean) = family.label + if (probability) " Probability" else " Amount"

    /** A product list's ids (favorites) with the amounts folded into their entries. */
    fun foldIds(ids: Set<String>): Set<String> = ids.map { parse(it)?.chooserId ?: it }.toSet()

    /** Every winter amount the model produces (the curated list), whether or not the run on hand holds it yet: the choices to list, the held ones being enabled. */
    val known: List<Amount> by lazy { curatedList.mapNotNull { parse(it.first) } }

    /** The amounts among the product [ids] a store has: only the combinations that exist are offered. */
    fun among(ids: Collection<String>): List<Amount> = ids.mapNotNull(::parse)

    /** What opens from a picker entry: the product last used there when it is among [available], else the 12-hour one (the middle value of a probability), else the first. */
    fun open(family: AmountFamily, probability: Boolean, available: Collection<Amount>, lastUsed: String? = null): Amount? {
        val own = available.filter { it.family == family && it.stat.isProbability == probability }
        if (own.isEmpty()) return null
        lastUsed?.let { id -> own.firstOrNull { it.id == id }?.let { return it } }
        val hour = own.firstOrNull { it.hours == 12 }?.hours ?: own.minOf { it.hours }
        val atHour = own.filter { it.hours == hour }
        return if (probability) atHour.sortedBy { number(it.value) }.let { it[it.size / 2] } else atHour.firstOrNull { it.stat == AmountStat.Mean } ?: atHour.first()
    }

    /** The chips of [now]'s row: its statistics (amounts only), its durations and (probabilities) the values at its duration, each in order. */
    fun stats(now: Amount, available: Collection<Amount>): List<AmountStat> =
        if (now.stat.isProbability) emptyList() else available.filter { it.family == now.family && !it.stat.isProbability }.map { it.stat }.distinct().sortedBy { it.ordinal }

    fun durations(now: Amount, available: Collection<Amount>): List<Int> =
        available.filter { it.family == now.family && it.stat.isProbability == now.stat.isProbability && (now.stat.isProbability || it.stat == now.stat) }.map { it.hours }.distinct().sorted()

    fun values(now: Amount, available: Collection<Amount>): List<Amount> =
        if (!now.stat.isProbability) emptyList() else available.filter { it.family == now.family && it.stat.isProbability && it.hours == now.hours }.sortedBy { number(it.value) }

    /** [now] with another statistic: the same duration when the new one has it, else the nearest. */
    fun withStat(now: Amount, stat: AmountStat, available: Collection<Amount>): Amount? =
        nearestHours(available.filter { it.family == now.family && it.stat == stat }, now.hours)

    /** [now] over another duration: the same statistic and value when that duration has them, else the nearest value there. */
    fun withHours(now: Amount, hours: Int, available: Collection<Amount>): Amount? {
        val own = available.filter { it.family == now.family && it.stat.isProbability == now.stat.isProbability && it.hours == hours && (now.stat.isProbability || it.stat == now.stat) }
        if (own.isEmpty()) return null
        val want = number(now.value)
        return if (now.stat.isProbability) own.minByOrNull { abs(number(it.value) - want) } else own.first()
    }

    private fun nearestHours(list: List<Amount>, hours: Int): Amount? = list.minByOrNull { abs(it.hours - hours) }

    private fun number(value: String?): Double = value?.replace('p', '.')?.toDoubleOrNull() ?: 0.0

    /** The picker's list with each family's probabilities and amounts folded into one entry each (where its first product was). */
    fun foldPicker(products: List<Product>): List<Product> {
        val listed = HashSet<String>()
        return products.mapNotNull { p ->
            val a = parse(p.id) ?: return@mapNotNull p
            if (listed.add(a.chooserId)) p.copy(id = a.chooserId, title = chooserTitle(a.family, a.stat.isProbability)) else null
        }
    }
}
