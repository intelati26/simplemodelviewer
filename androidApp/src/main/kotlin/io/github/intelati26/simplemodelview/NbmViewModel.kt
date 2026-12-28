package io.github.intelati26.simplemodelview

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import simplemodelview.BackupPlace
import simplemodelview.Contours
import simplemodelview.GlobeCamera
import simplemodelview.Grid
import simplemodelview.GridField
import simplemodelview.NbmCatalog
import simplemodelview.NbmCycle
import simplemodelview.NbmFile
import simplemodelview.NbmProduct
import simplemodelview.Place
import simplemodelview.Product
import simplemodelview.Sector
import simplemodelview.SettingsBackup
import simplemodelview.Style
import simplemodelview.VideoSize
import simplemodelview.View
import simplemodelview.decodePlaces
import simplemodelview.globeForward
import simplemodelview.globeInverse
import simplemodelview.formatUtc
import simplemodelview.isValidEmail
import simplemodelview.nbmLoopWindow
import simplemodelview.nbmStepHours
import simplemodelview.playWhileLoading
import simplemodelview.placeLabel
import simplemodelview.readout
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import androidx.core.content.edit

/** The National Blend of Models page: a field, a run, a sector, the run's forecast frames and the one being shown. */
data class NbmState(
    val gpuField: GpuField? = null,            // the field drawn by the GPU under the picture (the bitmap then holds only what goes over it)
    val detail: DetailLayer? = null,           // a finer picture of the zoomed-in part, drawn after the zoom settles
    val busy: Boolean = true,
    val loadStatus: String? = null,                   // what a slow load (a GRIB frame) is doing: reading the index, downloading, decoding
    val error: String? = null,
    val notice: String? = null,
    val product: NbmProduct = NbmCatalog.default,
    val other: NbmProduct? = null,                    // the product shown before this one (the compare shows it under this one)
    val compare: Boolean = false,
    val activePane: Int = 0,                          // the compare pane the product controls change: 0 above, 1 below (a tap on a pane selects it)
    val paneB: List<Bitmap>? = null,                  // the other product's own field and, over it, the shared lines
    val gpuB: GpuPane? = null,                        // the second pane's field and lines when the GPU draws them (paneB then holds only what goes over)
    val paneBLoading: Boolean = false,         // that picture is being made (the pane says so)
    val titleB: String? = null,
    val diff: Boolean = false,                  // the lower pane shows the upper one minus the lower one (same grid and units)
    val otherCycle: NbmCycle? = null,           // the run the lower pane is read from (null: the run above's): the same valid time from another run
    val styleB: Style? = null,
    val sector: Sector = Sector.all[0],
    val cycles: List<NbmCycle> = emptyList(),
    val cycle: NbmCycle? = null,
    val late: simplemodelview.Late? = null,           // a run that should be here and is not
    val following: Boolean = true,                    // the newest complete run is shown (no run was picked by hand)
    val leads: Map<Long, Int?> = emptyMap(),          // per run (epoch seconds): the lead in hours of its last frame; null = looked, nothing there
    val frames: List<NbmFile> = emptyList(),
    val index: Int = 0,
    val map: Bitmap? = null,
    val style: Style? = null,
    val crosshair: Pair<Float, Float>? = null,        // fractions (0..1) of the picture
    val tapLatLon: Pair<Double, Double>? = null,
    val readout: String? = null,
    val playing: Boolean = false,
    val prefetch: Float? = null,                      // 0..1 while a loop is being downloaded
    val favorites: Set<String> = emptySet(),
    val places: List<Place> = emptyList(),
    val settings: Settings = Settings(),
    val contactPrompt: Boolean = false,
    val loopSpanHours: Int = 0,                       // how much of the run Play and a loop video cover, from its start; 0 = all
    val loopTimes: Pair<Long, Long>? = null,     // the loop as a range of valid times chosen on the time bar (overrides the length / span below)
    val globe: Boolean = false,
    val globeField: GpuField? = null,             // the globe's field, contour lines and barbs drawn by the GPU (see GlobeGpuKit), with the sphere under the field
    val globeUnder: android.graphics.Bitmap? = null,
    val globeContours: List<GpuLayer> = emptyList(),
    val mapCam: simplemodelview.GlobeCamera? = null,       // the camera the globe's picture was drawn for
    val globeBarbs: List<GpuLayer> = emptyList(),
    val cam: GlobeCamera = GlobeCamera(38.0, -97.0, 380.0),
    val focus: simplemodelview.MapFocus? = null,      // the part of the next map picture to zoom to (set on leaving the globe), cleared once applied
) {
    val file: NbmFile? get() = frames.getOrNull(index)
}

class NbmViewModel(app: Application) : AndroidViewModel(app) {
    private val core = AppContainer.core
    private val handoff = GlobeHandoff(core)
    private val prefs = AppContainer.prefs
    private val repo = AppContainer.nbm
    private val renderer = MapRenderer(core, AppContainer.lines)
    private val globeRenderer = GlobeRenderer(core, AppContainer.lines)
    private val globe = GlobeDriver(viewModelScope, { renderGlobeNow(it) }, { turn -> update { it.copy(cam = turn(it.cam)) } }, { GlobeDomains.of(core, shown?.first?.grid) }, { _state.value.globeField != null })
    private val globeW get() = globe.w
    private val globeH get() = globe.h
    private val outlook = AppContainer.outlook

    private var dark = false
    private var frameJob: Job? = null
    private var preloadJob: Job? = null
    private var mapRegion: String? = null           // the region the picture on screen (or the bare map standing in) is of
    private var shownIndex = 0                      // the frame shown before this one: preloading goes the way of travel
    private var forward = true
    private var playJob: Job? = null
    private var shown: Pair<Product, FloatArray>? = null      // what the picture shows, for the read-out
    private var view: View? = null
    /** The map: what is on screen, the finer redraw, and what the GPU draws (shared by every model page). */
    private val map = MapViewport(core, renderer, viewModelScope)
    private val gpu: GpuMapEngine get() = map.gpu
    private val globeKit = GlobeGpuKit(core, globeRenderer, { gpu })

    /** The state borders the GPU draws on the globe (empty where the picture holds them). */
    fun globeGpuLines(st: NbmState): List<GpuLayer> = if (st.globe) globeKit.borders(globeW, globeH, st.cam.radius, dark, st.settings.counties) else emptyList()
    private val viewport: FloatArray get() = map.viewport

    /** The line layers for the GPU map; null when the GPU does not draw them. */
    fun gpuLayers(): List<GpuLayer>? = map.layers(view, dark, _state.value.settings.counties)

