package simplemodelview

/**
 * One REFS run's ranking, as the Compare page scored it: each member's mean score over the run's first hours the radar covers (the default comparison, whole map),
 * so runs are scored alike and can be put side by side. [scores] is in rank order; a member with no score (a quiet map) is left out.
 */
data class RunRecord(val run: String, val hours: List<Int>, val scores: List<Pair<String, Double>>, val detail: Map<String, MemberDetail> = emptyMap())

/** What a run's line keeps of a member besides its score: the placement-only score (amount matched to the radar's) and the frequency bias at 35 dBZ; NaN when not kept (older lines). */
data class MemberDetail(val placement: Double, val bias: Double) {
    companion object { fun of(r: MemberRank) = MemberDetail(r.placementHeadline, r.biasHeadline) }
}

/** A member's record over the runs kept: how many it was scored in, its mean, and how often it ranked first and in the top three. */
data class MemberRecord(val name: String, val runs: Int, val mean: Double, val firsts: Int, val topThree: Int, val placement: Double = Double.NaN, val bias: Double = Double.NaN,
    /** The mean score over only the runs that have a placement score, so it can be read beside [placement] (older runs have none). */
    val meanWherePlaced: Double = Double.NaN, val placedRuns: Int = 0)

/**
 * The rankings of the recent REFS runs, kept as text (one run a line: `run|f01,f02,...|name=0.291/0.402/1.18;name=0.25`: the score, then optionally the placement score and the 35 dBZ bias, `x` where there is none) so it fits the preferences and a settings backup.
 * A run scored again replaces its line; the newest [KEEP] runs are kept.
 */
object CompareRecord {
    const val KEEP = 500

    fun parse(text: String?): List<RunRecord> = text.orEmpty().lines().mapNotNull { line ->
        val parts = line.split('|')
        if (parts.size != 3 || parts[0].isBlank()) return@mapNotNull null
        val hours = parts[1].split(',').mapNotNull { it.trim().toIntOrNull() }
        val detail = HashMap<String, MemberDetail>()
        val scores = parts[2].split(';').mapNotNull { entry ->
            val at = entry.lastIndexOf('=')
            if (at <= 0) return@mapNotNull null
            val name = entry.substring(0, at)
            val numbers = entry.substring(at + 1).split('/')
            val score = numbers[0].toDoubleOrNull()?.takeIf { !it.isNaN() } ?: return@mapNotNull null
            if (numbers.size > 1) detail[name] = MemberDetail(numbers.getOrNull(1)?.toDoubleOrNull() ?: Double.NaN, numbers.getOrNull(2)?.toDoubleOrNull() ?: Double.NaN)
            name to score
        }
        if (scores.isEmpty()) null else RunRecord(parts[0], hours, scores, detail)
    }

    fun format(records: List<RunRecord>): String = records.joinToString("\n") { r ->
        fun three(v: Double) = (kotlin.math.round(v * 1000) / 1000).toString()
        fun maybe(v: Double?) = if (v == null || v.isNaN()) "x" else three(v)
        "${r.run}|${r.hours.joinToString(",")}|" + r.scores.joinToString(";") { (name, score) ->
            val d = r.detail[name]
            "${name.replace('|', ' ').replace(';', ' ').replace('/', ' ')}=${three(score)}" + if (d == null) "" else "/${maybe(d.placement)}/${maybe(d.bias)}"
        }
    }

    /** [records] with [run] in it (in place of an older scoring of the same run), newest run last, at most [KEEP]. */
    fun add(records: List<RunRecord>, run: RunRecord): List<RunRecord> =
        (records.filter { it.run != run.run } + run).sortedBy { it.run }.takeLast(KEEP)

    /**
     * [extra] scores (another model's, scored later against the same radar: NSSL's MPAS) put into the line of [run], ranked in with the ones there (a name already there is replaced),
     * with their [extraDetail]; a run with no line yet gets one with [hours]. The list is unchanged when [extra] is empty.
     */
    fun withScores(records: List<RunRecord>, run: String, hours: List<Int>, extra: List<Pair<String, Double>>, extraDetail: Map<String, MemberDetail> = emptyMap()): List<RunRecord> {
        val more = extra.filter { !it.second.isNaN() }
        if (more.isEmpty()) return records
        val line = records.firstOrNull { it.run == run }
        val scores = ((line?.scores.orEmpty().filter { old -> more.none { it.first == old.first } }) + more).sortedByDescending { it.second }
        val detail = (line?.detail.orEmpty().filterKeys { old -> more.none { it.first == old } }) + extraDetail.filterKeys { k -> more.any { it.first == k } }
        return add(records, RunRecord(run, line?.hours ?: hours, scores, detail))
    }

    /** The lines scored before placement and bias were kept (so on an older threshold scale and rule): none of their members has a detail. */
    fun isOld(run: RunRecord): Boolean = run.detail.isEmpty()

    /** [records] without the old lines, so the runs can be scored again under the present rules. */
    fun withoutOld(records: List<RunRecord>): List<RunRecord> = records.filter { !isOld(it) }

    /** Every member's record, best mean first; [lastRuns] limits it to the newest runs. */
    fun summary(records: List<RunRecord>, lastRuns: Int = Int.MAX_VALUE): List<MemberRecord> {
        val runs = records.sortedBy { it.run }.takeLast(lastRuns)
        val names = runs.flatMap { r -> r.scores.map { it.first } }.distinct()
        return names.map { name ->
            val mine = runs.mapNotNull { r -> r.scores.indexOfFirst { it.first == name }.takeIf { it >= 0 }?.let { place -> place to r.scores[place].second } }
            fun mean(pick: (MemberDetail) -> Double) = runs.mapNotNull { r -> r.detail[name]?.let(pick)?.takeIf { !it.isNaN() } }.let { if (it.isEmpty()) Double.NaN else it.average() }
            MemberRecord(name, mine.size, mine.map { it.second }.average(), mine.count { it.first == 0 }, mine.count { it.first < 3 }, mean { it.placement }, mean { it.bias },
                runs.mapNotNull { r -> r.detail[name]?.takeIf { !it.placement.isNaN() }?.let { r.scores.firstOrNull { s -> s.first == name }?.second } }.let { if (it.isEmpty()) Double.NaN else it.average() },
                runs.count { r -> r.detail[name]?.placement?.isNaN() == false })
        }.sortedWith(compareByDescending<MemberRecord> { it.mean }.thenBy { it.name })
    }
}
