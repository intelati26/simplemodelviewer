package io.github.intelati26.simplemodelview

import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import simplemodelview.AlertKind
import simplemodelview.AlertShape
import simplemodelview.Core
import simplemodelview.OutlookChoice
import simplemodelview.OutlookData
import simplemodelview.OutlookType
import simplemodelview.outlookArchiveFor
import simplemodelview.outlookCandidates
import simplemodelview.outlookChoiceFor
import simplemodelview.convectiveDayStart
import simplemodelview.OutlookRepository
import simplemodelview.View
import simplemodelview.outlookAt
import simplemodelview.outlookReadout
import androidx.core.content.edit

/** An outlook file that was read: its areas and when it was read (epoch seconds). */
class LoadedOutlook(val data: OutlookData, val asOf: Long)

/**
 * The SPC outlooks drawn over the maps: which kind of map the user chose ([type], null = off), and every outlook file read so far (one per day and kind, by
 * [OutlookChoice.id]). A page does not pick a day: each frame is drawn with the outlook that covers its own valid time, so the polygons change as a loop plays.
 */
data class OutlookState(
    val type: OutlookType? = null,
    val loaded: Map<String, LoadedOutlook> = emptyMap(),
    val notes: Map<String, String> = emptyMap(),     // why a file could not be read (by id)
    val reading: Set<String> = emptySet(),
    val version: Int = 0,                            // counts the changes that alter a picture
) {
    /** The start time written in [choice]'s file, when it has been read. */
    fun validOf(choice: OutlookChoice): Long? = loaded[choice.id]?.data?.valid

    /**
     * The outlook for a frame at [valid] out of SPC's current files; a time before the files' first day (early morning, once the new set is out) has the day before's,
     * from the archive as it stood at [asOf]. The map and the layer lines both ask here, so they name the same one.
     */
    fun current(type: OutlookType, valid: Long, now: Long, asOf: Long = valid): OutlookChoice? =
        outlookChoiceFor(type, valid, now, ::validOf) ?: if (valid < convectiveDayStart(now) + 86400L) outlookArchiveFor(type, valid, asOf) else null
}

/**
 * Holds the chosen kind of SPC outlook for the whole process, so the REFS, MRMS and NBM pages draw the same one (the choice is saved). Files are read when a
 * frame needs them ([want] / [wantAll]) and again when older than 15 minutes as a page comes back to the screen; SPC issues a few times a day.
 */
class OutlookModel(private val repo: OutlookRepository, private val prefs: SharedPreferences) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(OutlookState(type = OutlookType.entries.firstOrNull { it.name == prefs.getString("outlook_type", null) }))
    val state: StateFlow<OutlookState> = _state
    private val lock = Any()

    private fun now() = System.currentTimeMillis() / 1000

    private inline fun change(f: (OutlookState) -> OutlookState) = synchronized(lock) { _state.value = f(_state.value) }

    /** Draws [type] (null: no outlook). */
    fun setType(type: OutlookType?) {
        prefs.edit { putString("outlook_type", type?.name) }
        change { OutlookState(type = type, version = it.version + 1) }
    }

    /** The outlook for a frame valid at [valid] (null: now), or null when none is chosen or none covers the time. */
    fun choiceFor(valid: Long?, asOf: Long? = null): OutlookChoice? {
        val type = _state.value.type ?: return null
        val at = now()
        val v = valid ?: at
        // [asOf] is the start of the model run the frame belongs to (the outlook as it stood when the run was made); without it the frame's own time is the one
        val anchor = asOf ?: v
        val current = anchor > at - (if (asOf == null) 3600L else 8 * 3600L)       // a recent time or run: SPC's current files; an older one: the archive's outlook of that time
        // (the files of the CPC and the machine-learning probabilities are not in the archive: the current ones serve a run that is older than the window, for a time still ahead)
        // (a time before the files' first day, such as early morning after the new set is out, comes from the archive)
        if (current) return _state.value.current(type, v, at, anchor)
        return outlookArchiveFor(type, v, anchor)
            ?: if (type == OutlookType.CpcTemp || type == OutlookType.CpcPrecip || type == OutlookType.MlSevere || type == OutlookType.MlThunder) outlookChoiceFor(type, v, at) else null
    }

    /** Makes sure the outlook for a frame valid at [valid] is read (or being read); the page redraws when it arrives. */
    fun want(valid: Long?, asOf: Long? = null) {
        for (choice in filesFor(valid, asOf)) load(choice)
    }

    /** The files to read for a frame: the one [choiceFor] picks, and for SPC's current ones its neighbor, whose dates may be the right ones. */
    private fun filesFor(valid: Long?, asOf: Long?): List<OutlookChoice> {
        val choice = choiceFor(valid, asOf)
        if (choice?.archive?.isNotEmpty() == true) return listOf(choice)
        val type = _state.value.type ?: return emptyList()
        val at = now()
        if ((asOf ?: valid ?: at) <= at - (if (asOf == null) 3600L else 8 * 3600L)) return listOfNotNull(choice)
        return (listOfNotNull(choice) + outlookCandidates(type, valid ?: at, at)).distinct()
    }

    /** The same for every time of a loop, so the polygons are ready when the loop reaches them. */
    fun wantAll(valids: Collection<Long>) {
        for (choice in valids.flatMap { filesFor(it, null) }.toSet()) load(choice)
    }

    /** [wantAll] for frames that each belong to a run: (valid time, run start). */
    fun wantAllAs(frames: Collection<Pair<Long, Long?>>) {
        for (choice in frames.flatMap { (valid, run) -> filesFor(valid, run) }.toSet()) load(choice)
    }

    private fun load(choice: OutlookChoice, force: Boolean = false) {
        val id = choice.id
        val st = _state.value
        if (id in st.reading) return
        // an archived outlook never changes: once read (or found missing) it is not asked for again
        if (choice.archive.isNotEmpty() && (id in st.loaded || id in st.notes)) return
        if (!force && st.loaded[id]?.let { now() - it.asOf < 15 * 60 } == true) return
        change { it.copy(reading = it.reading + id, notes = it.notes - id) }
        scope.launch { fetch(choice) }
    }

    private suspend fun fetch(choice: OutlookChoice) {
        val id = choice.id
        try {
            val data = repo.load(choice)
            change { cur ->
                if (cur.type == null) cur.copy(reading = cur.reading - id)
                else cur.copy(loaded = cur.loaded + (id to LoadedOutlook(data, now())), reading = cur.reading - id, version = cur.version + 1)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            change { cur -> cur.copy(reading = cur.reading - id, notes = cur.notes + (id to (e.message ?: "The outlook could not be read"))) }
        }
    }

    /** Reads the outlook for a frame valid at [valid] now and waits for it (an export needs every frame's outlook in hand); a failure is a note, not an exception. */
    suspend fun ensure(valid: Long?, asOf: Long? = null) {
        for (choice in filesFor(valid, asOf)) ensureFile(choice)
    }

    private suspend fun ensureFile(choice: OutlookChoice) {
        if (choice.archive.isNotEmpty() && (choice.id in _state.value.loaded || choice.id in _state.value.notes)) return
        if (_state.value.loaded[choice.id]?.let { now() - it.asOf < 15 * 60 } == true) return
        change { it.copy(reading = it.reading + choice.id, notes = it.notes - choice.id) }
        fetch(choice)
    }

    /** Read again everything loaded, whatever its age (a hard refresh from a page's Now). */
    fun refreshAll() {
        if (_state.value.type == null) return
        for (id in _state.value.loaded.keys) OutlookChoice.byId(id)?.let { load(it, force = true) }
    }

    /** A page came back to the screen: read again the files that are older than 15 minutes. */
    fun refreshIfStale() {
        val st = _state.value
        if (st.type == null) return
        for ((id, loaded) in st.loaded) if (now() - loaded.asOf >= 15 * 60) OutlookChoice.byId(id)?.let { load(it, force = true) }
    }

    /** What the outlook that covers [valid] says at a point, for the tap read-out; null when none is shown. */
    fun readoutAt(lat: Double, lon: Double, valid: Long?, asOf: Long? = null): String? {
        val choice = choiceFor(valid, asOf) ?: return null
        val loaded = _state.value.loaded[choice.id] ?: return null
        return outlookReadout(choice, outlookAt(loaded.data.shapes, lat, lon), simplemodelview.Coverage.of(choice.type, lat, lon))
    }
}