    /** The names the GPU draws on the map: the contours' labels. */
    fun gpuText(): List<GpuTextLayer> = map.text(view)

    /** The wind speed's barbs for the bitmap pictures (the globe, Share, and the map when the GPU does not draw them): the field with the run's wind direction. */
    private var shownWind: SurfaceWind? = null
    private suspend fun surfaceWindFor(file: NbmFile, grid: simplemodelview.Grid, knots: FloatArray): SurfaceWind? =
        repo.loadWindDirection(file)?.let { from -> withContext(Dispatchers.Default) { SurfaceWind(grid, simplemodelview.Underlay.windPlanesKnots(from, knots)) } }

    private fun outlines(v: View, gf: GpuField?, draws: List<AlertDraw>): List<AlertDraw> = map.outlines(v, gf, draws)
    private fun gpuContoursOn(): Boolean = map.contoursOwned()

    /** The GPU could not draw: back to the bitmap, contours included, for the rest of the run. */
    fun gpuFailed() {
        if (gpu.off) return
        map.fail()
        update { it.copy(gpuField = null) }
        if (shown != null && !_state.value.globe) showFrame()
    }
    private var lastLoad = 0L
    private var pickedCycle: NbmCycle? = null                 // a run chosen by hand, kept across fields

    // decoded fields, newest use last; one is 3.7 million cells (15 MB), so only a few are kept
    private val decoded = LinkedHashMap<String, GridField>(8, 0.75f, true)
    private val cellBudget = 12_000_000L

    private val _state = MutableStateFlow(
        NbmState(
            product = NbmCatalog.byId(prefs.getString("nbm_product", null)) ?: NbmCatalog.default,
            sector = Sector.all.firstOrNull { it.name == prefs.getString("nbm_sector", null) } ?: Sector.all[0],
            globe = AppContainer.alphaGlobe,
            favorites = prefs.getStringSet("favorites", emptySet()).orEmpty(),
            places = decodePlaces(prefs.getString("places", "").orEmpty()),
            settings = readSettings(),
            loopSpanHours = prefs.getInt("nbm_loop_hours", 0),
        )
    )
    val state: StateFlow<NbmState> = _state

    // the saved places are one list for every page: this page's copy follows it
    init { viewModelScope.launch { AppContainer.places.places.collect { p -> update { it.copy(places = p) } } } }

    private val compareMemory = CompareMemory("nbm_compare")
    init { compareMemory.follow(viewModelScope, _state) { s -> s.other?.takeIf { s.compare }?.id } }
    init { NbmCatalog.byId(compareMemory.saved)?.takeIf { it.id != _state.value.product.id }?.let { last -> update { it.copy(other = last) } } }

    private inline fun update(f: (NbmState) -> NbmState) { _state.value = f(_state.value) }

    private fun readSettings() = PageSettings.read(prefs)

    private val wifiOnlyLoop get() = prefs.getBoolean("wifi_only", false)

    init {
        load(); promptForContact()
        // a newly read (or changed) SPC outlook is drawn at once
        viewModelScope.launch { overlayChanges(lightning = false).collect { if (shown != null && !_state.value.playing) { if (_state.value.globe) requestGlobe(coarse = false) else showFrame() } } }
    }

    /** The other pages may have changed favorites, places or settings while this page was away. */
    fun reloadFromPrefs() = update {
        it.copy(favorites = prefs.getStringSet("favorites", emptySet()).orEmpty(), places = decodePlaces(prefs.getString("places", "").orEmpty()))
    }.also { setSettings(readSettings()) }

