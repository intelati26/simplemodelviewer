package simplemodelview

/**
 * When a blend field has frames: the lead hours after the run's start. Fields differ a lot (the 1 h chance of thunder stops at +36 h, a 6 h total starts at +9 h and goes to +261 h,
 * the daily maximum has a frame a day), so the page says it beside each choice instead of leaving it to be found by stepping through the times.
 */
class NbmSegment(val first: Int, val last: Int, val step: Int)

object NbmCoverage {
    /** The runs of equal steps in [leads] (ascending): 1..48 every hour, 51..189 every 3 h, ...; a lone hour has step 0. */
    fun segments(leads: List<Int>): List<NbmSegment> {
        val out = ArrayList<NbmSegment>()
        var i = 0
        while (i < leads.size) {
            if (i + 1 >= leads.size) { out += NbmSegment(leads[i], leads[i], 0); break }
            val step = leads[i + 1] - leads[i]
            var j = i + 1
            while (j + 1 < leads.size && leads[j + 1] - leads[j] == step) j++
            out += NbmSegment(leads[i], leads[j], step)
            i = j + 1
        }
        return out
    }

    /** The segments of a stored pattern ("1-48/1,51-189/3,195-261/6"); empty for an empty or unreadable one. */
    fun parse(pattern: String): List<NbmSegment> = pattern.split(',').mapNotNull { part ->
        val range = part.substringBefore('/')
        val step = part.substringAfter('/', "0").toIntOrNull() ?: return@mapNotNull null
        val first = range.substringBefore('-').toIntOrNull() ?: return@mapNotNull null
        val last = range.substringAfter('-', range).toIntOrNull() ?: return@mapNotNull null
        NbmSegment(first, last, step)
    }

    private fun every(step: Int) = when (step) { 1 -> "hourly"; 24 -> "daily"; else -> "$step-hourly" }

    /**
     * The coverage in a few words: "hourly to +48 h, 3-hourly to +189 h, 6-hourly to +261 h"; a field that starts late says where ("+9 h to +261 h, 6-hourly"); one with a single time says that.
     */
    fun describe(segments: List<NbmSegment>, approx: Boolean = false): String {
        if (segments.isEmpty()) return ""
        val to = if (approx) "to about +" else "to +"
        val s = segments.first()
        val late = s.first > maxOf(1, s.step)         // (a 6 h total has no frame before +9 h, a daily maximum none before +27 h)
        if (segments.size == 1) return if (s.step == 0) "only +${s.first} h" else "+${s.first} $to${s.last} h, ${every(s.step)}"
        return (if (late) "from +${s.first} h: " else "") + segments.filter { it.step > 0 }.joinToString(", ") { "${every(it.step)} $to${it.last} h" } +
            segments.filter { it.step == 0 }.joinToString("") { ", +${it.first} h" }
    }

    /** The usual coverage of the blend's field [fieldId] from the table made from the bucket (the hours shift a few with the run), or null when it is not in it. */
    fun usual(fieldId: String): String? = NbmCoverageData.byField[fieldId]?.let { describe(parse(NbmCoverageData.patterns[it % 1000]), approx = true) }

    /** Which runs have the field: "every run", "the 00, 06, 12 and 18Z runs only", "the 01, 07, 13 and 19Z runs only", "some runs only"; null when the table does not know it. */
    fun runs(fieldId: String): String? = when (NbmCoverageData.byField[fieldId]?.div(1000)) {
        0 -> "every run"; 1 -> "00, 06, 12 and 18Z runs only"; 2 -> "01, 07, 13 and 19Z runs only"; 3 -> "some runs only"; else -> null
    }

    /** Whether a run that starts at [hour] (UTC) has the field: true when the table does not say. */
    fun onRun(fieldId: String, hour: Int): Boolean = when (NbmCoverageData.byField[fieldId]?.div(1000)) {
        1 -> hour % 6 == 0; 2 -> hour % 6 == 1; else -> true
    }

    /**
     * The runs of [cycles] (newest first) that have [fieldId], judged by their hour; all of them when none would. Without this a field of the 00/06/12/18Z runs is not found while the newest of
     * those is still arriving: the one before it is further back than the page looks.
     */
    fun runsWith(fieldId: String, cycles: List<NbmCycle>): List<NbmCycle> = cycles.filter { onRun(fieldId, it.hour) }.ifEmpty { cycles }