/**
 * The areas of the outlook that covers a frame valid at [valid] as outlines in the pixels of the picture of [view] (a window of its grid at `scale / step`
 * pixels per cell); lowest level first, so the higher ones lie on top. Empty until that outlook has been read.
 */
internal fun outlookDraws(core: Core, model: OutlookModel, view: View, valid: Long?, asOf: Long? = null): List<AlertDraw> {
    val choice = model.choiceFor(valid, asOf) ?: return emptyList()
    val data = model.state.value.loaded[choice.id]?.data ?: return emptyList()
    return outlookDrawsOfData(core, data, view)
}

/** The areas of a loaded outlook as outlines in the pixels of the picture of [view] (see [outlookDraws]). */
internal fun outlookDrawsOfData(core: Core, data: OutlookData, view: View): List<AlertDraw> {
    val pixels = view.scale.toFloat() / view.step
    return data.shapes.flatMap { shape ->
        shape.polygons.map { polygon ->
            val rings = polygon.map { ring ->
                val out = FloatArray(ring.size)
                var i = 0
                while (i + 1 < ring.size) {
                    val g = core.latLonToGrid(view.grid, ring[i], ring[i + 1])
                    out[i] = ((g[0] + 0.5 - view.col0) * pixels).toFloat()
                    out[i + 1] = ((view.row0 + view.rows - 0.5 - g[1]) * pixels).toFloat()
                    i += 2
                }
                out
            }
            // the winter storm severity areas: many small pieces, each shaded faintly inside its thin outline (a hole is cut out of the shade, as the areas are drawn: CPC bands and the machine-learning levels have holes where a lower level lies inside)
            if (shape.shaded) return@map AlertDraw(rings, shape.color, dashed = false, fill = true, shade = true, weight = 0.9f, holes = true)
            AlertDraw(rings, shape.color, dashed = shape.hatched, fill = shape.hatched, combined = true, hatch = if (shape.hatched) shape.intensity else 1, strong = shape.hatched, heavy = !shape.hatched)   // outlook areas are outlines, as RadarScope draws them
        }
    }
}

/** The blue of WPC's excessive rain areas drawn over another outlook. */
internal const val RAIN_OUTLINE = 0xFF1565C0.toInt()

/** WPC's excessive rain areas over another outlook: each in its own risk color as a solid line, with a dotted blue line along it. */
internal fun rainOutlines(core: Core, data: OutlookData, view: View): List<AlertDraw> {
    val base = outlookDrawsOfData(core, OutlookData(data.shapes.filter { !it.hatched && it.rank >= 1 }, data.issued, data.valid, data.expires, data.note), view)
    val wide = base.map { AlertDraw(it.rings, it.color, dashed = false, fill = false, weight = 2.4f) }       // (wider than the dots, so both lines show)
    return wide + base.map { AlertDraw(it.rings, RAIN_OUTLINE and 0xFFFFFF, dashed = true, fill = false, weight = 1.2f) }
}