    /**
     * (Re)reads the runs and the frames of the chosen field. A run picked by hand stays; otherwise the newest run that has the field and has
     * arrived in full (a run still being uploaded has fewer frames than the one before it, and is skipped until it catches up). The frame nearest the
     * one shown before is kept, else the one for the current hour.
     */
    fun load() {
        stopPlaying()
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            placeholder()
            var failure: Exception? = null
            for (attempt in 0..3) {       // a network that is not ready yet fixes itself: retry a few times
                try {
                    val now = System.currentTimeMillis() / 1000
                    val cycles = repo.listCycles(now)
                    if (cycles.isEmpty()) throw IllegalStateException("No recent National Blend of Models runs on the server.")
                    val product = _state.value.product
                    val keepValid = wantedValid?.also { wantedValid = null } ?: _state.value.file?.valid
                    var note: String? = null
                    val hand = pickedCycle?.takeIf { it in cycles }
                    var chosen: Pair<NbmCycle, List<NbmFile>>? = null
                    if (hand != null) {
                        val frames = repo.listFrames(product.id, hand)
                        if (frames.isNotEmpty()) chosen = hand to frames else note = "The ${hand.label} run has no ${product.title.lowercase()}; showing the newest run."
                    }
                    if (chosen == null) {
                        var best: Pair<NbmCycle, List<NbmFile>>? = null
                        var older: Pair<NbmCycle, List<NbmFile>>? = null
                        val having = simplemodelview.NbmCoverage.runsWith(product.id, cycles)
                        // the newest two runs are asked about together (the second only matters when the first is still arriving)
                        val firstTwo = having.take(2).map { c -> async { c to repo.listFrames(product.id, c) } }.awaitAll()
                        for ((c, frames) in firstTwo) {
                            if (frames.isEmpty()) continue
                            if (best == null) best = c to frames else { older = c to frames; break }
                        }
                        if (best == null) for (c in having.drop(2).take(4)) {
                            val frames = repo.listFrames(product.id, c)
                            if (frames.isEmpty()) continue
                            if (best == null) best = c to frames else { older = c to frames; break }
                        }
                        if (best == null) throw IllegalStateException("No ${product.title.lowercase()} in the last runs on the server.")
                        chosen = if (older == null || best.second.size >= older.second.size * 0.9) best else older
                        if (chosen !== best) note = "The ${best.first.shortLabel} run is still arriving; showing ${chosen.first.shortLabel}."
                    }
                    val picked = chosen ?: throw IllegalStateException("No recent National Blend of Models data.")
                    if (picked.first.grib) note = "NOAA's rendered files are behind, so this run comes from its GRIB files. Only temperature, dewpoint, wind, cloud cover, humidity, visibility, ceiling, precipitable water and CAPE are there; the other products show the last rendered run."
                    // NOAA's rendered (GeoTIFF) files can stop while the model keeps running: say how old the newest run is
                    val ageHours = (now - picked.first.epoch) / 3600
                    if (hand == null && !picked.first.grib && ageHours >= simplemodelview.NbmCoverage.staleHours(product.id)) note = "The newest run NOAA has published in this format is ${picked.first.label}, ${if (ageHours >= 48) "${ageHours / 24} days" else "$ageHours hours"} old. The rendered files may be behind; the model itself may be newer."
                    lastLoad = System.currentTimeMillis()
                    val frames = picked.second
                    val index = keepValid?.let { nearest(frames, it) } ?: frames.indexOfFirst { it.valid >= now - 1800 }.let { if (it < 0) frames.size - 1 else it }
                    update { it.copy(cycles = cycles, cycle = picked.first, following = hand == null, frames = frames, index = index, notice = note ?: it.notice) }
                    showCurrent()
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                    if (attempt < 3) delay(2000L shl attempt)
                }
            }
            update { it.copy(busy = false, error = failure?.message ?: "Something went wrong") }
        }
    }

    private fun nearest(frames: List<NbmFile>, valid: Long): Int =
        frames.indices.minByOrNull { kotlin.math.abs(frames[it].valid - valid) } ?: 0

    /** While the page is on screen: every few minutes, whether a run that should be here by now is not. */
    fun watchLate(): Job = viewModelScope.launch {
        while (true) { checkLate(); delay(5 * 60 * 1000L) }
    }

    private val begun = HashSet<Long>()       // runs seen to have arrived: not asked about again

    private suspend fun checkLate() {
        val now = System.currentTimeMillis() / 1000
        try {
            val started = simplemodelview.Lateness.newestDue(now, 1) { simplemodelview.Lateness.nbm } ?: return
            var late: simplemodelview.Late? = null
            if (started !in begun) {
                val cycles = repo.listCycles(now).ifEmpty { return }
                // (a run's folder alone says nothing: one side product is put there some twenty minutes before the temperatures and the rest)
                suspend fun here(run: Long) = cycles.firstOrNull { it.epoch == run }?.let { it.grib || repo.listFrames("temp", it).isNotEmpty() } == true
                if (here(started)) begun += started
                else {
                    // the first of the missing ones is named
                    var run = started
                    for (back in 1..6) if (here(run - 3600L)) break else run -= 3600L
                    late = simplemodelview.Late(run, run + simplemodelview.Lateness.nbm)
                }
            }
            update { it.copy(late = late) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* a failed check says nothing */ }
    }

    /** Coming back to the page after a while: follow the newest run if no run was picked by hand. */
    fun refreshIfStale() {
        val st = _state.value
        if (System.currentTimeMillis() - lastLoad < 10 * 60 * 1000 || st.playing || st.busy || !st.following) return
        load()
    }

    /** The product [delta] places along in the catalog (the arrows beside the product chip). */
    fun stepProduct(delta: Int) {
        val all = NbmCatalog.families
        val at = all.indexOfFirst { it.id == activeProduct().family }
        all.getOrNull(at + delta)?.let { pickProduct(it.first) }
    }

    /** The product the controls are working on: the one above, or in a compare the one of the selected pane. */
    fun activeProduct(st: NbmState = _state.value): NbmProduct = if (st.compare && st.activePane == 1) st.other ?: st.product else st.product

    fun selectPane(i: Int) { if (_state.value.activePane != i) update { it.copy(activePane = i) } }

    /** In a compare: the two panes change places (the one above becomes the one below). */
    fun swapPanes() {
        val st = _state.value
        val o = st.other ?: return
        prefs.edit { putString("nbm_product", o.id) }
        update { it.copy(product = o, other = st.product, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
        load()
    }

    fun pickProduct(picked: NbmProduct) {
        val cur = _state.value
        if (cur.compare && cur.activePane == 1 && cur.other != null) {
            // the pane below: only that picture is replaced (the run, time and zoom stay)
            update { it.copy(other = picked, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
            viewModelScope.launch { showCurrent() }
            return
        }
        prefs.edit { putString("nbm_product", picked.id) }
        update { st -> st.copy(product = picked, other = if (st.compare) st.other else st.product.takeIf { it.id != picked.id } ?: st.other) }
        load()
    }

    /** The run picker: in a compare with the lower pane selected it picks that pane's run (the same valid time from another run), otherwise the page's run. */
    fun pickCycleActive(cycle: NbmCycle?) {
        val st = _state.value
        if (st.compare && st.activePane == 1 && st.other != null) {
            update { it.copy(otherCycle = (cycle ?: st.cycles.firstOrNull()).takeIf { c -> c != st.cycle }, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
            viewModelScope.launch { showCurrent() }
        } else pickCycle(cycle)
    }

    /** The lower pane as the difference of the two (the upper one minus the lower one), or as itself again. */
    fun setDifference(on: Boolean) {
        if (_state.value.diff == on) return
        update { it.copy(diff = on, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
        viewModelScope.launch { showCurrent() }
    }

    private fun runTag(c: NbmCycle, valid: Long) = " \u00B7 ${c.shortLabel} f${(valid - c.epoch) / 3600}"

    /** Shows [cycle] (null: follow the newest run again). */
    fun pickCycle(cycle: NbmCycle?) {
        pickedCycle = cycle
        load()
    }

    /** How far the run on screen reaches (for the note on a product that stops sooner), when the run picker has not looked it up. */
    fun loadLead(cycle: NbmCycle?) {
        if (cycle == null || cycle.epoch in _state.value.leads) return
        viewModelScope.launch {
            val lead = try { repo.lastLead("temp", cycle) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            update { it.copy(leads = it.leads + (cycle.epoch to lead)) }
        }
    }

    /** Looks up how far each listed run reaches (one small request each, a few at a time), for the run picker's notes. */
    fun loadLeads() {
        viewModelScope.launch {
            val todo = _state.value.cycles.filter { it.epoch !in _state.value.leads }
            val gate = Semaphore(4)
            coroutineScope {
                for (c in todo) launch {
                    gate.withPermit {
                        val lead = try { repo.lastLead("temp", c) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        update { it.copy(leads = it.leads + (c.epoch to lead)) }
                    }
                }
            }
        }
    }

    fun pickSector(sector: Sector) {
        prefs.edit { putString("nbm_sector", sector.name) }
        stopPlaying()
        update { it.copy(sector = sector, globe = false, crosshair = null, readout = null, tapLatLon = null) }
        showFrame()
    }

    private var wantedValid: Long? = null

    /** What the page shows, for the next model page ([PageLink]). */
    fun linkOut(): PageLink? = _state.value.let { st -> st.file?.valid?.let { PageLink(it, st.sector.name) } }

    /** The time and area of another model page: the nearest file (kept for when the files are listed), the area when this page has it. */
    fun linkIn(link: PageLink) {
        Sector.all.firstOrNull { it.name == link.sector }?.takeIf { it.name != _state.value.sector.name }?.let(::pickSector)
        val frames = _state.value.frames
        if (frames.isEmpty()) wantedValid = link.valid else pickIndex(nearest(frames, link.valid))
    }

    fun pickIndex(index: Int) {
        update { it.copy(index = index.coerceIn(0, maxOf(0, it.frames.size - 1))) }
        showFrame()
    }

    /** The color bar's range or colors changed: the same picture drawn again. */
    fun colorsChanged() { if (shown != null) showFrame() }

    fun setDark(isDark: Boolean) {
        if (dark == isDark) return
        dark = isDark
        if (shown != null) showFrame()
    }

    fun dismissNotice() = update { it.copy(notice = null) }

    fun reportNotice(text: String) = update { it.copy(notice = text) }

    fun toggleFavorite(product: Product) {
        val favorites = toggleFavorite(prefs, _state.value.favorites, product.id)
        update { it.copy(favorites = favorites) }
    }

    /** With a frame on screen, the ones the arrows would show next are downloaded (not while a loop runs, which downloads its own). */
    private fun preload() {
        val st = _state.value
        if (st.index != shownIndex) { forward = st.index > shownIndex; shownIndex = st.index }
        preloadJob?.cancel()
        if (st.playing || (wifiOnlyLoop && AppContainer.isMetered())) return
        val next = simplemodelview.preloadFrames(TimeStep.frames(st.frames.map { it.valid }, false), st.index, forward)
        preloadJob = viewModelScope.launch {
            for (i in next) {
                try { repo.prefetch(st.frames[i]) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
        }
    }

    private fun showFrame() {
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            try { showCurrent() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, error = e.message) }
            }
        }
    }

    /** The decoded field of [file]: cached for a few frames, decoded again (a few tens of milliseconds) otherwise. */
    private suspend fun decode(file: NbmFile, cache: Boolean = true): GridField {
        if (cache) decoded[file.cacheKey]?.let { return it }
        val field = withContext(Dispatchers.Default) { Timings.timed("data") { repo.loadFrame(file) { text -> if (file.grib) update { it.copy(loadStatus = text) } } } }
        if (cache) { decoded[file.cacheKey] = field; trimCache() }
        if (file.grib) update { it.copy(loadStatus = null) }
        return field
    }

    private fun trimCache() {
        var cells = decoded.values.sumOf { it.values.size.toLong() }
        val it = decoded.entries.iterator()
        while (cells > cellBudget && decoded.size > 1 && it.hasNext()) {
            val e = it.next()
            cells -= e.value.values.size
            it.remove()
        }
    }

    /** The sector's window of the blend's grid, drawn at as many whole pixels per cell as keep the picture under about 6 million pixels (at most 3). */
    private fun viewFor(sector: Sector, grid: Grid): View {
        val base = sector.view(core, grid, 1)
        var scale = 3
        while (scale > 1 && base.cols.toLong() * scale * base.rows * scale > 6_000_000L) scale -= 1
        return base.copy(scale = scale)
    }

    /** Shows the previous product under this one (or back to one picture). */
    /** The pane the next product picked goes into (the picker's 1 / 2): the second one starts the compare when it is off. */
    fun usePane(i: Int) {
        if (AppMode.simple || i != 1 || _state.value.compare) { selectPane(i); return }
        update { it.copy(compare = true, activePane = 1, other = it.other ?: it.product, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
    }

    fun setCompare(on: Boolean) {
        if (_state.value.compare == on) return
        val last = if (on) NbmCatalog.byId(compareMemory.saved)?.takeIf { it.id != _state.value.product.id } else null      // the second pane as it was last
        update { it.copy(compare = on, paneB = null, paneBLoading = true, titleB = null, styleB = null, activePane = 0, other = last ?: it.other, otherCycle = if (on) it.otherCycle else null, diff = if (on) it.diff else false) }
        if (on && _state.value.globe) { showMapHere(); return }      // the globe has no compare: on to the flat map of the region it is looking at
        if (on) viewModelScope.launch { showCurrent() }
    }

    /** The compare's second picture: the other product in the same run at the frame nearest this time, as its own field only, with the lines and alerts over it once. */
    private val SECOND: (SecondPane?, String?) -> Unit = { p, notice -> update { it.copy(paneBLoading = false, paneB = p?.bitmaps(), gpuB = p?.gpu, titleB = p?.title, styleB = p?.style, notice = notice ?: it.notice) } }

    private suspend fun computePaneB(product: Product, field: GridField, v: View, file: NbmFile, gf: GpuField?, overA: Bitmap) {
        val st = _state.value
        val b = st.other
        val cycle = st.cycle
        if (st.compare && !st.playing && b != null && cycle != null) update { it.copy(paneBLoading = true) }
        showSecondPane(st.compare && !st.playing && b != null && cycle != null, st.paneB != null, SECOND) {
            val runB = st.otherCycle?.takeIf { it != cycle }
            val frames = repo.listFrames(b!!.id, runB ?: cycle!!)
            val fb = frames.minByOrNull { kotlin.math.abs(it.valid - file.valid) }?.takeIf { kotlin.math.abs(it.valid - file.valid) <= 5400 }
                ?: throw NoSecondPane("${b.title} has no frame near this time in " + (runB?.let { "the ${it.shortLabel} run" } ?: "this run") + ".")
            val titleB0 = b.title + (runB?.let { runTag(it, fb.valid) } ?: "")
            val fieldB = decode(fb)
            val settings = st.settings
            val syn0 = synthetic(b, fieldB.grid)
            // a difference: the upper field minus this one, on the same grid and in the same units
            val diffVals = if (!st.diff) null else (if (fieldB.grid == field.grid && simplemodelview.ModelDifference.comparable(product.style, syn0.style) && simplemodelview.WindProducts.planeLevel(syn0.id) == null) simplemodelview.ModelDifference.values(field.values, fieldB.values, simplemodelview.ModelDifference.echoFloor(product.style)) else null)
                ?: throw NoSecondPane("The difference needs two plain fields on one grid and in the same units.")
            val syn = if (diffVals == null) syn0 else syn0.copy(id = "difference", title = (if (product.id == syn0.id) "1 minus 2 \u00B7 ${b.title}" else "${product.title} minus ${b.title}") + (runB?.let { runTag(it, fb.valid) } ?: ""), style = simplemodelview.ModelDifference.style(product.style, diffVals))
            val vals = diffVals ?: fieldB.values
            val titleB = if (diffVals != null) syn.title else titleB0
            secondShown = SecondShown(syn, vals)
            withContext(Dispatchers.Default) {
                val bv = if (fieldB.grid == field.grid) v else viewFor(st.sector, fieldB.grid)
                // the GPU draws this pane too when it draws the first and the two share one view: its field, its own contours, the shared lines (what goes over is the first's bitmap)
                val gfB = if (gf != null && bv === v) map.field(syn, syn.style, vals, bv, allows = true) else null
                if (gfB != null) {
                    val cB = if (diffVals != null) null else map.traceContours(syn, syn.style, vals, bv, dark, settings.contours)
                    val layersB = map.secondLayers(bv, dark, settings.counties, contoursOf = cB)
                    if (layersB != null) return@withContext SecondPane(overA, overA, titleB, syn.style, GpuPane(layersB, listOf(gfB), cB?.labels?.let { listOf(it) } ?: emptyList()))
                }
                SecondPane(
                    renderer.render(syn, syn.style, vals, emptyList(), bv, dark, contours = settings.contours && diffVals == null, barbDensity = settings.barbDensity, part = RenderPart.Field),
                    renderer.render(product, product.style, field.values, emptyList(), v, dark, alerts = outlookDraws(core, outlook, v, file.valid, file.run), counties = settings.counties, part = RenderPart.Over),
                    titleB, syn.style,
                )
            }
        }
    }

    /** What a compare's lower picture holds, for the tapped read-out. */
    private var secondShown: SecondShown? = null

    private fun synthetic(product: NbmProduct, grid: Grid) =
        Product(product.pickerId, product.title, product.group, product.style, hasMembers = false, timeDimension = null, grid = grid)

    /** Until there is a picture of the chosen region, its bare map stands in (stepping and changing products keep the picture there is). */
    private suspend fun placeholder() {
        val st = _state.value
        if (st.globe || st.compare || st.playing || (st.map != null && mapRegion == st.sector.name)) return
        val night = systemDark(getApplication())
        val bare = try { withContext(Dispatchers.Default) { renderer.basemap(shown?.first?.grid?.let { viewFor(st.sector, it) } ?: plannedView(core, st.sector), night, if (st.settings.counties == 0 && st.sector.name == "CONUS") 2 else st.settings.counties) } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { return } catch (_: OutOfMemoryError) { return }
        if (_state.value.sector != st.sector) return
        mapRegion = st.sector.name
        update { it.copy(map = bare, detail = null, busy = true) }
    }

    private suspend fun showCurrent() {
        val st = _state.value
        val file = st.file ?: return
        preloadJob?.cancel()
        update { it.copy(busy = true, error = null) }
        placeholder()
        val field = decode(file)
        val grid = field.grid
        if (st.globe) {
            shown = synthetic(st.product, grid) to field.values
            shownWind = if (st.compare) null else surfaceWindFor(file, grid, field.values)
            if (globeW > 0) renderGlobeNow(1) else update { it.copy(busy = false) }
            preload()
            return
        }
        outlook.want(file.valid, file.run)
        val v = viewFor(st.sector, grid)
        val product = synthetic(st.product, grid)
        map.contours = withContext(Dispatchers.Default) { map.traceContours(product, product.style, field.values, v, dark, _state.value.settings.contours) }
        val from = if (st.compare) null else repo.loadWindDirection(file)
        shownWind = from?.let { f -> withContext(Dispatchers.Default) { SurfaceWind(grid, simplemodelview.Underlay.windPlanesKnots(f, field.values)) } }
        map.barbs = if (from == null || gpu.off) null else withContext(Dispatchers.Default) {
            gpu.directionBarbs(grid, field.values, from, v, dark, _state.value.settings.barbDensity)?.let { v to it }
        }
        val bitmapWind = shownWind.takeIf { map.barbs == null }      // (the bitmap draws the barbs when the GPU does not)
        val gf = map.field(product, product.style, field.values, v, allows = !st.globe)
        val bitmap = withContext(Dispatchers.Default) {
            renderer.render(product, product.style, field.values, emptyList(), v, dark, extras = map.bitmapExtras(), surfaceWind = bitmapWind, alerts = outlines(v, gf, outlookDraws(core, outlook, v, file.valid, file.run)), contours = _state.value.settings.contours && !gpuContoursOn(), counties = _state.value.settings.counties, barbDensity = _state.value.settings.barbDensity, part = if (gf != null) RenderPart.Over else RenderPart.All, borders = !gpu.linesOwned())
        }
        view = v
        shown = product to field.values
        mapRegion = st.sector.name
        update { it.copy(map = bitmap, gpuField = gf, style = product.style, busy = false, detail = null, focus = handoff.takeFocus(v)) }
        computePaneB(product, field, v, file, gf, bitmap)
        scheduleDetail()
        _state.value.crosshair?.let { (fx, fy) -> onTap(fx, fy) }
        preload()
    }

    // ---- taps and read-outs ----
    /** A tap on the picture, given as fractions of its width and height. */
    fun onTap(fx: Float, fy: Float) {
        val (product, values) = shown ?: return
        val v = view ?: return
        val (column, row) = map.cellAt(v, fx, fy) ?: run { clearTap(); return }
        val (lat, lon) = core.gridToLatLon(product.grid, column.toDouble(), row.toDouble())
        update { it.copy(crosshair = fx to fy, readout = paneReadout(readout(core, product, values, emptyList(), column, row), core, secondShown.takeIf { _state.value.compare }, lat, lon) + (outlook.readoutAt(lat, lon, _state.value.file?.valid, _state.value.file?.run)?.let { t -> "   \u00B7 $t" } ?: ""), tapLatLon = lat to lon) }
    }

    fun clearTap() = update { it.copy(crosshair = null, readout = null, tapLatLon = null) }

    // ---- the globe ----
    fun onGlobeTap(px: Float, py: Float) {
        val (product, values) = shown ?: return
        val ll = globeInverse(_state.value.cam, globeW, globeH, px.toDouble(), py.toDouble())
        if (ll == null) { clearTap(); return }
        val grid = product.grid
        val (c, r) = core.latLonToGrid(grid, ll[0], ll[1])
        val column = Math.round(c).toInt()
        val row = Math.round(r).toInt()
        val text = if (column !in 0 until grid.columns || row !in 0 until grid.rows)
            "${placeLabel(ll[0], ll[1])}   outside the National Blend of Models area" else readout(core, product, values, emptyList(), column, row)
        update { it.copy(readout = text, tapLatLon = ll[0] to ll[1]) }
    }

    fun setGlobe(on: Boolean) {
        if (_state.value.globe == on) return
        stopPlaying()
        val cam = handoff.switching(on, view, viewport, globeW, globeH)
        update { it.copy(globe = on, cam = cam?.let(globe::fitted) ?: it.cam, crosshair = null, readout = null, tapLatLon = null) }
        showFrame()
    }

    /** Back to the flat map from the globe: the sector that holds what the globe shows, zoomed to it. */
    /** A region picked while on the globe: the camera zooms to the region's extent and the globe stays free to turn (it is not locked to the region). */
    fun zoomGlobeTo(sector: Sector) {
        if (globeW == 0) return
        val cam = handoff.fit(doubleArrayOf(sector.west, sector.south, sector.east, sector.north), globeW, globeH).let(globe::fitted)
        update { it.copy(cam = cam, crosshair = null, readout = null, tapLatLon = null) }
        globe.request(false)
    }

    fun showMapHere() { handoff.leaving(_state.value.cam, globeW, globeH)?.let { pickSector(it) } }

    fun focusApplied() = update { it.copy(focus = null) }

    fun setGlobeInsets(top: Int, bottom: Int) = globe.setInsets(top, bottom)
    fun setGlobeSize(w: Int, h: Int) = globe.setSize(w, h, onFirst = { w, h -> update { it.copy(cam = (handoff.enter?.let { b -> handoff.fit(b, w, h) } ?: handoff.lambertDefault(it.sector, w, h)).let(globe::fitted)) } }, after = { handoff.enter = null }, ready = { _state.value.globe && shown != null })

    fun globeGesture(dx: Float, dy: Float, zoom: Float, px: Float, py: Float) = globe.gesture(dx, dy, zoom, px, py)

    private fun requestGlobe(coarse: Boolean) = globe.request(coarse)

    private suspend fun renderGlobeNow(stride: Int) {
        val (product, values) = shown ?: return
        if (globeW == 0 || values.size < product.grid.cells) return
        val st = _state.value
        val valid = st.file?.valid
        val run = st.file?.run
        outlook.want(valid, run)
        class Drawn(val bitmap: Bitmap, val field: GpuField?, val under: Bitmap?, val contours: List<GpuLayer>, val barbs: List<GpuLayer>)
        val drawn = withContext(Dispatchers.Default) {
            // the GPU draws the field (and with it the contour lines and the barbs) when it can; the picture then holds what goes over them
            val plan = globeKit.plan(product.grid, values, product.style, product, st.cam, globeW, globeH, dark, st.settings.contours, st.settings.barbDensity, shownWind)
            val f = plan?.flags
            val alertGpu = if (plan != null) globeKit.alertLayers(globeW, st.cam.radius) { outlookDrawsOn(outlook, valid, run, it) } else emptyList()
            val alerts = if (plan != null) emptyList() else outlookDrawsOn(outlook, valid, run) { lat, lon -> globeForward(st.cam, globeW, globeH, lat, lon) }
            val bitmap = globeRenderer.render(
                product.grid, values, product.style, emptyList(), st.cam, globeW, globeH, stride, dark, product, st.settings.contours, st.settings.barbDensity, alerts = alerts, surfaceWind = shownWind, counties = st.settings.counties,
                gpuField = f != null, gpuContours = f?.contours == true, gpuBarbs = f?.barbs == true, gpuSurfaceWind = f?.surfaceWind == true, gpuStates = globeKit.mode() >= 2, gpuBorders = globeKit.mode() >= 2,
            )
            Drawn(bitmap, plan?.field, if (plan != null) globeRenderer.splitUnder else null, (plan?.contours ?: emptyList()) + alertGpu, plan?.barbs ?: emptyList())
        }
        if (!_state.value.globe) return      // (the view went back to the flat map while this was being drawn: its picture must not replace the map's)
        update { it.copy(map = drawn.bitmap, style = product.style, mapCam = st.cam, busy = false, globeField = drawn.field, globeUnder = drawn.under, globeContours = drawn.contours, globeBarbs = drawn.barbs) }
        // the tapped place keeps its read-out through a new time or product
        _state.value.tapLatLon?.let { (la, lo) -> globeForward(_state.value.cam, globeW, globeH, la, lo)?.let { onGlobeTap(it[0].toFloat(), it[1].toFloat()) } }
    }

    fun setViewport(left: Float, top: Float, right: Float, bottom: Float) {
        map.setViewport(left, top, right, bottom)
        if (_state.value.detail?.covers(viewport) == false) update { it.copy(detail = null) }
        scheduleDetail()
    }


    /** After the zoom has rested a moment, only the cells on screen are drawn again, finer, over the overview. */
    private fun scheduleDetail() {
        map.detail.cancel()
        val st = _state.value
        val (product, values) = shown ?: return
        val base = view
        val (l, t, r, b) = viewport.toList()
        if (st.gpuField != null) { if (st.detail != null) update { it.copy(detail = null) }; return }      // (the GPU draws the zoomed picture itself)
        val window = if (base == null || st.globe || st.playing) null else detailWindow(base, l, t, r, b)
        if (window == null) { if (st.detail != null) update { it.copy(detail = null) }; return }
        map.detail.schedule(250) {
            run {
                val valid = st.file?.valid
                val run = st.file?.run
                val settings = _state.value.settings
                fun show(layer: DetailLayer) { if (view === base && shown?.second === values) update { it.copy(detail = layer) } }
                val field = withContext(Dispatchers.Default) {
                    renderer.render(product, product.style, values, emptyList(), window.view, dark, symbolWiden = window.widen, contours = settings.contours && !gpuContoursOn(), barbDensity = settings.barbDensity, part = RenderPart.Field)
                }
                val stages = DetailStages({ _state.value.detail }, ::show)
                stages.stage(detailParts(window, 2.5, dark, field))
                val text = withContext(Dispatchers.Default) {
                    renderer.render(product, product.style, values, emptyList(), window.view, dark, extras = map.bitmapExtras(), symbolWiden = window.widen, alerts = outlookDraws(core, outlook, window.view, valid, run), counties = settings.counties, part = RenderPart.Over, borders = !gpu.linesOwned())
                }
                show(detailParts(window, 2.5, dark, field, listOf(text)))
            }
        }
    }

    // ---- places (bookmarks) ----


    /** The shown field's value at a place, as a line of text, without moving the map or the crosshair. */
    fun readAt(lat: Double, lon: Double): String {
        val (product, values) = shown ?: return "Nothing is shown yet"
        return readAtPlace(core, product, values, emptyList(), lat, lon)
    }


    /** Puts the crosshair on a saved place (switching to CONUS when the current sector does not contain it). */
    /** [follow]: a live fix; it only moves the crosshair, and never reloads another sector to reach it. */
    fun goToPlace(place: Place, follow: Boolean = false) = viewModelScope.goToPlaceOnPage(
        core, place, follow, _state.value.globe, _state.value.sector, Sector.all[0],
        turnGlobeTo = { update { it.copy(cam = it.cam.copy(lat = place.lat, lon = place.lon), tapLatLon = place.lat to place.lon) }; requestGlobe(coarse = false) },
        openSector = { update { it.copy(sector = Sector.all[0]) }; try { showCurrent() } catch (e: Exception) { if (e is CancellationException) throw e; update { it.copy(busy = false, error = e.message) }; throw e } },
        view = { view }, tap = ::onTap,
    )

    // ---- settings ----
    fun setSettings(settings: Settings) {
        PageSettings.save(prefs, settings)
        val redraw = settings.contours != _state.value.settings.contours || settings.displayDiffers(_state.value.settings)
        update { it.copy(settings = settings) }
        if (redraw && shown != null) showFrame()
    }



    /** True when display or source choices were imported: the app restarts to take them up. */
    suspend fun importSettings(resolver: android.content.ContentResolver, uri: android.net.Uri): Boolean {
        val b = PageSettings.import(resolver, uri, prefs, _state.value.settings, { n -> update { it.copy(notice = n) } }, ::setSettings) ?: return false
        update { it.copy(favorites = b.favorites.toSet(), places = b.places.map { p -> Place(p.name, p.lat, p.lon) }) }
        if (isValidEmail(_state.value.settings.contactEmail)) dismissContactPrompt()
        val extras = SettingsTransfer.apply(prefs, b)
        update { it.copy(notice = PageSettings.importedNotice(b, extras)) }
        return extras > 0
    }


    /** Optional but wanted: ask again at every launch and after 30 minutes away, until an address is saved. "Not now" just closes it. */
    fun promptForContact() { if (AppContainer.contactPromptDue(_state.value.settings.contactEmail)) update { it.copy(contactPrompt = true) } }

    fun dismissContactPrompt() = update { it.copy(contactPrompt = false) }

    // ---- loop ----
    /** Chooses how much of the run Play (and a loop video) covers, from its start, in hours; 0 = all. Restarts a running loop. */
    fun setLoopSpan(hours: Int) {
        prefs.edit { putInt("nbm_loop_hours", hours) }
        val wasPlaying = _state.value.playing
        if (wasPlaying) stopPlaying()
        update { it.copy(loopSpanHours = hours, loopTimes = null) }
        if (wasPlaying) startPlaying()
    }

    /** The loop as a range of valid times chosen on the time bar (null: the page's usual loop). It follows the times, so a new scan or run does not shift it. */
    fun setLoopTimes(range: Pair<Long, Long>?) {
        val wasPlaying = _state.value.playing
        if (wasPlaying) stopPlaying()
        update { it.copy(loopTimes = range) }
        if (wasPlaying) startPlaying()
    }

    /** The frames Play and a loop video show: those of the time step, within the range chosen on the time bar, else the span from the start (or from the frame shown). */
    fun loopFramesFor(st: NbmState): List<Int> = modelLoopFrames(st.frames, false, st.loopTimes, st.loopSpanHours, st.index, false, AppContainer.loopFromShown.value)

    /** From the first to the last of [loopFramesFor], for the range bar. */
    fun loopWindowFor(st: NbmState): IntRange = modelLoopWindow(loopFramesFor(st))

    /** How long a loop holds frame [i], in forecast hours of [LOOP_BASE_MILLIS]: its own spacing, or the same short rest for every picture when a longer step skips frames. */
    private fun holdFor(frames: List<NbmFile>, i: Int): Int = if (TimeStep.surface > 1) STEPPED_HOLD else nbmStepHours(frames, i)

    /** A running loop starts over (after the time step changed). */
    fun restartLoop() { if (_state.value.playing) { stopPlaying(); startPlaying() } }

    fun togglePlay() { if (_state.value.playing) stopPlaying() else startPlaying() }

    private fun stopPlaying() {
        playJob?.cancel()
        playJob = null
        update { it.copy(playing = false, prefetch = null) }
    }

    private fun startPlaying() {
        val st = _state.value
        if (st.frames.size < 2) return
        if (wifiOnlyLoop && AppContainer.isMetered()) {
            update { it.copy(notice = "Loops are set to download on Wi-Fi only. Connect to Wi-Fi or change this in Settings.") }
            return
        }
        playJob = viewModelScope.launch {
            update { it.copy(playing = true, prefetch = 0f) }
            val frames = st.frames
            val window = loopFramesFor(st)
            outlook.wantAllAs(window.map { frames[it].valid to frames[it].run })      // the outlook of every day the loop reaches, ready when the loop gets there
            try {
                // each frame is held for as long as the forecast hours it stands for (1 x for hourly frames, 3 x for 3-hourly, 6 x for 6-hourly),
                // so a day of forecast takes the same time to play at every spacing
                playWhileLoading(window, frames.size, { _state.value.index },
                    fetch = { i -> repo.prefetch(frames[i]); true },
                    onProgress = { p -> update { it.copy(prefetch = p) } },
                    show = { next -> update { it.copy(index = next) }; showCurrent() },
                    dwell = { next -> holdFor(frames, next) * LOOP_BASE_MILLIS })
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(playing = false, prefetch = null, busy = false, error = e.message) }
            }
        }
    }

    // ---- share / export ----
    /** The window of the grid an export of [area] covers: the visible part of the picture, the sector on screen, or a meso sector; at the export scale. */
    private fun exportCtx() = ExportCtx(_state.value, view, viewport.copyOf(), globeW, globeH)

    private fun areaView(area: ShareArea, grid: Grid, x: ExportCtx<NbmState> = exportCtx()): View =
        exportWindow(core, area, grid, x.view ?: viewFor(x.st.sector, grid), x.viewport)

    private fun header(file: NbmFile): String =
        simplemodelview.ExportCaption.header(listOf(simplemodelview.ExportCaption.NBM), simplemodelview.ExportCaption.valid(file.valid, "(+${file.leadHours} h)"), "Run ${NbmCycle.ofEpoch(file.run).label}")

    private fun fileName(product: NbmProduct, file: NbmFile, extension: String): String {
        val c = simplemodelview.civilFromEpoch(file.valid)
        fun p(n: Int) = n.toString().padStart(2, '0')
        return "nbm_${product.id}_${c[0]}${p(c[1])}${p(c[2])}${p(c[3])}.$extension"
    }

    private val exporter = Exporter(renderer, { map.gpu }, ::reportNotice, { videoDir(getApplication()) }) { exportDir(getApplication()) }

    /**
     * What an export of [frames] (the shown product's, or a loop's) is, taken from [x]: the extractor of each pane (the file decoded whole; in a compare
     * the other product at the nearest frame of the run), the outlook drawn on it, the area's window. The globe is drawn here.
     */
    private suspend fun exportJob(area: ShareArea, frames: List<NbmFile>, x: ExportCtx<NbmState>): ExportJob {
        val st = x.st
        val settings = st.settings.forExport()
        suspend fun field(product: NbmProduct, file: NbmFile): PaneField {
            val f = decode(file, cache = false)
            outlook.ensure(file.valid, file.run)
            val wind = surfaceWindFor(file, f.grid, f.values)
            return PaneField(f.grid, f.values, synthetic(product, f.grid), extras = { box -> RenderExtras(alerts = outlookDraws(core, outlook, box, file.valid, file.run), surfaceWind = wind) })
        }
        val other = st.other?.takeIf { st.compare && area != ShareArea.Globe }
        val cycle = st.cycle
        val runB = st.otherCycle?.takeIf { other != null && it != cycle }
        val framesB = if (other != null && cycle != null) repo.listFrames(other.id, runB ?: cycle) else emptyList()
        val panes = buildList {
            val first = ExportPane(st.product.title + (if (runB != null && cycle != null) runTag(cycle, frames[0].valid) else "")) { i -> field(st.product, frames[i]) }
            add(first)
            if (other != null) add(ExportPane((if (st.diff) (if (st.product.id == other.id) "1 minus 2 \u00B7 " else st.product.title + " minus ") else "") + other.title + (runB?.let { runTag(it, frames[0].valid) } ?: "")) { i ->
                val valid = frames[i].valid
                val pb = framesB.minByOrNull { kotlin.math.abs(it.valid - valid) }?.takeIf { kotlin.math.abs(it.valid - valid) <= 5400 }?.let { field(other, it) }
                if (st.diff) differenceOf(first.field(i), pb) else pb
            })
        }
        val globe: (suspend (Int, Int) -> Pair<Bitmap, PaneField>)? = if (area == ShareArea.Globe && x.globeW > 0) { i, side ->
            val file = frames[i]
            val pf = field(st.product, file)
            val fr = GlobeGpuKit.exportFraming(st.cam, x.globeW, x.globeH, st.sector, side)       // tight on the page's region when it is in view, else the globe as turned now
            val cam = fr.cam; val w = fr.width; val h = fr.height
            val alerts = outlookDrawsOn(outlook, file.valid, file.run) { la, lo -> globeForward(cam, w, h, la, lo) }
            val wind = pf.extras(View.CONUS).surfaceWind
            // the same renderer as the screen: the GPU draws the field, contours, barbs and borders; the picture is what goes under and over them
            val bitmap = globeKit.picture(pf.grid, pf.values, pf.style, pf.product, cam, w, h, st.settings.contours, settings.barbDensity, wind) { f ->
                withContext(Dispatchers.Default) {
                    globeRenderer.render(
                        pf.grid, pf.values, pf.style, emptyList(), cam, w, h, 1, dark = false, product = pf.product, contours = st.settings.contours, barbDensity = settings.barbDensity,
                        alerts = alerts, counties = settings.counties, surfaceWind = wind, gpuField = f.field, gpuContours = f.contours, gpuBarbs = f.barbs, gpuSurfaceWind = f.surfaceWind, gpuStates = true,
                    )
                }
            } ?: withContext(Dispatchers.Default) {
                globeRenderer.render(
                    pf.grid, pf.values, pf.style, emptyList(), cam, w, h, 1, dark = false, product = pf.product, contours = st.settings.contours, barbDensity = settings.barbDensity,
                    alerts = alerts, counties = settings.counties, surfaceWind = wind,
                )
            }
            bitmap to pf
        } else null
        return ExportJob(
            frames.map { ExportFrame({ header(it) + (runB?.let { b -> " / ${b.label}" } ?: "") }) }, panes, { grid -> areaView(area, grid, x) }, Drawing(st.settings.contours, settings.counties, settings.barbDensity),
            { ext -> fileName(st.product, frames[0], ext) }, globe = globe,
        )
    }

    /** Writes the shareable picture (header, map(s), color key(s)) and returns the file, or null when there is nothing to share. In a compare both panes are on it. */
    suspend fun buildShareFile(area: ShareArea = ShareArea.Whole, size: VideoSize? = null): File? {
        val x = exportCtx()
        val file = x.st.file ?: return null
        return exporter.picture(exportJob(area, listOf(file), x), size)
    }

    /** Renders the frames of the loop into an MP4 and returns it. Each frame is held for the forecast hours it stands for. [onProgress] gets (done, total). */
    suspend fun buildLoopFile(area: ShareArea, size: VideoSize, onProgress: (Int, Int) -> Unit): File? {
        val x = exportCtx()
        val st = x.st
        val window = loopFramesFor(st)
        if (window.count() < 2) return null
        val files = window.map { st.frames[it] }
        val job = exportJob(area, files, x)
        val held = ExportJob(job.frames.mapIndexed { k, f -> ExportFrame(f.header, holdFor(st.frames, window[k])) }, job.panes, job.window, job.drawing, job.fileName, LOOP_BASE_MILLIS.toInt(), job.globe)
        return exporter.loop(held, size, onProgress)
    }

    /** Estimated size of a loop video of the current field and area, for the share dialog. */
    fun estimateLoopMegabytes(area: ShareArea, size: VideoSize): Double {
        val grid = shown?.first?.grid ?: return 0.0
        val frames = loopFramesFor(_state.value).count()       // a frame held for longer is encoded once: the cost is per picture
        val (w, h) = if (area == ShareArea.Globe) GLOBE_LOOP_SIDE to GLOBE_LOOP_SIDE else areaView(area, grid).let { it.pixelWidth to it.pixelHeight }
        return VideoSize.estimateMegabytes(size, w, h * (if (_state.value.compare && area != ShareArea.Globe) 2 else 1) + w / 6, frames, frameMillis = LOOP_BASE_MILLIS.toInt())   // + header and legend
    }

    private companion object {
        /** The time a loop shows one forecast hour of frame spacing. */
        const val LOOP_BASE_MILLIS = 150L
        const val STEPPED_HOLD = 3
    }
}