    /** How old (hours) the newest run with [fieldId] may be before NOAA's files are said to be behind: a field of every sixth run is up to eight hours old on a good day. */
    fun staleHours(fieldId: String): Int = if ((NbmCoverageData.byField[fieldId]?.div(1000) ?: 0) == 0) 6 else 12

    /** The run kinds and the coverage together, for a choice list: "00, 06, 12 and 18Z runs only · hourly to +60 h, 3-hourly to +204 h, 6-hourly to +276 h". */
    fun note(fieldId: String): String? {
        val run = runs(fieldId) ?: return null
        val cover = usual(fieldId)
        return if (cover == null) run else "${run.replaceFirstChar { it.uppercase() }} · $cover"
    }

    /** The coverage of the frames on the page now (the truth for the run shown). */
    fun of(frames: List<NbmFile>): String = describe(segments(frames.map { it.leadHours }))

    /** The last lead of the field's usual pattern, or null when it is not in the table. */
    private fun usualEnd(fieldId: String): Int? = NbmCoverageData.byField[fieldId]?.let { parse(NbmCoverageData.patterns[it % 1000]).lastOrNull()?.last }

    /** A frame set that reaches about this far (hours after the run's start) is the full length: nothing is said of it. */
    const val FULL_HOURS = 190

    /**
     * The short note for a choice list: only what is out of the ordinary. "00/06/12/18Z runs" for a field only some runs have, "to +36 h" for one that stops early, "daily" for a one-a-day field;
     * null for a field on every run that goes the full length (the usual case says nothing).
     */
    fun brief(fieldId: String, withLength: Boolean = true): String? {
        val kind = when (NbmCoverageData.byField[fieldId]?.div(1000)) { 1 -> "00/06/12/18Z runs"; 2 -> "01/07/13/19Z runs"; 3 -> "some runs"; else -> null }
        val seg = NbmCoverageData.byField[fieldId]?.let { parse(NbmCoverageData.patterns[it % 1000]) }.orEmpty()
        val end = seg.lastOrNull()?.last
        val length = if (!withLength) null else when {
            seg.size == 1 && seg[0].step == 24 -> "daily"
            end != null && end < FULL_HOURS -> "to +$end h"
            else -> null
        }
        return listOfNotNull(kind, length).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /**
     * For a field that stops early (the 1 h chance of thunder at +36 h, 1 h snow at +48 h), the field of the same family with a longer time window that goes further, keeping the percentile or
     * threshold when the family has it there: 1 h to 6 h, 6 h to 12 h. Null when there is none (the field already goes as far as the family's fields do). Judged from the table, not the run.
     */
    fun longer(family: NbmFamily, current: NbmProduct): NbmProduct? {
        val end = usualEnd(current.id) ?: return null
        val at = family.variants.indexOfFirst { it.id == current.id }
        val mine = NbmCoverageData.byField[current.id]?.div(1000) ?: 0
        // (one that is on fewer runs than this one is left out: a switch that fails on the run being looked at is no help)
        val later = family.variants.drop(at + 1).filter { v -> v.a != current.a && (usualEnd(v.id) ?: 0) > end && (NbmCoverageData.byField[v.id]?.div(1000) ?: 0).let { it == 0 || it == mine } }
        // the one that goes furthest, the shortest window of those (1 h to 6 h rather than to 3 h, which stops at +84 h)
        fun furthest(list: List<NbmProduct>) = list.maxByOrNull { usualEnd(it.id) ?: 0 }?.let { best -> list.first { (usualEnd(it.id) ?: 0) == (usualEnd(best.id) ?: 0) } }
        return furthest(later.filter { it.b == current.b }) ?: furthest(later)
    }

    /** True when every one of [fieldIds] is out of the ordinary (only some runs have it, or it stops early): the whole family is, so the picker marks it. A family with one usual variant is not marked. */
    fun limited(fieldIds: List<String>): Boolean = fieldIds.isNotEmpty() && fieldIds.all { brief(it) != null }
}