/** The LightningCast overlay (the chance of lightning in the next hour, GOES-East): on or off, the last hour of 5-minute scans, and when they were read. */
data class LightningState(
    val enabled: Boolean = false,
    val frames: List<simplemodelview.LightningFrame> = emptyList(),
    val asOf: Long? = null,
    val note: String? = null,
    val busy: Boolean = false,
    /** The archive's scan times (null: not read yet) and its scans read so far, by start; [version] changes with each. */
    val archiveTimes: List<Long>? = null, val archived: Map<Long, simplemodelview.LightningFrame> = emptyMap(), val version: Int = 0,
    /** The last reading of the archive failed. */
    val archiveFailed: Boolean = false,
) {
    /** The scan to draw over a map of the time [at]: the feed's, or for a time before the feed's hour the archive's, once it has been read. */
    fun frameAt(at: Long?): simplemodelview.LightningFrame? = simplemodelview.lightningFrameAt(frames, at)
        ?: at?.let { t -> archiveTimes?.let { simplemodelview.LightningArchive.scanFor(it, t) }?.let { archived[it] } }

    /** Whether a map of the time [at] needs the archive: the feed has the last hour only. */
    fun isPast(at: Long, now: Long): Boolean = simplemodelview.lightningFrameAt(frames, at) == null && now - at > 90 * 60

    /** Why nothing is drawn over a map of [at], in words; null when it is drawn, or the feed itself is still being read. */
    fun missingAt(at: Long, now: Long): String? = when {
        !enabled || frameAt(at) != null || !isPast(at, now) -> null
        archiveFailed -> "LightningCast of this time could not be read."
        archiveTimes == null || simplemodelview.LightningArchive.scanFor(archiveTimes, at) != null -> "Reading LightningCast of this time\u2026"
        else -> "No LightningCast for this time."
    }
}

/**
 * Holds the LightningCast overlay for the whole process, so every page can draw it (the on / off choice is saved). CIMSS updates the placefile every few
 * minutes, so a page coming back to the screen (and the MRMS page, while it follows the radar) reads it again when it is over two minutes old.
 */
