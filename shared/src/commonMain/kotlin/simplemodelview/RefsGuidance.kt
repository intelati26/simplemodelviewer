package simplemodelview

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The REFS probability guidance that can be drawn as contours over another view (the radar): [productId] in a run's store, [label] in the menu, [name] on the picture's
 * key, the [levels] (percent) that get a line and their [color].
 */
enum class RefsGuidance(val productId: String, val label: String, val levels: List<Double>, val color: Int, val hours: Int) {
    Thunder1("refsct-1hr/thunder_prob", "Thunder, 1 hour", listOf(10.0, 40.0, 70.0), 0xC77F00, 1),
    Thunder4("refsct-4hr/thunder_prob", "Thunder, 4 hours", listOf(10.0, 40.0, 70.0), 0xC77F00, 4),
    ThunderDay("refsct-full/thunder_prob", "Thunder, rest of the convective day", listOf(10.0, 40.0, 70.0), 0xC77F00, 0),
    Tornado4("grefs-4hr/tor_prob", "Tornado, 4 hours", listOf(2.0, 5.0, 10.0, 15.0, 30.0), 0xB0006D, 4),
    Wind4("grefs-4hr/wind_prob", "Damaging wind, 4 hours", listOf(5.0, 15.0, 30.0, 45.0, 60.0), 0x00788C, 4),
    Hail4("grefs-4hr/hail_prob", "Severe hail, 4 hours", listOf(5.0, 15.0, 30.0, 45.0, 60.0), 0x6B2FBF, 4),
    Tornado24("grefs-24hr/tor_prob", "Tornado, 24 hours", listOf(2.0, 5.0, 10.0, 15.0, 30.0), 0xB0006D, 24),
    Wind24("grefs-24hr/wind_prob", "Damaging wind, 24 hours", listOf(5.0, 15.0, 30.0, 45.0, 60.0), 0x00788C, 24),
    Hail24("grefs-24hr/hail_prob", "Severe hail, 24 hours", listOf(5.0, 15.0, 30.0, 45.0, 60.0), 0x6B2FBF, 24);

    val title: String get() = "REFS " + label.replaceFirstChar { it.lowercase() }

    fun spec() = ContourSpec(10.0, labelSuffix = "%", color = color, smoothing = 1, fixed = levels)

    companion object {
        fun of(name: String?): RefsGuidance? = entries.firstOrNull { it.name == name || it.productId == name }
    }
}

/** One field of guidance: [values] (percent) on [grid], from the run [cycle], for the time [valid]. */
class GuidanceField(val values: FloatArray, val grid: Grid, val cycle: Cycle, val valid: Long)

/**
 * Which of a field's [times] is for [time]. A field of a period of [hours] is stamped with the period's end: of the periods that hold the time, the one reaching
 * furthest ahead. The rest-of-the-day thunder ([hours] 0) is stamped with the hour it starts from: the nearest, within half an hour. Null when none is.
 */
fun guidanceIndex(times: List<Long>, time: Long, hours: Int): Int? =
    if (hours == 0) times.indices.minByOrNull { kotlin.math.abs(times[it] - time) }?.takeIf { kotlin.math.abs(times[it] - time) <= 1800L }
    else times.indices.filter { time <= times[it] && time >= times[it] - hours * 3600L }.maxByOrNull { times[it] }

/** Reads guidance for a time: from the newest run at or before it that has the field for that time (a run's files come over some hours). */
class RefsGuidanceRepository(private val repo: RefsRepository, private val clock: () -> Long) {
    private val lock = Mutex()
    private val runs = HashMap<Long, Pair<Long, List<Cycle>>>()       // the hour asked about -> (when it was looked up, the runs)
    private val stores = LinkedHashMap<Cycle, Pair<Long, CycleStore>>()
    private val fields = LinkedHashMap<String, GuidanceField>()

    suspend fun at(guidance: RefsGuidance, time: Long): GuidanceField? = lock.withLock {
        val now = clock()
        val asked = minOf(time, now) / 3600L
        val cycles = runs[asked]?.takeIf { now - it.first < 600 }?.second
            ?: repo.findCycles(asked * 3600L + 3599L, wanted = 4).also { runs[asked] = now to it; while (runs.size > 24) runs.remove(runs.keys.first()) }
        for (cycle in cycles) {
            // (a run still being written grows: its store is read again after a while)
            val store = stores[cycle]?.takeIf { now - it.first < 600 || now - cycle.epochSeconds > 10 * 3600L }?.second
                ?: try { repo.open(cycle) } catch (e: RefsException) { continue }.also { stores[cycle] = now to it; while (stores.size > 4) stores.remove(stores.keys.first()) }
            val product = store.products.firstOrNull { it.id == guidance.productId } ?: continue
            val times = repo.validTimes(store, product)
            val i = guidanceIndex(times, time, guidance.hours) ?: continue
            val key = "${cycle.label}|${guidance.productId}|${times[i]}"
            fields[key]?.let { return it }
            val values = repo.readFrame(store, product, i, 0)
            if (values.all { it.isNaN() }) continue                    // (listed before its file is there)
            return GuidanceField(values, product.grid, cycle, times[i]).also { fields[key] = it; while (fields.size > 12) fields.remove(fields.keys.first()) }
        }
        null
    }
}
