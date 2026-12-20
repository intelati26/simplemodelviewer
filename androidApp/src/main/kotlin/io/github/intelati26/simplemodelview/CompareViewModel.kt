package io.github.intelati26.simplemodelview

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import simplemodelview.Cycle
import simplemodelview.CompareScore
import simplemodelview.CycleStore
import simplemodelview.FrameTarget
import simplemodelview.Grid
import simplemodelview.MatchScore
import simplemodelview.MemberRank
import simplemodelview.MrmsCatalog
import simplemodelview.MrmsFile
import simplemodelview.Product
import simplemodelview.Style
import simplemodelview.Stop
import simplemodelview.Kind
import simplemodelview.RefsException
import simplemodelview.View
import simplemodelview.cycleStart
import simplemodelview.differenceStyle
import simplemodelview.earlyTimeIndices
import simplemodelview.windowTimeIndices
import simplemodelview.gridCoverBox
import simplemodelview.nearestFile
import simplemodelview.rankMembers
import java.io.File
import androidx.core.graphics.createBitmap
import androidx.core.content.edit

enum class CompareMode { Side, Overlay, Outlines, Difference, Grid }

/** One pane of the grid layout: its label and its picture (null while it is being drawn). */
class PaneImage(val label: String, val bitmap: Bitmap?)

internal const val RECORD_KEY = "compare_record"

/** The reflectivity of the outlines view: the radar's line and the model's, solid and dashed (40 dBZ: strong convection). */
private const val OUTLINE_DBZ = 40.0

data class CompareState(
    val busy: Boolean = true,
    val status: String? = null,
    val error: String? = null,
    val run: Cycle? = null,
    /** The valid times offered (epoch seconds) with their forecast hours, and the one shown. */
    val times: List<Long> = emptyList(),
    val hours: List<Int> = emptyList(),
    val timeIndex: Int = 0,
    val mode: CompareMode = CompareMode.Side,
    val opacity: Float = 0.6f,
    val members: List<String> = emptyList(),
    val member: Int = 0,
    /** Members best first with their scores, and how many of the early times are scored so far (done, of). */
    val ranks: List<MemberRank> = emptyList(),
    val scored: Pair<Int, Int>? = null,
    val scoredHours: List<Int> = emptyList(),
    /** True when the ranking is for the part of the map on screen, false for the whole map. */
    val inView: Boolean = false,
    /** The grid layout: the radar and the best [gridCount] members (all of them when it is at least their number), as differences from the radar or as they are. */
    val gridCount: Int = 5,
    val gridDiff: Boolean = false,
    val tiles: List<PaneImage> = emptyList(),
    val model: Bitmap? = null,
    val obs: Bitmap? = null,
    val diff: Bitmap? = null,
    /** The radar's 40 dBZ line solid and the member's dashed, over the radar drawn light. */
    val outlines: Bitmap? = null,
    val obsTime: Long? = null,
    val modelTime: Long? = null,
    /** The HRRR entry's run at the time shown ("HRRR 14Z F01"), when it is the one shown; null for a REFS member. */
    val runNote: String? = null,
    /** The hours the comparison can start at (the run's times the radar covers), and the one it starts at: the scored hours are that one and the next few. */
    val starts: List<Long> = emptyList(),
    val startIndex: Int = 0,
    /** The rankings of the recent REFS runs (the default comparison of each), for the record across runs. */
    /** Progress of scoring the earlier runs for the record ("06Z: hour 2 of 4"), null when not running. */
    val backfill: String? = null,
    val record: List<simplemodelview.RunRecord> = simplemodelview.CompareRecord.parse(AppContainer.prefs.getString(RECORD_KEY, null)),
    /** The record of the 0-24 h window (see [simplemodelview.CompareWindow.Day]). */
    val recordDay: List<simplemodelview.RunRecord> = simplemodelview.CompareRecord.parse(AppContainer.prefs.getString(RECORD_KEY + simplemodelview.CompareWindow.Day.keySuffix, null)),
)

/**
 * MRMS composite reflectivity against the members of the newest REFS run, on REFS's own grid: the radar is decoded at 3 km (maximum of the cells) and put onto that
 * grid, so the two pictures line up cell for cell and a difference is a subtraction. Every member's first hours are scored against the radar at the same
 * valid times (see [CompareScore]); the best match is shown first. "Which member has the initial conditions best."
 */
/** Below MRMS reflectivity's -99 "no echo" code and above its -999 "no coverage" one (docs/mrms-products.md). */
private const val COVERAGE_MISSING = -500.0

/** One flat gray for "no radar here" (see CompareViewModel.shadeNoCoverage). */
private val NO_COVERAGE_STYLE = Style(Kind.Blended, stops = listOf(Stop(0.0, 0x9AA0A6), Stop(2.0, 0x9AA0A6)))

class CompareViewModel(app: Application) : AndroidViewModel(app) {
    private val core = AppContainer.core
    private val repo = AppContainer.repo
    private val mrms = AppContainer.mrms
    private val renderer = MapRenderer(core, AppContainer.lines)
    private val radar = MrmsCatalog.byId("MergedReflectivityQCComposite_00.50") ?: throw IllegalStateException("MRMS composite reflectivity is not in the catalog")
    private val view = View.CONUS
    private val columns = view.cols
    private val rows = view.rows

    private val _state = MutableStateFlow(CompareState())
    val state: StateFlow<CompareState> = _state
    private inline fun update(f: (CompareState) -> CompareState) { _state.value = f(_state.value) }

    private var dark = false
    private var store: CycleStore? = null
    private var product: Product? = null
    private var files: List<MrmsFile> = emptyList()
    private var timeSteps: List<Int> = emptyList()       // the offered times as indices into the run's time axis
    private var scoredSteps: List<Int> = emptyList()      // the early ones that are scored
    private val radarCache = HashMap<Int, FloatArray>()   // time step -> radar dBZ on the REFS grid (NaN outside its coverage, -10 where there is no echo)
    private var autoMember = true
    private var loadJob: Job? = null
    private var scoreJob: Job? = null
    private var region: IntArray? = null                  // the cells on screen (first column, first row, last column, last row), null: the whole map
    private var showJob: Job? = null
    private var viewportF = floatArrayOf(0f, 0f, 1f, 1f)  // the part of the picture on screen, as fractions (left, top, right, bottom)

    /**
     * The HRRR and RRFS runs of the next REFS cycle, ahead of REFS. SPC writes a REFS run a couple of hours after its cycle time, while NOAA's HRRR and RRFS of that
     * time (the run's "HRRR" and "RRFS" members to be) are out already: during that gap the page compares the cycle before, and these two are scored beside its
     * members at their own forecast hours (F01, F02, ...). Before their run starts they have no frame, which counts as 0 (choose a later start). Once the REFS run is
     * out they are its members, and these entries are not added (no run is scored twice).
     */
    private class HourlySource(val model: simplemodelview.HourlyModel, val run: simplemodelview.HourlyRun, val leads: Set<Int>)
    private val hourly = simplemodelview.HourlyRepository(AppContainer.http, core, AppContainer.gribStore)
    private var hourlySources: List<HourlySource> = emptyList()