class LightningCastModel(private val repo: simplemodelview.LightningCastRepository, private val archive: simplemodelview.LightningArchiveRepository, private val prefs: SharedPreferences) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** The placefile link the user pasted; null until then (the layer cannot be on without it). */
    val url: String? get() = prefs.getString("lightningcast_url", null)?.takeIf { it.isNotBlank() }
    private val _state = MutableStateFlow(LightningState(enabled = prefs.getBoolean("lightningcast", false) && url != null))
    val state: StateFlow<LightningState> = _state
    private var job: Job? = null

    init { if (_state.value.enabled) refresh() }

    private fun now() = System.currentTimeMillis() / 1000

    /** Keeps the pasted [text] as the placefile link and switches the layer on; false (nothing kept) when it is not an https link. */
    fun setUrl(text: String): Boolean {
        val clean = simplemodelview.LightningCast.cleanUrl(text) ?: return false
        prefs.edit { putString("lightningcast_url", clean) }
        setEnabled(true)
        return true
    }

    fun setEnabled(on: Boolean) {
        if (on && url == null) return
        prefs.edit { putBoolean("lightningcast", on) }
        job?.cancel()
        _state.value = LightningState(enabled = on, busy = on)
        if (on) refresh()
    }

    fun refresh() {
        if (!_state.value.enabled) return
        job?.cancel()
        job = scope.launch {
            _state.value = _state.value.copy(busy = true, note = null)
            try {
                val frames = repo.load()
                if (_state.value.enabled) _state.value = _state.value.copy(frames = frames, asOf = now(), note = null, busy = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_state.value.enabled) _state.value = _state.value.copy(busy = false, note = e.message ?: "LightningCast could not be read")
            }
        }
    }

    fun refreshIfStale() {
        val st = _state.value
        if (st.enabled && !st.busy && (st.asOf == null || now() - st.asOf > 120)) refresh()
    }

    // ---- past dates ----
    private var archiveJob: Job? = null
    private val archiveLock = Mutex()
    @Volatile private var failedAt = 0L
    private var timesAt = 0L

    /** Reads the archive's scan for a map of [at] without holding up the picture; [LightningState.version] says when to draw again. */
    fun want(at: Long) {
        archiveJob?.cancel()
        // (a failure is not asked about again with every redraw)
        if (now() - failedAt > 30) archiveJob = scope.launch { ensure(at) }
    }

    /** Reads what is missing for [at] and returns when it is there (or cannot be had). */
    suspend fun ensure(at: Long) {
        if (!_state.value.enabled || !_state.value.isPast(at, now())) return
        try {
            archiveLock.withLock {
                val known = _state.value.archiveTimes
                if (known == null || at > known.last() && now() - timesAt > 300) {
                    val times = archive.times()
                    timesAt = now()
                    _state.update { it.copy(archiveTimes = times, archiveFailed = false) }
                }
                val start = _state.value.archiveTimes?.let { simplemodelview.LightningArchive.scanFor(it, at) }
                if (start != null && start !in _state.value.archived) {
                    val scan = archive.scan(start, _state.value.frames.flatMap { it.contours }.associate { it.percent to it.color })
                    _state.update { st -> if (!st.enabled) st else st.copy(archived = (if (st.archived.size >= 60) emptyMap() else st.archived) + (start to scan), version = st.version + 1, archiveFailed = false) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failedAt = now()
            _state.update { it.copy(archiveFailed = true) }
        }
    }
}

/** The ProbSevere overlay (MRMS storm objects with their chances of severe weather, from the placefile link the user pasted): on or off and the outlines. */
data class ProbSevereState(
    val enabled: Boolean = false,
    val shapes: List<simplemodelview.PlaceShape> = emptyList(),
    val asOf: Long? = null,
    val note: String? = null,
    /** The last reading failed: [note] says why (else it is only a remark). */
    val failed: Boolean = false,
    val busy: Boolean = false,
)

/** Holds the ProbSevere overlay for the process (the MRMS page draws it; the on / off choice and the link are saved), read again when over two minutes old. */
class ProbSevereModel(private val repo: simplemodelview.ProbSevereRepository, private val prefs: SharedPreferences) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val url: String? get() = prefs.getString("probsevere_url", null)?.takeIf { it.isNotBlank() }
    private val _state = MutableStateFlow(ProbSevereState(enabled = prefs.getBoolean("probsevere", false) && url != null))
    val state: StateFlow<ProbSevereState> = _state
    private var job: Job? = null

    init { if (_state.value.enabled) refresh() }

    private fun now() = System.currentTimeMillis() / 1000

    fun setUrl(text: String): Boolean {
        val clean = simplemodelview.LightningCast.cleanUrl(text) ?: return false
        prefs.edit { putString("probsevere_url", clean) }
        // supplying the link turns the velocity check on at the default, unless a choice (also Off) was made before
        if (!prefs.contains("velocity_check")) AppContainer.stormMotion.setCheckAt(DEFAULT_CHECK)
        setEnabled(true)
        return true
    }

    fun setEnabled(on: Boolean) {
        if (on && url == null) return
        prefs.edit { putBoolean("probsevere", on) }
        job?.cancel()
        _state.value = ProbSevereState(enabled = on, busy = on)
        if (on) refresh()
    }

    fun refresh() {
        if (!_state.value.enabled) return
        job?.cancel()
        job = scope.launch {
            _state.value = _state.value.copy(busy = true, note = null)
            try {
                val shapes = repo.load()
                if (_state.value.enabled) _state.value = ProbSevereState(true, shapes, now(), note = if (shapes.isEmpty()) "No storm outlines in the placefile right now" else null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_state.value.enabled) _state.value = _state.value.copy(busy = false, failed = true, note = e.message ?: "ProbSevere could not be read")
            }
        }
    }

    fun refreshIfStale() {
        val st = _state.value
        if (st.enabled && !st.busy && (st.asOf == null || now() - st.asOf > 120)) refresh()
    }
}

/** Storm motion arrows (from NOAA's MRMS ProbSevere JSON): on or off; [version] changes when there is something new to draw. */
data class StormMotionState(val enabled: Boolean = false, val version: Int = 0, val asOf: Long? = null, val note: String? = null, val busy: Boolean = false,
    /** The last reading failed: [note] says why (else it is only a remark). */
    val failed: Boolean = false,
    /** "Check velocity": storms whose ProbSevere tornado chance is this % or more are outlined and listed with the closest working radar; 0 is off. */
    val checkAt: Int = 0) {
    /** Storms are read for the arrows or for the check. */
    val reading: Boolean get() = enabled || checkAt > 0
}

/** The ProbTor % the velocity check starts at once the ProbSevere link is supplied (the sample of 81 reports: ~3 in 4 had a flagged storm nearby, about 9 in 10 flags have no tornado). */
private const val DEFAULT_CHECK = 10

/** Holds the storm motion files for the process: one set of storms for each radar time looked at (the MRMS page draws them). */
class StormMotionModel(private val repo: simplemodelview.StormMotionRepository, private val prefs: SharedPreferences) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(StormMotionState(enabled = prefs.getBoolean("storm_motion", false), checkAt = prefs.getInt("velocity_check", if (prefs.getString("probsevere_url", null).isNullOrBlank()) 0 else DEFAULT_CHECK)))
    val state: StateFlow<StormMotionState> = _state
    private val lock = Mutex()
    private val files = simplemodelview.StormFileList(repo)
    private val sets = java.util.concurrent.ConcurrentHashMap<Long, List<simplemodelview.StormTrack>>()
    private var job: Job? = null

    private fun now() = System.currentTimeMillis() / 1000

    fun setEnabled(on: Boolean) {
        prefs.edit { putBoolean("storm_motion", on) }
        job?.cancel()
        _state.value = StormMotionState(enabled = on, version = _state.value.version + 1, checkAt = _state.value.checkAt)
    }

    /** The ProbTor % from which a storm is flagged for a look at its radar's velocity (0: off). */
    fun setCheckAt(percent: Int) {
        prefs.edit { putInt("velocity_check", percent) }
        job?.cancel()
        _state.value = StormMotionState(enabled = _state.value.enabled, version = _state.value.version + 1, checkAt = percent)
        if (percent > 0) AppContainer.radarSites.want()
    }

    /** The moving storms for a radar frame of [at] (their arrows), if they have been read and the arrows are on. */
    fun tracks(at: Long): List<simplemodelview.StormTrack> =
        if (!_state.value.enabled) emptyList() else storms(at).filter { it.moving }

    /** Every storm for a radar frame of [at], if they have been read. */
    fun storms(at: Long): List<simplemodelview.StormTrack> =
        if (!_state.value.reading) emptyList() else files.nearest(at)?.let { sets[it] }.orEmpty()

    /** Whether the storms for a radar frame of [at] have been looked for: read, or none posted near it. */
    fun read(at: Long): Boolean = files.nearest(at)?.let { sets.containsKey(it) } ?: files.looked(at)

    /** The storms of [at] at or over the check's ProbTor (empty when the check is off). */
    fun flagged(at: Long): List<simplemodelview.StormTrack> =
        _state.value.checkAt.takeIf { it > 0 }?.let { limit -> storms(at).filter { (it.probTor ?: 0) >= limit } }.orEmpty()

    /** Reads what is missing for [at] without holding up the picture; a change of [state] says when to draw again. */
    fun want(at: Long) {
        if (!_state.value.reading) return
        job?.cancel()
        job = scope.launch { ensure(at) }
    }

    /** Reads what is missing for [at] and returns when it is there (or cannot be had). */
    suspend fun ensure(at: Long) {
        if (!_state.value.reading) return
        if (_state.value.checkAt > 0) AppContainer.radarSites.want()
        try {
            lock.withLock {
                val time = files.find(at, now())
                if (time == null) { _state.value = _state.value.copy(busy = false, failed = false, note = "No storm motion is posted for this time"); return }
                if (sets[time] == null) {
                    _state.value = _state.value.copy(busy = true)
                    val storms = repo.load(files.name(time))
                    if (sets.size >= 40) sets.clear()
                    sets[time] = storms
                    if (_state.value.reading) _state.value = _state.value.copy(version = _state.value.version + 1, asOf = time, busy = false, failed = false,
                        note = if (storms.none { it.moving } && _state.value.enabled) "No moving storms at this time" else null)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (_state.value.reading) _state.value = _state.value.copy(busy = false, failed = true, note = e.message ?: "Storm motion could not be read")
        }
    }
}

/** The arrow of one storm in picture pixels: from its middle an hour ahead, with a mark every quarter hour ([tick] is half a mark's length). */
private fun stormLines(points: List<DoubleArray>, widest: Float, stroke: Float, shortest: Float = 12f): StormArrow? {
    val shaft = FloatArray(points.size * 2) { i -> points[i / 2][i % 2].toFloat() }
    val dx = shaft[shaft.size - 2] - shaft[0]; val dy = shaft[shaft.size - 1] - shaft[1]
    val length = kotlin.math.hypot(dx, dy)
    if (length < shortest) return null
    // small marks on a short arrow (a wide view) so that they stay apart, but always reaching past the sides of the line, or they would not show
    val tick = maxOf(stroke * 0.95f, minOf(widest, length / 12f))
    val mark = stroke * 1.7f                 // half a quarter-hour mark: well past the sides of the line, like the arm of a small cross
    val ux = dx / length; val uy = dy / length
    val lines = arrayListOf(shaft)
    val marks = ArrayList<FloatArray>()
    for (i in 1 until points.size - 1) {
        val x = shaft[2 * i]; val y = shaft[2 * i + 1]
        marks += floatArrayOf(x - uy * mark, y + ux * mark, x, y, x + uy * mark, y - ux * mark)
    }
    val x = shaft[shaft.size - 2]; val y = shaft[shaft.size - 1]
    val back = tick * 2.4f
    lines += floatArrayOf(x - ux * back - uy * tick * 1.3f, y - uy * back + ux * tick * 1.3f, x, y, x - ux * back + uy * tick * 1.3f, y - uy * back - ux * tick * 1.3f)
    return StormArrow(lines, marks)
}

/** An arrow's thick part (shaft and head) and its thin quarter-hour marks. */
private class StormArrow(val body: List<FloatArray>, val marks: List<FloatArray>)

/** White, as other weather programs draw storm tracks; the thin dark edge [MapRenderer.drawAlerts] gives a heavy stroke keeps it clear of the light map. */
private const val STORM_COLOR = 0xFFFFFF

/** How wide the arrows are drawn on a picture of [width] pixels (an open, weighted stroke of [MapRenderer.drawAlerts]). */
private fun stormStroke(width: Float) = maxOf(2f, width / 600f) * 0.75f * LIGHTNING_WEIGHT

/** White: the arrows as wide as LightningCast's contours, the marks across them thinner, so that they read as small cross points. */
private fun stormStrokes(arrows: List<StormArrow>): List<AlertDraw> = if (arrows.isEmpty()) emptyList() else listOf(
    AlertDraw(arrows.flatMap { it.marks }, STORM_COLOR, dashed = false, fill = false, open = true, weight = STORM_MARK_WEIGHT),
    AlertDraw(arrows.flatMap { it.body }, STORM_COLOR, dashed = false, fill = false, open = true, weight = LIGHTNING_WEIGHT),
)

private const val STORM_MARK_WEIGHT = 1.3f

/** Cyan, heavy: the storms whose ProbTor reached the check's limit (look at their radar's velocity). Not pink, which is a tornado emergency's ([simplemodelview.WarningLook.PINK]). */
private const val VELOCITY_CHECK_COLOR = 0x00FFFF

private fun velocityCheckStrokes(rings: List<FloatArray>): List<AlertDraw> =
    if (rings.isEmpty()) emptyList() else listOf(AlertDraw(rings, VELOCITY_CHECK_COLOR, dashed = false, fill = false, open = false, weight = LIGHTNING_WEIGHT * 1.4f))

/**
 * The WSR-88Ds and which are scanning now (the NWS API's radar stations list), for the closest working radar of a flagged storm. Read when the check is on, again
 * after ten minutes; [version] changes when there is a new list.
 */
class RadarSitesModel(private val http: simplemodelview.Http) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version
    @Volatile var sites: List<simplemodelview.RadarSite> = emptyList(); private set
    @Volatile private var readAt = 0L
    private var job: Job? = null

    fun want() {
        val now = System.currentTimeMillis() / 1000
        if (now - readAt < 600 || job?.isActive == true) return
        job = scope.launch {
            try {
                val r = http.get(simplemodelview.RadarSite.URL)
                if (r.status == 200) {
                    val list = simplemodelview.parseRadarSites(r.body.decodeToString())
                    if (list.isNotEmpty()) { sites = list; readAt = System.currentTimeMillis() / 1000; _version.value += 1 }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }
}

private val STORM_MARKS = 0..simplemodelview.STORM_MINUTES step simplemodelview.STORM_TICK_MINUTES

/** The storm motion arrows for a radar frame of [at] on the picture of [view]. */
internal fun stormDraws(core: Core, model: StormMotionModel, view: View, at: Long): List<AlertDraw> {
    val pixels = view.scale.toFloat() / view.step
    val tick = maxOf(3f, view.cols * pixels / 90f)
    val flags = model.flagged(at).map { storm ->
        val o = storm.outline
        val ring = FloatArray(o.size)
        var i = 0
        while (i + 1 < o.size) {
            val g = core.latLonToGrid(view.grid, o[i], o[i + 1])
            ring[i] = ((g[0] + 0.5 - view.col0) * pixels).toFloat(); ring[i + 1] = ((view.row0 + view.rows - 0.5 - g[1]) * pixels).toFloat()
            i += 2
        }
        ring
    }
    return velocityCheckStrokes(flags) + stormStrokes(model.tracks(at).mapNotNull { storm ->
        stormLines(STORM_MARKS.map { minutes ->
            val ll = storm.after(minutes)
            val g = core.latLonToGrid(view.grid, ll[0], ll[1])
            doubleArrayOf((g[0] + 0.5 - view.col0) * pixels, (view.row0 + view.rows - 0.5 - g[1]) * pixels)
        }, tick, stormStroke(view.cols * pixels))
    })
}

/** [stormDraws] on any picture of [width] pixels (a globe's). */
internal fun stormDrawsOn(model: StormMotionModel, at: Long, width: Int, project: PlaceProjection): List<AlertDraw> {
    val tick = maxOf(3f, width / 90f)
    val flags = model.flagged(at).mapNotNull { storm ->
        val o = storm.outline
        val pts = (0 until o.size / 2).mapNotNull { k -> project(o[2 * k], o[2 * k + 1]) }
        if (pts.size < 3) null else FloatArray(pts.size * 2) { i -> pts[i / 2][i % 2].toFloat() }
    }
    return velocityCheckStrokes(flags) + stormStrokes(model.tracks(at).mapNotNull { storm ->
        val points = STORM_MARKS.mapNotNull { minutes -> storm.after(minutes).let { project(it[0], it[1]) } }
        if (points.size < STORM_MARKS.count()) null else stormLines(points, tick, stormStroke(width.toFloat()))
    })
}

/**
 * [stormDrawsOn] for the GPU's globe, on the plane its outlines are built on ([GlobeGpuKit.GEO_PLANE], not tied to a camera): the arrows' sizes are those of a picture [width] pixels
 * wide whose globe is [radius] pixels, and each arrow is shaped on a plane squeezed to its own latitude, so that its head and marks are square to its line.
 */
internal fun stormDrawsOnSphere(model: StormMotionModel, at: Long, width: Int, radius: Double): List<AlertDraw> {
    val zoom = Math.exp(Math.round(Math.log(radius) * 6.0) / 6.0)          // (in steps, so the arrows are not rebuilt at every small zoom)
    val pixel = (GlobeGpuKit.GEO_K * Math.toDegrees(1.0 / zoom)).toFloat()      // the plane's units to a screen pixel
    val tick = maxOf(3f, width / 90f) * pixel
    val flags = model.flagged(at).mapNotNull { storm ->
        val o = storm.outline
        if (o.size < 6) null else FloatArray(o.size / 2 * 2) { i -> GlobeGpuKit.GEO_PLANE(o[i - i % 2], o[i - i % 2 + 1])!![i % 2].toFloat() }
    }
    return velocityCheckStrokes(flags) + stormStrokes(model.tracks(at).mapNotNull { storm ->
        val places = STORM_MARKS.map { minutes -> storm.after(minutes) }
        val squeeze = Math.cos(Math.toRadians(places.first()[0])).coerceAtLeast(0.2)
        val points = places.map { GlobeGpuKit.GEO_PLANE(it[0], it[1] * squeeze)!! }
        stormLines(points, tick, stormStroke(width.toFloat()) * pixel, 12f * pixel)?.let { arrow ->
            fun back(rings: List<FloatArray>) = rings.map { r -> FloatArray(r.size) { i -> if (i % 2 == 0) ((r[i] - GlobeGpuKit.GEO_X0) / squeeze).toFloat() + GlobeGpuKit.GEO_X0 else r[i] } }
            StormArrow(back(arrow.body), back(arrow.marks))
        }
    })
}

/** The ProbSevere outlines valid at [at] (the radar frame's time) as lines in the pixels of the picture of [view], in the placefile's colors. */
internal fun probSevereDraws(core: Core, state: ProbSevereState, view: View, at: Long?): List<AlertDraw> {
    if (!state.enabled) return emptyList()
    val pixels = view.scale.toFloat() / view.step
    return simplemodelview.placeShapesAt(state.shapes, at).map { shape ->
        val p = shape.points
        val out = FloatArray(p.size)
        var i = 0
        while (i + 1 < p.size) {
            val g = core.latLonToGrid(view.grid, p[i], p[i + 1])
            out[i] = ((g[0] + 0.5 - view.col0) * pixels).toFloat()
            out[i + 1] = ((view.row0 + view.rows - 0.5 - g[1]) * pixels).toFloat()
            i += 2
        }
        AlertDraw(listOf(out), shape.color, dashed = false, fill = false, open = !shape.closed)
    }
}

/** How much wider than an ordinary outline a LightningCast contour is drawn (solid too: thin and faint, it could not be seen over the radar). */
private const val LIGHTNING_WEIGHT = 3f

/**
 * The contours of the scan for [at] (epoch seconds; null: the newest) as lines in the pixels of the picture of [view], lowest chance first, in the colors of the
 * placefile. On the MRMS page [at] is the radar frame's time; the other pages show the newest scan.
 */
internal fun lightningDraws(core: Core, state: LightningState, view: View, at: Long?): List<AlertDraw> {
    if (!state.enabled) return emptyList()
    val frame = state.frameAt(at) ?: return emptyList()
    val pixels = view.scale.toFloat() / view.step
    return frame.contours.sortedBy { it.percent }.map { contour ->
        val p = contour.points
        val out = FloatArray(p.size)
        var i = 0
        while (i + 1 < p.size) {
            val g = core.latLonToGrid(view.grid, p[i], p[i + 1])
            out[i] = ((g[0] + 0.5 - view.col0) * pixels).toFloat()
            out[i + 1] = ((view.row0 + view.rows - 0.5 - g[1]) * pixels).toFloat()
            i += 2
        }
        AlertDraw(listOf(out), contour.color, dashed = false, fill = false, open = true, weight = LIGHTNING_WEIGHT)
    }
}

/**
 * Emits when something that changes the overlays' pictures changes (a new outlook or scan, or a choice), so a page redraws. The current state is not
 * emitted. [lightning]: LightningCast counts too (the MRMS page only: it is a now-and-next-hour product, so the model pages do not draw it).
 */
internal fun overlayChanges(lightning: Boolean = true): kotlinx.coroutines.flow.Flow<List<Any?>> =
    kotlinx.coroutines.flow.combine(AppContainer.outlook.state, AppContainer.lightning.state, AppContainer.probSevere.state, AppContainer.stormMotion.state, AppContainer.extras.state) { o, l, ps, sm, x ->
        if (lightning) listOf(o.type, o.version, l.enabled, l.asOf, l.version, ps.enabled, ps.asOf, sm.enabled, sm.version, x) else listOf(o.type, o.version, x.roads)
    }
        .distinctUntilChanged().drop(1)


/** A place (latitude, longitude) as pixels (x, y) of a picture, or null where the picture does not show it (the far side of a globe). */
internal typealias PlaceProjection = (Double, Double) -> DoubleArray?

/** [ring] (latitude, longitude pairs) in picture pixels: the pieces between hidden points, and whether nothing was hidden (then it is one piece, closed if the ring was). */
internal fun projectRing(ring: DoubleArray, project: PlaceProjection): Pair<List<FloatArray>, Boolean> {
    val pieces = ArrayList<FloatArray>()
    var cur = ArrayList<Float>()
    var whole = true
    var i = 0
    while (i + 1 < ring.size) {
        val p = project(ring[i], ring[i + 1])
        if (p == null) { whole = false; if (cur.size >= 4) pieces += cur.toFloatArray(); cur = ArrayList() }
        else { cur.add(p[0].toFloat()); cur.add(p[1].toFloat()) }
        i += 2
    }
    if (cur.size >= 4) pieces += cur.toFloatArray()
    return pieces to whole
}

/** [outlookDraws] on any picture (a globe's): an area that goes over the horizon is drawn as lines in the pieces that show, not as a filled shape. */
internal fun outlookDrawsOn(model: OutlookModel, valid: Long?, project: PlaceProjection): List<AlertDraw> = outlookDrawsOn(model, valid, null, project)

/** [outlookDrawsOn] for a frame of a run that started at [asOf]. */
internal fun outlookDrawsOn(model: OutlookModel, valid: Long?, asOf: Long?, project: PlaceProjection): List<AlertDraw> {
    val choice = model.choiceFor(valid, asOf) ?: return emptyList()
    val data = model.state.value.loaded[choice.id]?.data ?: return emptyList()
    return data.shapes.flatMap { shape ->
        shape.polygons.mapNotNull { polygon ->
            val parts = polygon.map { projectRing(it, project) }
            val pieces = parts.flatMap { it.first }
            if (pieces.isEmpty()) null
            else if (parts.all { it.second }) AlertDraw(pieces, shape.color, dashed = shape.hatched, fill = shape.hatched, combined = true, hatch = if (shape.hatched) shape.intensity else 1, strong = shape.hatched, heavy = !shape.hatched)
            else AlertDraw(pieces, shape.color, dashed = false, fill = false, open = true, heavy = !shape.hatched)
        }
    }
}

/** Winter mode's forecast ice: hatched areas over the radar, "/" for freezing rain and "\\" for sleet, so they differ where color alone would not. */
internal fun iceDrawsOn(ice: simplemodelview.IceArea?, project: PlaceProjection): List<AlertDraw> {
    if (ice == null) return emptyList()
    return listOf(Triple(ice.freezingRain, simplemodelview.WinterIce.FREEZING_RAIN_COLOR, 1), Triple(ice.sleet, simplemodelview.WinterIce.SLEET_COLOR, 2)).mapNotNull { (rings, color, kind) ->
        val parts = rings.map { projectRing(it, project) }
        val pieces = parts.flatMap { it.first }
        if (pieces.isEmpty()) null
        else if (parts.all { it.second }) AlertDraw(pieces, color, dashed = false, fill = true, combined = true, hatch = kind, strong = true)
        else AlertDraw(pieces, color, dashed = false, fill = false, open = true)
    }
}

/** [iceDrawsOn] on a flat picture. */
internal fun iceDraws(core: Core, ice: simplemodelview.IceArea?, view: View): List<AlertDraw> {
    val pixels = view.scale.toFloat() / view.step
    return iceDrawsOn(ice) { lat, lon ->
        val g = core.latLonToGrid(view.grid, lat, lon)
        doubleArrayOf((g[0] + 0.5 - view.col0) * pixels, (view.row0 + view.rows - 0.5 - g[1]) * pixels)
    }
}

/** [probSevereDraws] on any picture. */
internal fun probSevereDrawsOn(state: ProbSevereState, at: Long?, project: PlaceProjection): List<AlertDraw> {
    if (!state.enabled) return emptyList()
    return simplemodelview.placeShapesAt(state.shapes, at).mapNotNull { shape ->
        val (pieces, whole) = projectRing(shape.points, project)
        if (pieces.isEmpty()) null else AlertDraw(pieces, shape.color, dashed = false, fill = false, open = !shape.closed || !whole)
    }
}

/** [lightningDraws] on any picture. */
internal fun lightningDrawsOn(state: LightningState, at: Long?, project: PlaceProjection): List<AlertDraw> {
    if (!state.enabled) return emptyList()
    val frame = state.frameAt(at) ?: return emptyList()
    return frame.contours.sortedBy { it.percent }.mapNotNull { contour ->
        val (pieces, _) = projectRing(contour.points, project)
        if (pieces.isEmpty()) null else AlertDraw(pieces, contour.color, dashed = false, fill = false, open = true, weight = LIGHTNING_WEIGHT)
    }
}

/** Warnings' outlines, heavier than LightningCast's lines, which run beside them; a flag's dashes stay narrow, so the warning's color shows on both sides. */
private const val WARNING_WEIGHT = 1.9f
private const val FLAG_WEIGHT = 0.8f

/** How much of the earth the picture [v] shows from side to side, in km (measured at its middle). */
internal fun kilometersAcross(core: simplemodelview.Core, v: simplemodelview.View): Double {
    val x = v.col0 + v.cols / 2.0; val y = v.row0 + v.rows / 2.0
    val a = core.gridToLatLon(v.grid, x, y); val b = core.gridToLatLon(v.grid, x + 1.0, y)
    return Math.hypot((b[0] - a[0]) * 111.0, (b[1] - a[1]) * 111.0 * Math.cos(Math.toRadians(a[0]))) * v.cols
}

/** The same outlines for any picture ([project] puts a place on it; an outline that goes over a globe's horizon is drawn as lines). [wide]: the radar map's look ([simplemodelview.WarningLook]), its wide outlines as [AlertDraw.wide] says; null keeps the plain one (the Overview's map of the country). */
internal fun alertDrawsWith(shapes: List<AlertShape>, project: PlaceProjection, wide: Int? = null): List<AlertDraw> {
    val drawn = shapes.map { shape ->
        val parts = shape.rings.map { projectRing(it, project) }
        val rings = parts.flatMap { it.first }
        val watch = shape.kind == AlertKind.Watch
        // the urgent outlines, not the advisories or a river's flood warning, which cover whole counties for hours
        val warning = if (shape.kind == AlertKind.Warning && shape.title.endsWith("Warning") && shape.title != "Flood Warning") 1 else 0
        val color = if (wide == null) shape.color else simplemodelview.WarningLook.line(shape)
        val twice = if (wide != null && simplemodelview.WarningLook.wide(shape)) wide else 0
        shape to (if (parts.all { it.second }) AlertDraw(rings, color, shape.dashed, fill = watch, shade = watch, heavy = shape.kind == AlertKind.Warning, weight = if (warning > 0) WARNING_WEIGHT else 1f, warning = warning, wide = twice)   // watches: shaded and hatched; warnings and discussions: outlines
            else AlertDraw(rings, color, shape.dashed, fill = false, open = true, heavy = shape.kind == AlertKind.Warning, weight = if (warning > 0) WARNING_WEIGHT else 1f, warning = warning, wide = twice))
    }
    // a watch comes county by county: the counties of one watch are one area, so only its outer edge gets an outline
    val (watches, others) = drawn.partition { it.first.kind == AlertKind.Watch && !it.second.open }
    val merged = watches.groupBy { (shape, _) -> shape.detailUrl ?: "${shape.title}|${shape.issued}|${shape.expires}" }.values.map { group ->
        val first = group.first().second
        AlertDraw(group.flatMap { it.second.rings }, first.color, first.dashed, fill = true, shade = true)
    }
    // a flagged warning: its outline again, dashed in the flag's color
    return merged + others.filter { it.second.rings.isNotEmpty() }.flatMap { (shape, draw) ->
        val flag = if (wide == null) shape.tag?.let { simplemodelview.SvrTag.colors[it] } else simplemodelview.WarningLook.dash(shape)
        if (flag == null) listOf(draw) else listOf(draw, AlertDraw(draw.rings, flag, dashed = true, fill = false, open = draw.open, heavy = true, weight = if (draw.warning > 0) FLAG_WEIGHT else 1f, warning = if (draw.warning > 0) 2 else 0, wide = draw.wide))
    }
}