    /** NSSL's MPAS runs as entries of the live comparison: the newest posted run of each model (see [mpasEntries]); they follow the hourly entries. */
    private class MpasEntry(val model: simplemodelview.MpasModel, val run: Cycle)
    private var mpasEntries: List<MpasEntry> = emptyList()

    /**
     * The entry after the REFS members and the hourly ones: [hourlySources] first, then [mpasEntries], then REFS M04 (the member SPC's store leaves out; from NOAA's
     * open data on AWS, the same run, read for the composite reflectivity: see [simplemodelview.RefsAwsMember]); the last entry of the list.
     */
    private suspend fun extraAt(step: Int, index: Int): FloatArray? = when {
        index < hourlySources.size -> hourlyAt(step, hourlySources.getOrNull(index))
        index < hourlySources.size + mpasEntries.size -> mpasAt(step, mpasEntries.getOrNull(index - hourlySources.size))
        else -> m04At(step)
    }

    private suspend fun m04At(step: Int): FloatArray? {
        val valid = repo.validTimes(store!!, product!!).getOrNull(step) ?: return null
        val offset = valid - cycleStart(store!!.cycle)
        if (offset < 0 || offset % 3600 != 0L) return null
        return try { AppContainer.awsMember.compositeReflectivity(store!!.cycle, 4, (offset / 3600).toInt()) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    /** The forecast hour of an MPAS run at [valid]: whole hours from its start, up to 84. */
    private fun mpasHour(entry: MpasEntry, valid: Long): Int? {
        val offset = valid - cycleStart(entry.run)
        return if (offset < 0 || offset % 3600 != 0L || offset > 84 * 3600) null else (offset / 3600).toInt()
    }

    private suspend fun mpasAt(step: Int, entry: MpasEntry?): FloatArray? {
        entry ?: return null
        val valid = repo.validTimes(store!!, product!!).getOrNull(step) ?: return null
        val hour = mpasHour(entry, valid) ?: return null
        return AppContainer.mpas.compositeReflectivity(entry.model, entry.run, hour)
    }

    /** The newest posted MPAS run of each model that began before the REFS run [start] (they are posted about 15 hours late, so this is the lagged run the REFS run is set against). */
    private suspend fun findMpas(start: Long, now: Long): List<MpasEntry> {
        if (!AppContainer.prefs.getBoolean("mpas_record", false)) return emptyList()
        val runs = simplemodelview.NsslMpas.lastRuns(now, 6).filter { cycleStart(it) <= start }
        return simplemodelview.MpasModel.values().mapNotNull { model ->
            try { runs.firstOrNull { AppContainer.mpas.isPosted(model, it, now) }?.let { MpasEntry(model, it) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }
    }
    private var refsCount = 0
    private var availableSteps: List<Int> = emptyList()   // every time step of the run the radar covers: where a comparison can start
    private var nowStep = 0

    // drawn panes by what they show, so another mode, another member or a re-order of the grid needs no new drawing; kept to about 100 MB
    private val tileCache = LinkedHashMap<String, Bitmap>(32, 0.75f, true)
    private var tileBytes = 0L
    private fun cacheGet(key: String): Bitmap? = synchronized(tileCache) { tileCache[key] }
    private fun cachePut(key: String, bitmap: Bitmap) = synchronized(tileCache) {
        tileCache.put(key, bitmap)?.let { tileBytes -= it.byteCount }
        tileBytes += bitmap.byteCount
        val it = tileCache.entries.iterator()
        while (tileBytes > 100_000_000L && tileCache.size > 1 && it.hasNext()) {
            val e = it.next()
            if (e.key == key) continue
            tileBytes -= e.value.byteCount; it.remove()
        }
    }

    init { load() }

    fun load() {
        loadJob?.cancel(); showJob?.cancel(); scoreJob?.cancel()
        synchronized(radarCache) { radarCache.clear() }; synchronized(tileCache) { tileCache.clear(); tileBytes = 0L }; autoMember = true
        loadJob = viewModelScope.launch {
            update { it.copy(busy = true, error = null, status = "Finding the newest run…", ranks = emptyList(), scored = null) }
            try {
                open()
                showCurrent()
                startScoring()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, status = null, error = e.message ?: e.toString()) }
            }
        }
    }

    /** The newest run that has frames at the radar's current time, its members and valid times, and the radar files since the run began. */
    private suspend fun open() {
        val now = System.currentTimeMillis() / 1000
        val cycles = repo.findCycles(now)
        if (cycles.isEmpty()) throw RefsException("Could not reach SPC's REFS data.")
        var chosen: Triple<CycleStore, Product, List<Long>>? = null
        for (cycle in cycles.take(3)) {
            val s = try { repo.open(cycle) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val p = s.products.firstOrNull { it.id == "cref" } ?: continue
            // a run still being written has gaps in its time axis: the next older one is used
            val times = try { repo.validTimes(s, p) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val start = cycleStart(cycle)
            val first = times.indexOfFirst { it >= start }
            if (first < 0) continue
            // a run that exists may not have its first hours written yet: its first chunk tells
            if (repo.readFrameTimed(s, p, first, 0).fileTime == null) continue
            chosen = Triple(s, p, times)
            break
        }
        val (s, p, times) = chosen ?: throw RefsException("No recent REFS run has its reflectivity yet.")
        store = s; product = p
        val run = s.cycle
        val start = cycleStart(run)
        update { it.copy(status = "Reading the radar…") }
        files = mrms.listFilesSince(radar, start - 600, now)
        if (files.isEmpty()) throw RefsException("No MRMS reflectivity files since the ${run.label} run began.")
        val latest = files.last().validTime
        val early = earlyTimeIndices(start, times, latest)
        if (early.isEmpty()) throw RefsException("The radar does not cover any time step of the ${run.label} run yet.")
        val nowStep = times.indices.lastOrNull { times[it] in start..(latest + 300) } ?: early.last()
        availableSteps = times.indices.filter { times[it] >= start && times[it] <= latest + 300 }
        this.nowStep = nowStep
        scoredSteps = early
        timeSteps = (early + nowStep).distinct().sorted()
        val refsMembers = repo.members(s)
        update { it.copy(status = "Looking for the HRRR and RRFS runs…") }
        // the REFS cycle after this one, when it is due (its HRRR and RRFS have their first hour) but not out: the gap the hourly runs fill
        val next = start + (start - cycleStart(run.previous()))
        hourlySources = if (next + 3600 > now) emptyList() else coroutineScope {
            simplemodelview.HourlyModel.entries.map { m ->
                async {
                    try {
                        val r = simplemodelview.HourlyRun(m, next)
                        hourly.leads(r).toSet().takeIf { 1 in it }?.let { HourlySource(m, r, it) }
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                }
            }.awaitAll().filterNotNull()
        }
        refsCount = refsMembers.size
        update { it.copy(status = "Looking for the NSSL MPAS runs…") }
        mpasEntries = findMpas(start, now)
        val members = refsMembers + hourlySources.map { "${it.model.title} ${"%02d".format(it.run.hour)}Z (next REFS run's, early)" } +
            mpasEntries.map { "${it.model.title} ${"%02d".format(it.run.hour)}Z ${it.run.label.substringBefore(' ').substring(5)} (latest posted)" } +
            "REFS M04 (AWS)"
        val shown = members.indexOf("RRFS Ctl").takeIf { it >= 0 } ?: 0
        // in the gap the comparison starts at the early runs' first hour (F01), so they are not scored 0 for hours before they began; Start at still goes earlier
        val startIndex = if (hourlySources.isEmpty()) 0 else availableSteps.indexOfFirst { times[it] == next + 3600 }.coerceAtLeast(0)
        if (startIndex > 0) {
            scoredSteps = availableSteps.drop(startIndex).take(simplemodelview.EARLY_HOURS)
            timeSteps = (scoredSteps + nowStep).distinct().sorted()
        }
        update {
            it.copy(run = run, times = timeSteps.map { i -> times[i] }, hours = timeSteps.map { i -> ((times[i] - start) / 3600).toInt() },
                timeIndex = timeSteps.indexOf(nowStep), members = members, member = shown, scoredHours = scoredSteps.map { i -> ((times[i] - start) / 3600).toInt() },
                starts = availableSteps.map { i -> times[i] }, startIndex = startIndex)
        }
    }

    /** The radar at a time step of the run, on the REFS grid. */
    private suspend fun radarAt(step: Int): FloatArray? {
        synchronized(radarCache) { radarCache[step] }?.let { return it }          // (the share picture asks from a background thread while the page asks from the main one)
        val s = store ?: return null
        val times = repo.validTimes(s, product!!)
        val file = nearestFile(files, times[step], 360) ?: return null
        val filled = radarOnRefs(file)
        synchronized(radarCache) { radarCache[step] = filled }
        return filled
    }

    /** An MRMS composite reflectivity file on the REFS grid: NaN outside the radars' coverage (and outside MRMS's box), -10 where there is no echo. */
    private suspend fun radarOnRefs(file: simplemodelview.MrmsFile): FloatArray {
        val cover = gridCoverBox(core, Grid.REFS)
        val west = maxOf(cover[0], -130.0); val south = maxOf(cover[1], 20.0); val east = minOf(cover[2], -60.0); val north = minOf(cover[3], 55.0)
        val filled = withContext(Dispatchers.Default) {
            // decoded with only -999 ("no coverage": beyond every radar's reach) as missing, so -99 ("no echo") stays a value: a model's rain where no
            // radar can see is then left out of the score, not counted as rain the radar did not see
            val w = mrms.loadFrame(radar.copy(missingAtOrBelow = COVERAGE_MISSING), file, west, south, east, north, 3, FrameTarget.LatLon).window
            val onto = core.reproject(w.values, w.grid, Grid.REFS)
            FloatArray(onto.size) { i -> val v = onto[i]; if (v.isNaN()) Float.NaN else if (v <= radar.missingAtOrBelow) -10f else v }
        }
        return filled
    }

    private suspend fun modelAt(step: Int, member: Int): FloatArray? =
        if (member < refsCount) repo.readFrameTimed(store!!, product!!, step, member).values else extraAt(step, member - refsCount)

    /** The forecast hour of [source]'s run at [valid]; null before the run starts, or an hour it has not written. */
    private fun hourlyLead(source: HourlySource, valid: Long): Int? {
        val offset = valid - source.run.epoch
        if (offset < 3600 || offset % 3600 != 0L) return null
        return (offset / 3600).toInt().takeIf { it in source.leads }
    }

    /** "HRRR 12Z F03" for an hourly entry at a time step ("HRRR 12Z: not started" before its run); null for a REFS member. */
    private suspend fun hourlyLabel(step: Int, member: Int): String? {
        if (member < refsCount) return null
        val index = member - refsCount
        if (index >= hourlySources.size + mpasEntries.size) {
            val at = repo.validTimes(store!!, product!!).getOrNull(step) ?: return null
            val lead = (at - cycleStart(store!!.cycle)) / 3600
            return if (lead in 0..60) "REFS M04 F%02d".format(lead) else "REFS M04: no frame (0)"
        }
        if (index >= hourlySources.size) {
            val entry = mpasEntries.getOrNull(index - hourlySources.size) ?: return null
            val at = repo.validTimes(store!!, product!!).getOrNull(step) ?: return null
            val name = "${entry.model.title} ${"%02d".format(entry.run.hour)}Z"
            return mpasHour(entry, at)?.let { "$name F%02d".format(it) } ?: "$name: no frame (0)"
        }
        val source = hourlySources.getOrNull(index) ?: return null
        val valid = repo.validTimes(store!!, product!!).getOrNull(step) ?: return null
        val name = "${source.model.title} ${"%02d".format(source.run.hour)}Z"
        return hourlyLead(source, valid)?.let { "$name F%02d".format(it) } ?: if (valid <= source.run.epoch) "$name: not started (0)" else "$name: no frame yet (0)"
    }

    /**
     * An hourly model's composite reflectivity at a time step of the REFS run, on the REFS grid: the same 3 km Lambert grid (the corners are checked; another grid is
     * reprojected). Null when its run has no frame at that time.
     */
    private suspend fun hourlyAt(step: Int, source: HourlySource?): FloatArray? {
        source ?: return null
        val valid = repo.validTimes(store!!, product!!).getOrNull(step) ?: return null
        val run = source.run
        val lead = hourlyLead(source, valid) ?: return null
        val refc = simplemodelview.HourlyCatalog.products(run).firstOrNull { it.id == "refc_gfs" } ?: return null
        val field = hourly.loadProduct(run, lead, refc)
        return withContext(Dispatchers.Default) {
            fun same(c: Double, r: Double): Boolean {
                val a = core.gridToLatLon(field.grid, c, r); val b = core.gridToLatLon(Grid.REFS, c, r)
                return kotlin.math.abs(a[0] - b[0]) < 0.01 && kotlin.math.abs(a[1] - b[1]) < 0.01
            }
            val aligned = field.grid.columns == Grid.REFS.columns && field.grid.rows == Grid.REFS.rows && same(0.0, 0.0) && same(1798.0, 1058.0) && same(900.0, 530.0)
            if (aligned) field.values else core.reproject(field.values, field.grid, Grid.REFS)
        }
    }

    /** The members the grid shows, best match first (member order until the ranking is there), at most [CompareState.gridCount]. */
    private fun gridMembers(st: CompareState): List<Int> {
        val order = if (st.ranks.isNotEmpty()) st.ranks.map { it.index } else st.members.indices.toList()
        return order.take(st.gridCount.coerceAtLeast(1))
    }

    /** A member's name as a title: "REFS M01" and "RRFS" as they are, "HRRR" as "REFS HRRR" (the model runs in the REFS store). */
    private fun memberTitle(name: String?) = (name ?: "member").let { if (it.startsWith("REFS") || it.startsWith("RRFS") || "hourly" in it) it else "REFS $it" }

    private fun diffProduct(p: Product) = p.copy(id = "cref_difference", title = "Model minus radar", hasMembers = false, style = differenceStyle)

    /** One pane: drawn from the cache when it has been drawn before, else from [values] (null: nothing to draw). */
    private suspend fun pane(key: String, prod: Product, style: Style, v: View, cover: FloatArray? = null, values: suspend () -> FloatArray?): Bitmap? {
        cacheGet(key)?.let { return it }
        val data = values() ?: return null
        val bitmap = withContext(Dispatchers.Default) { renderer.render(prod, style, data, emptyList(), v, dark, gpu = true).let { if (cover == null) it else shadeNoCoverage(it, cover, prod, v) } }
        cachePut(key, bitmap)
        return bitmap
    }

    /**
     * [picture] with a light gray over the cells no radar covers ([radar] NaN: beyond every radar's reach, or outside MRMS's box). Those cells are left
     * out of the scores, so the gray says "not judged here" rather than "no rain".
     */
    private fun shadeNoCoverage(picture: Bitmap, radar: FloatArray, prod: Product, v: View): Bitmap {
        val mask = FloatArray(radar.size) { if (radar[it].isNaN()) 1f else Float.NaN }
        val layer = renderer.render(prod, NO_COVERAGE_STYLE, mask, emptyList(), v, dark = false, background = 0x00FFFFFF, gpu = true)
        val out = if (picture.isMutable) picture else picture.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawBitmap(layer, 0f, 0f, Paint().apply { alpha = 90 })
        return out
    }

    /**
     * The radar's 40 dBZ line (solid, dark) and the model's (dashed, magenta) on one map, over the radar drawn light: where the model's storms are against the real ones,
     * a few cells of smoothing so single pixels do not make rings. [key] names the time and member, for the line cache.
     */
    private suspend fun outlinesPicture(p: Product, obs: FloatArray, model: FloatArray, v: View, dark: Boolean, key: String, background: Int? = null): Bitmap = withContext(Dispatchers.Default) {
        val spec = { color: Int -> simplemodelview.ContourSpec(10.0, color = color, smoothing = 1, fixed = listOf(OUTLINE_DBZ)) }
        val lines = listOf(
            FieldLines(obs, Grid.REFS, p.style, spec(if (dark) 0xFFFFFF else 0x111111), "ol|r|$key|${run()}", labeled = false),
            FieldLines(model, Grid.REFS, p.style, spec(0xD500F9), "ol|m|$key|${run()}", dashed = true, labeled = false),
        )
        renderer.render(p, p.style.copy(opacity = 0.35), obs, emptyList(), v, dark, fieldLines = lines, background = background)
    }

    private fun run() = _state.value.run?.label.orEmpty()

    /** Draws the shown time and member: the model, the radar and their difference (or the grid of members), all on the same cells. */
    private suspend fun showCurrent() {
        val st = _state.value
        val p = product ?: return
        val step = timeSteps.getOrNull(st.timeIndex) ?: return
        update { it.copy(busy = true, status = "Drawing…") }
        val obs = radarAt(step)
        val file = obs?.let { nearestFile(files, st.times.getOrNull(st.timeIndex) ?: 0L, 360) }
        if (st.mode == CompareMode.Grid) { showGrid(st, p, step, obs, file); return }
        val full = view
        val radarMap = obs?.let { pane("R|$step|1|$dark", p, p.style, full, cover = it) { it } }
        val modelMap = pane("M|$step|${st.member}|1|$dark|${obs != null}", p, p.style, full, cover = obs) { modelAt(step, st.member) }
        val diffMap = obs?.let { o -> pane("D|$step|${st.member}|1|$dark", diffProduct(p), differenceStyle, full, cover = o) { modelAt(step, st.member)?.let { CompareScore.difference(it, o) } } }
        val outlineMap = if (st.mode != CompareMode.Outlines) null else obs?.let { o -> modelAt(step, st.member)?.let { m -> outlinesPicture(p, o, m, full, dark, "$step|${st.member}") } }
        val note = hourlyLabel(step, st.member)
        update { it.copy(runNote = note, model = modelMap, obs = radarMap, diff = diffMap, outlines = outlineMap, obsTime = file?.validTime, modelTime = it.times.getOrNull(it.timeIndex), busy = false, status = null, error = if (obs == null) "No radar frame within 6 minutes of that time." else null) }
    }

    /** The grid: the radar, then the best members in order, each as soon as it is drawn (larger layouts are drawn at half the cells to keep the memory down). */
    private suspend fun showGrid(st: CompareState, p: Product, step: Int, obs: FloatArray?, file: MrmsFile?) {
        val members = gridMembers(st)
        val diff = st.gridDiff
        val dec = if (members.size + (if (diff) 0 else 1) > 4) 2 else 1
        val v = view.decimated(dec)
        val notes = members.associateWith { hourlyLabel(step, it) }
        fun rankLabel(m: Int): String {
            val at = st.ranks.indexOfFirst { it.index == m }
            val r = st.ranks.getOrNull(at)
            val score = r?.headline?.takeIf { !it.isNaN() }
            return (if (score != null) "${at + 1}. " else "") + (notes[m] ?: st.members.getOrNull(m) ?: "member") + (if (score != null) "  %.2f".format(score) else "")
        }
        val labels = (if (diff) emptyList() else listOf("Radar")) + members.map { if (diff) "${rankLabel(it)}  minus radar" else rankLabel(it) }
        update { it.copy(tiles = labels.map { l -> PaneImage(l, null) }, obsTime = file?.validTime, modelTime = it.times.getOrNull(it.timeIndex), error = if (obs == null) "No radar frame within 6 minutes of that time." else null) }
        fun set(i: Int, bitmap: Bitmap?) = update { s -> s.copy(tiles = s.tiles.mapIndexed { k, t -> if (k == i) PaneImage(t.label, bitmap) else t }) }
        var i = 0
        if (!diff) { set(i, obs?.let { pane("R|$step|$dec|$dark", p, p.style, v, cover = it) { it } }); i += 1 }
        for (m in members) {
            val bitmap = if (diff) obs?.let { o -> pane("D|$step|$m|$dec|$dark", diffProduct(p), differenceStyle, v, cover = o) { modelAt(step, m)?.let { CompareScore.difference(it, o) } } }
            else pane("M|$step|$m|$dec|$dark|${obs != null}", p, p.style, v, cover = obs) { modelAt(step, m) }
            set(i, bitmap); i += 1
        }
        update { it.copy(busy = false, status = null) }
    }

    private fun startScoring() {
        scoreJob?.cancel()
        scoreJob = viewModelScope.launch {
            try { scoreMembers() } catch (e: CancellationException) { throw e } catch (e: Exception) { update { it.copy(busy = false, status = null, error = e.message ?: e.toString()) } }
        }
    }

    /**
     * The map's pan and zoom, reported as fractions of the picture: once it rests, the members are scored again for the cells on screen (the best match over the
     * Plains is not always the best over the Southeast).
     */
    fun setViewport(left: Float, top: Float, right: Float, bottom: Float) {
        viewportF = floatArrayOf(left, top, right, bottom)
        val whole = (right - left) * (bottom - top) > 0.97f
        val next = if (whole) null else intArrayOf(
            kotlin.math.floor(left * columns).toInt(), kotlin.math.floor((1f - bottom) * rows).toInt(),
            kotlin.math.ceil(right * columns).toInt() - 1, kotlin.math.ceil((1f - top) * rows).toInt() - 1,   // the picture's top is north, and row 0 is south
        )
        val same = (next == null && region == null) || (next != null && region != null && next.indices.all { kotlin.math.abs(next[it] - region!![it]) <= 6 })
        if (same || store == null) return
        region = next
        scoreJob?.cancel()
        scoreJob = viewModelScope.launch {
            kotlinx.coroutines.delay(700)           // let the zoom settle
            try { scoreMembers() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    /** Scores every member's early hours against the radar, a few at a time; the list fills in as hours finish. */
    private suspend fun scoreMembers() {
        val area = region
        val s = store ?: return
        val p = product ?: return
        val members = _state.value.members
        if (members.isEmpty()) return
        update { it.copy(inView = area != null, scored = 0 to scoredSteps.size) }
        val scores = Array(members.size) { arrayOfNulls<MatchScore>(scoredSteps.size) }
        val gate = Semaphore(3)
        for ((k, step) in scoredSteps.withIndex()) {
            val obs = radarAt(step)
            if (obs != null) coroutineScope {
                members.indices.map { m ->
                    async(Dispatchers.Default) {
                        gate.withPermit {
                            val values = try {
                                if (m < refsCount) repo.readFrameTimed(s, p, step, m).takeIf { it.fileTime != null }?.values else extraAt(step, m - refsCount)
                            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                            scores[m][k] = if (values != null) CompareScore.score(values, obs, columns, rows, area) else CompareScore.missing()
                        }
                    }
                }.awaitAll()
            }
            val ranked = rankMembers(members.indices.map { m -> MemberRank(members[m], m, scores[m].toList()) })
            update { it.copy(ranks = ranked, scored = (k + 1) to scoredSteps.size) }
        }
        keepRecord(area)
        // until a member is chosen by hand, the best match is the one shown
        val best = _state.value.ranks.firstOrNull { !it.headline.isNaN() }
        if (autoMember && best != null && best.index != _state.value.member) {
            update { it.copy(member = best.index) }
            if (_state.value.mode != CompareMode.Grid) showCurrent()
        }
        if (_state.value.mode == CompareMode.Grid) redraw()       // the grid shows the best members: in the new order
    }

    /**
     * The comparison starts at [index] of [CompareState.starts]: the scored hours are that one and the next three the radar covers (the REFS members at whatever forecast
     * hour that is, the hourly entries at F01), and the members are scored again.
     */
    fun pickStart(index: Int) {
        if (index !in availableSteps.indices || index == _state.value.startIndex) return
        val s = store ?: return
        val p = product ?: return
        viewModelScope.launch {
            val times = repo.validTimes(s, p)
            val runStart = _state.value.run?.let { cycleStart(it) } ?: return@launch
            scoredSteps = availableSteps.drop(index).take(simplemodelview.EARLY_HOURS)
            timeSteps = (scoredSteps + nowStep).distinct().sorted()
            val first = timeSteps.indexOf(scoredSteps.first())
            update {
                it.copy(startIndex = index, times = timeSteps.map { i -> times[i] }, hours = timeSteps.map { i -> ((times[i] - runStart) / 3600).toInt() }, timeIndex = first,
                    scoredHours = scoredSteps.map { i -> ((times[i] - runStart) / 3600).toInt() }, ranks = emptyList(), scored = null)
            }
            autoMember = true
            redraw()
            startScoring()
        }
    }

    /**
     * Keeps this run's ranking for the record across runs, when it is the default comparison (the whole map, from the run's first hour, all four early hours): the
     * REFS members only, so runs are scored alike. A run scored again replaces its line.
     */
    private fun keepRecord(area: IntArray?) {
        val st = _state.value
        val run = st.run ?: return
        if (area != null || st.startIndex != 0 || scoredSteps.size < simplemodelview.EARLY_HOURS) return
        val kept = st.ranks.filter { it.index < refsCount && !it.headline.isNaN() }
        val scores = kept.map { it.name to it.headline }
        if (scores.isEmpty()) return
        val record = simplemodelview.CompareRecord.add(st.record, simplemodelview.RunRecord(run.label, st.scoredHours, scores, kept.associate { it.name to simplemodelview.MemberDetail.of(it) }))
        AppContainer.prefs.edit { putString(RECORD_KEY, simplemodelview.CompareRecord.format(record)) }
        update { it.copy(record = record) }
    }

    private var backfillJob: Job? = null

    /**
     * Scores the earlier REFS runs still on SPC's bucket that the record does not hold yet (the same default comparison: the whole map, the run's first four
     * hours, its members only), one run at a time, oldest first; each is kept as it finishes. Pressing it again stops.
     */
    fun backfill(rangeDays: Int = 0, twiceDaily: Boolean = false, only: simplemodelview.CompareWindow? = null) {
        val days = AppContainer.prefs.getInt("compare_range_days", 0).takeIf { it > 0 && rangeDays > 0 } ?: rangeDays          // (the preference is for a test: a range that starts at a chosen day)
        if (backfillJob?.isActive == true) { backfillJob?.cancel(); update { it.copy(backfill = null) }; return }
        backfillJob = viewModelScope.launch {
            val scoredRuns = HashSet<String>(); var total = 0; var mpasTars = 0; var ended: String? = null
            try {
                val now = System.currentTimeMillis() / 1000
                update { it.copy(backfill = "Finding the earlier runs…") }
                AppContainer.work.show("compare-backfill", "Compare", "Finding the earlier runs…") { backfill() }          // (the standard progress line on every page)
                // a date range ([days] back, from SPC's first run of the archive at the earliest) is every run in it, probed by the scoring itself (a run the store lacks fails fast and is tried again next time);
                // without one, the 8 newest runs the store has
                val cycles = if (days <= 0) repo.findCycles(now, wanted = 8) else {
                    val floor = cycleStart(Cycle(2026, 4, 1, 12))
                    val list = ArrayList<Cycle>()
                    var c = simplemodelview.civilFromEpoch(now).let { Cycle.latestAtOrBefore(it[0], it[1], it[2], it[3]) }
                    while (cycleStart(c) >= maxOf(floor, now - days * 86400L)) { if (!twiceDaily || c.hour % 12 == 0) list += c; c = c.previous() }
                    list
                }
                // the first four hours always; the first day (every third hour: a third of a day's data) only off a metered connection
                val windows = if (only != null) listOf(only) else simplemodelview.CompareWindow.values().filter { it == simplemodelview.CompareWindow.Early || !AppContainer.isMetered() || AppContainer.prefs.getBoolean("compare_day_any_network", false) }          // (the preference is for a test, and for anyone on an unlimited plan that Android calls metered)
                // by run, oldest first: a run's REFS members for each window, then the MPAS tars of that run, before the next run (a stopped backfill leaves matched lines)
                val mpasOn = AppContainer.prefs.getBoolean("mpas_record", false)
                val mpasCycles = if (mpasOn) simplemodelview.NsslMpas.lastRuns(now, if (days > 0) days * 2 else AppContainer.prefs.getInt("mpas_runs", 4)).filter { days <= 0 || cycleStart(it) >= now - days * 86400L } else emptyList()
                fun due(cycle: Cycle, window: simplemodelview.CompareWindow): Boolean {
                    val lastHour = window.hours?.last() ?: simplemodelview.EARLY_HOURS
                    return cycle.label !in recordOf(window).map { it.run }.toSet() && cycleStart(cycle) + lastHour * 3600L + 300 < now
                }
                val order = (cycles + mpasCycles).distinctBy { it.label }.sortedBy { cycleStart(it) }
                val refsLabels = cycles.map { it.label }.toSet()
                total = order.count { c -> windows.any { w -> (c.label in refsLabels && due(c, w)) || c in mpasCycles } }
                var position = 0
                for (cycle in order) {
                    if (windows.none { w -> (cycle.label in refsLabels && due(cycle, w)) || cycle in mpasCycles }) continue
                    position++
                    if (!roomForWork { text -> update { it.copy(backfill = text) }; AppContainer.work.update("compare-backfill", text) }) { ended = "Stopped: the phone is short of memory (other pages are holding it); press again later"; break }
                    for (window in windows) {
                        val span = window.hours?.size ?: simplemodelview.EARLY_HOURS
                        if (cycle.label in refsLabels && due(cycle, window)) {
                            val label = "%02dZ %s (run %d of %d)".format(cycle.hour, cycle.label.substringBefore(' '), position, total)
                            val before = recordOf(window).size
                            try { scoreEarlierRun(cycle, window) { h ->
                                update { it.copy(backfill = "${window.title} $label: hour $h of $span") }
                                AppContainer.work.update("compare-backfill", "${window.title}: scoring run $position of $total · hour $h of $span", total = total * span, done = (position - 1) * span + h)
                            } }
                            catch (e: CancellationException) { throw e } catch (_: Exception) { }
                            catch (_: OutOfMemoryError) { update { it.copy(error = "Scoring the earlier runs stopped: the phone ran short of memory.") }; ended = "Stopped: the phone ran short of memory"; break }
                            if (recordOf(window).size > before) scoredRuns += cycle.label
                        }
                        if (cycle in mpasCycles) {
                            try { mpasTars += scoreMpasRun(cycle, now, window) { text -> update { it.copy(backfill = text) }; AppContainer.work.update("compare-backfill", text) } }
                            catch (_: OutOfMemoryError) { ended = "Stopped: the phone ran short of memory"; break }
                        }
                    }
                    if (ended != null) break
                }
                if (ended == null) ended = "Scored ${scoredRuns.size} of $total earlier runs" + (if (mpasTars > 0) " and $mpasTars MPAS tars" else "") + (if (windows.size < simplemodelview.CompareWindow.values().size) " (0-24 h left out: metered connection)" else "")
            } catch (e: CancellationException) { AppContainer.work.clear("compare-backfill"); throw e
            } finally {
                update { it.copy(backfill = null) }
                ended?.let { AppContainer.work.finish("compare-backfill", it) }
            }
        }
    }

    /** Waits (up to a minute) until at least 150 MB of the app's heap is free, asking for a collection meanwhile; false when it never is (the MRMS page and the tar reads each hold tens of MB). */
    private suspend fun roomForWork(say: (String) -> Unit): Boolean {
        repeat(12) {
            val rt = Runtime.getRuntime()
            if (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()) > (150L shl 20)) return true
            System.gc()
            say("Waiting for memory\u2026")
            kotlinx.coroutines.delay(5000)
        }
        return false
    }

    /** Drops the runs scored before placement and bias were kept (both windows), so "Score the earlier runs" does them again; returns how many lines went. */
    fun clearOldScores(): Int {
        var gone = 0
        for (w in simplemodelview.CompareWindow.values()) {
            val all = recordOf(w)
            val kept = simplemodelview.CompareRecord.withoutOld(all)
            if (kept.size != all.size) { gone += all.size - kept.size; keepRecord(w, kept) }
        }
        return gone
    }

    private fun recordOf(window: simplemodelview.CompareWindow) = if (window == simplemodelview.CompareWindow.Day) _state.value.recordDay else _state.value.record

    private fun keepRecord(window: simplemodelview.CompareWindow, record: List<simplemodelview.RunRecord>) {
        AppContainer.prefs.edit { putString(RECORD_KEY + window.keySuffix, simplemodelview.CompareRecord.format(record)) }
        update { if (window == simplemodelview.CompareWindow.Day) it.copy(recordDay = record) else it.copy(record = record) }
    }

    /**
     * NSSL's MPAS runs (00Z and 12Z, posted about 15 hours late) scored against the radar like the REFS members: each tar's hours of [window] (those the REFS line of the run holds, else the
     * window's), added to the run's line in the record as MPAS-RN / MPAS-HT2. Returns how many tars were scored. A tar not posted yet, or already in the record, is left alone.
     */
    private suspend fun scoreMpasRun(cycle: Cycle, now: Long, window: simplemodelview.CompareWindow, say: (String) -> Unit): Int {
        var done = 0
        for (model in simplemodelview.MpasModel.values()) {
            if (simplemodelview.NsslMpas.usuallyPostedBy(model, cycle) > now) continue
            val line = recordOf(window).firstOrNull { it.run == cycle.label }
            if (line?.scores?.any { it.first == model.title } == true) continue
            say("NSSL ${model.title} ${cycle.label}: looking in the tar…")
            val hours = line?.hours ?: window.hours ?: (1..simplemodelview.EARLY_HOURS).toList()
            val ok = try { scoreMpasRun(cycle, model, window, hours, say) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            if (ok) done++
        }
        return done
    }

    private suspend fun scoreMpasRun(cycle: Cycle, model: simplemodelview.MpasModel, window: simplemodelview.CompareWindow, hours: List<Int>, say: (String) -> Unit): Boolean {
        val start = cycleStart(cycle)
        val radarFiles = mrms.listFilesSince(radar, start - 600, start + (hours.maxOrNull() ?: 0) * 3600L + 3600)
        val newest = radarFiles.lastOrNull()?.validTime ?: return false
        val scores = ArrayList<MatchScore>()
        for (h in hours) {
            val valid = start + h * 3600L
            if (valid > newest + 300) return false
            say("NSSL ${model.title} ${cycle.label}: hour $h")
            val values = AppContainer.mpas.compositeReflectivity(model, cycle, h) { n -> if (n % 10 == 0) say("NSSL ${model.title} ${cycle.label}: indexing the tar ($n)") } ?: return false
            val obs = radarOnRefs(nearestFile(radarFiles, valid, 360) ?: return false)
            scores += withContext(Dispatchers.Default) { CompareScore.score(values, obs, columns, rows, null) }
        }
        val rank = MemberRank(model.title, 0, scores)
        val headline = rank.headline
        if (headline.isNaN()) return false
        keepRecord(window, simplemodelview.CompareRecord.withScores(recordOf(window), cycle.label, hours, listOf(model.title to headline), mapOf(model.title to simplemodelview.MemberDetail.of(rank))))
        return true
    }

    /** One earlier run's comparison over [window], kept in its record (nothing when it lacks those hours or the radar for them). */
    private suspend fun scoreEarlierRun(cycle: Cycle, window: simplemodelview.CompareWindow, progress: (Int) -> Unit) {
        val s = repo.open(cycle)
        val p = s.products.firstOrNull { it.id == "cref" } ?: return
        val times = repo.validTimes(s, p)
        val start = cycleStart(cycle)
        val span = window.hours?.last() ?: simplemodelview.EARLY_HOURS
        val radarFiles = mrms.listFilesSince(radar, start - 600, start + (span + 1) * 3600L)
        val steps = windowTimeIndices(window, start, times, radarFiles.lastOrNull()?.validTime ?: return)
        if (steps.size < (window.hours?.size ?: simplemodelview.EARLY_HOURS)) return
        val members = repo.members(s)
        val scores = Array(members.size) { arrayOfNulls<MatchScore>(steps.size) }
        val gate = Semaphore(1)          // (one member in memory at a time: each score holds about 30 MB, and this runs while other pages are open, so speed matters less)
        for ((k, step) in steps.withIndex()) {
            progress(k + 1)
            val obs = radarOnRefs(nearestFile(radarFiles, times[step], 360) ?: return)
            coroutineScope {
                members.indices.map { m ->
                    async(Dispatchers.Default) {
                        gate.withPermit {
                            val values = try { repo.readFrameTimed(s, p, step, m).takeIf { it.fileTime != null }?.values } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                            scores[m][k] = if (values != null) CompareScore.score(values, obs, columns, rows, null) else CompareScore.missing()
                        }
                    }
                }.awaitAll()
            }
        }
        val ranked = rankMembers(members.indices.map { m -> MemberRank(members[m], m, scores[m].toList()) }).filter { !it.headline.isNaN() }
        if (ranked.isEmpty()) return
        val hours = steps.map { ((times[it] - start) / 3600).toInt() }
        keepRecord(window, simplemodelview.CompareRecord.add(recordOf(window), simplemodelview.RunRecord(cycle.label, hours, ranked.map { it.name to it.headline }, ranked.associate { it.name to simplemodelview.MemberDetail.of(it) })))
    }

    fun pickTime(index: Int) {
        if (index !in timeSteps.indices || index == _state.value.timeIndex) return
        update { it.copy(timeIndex = index) }
        redraw()
    }

    fun pickMember(member: Int) {
        autoMember = false
        update { it.copy(member = member) }
        redraw()
    }

    /**
     * The comparison as one picture on white: every pane drawn for the same area (the part of the map on screen, or all of it), the run, member and times, one color
     * key and the scores of the members shown. The panes are drawn again at a size that suits the area, not copied from the screen.
     */
    suspend fun buildShareFile(wholeMap: Boolean = false, withScores: Boolean = true): File? = withContext(Dispatchers.Default) {
        val st = _state.value
        val p = product ?: return@withContext null
        val step = timeSteps.getOrNull(st.timeIndex) ?: return@withContext null
        val obs = radarAt(step)
        val gm = gridMembers(st)
        val grid = st.mode == CompareMode.Grid
        val difference = st.mode == CompareMode.Difference || (grid && st.gridDiff)
        val n = when (st.mode) { CompareMode.Side -> 2; CompareMode.Overlay, CompareMode.Outlines, CompareMode.Difference -> 1; CompareMode.Grid -> gm.size + (if (st.gridDiff) 0 else 1) }
        // the area: what is on screen (a zoomed-in part), else the whole map
        val vp = viewportF
        val whole = wholeMap || (vp[2] - vp[0]) * (vp[3] - vp[1]) > 0.97f
        val areaAspect = if (whole) columns.toFloat() / rows else (vp[2] - vp[0]) * columns / ((vp[3] - vp[1]) * rows)
        val ncols = when { n <= 1 -> 1; n == 2 -> if (areaAspect >= 1.25f) 1 else 2; n <= 4 -> 2; n <= 9 -> 3; else -> 4 }
        val tileW = 3600 / ncols
        val v = if (whole) View.CONUS.decimated(kotlin.math.ceil(columns.toDouble() / tileW).toInt().coerceAtLeast(1)) else {
            val col0 = kotlin.math.floor(vp[0] * columns).toInt().coerceIn(0, columns - 2)
            val row0 = kotlin.math.floor((1f - vp[3]) * rows).toInt().coerceIn(0, rows - 2)           // the picture's top is north
            val cols = (kotlin.math.ceil(vp[2] * columns).toInt() - col0).coerceIn(2, columns - col0)
            val rws = (kotlin.math.ceil((1f - vp[1]) * rows).toInt() - row0).coerceIn(2, rows - row0)
            View("Export", col0, row0, cols, rws, (tileW / cols).coerceIn(1, 8), 1)
        }
        fun draw(prod: Product, style: Style, values: FloatArray, cover: FloatArray? = null) = renderer.render(prod, style, values, emptyList(), v, dark = false, background = 0xFFFFFFFF.toInt(), gpu = true)
            .let { if (cover == null) it else shadeNoCoverage(it, cover, prod, v) }
        fun rank(m: Int): Pair<Int, Double?> { val at = st.ranks.indexOfFirst { it.index == m }; return at to st.ranks.getOrNull(at)?.headline?.takeIf { !it.isNaN() } }
        val notes = (gm + st.member).distinct().associateWith { hourlyLabel(step, it) }
        fun rankLabel(m: Int): String { val (at, score) = rank(m); return (if (score != null) "${at + 1}. " else "") + (notes[m] ?: memberTitle(st.members.getOrNull(m))) + (if (score != null) "  %.2f".format(score) else "") }
        val panes = ArrayList<Pair<String, Bitmap?>>()
        when (st.mode) {
            CompareMode.Side -> {
                panes += "Radar (MRMS)" to obs?.let { draw(p, p.style, it, cover = it) }
                panes += rankLabel(st.member) to modelAt(step, st.member)?.let { draw(p, p.style, it, cover = obs) }
            }
            CompareMode.Overlay -> {
                val out = draw(p, p.style, modelAt(step, st.member) ?: FloatArray(columns * rows) { Float.NaN }).copy(Bitmap.Config.ARGB_8888, true)
                if (obs != null) {
                    // the radar over the model, on white where there is no echo: drawn on its own transparent layer so only its echoes go over
                    val layer = renderer.render(p, p.style, obs, emptyList(), v, dark = false, background = 0x00FFFFFF, gpu = true)
                    Canvas(out).drawBitmap(layer, 0f, 0f, Paint().apply { alpha = (st.opacity * 255).toInt() })
                    shadeNoCoverage(out, obs, p, v)
                }
                panes += "${memberTitle(st.members.getOrNull(st.member))} under, radar over (${(st.opacity * 100).toInt()} %)" to out
            }
            CompareMode.Outlines -> panes += "40 dBZ: radar solid, ${memberTitle(st.members.getOrNull(st.member))} dashed" to obs?.let { o -> modelAt(step, st.member)?.let { m -> outlinesPicture(p, o, m, v, false, "share|$step|${st.member}", 0xFFFFFFFF.toInt()) } }
            CompareMode.Difference -> panes += "${memberTitle(st.members.getOrNull(st.member))} minus radar" to obs?.let { o -> modelAt(step, st.member)?.let { draw(diffProduct(p), differenceStyle, CompareScore.difference(it, o), cover = o) } }
            CompareMode.Grid -> {
                if (!st.gridDiff) panes += "Radar (MRMS)" to obs?.let { draw(p, p.style, it, cover = it) }
                for (m in gm) panes += (if (st.gridDiff) "${rankLabel(m)}  minus radar" else rankLabel(m)) to
                    (if (st.gridDiff) obs?.let { o -> modelAt(step, m)?.let { draw(diffProduct(p), differenceStyle, CompareScore.difference(it, o), cover = o) } } else modelAt(step, m)?.let { draw(p, p.style, it, cover = obs) })
            }
        }
        val tw = v.pixelWidth; val th = v.pixelHeight
        val gap = maxOf(6, tw / 120)
        val nrows = (panes.size + ncols - 1) / ncols
        val sheet = createBitmap(ncols * tw + (ncols - 1) * gap, nrows * th + (nrows - 1) * gap)
        val c = Canvas(sheet)
        c.drawColor(Color.WHITE)
        val labelSize = maxOf(16f, tw / 34f)
        val ink = Paint().apply { isAntiAlias = true; textSize = labelSize; color = Color.WHITE; isFakeBoldText = true }
        val box = Paint().apply { color = 0xAA000000.toInt() }
        for ((i, pr) in panes.withIndex()) {
            val x = (i % ncols) * (tw + gap).toFloat(); val y = (i / ncols) * (th + gap).toFloat()
            pr.second?.let { c.drawBitmap(it, x, y, null) }
            val w = ink.measureText(pr.first)
            c.drawRect(x + labelSize * 0.4f, y + labelSize * 0.4f, x + labelSize * 0.4f + w + labelSize * 0.6f, y + labelSize * 2.0f, box)
            c.drawText(pr.first, x + labelSize * 0.7f, y + labelSize * 1.5f, ink)
        }
        val mode = when (st.mode) { CompareMode.Side -> "side by side"; CompareMode.Overlay -> "overlay"; CompareMode.Outlines -> "40 dBZ outlines"; CompareMode.Difference -> "difference"; CompareMode.Grid -> if (st.gridDiff) "differences, ${gm.size} members" else "radar and ${gm.size} members" }
        val legendStyle = if (difference) differenceStyle else p.style
        val header = buildString {
            st.run?.let { append("REFS ${it.label}") }
            st.times.getOrNull(st.timeIndex)?.let { append("   f%02d valid %s".format(st.hours.getOrElse(st.timeIndex) { 0 }, simplemodelview.formatStamp(it))) }
            st.obsTime?.let { append("   radar ${simplemodelview.formatStamp(it)}") }
            append(if (whole) "   whole map" else "   the area on screen")
            append("   " + simplemodelview.ExportCaption.credit(listOf(simplemodelview.ExportCaption.MRMS, simplemodelview.ExportCaption.SPC)))
        }
        val framed = renderer.shareImage(sheet, p.copy(title = "Radar vs REFS reflectivity, $mode", style = legendStyle), legendStyle, header, emptyList())
        // the scores of the members shown (the best six when one is)
        val scored = if (!withScores) emptyList() else if (grid) gm.mapNotNull { m -> st.ranks.firstOrNull { it.index == m } } else st.ranks.take(6)
        // the table is the same size whatever the layout (a picture of three columns is wide, the table need not be): a fixed text size, the names in a column as wide as the longest, then a fixed width for each score
        val textSize = 30f
        val x = maxOf(12f, framed.width / 90f)
        val bold = Paint().apply { isAntiAlias = true; color = Color.BLACK; this.textSize = textSize; isFakeBoldText = true }
        val plain = Paint().apply { isAntiAlias = true; color = Color.BLACK; this.textSize = textSize }
        val hoursText = st.scoredHours.joinToString("/") { "f%02d".format(it) }
        val nameWidth = maxOf(bold.measureText("Initial-condition match"), scored.map { r -> plain.measureText("${st.ranks.indexOf(r) + 1}. ${r.name}") }.maxOrNull() ?: 0f) + textSize * 1.2f
        val cell = textSize * 2.6f
        // the notes go under the table in small print
        val noteSize = textSize * 0.62f
        val note = Paint().apply { isAntiAlias = true; color = 0xFF555555.toInt(); this.textSize = noteSize }
        val tableWidth = nameWidth + st.scoredHours.size * cell + textSize * 0.4f + bold.measureText("mean")
        // the notes are broken to the table's width, not run on past it
        fun wrap(text: String): List<String> {
            val lines = ArrayList<String>(); var line = ""
            for (word in text.split(' ')) {
                val tryLine = if (line.isEmpty()) word else "$line $word"
                if (line.isNotEmpty() && note.measureText(tryLine) > tableWidth) { lines += line; line = word } else line = tryLine
            }
            if (line.isNotEmpty()) lines += line
            return lines
        }
        val noteLines = wrap("Neighborhood score (fractions skill score): the share of echo agreeing with the radar within 30 km at 10, 20, 30, 35 and 45 dBZ, weighted 1:1:1:2:1; 1 is a perfect match. " +
            "Columns: $hoursText, then the mean, which sets the order; a missing frame counts as 0. Scored over ${if (st.inView) "the area on screen" else "the whole map"}.")
        val footer = if (scored.isEmpty()) 0 else (textSize * (1.4f + 1.15f * scored.size + 0.5f) + noteSize * (noteLines.size * 1.25f + 0.8f)).toInt()      // (as the lines are stepped below, and room under the last)
        val out = createBitmap(framed.width, framed.height + footer)
        val oc = Canvas(out)
        oc.drawColor(Color.WHITE)
        oc.drawBitmap(framed, 0f, 0f, null)
        if (scored.isNotEmpty()) {
            var y = framed.height + textSize * 1.4f
            oc.drawText("Initial-condition match", x, y, bold)
            for ((i, h) in st.scoredHours.withIndex()) oc.drawText("f%02d".format(h), x + nameWidth + i * cell, y, bold)
            oc.drawText("mean", x + nameWidth + st.scoredHours.size * cell + textSize * 0.4f, y, bold)
            for (r in scored) {
                y += textSize * 1.15f
                fun f(d: Double?) = if (d == null || d.isNaN()) "-" else "%.2f".format(d)
                oc.drawText("${st.ranks.indexOf(r) + 1}. ${r.name}", x, y, plain)
                for ((i, sc) in r.scores.withIndex()) oc.drawText(if (sc?.missing == true) "0 ✕" else f(sc?.combined), x + nameWidth + i * cell, y, plain)
                oc.drawText(f(r.headline), x + nameWidth + r.scores.size * cell + textSize * 0.4f, y, bold)
            }
            y += textSize * 0.5f
            for (line in noteLines) { y += noteSize * 1.25f; oc.drawText(line, x, y, note) }
        }
        val dir = File(getApplication<Application>().cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val name = "compare_${st.run?.label?.filter { it.isLetterOrDigit() } ?: "run"}_${mode.filter { it.isLetterOrDigit() || it == ' ' }.replace(' ', '_')}.png"
        File(dir, name).also { f -> f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    fun setMode(mode: CompareMode) {
        if (_state.value.mode == mode) return
        update { it.copy(mode = mode) }
        if (store != null) redraw()
    }
    fun setGridCount(count: Int) { update { it.copy(gridCount = count) }; if (store != null) redraw() }
    fun setGridDiff(on: Boolean) { update { it.copy(gridDiff = on) }; if (store != null) redraw() }
    fun setOpacity(opacity: Float) = update { it.copy(opacity = opacity.coerceIn(0f, 1f)) }

    /** The color bar's range or colors changed: the same picture drawn again. */
    fun colorsChanged() { if (store != null) redraw() }

    fun setDark(isDark: Boolean) {
        if (dark == isDark) return
        dark = isDark
        if (store != null) redraw()
    }

    private fun redraw() {
        showJob?.cancel()
        showJob = viewModelScope.launch {
            try { showCurrent() } catch (e: CancellationException) { throw e } catch (e: Exception) { update { it.copy(busy = false, status = null, error = e.message) } }
        }
    }
}
