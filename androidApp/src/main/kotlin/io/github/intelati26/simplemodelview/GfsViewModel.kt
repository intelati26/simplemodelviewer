package io.github.intelati26.simplemodelview

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import simplemodelview.AifsCatalog
import simplemodelview.BackupPlace
import simplemodelview.GfsCatalog
import simplemodelview.GfsGlobal
import simplemodelview.Contours
import simplemodelview.GlobeCamera
import simplemodelview.GfsHistory
import simplemodelview.PolarCamera
import simplemodelview.Grid
import simplemodelview.NbmCycle
import simplemodelview.NbmFile
import simplemodelview.Product
import simplemodelview.Sector
import simplemodelview.SettingsBackup
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.WindProducts
import simplemodelview.formatUtc
import simplemodelview.globeForward
import simplemodelview.globeInverse
import simplemodelview.isValidEmail
import simplemodelview.nbmDwellMillis
import simplemodelview.nbmLoopWindow
import simplemodelview.readout
import java.io.File
import kotlin.math.floor
import androidx.core.graphics.createBitmap
import androidx.core.content.edit

/** The windows of the globe the GFS page shows (Lambert boxes of the REFS projection, like the sectors of the other pages). */
/** The least storage the drawn globe pictures of a loop may use; with more free space they get a quarter of it, up to 2 GB (see frameBudget). */
private const val FRAME_BUDGET = 192L * 1024 * 1024

internal val GFS_SECTORS = listOf(
    Sector("CONUS", -125.0, 24.0, -66.5, 50.0),
    Sector("North America", -170.0, 8.0, -50.0, 72.0),
    Sector("Pacific", -180.0, 5.0, -105.0, 62.0),
    Sector("Atlantic", -105.0, 5.0, -10.0, 62.0),
) + Sector.all.drop(1)         // and the regional sectors of the other pages (Midwest, Great Lakes, ...)

/** What the page shows apart from the time: the product, and for heights and winds the level and color (the compare keeps the one shown before). */
data class GfsPick(val product: String, val level: Int, val color: String, val since: Long?)

data class GfsState(
    val aifs: Boolean = false,                        // ECMWF's AIFS in place of the GFS (a few fields, no winds)
    val switching: Boolean = false,                   // the picture on screen is still the other model's
    val busy: Boolean = true,
    val loadStatus: String? = null,
    val source: String? = null,                       // where the last field came from: NOMADS (cropped) or AWS (whole fields, slower)
    val error: String? = null,
    val notice: String? = null,
    val cycles: List<NbmCycle> = emptyList(),
    val cycle: NbmCycle? = null,
    val late: simplemodelview.Late? = null,           // a GFS run that should be here and is not (AIFS has no file times to go by)
    val following: Boolean = true,
    val frames: List<NbmFile> = emptyList(),
    val index: Int = 0,
    val product: String = "hw",                       // "hw": heights and winds (level and color below), else the id of a surface field
    val level: Int = 500,
    val color: String = "speed",
    val vorticity: Boolean = false,                   // the absolute vorticity as a translucent layer over the heights and winds (and whatever color is under them)
    val sector: Sector = GFS_SECTORS[0],
    val map: Bitmap? = null,
    val style: Style? = null,
    val title: String = "",
    val crosshair: Pair<Float, Float>? = null,
    val tapLatLon: Pair<Double, Double>? = null,
    val places: List<simplemodelview.Place> = AppContainer.places.places.value,
    val readout: String? = null,
    val playing: Boolean = false,
    val prefetch: Float? = null,
    val settings: Settings = Settings(),
    val contactPrompt: Boolean = false,
    val loopSpanHours: Int = 0,
    val loopTimes: Pair<Long, Long>? = null,     // the loop as a range of valid times chosen on the time bar (overrides the length / span below)
    val gpuFields: List<GpuField> = emptyList(),   // wind products: the color plane, then the vorticity layer, drawn by the GPU
    val gpuParticles: GpuParticles? = null,        // the moving wind particles (Settings > Map > Wind drawn as: Moving)
    val gpuField: GpuField? = null,            // the field drawn by the GPU under the picture (the bitmap then holds only what goes over it)
    val globeField: GpuField? = null,          // the globe's field drawn by the GPU (Settings > Developer > GPU globe): with [globeUnder], the sphere below it
    val globeUnder: Bitmap? = null,
    val globeBarbs: List<GpuLayer> = emptyList(),         // the wind barbs of the globe drawn by the GPU
    val mapCam: simplemodelview.GlobeCamera? = null,       // the camera the globe's picture was drawn for
    val mapPolar: PolarCamera? = null,                      // and the polar map's
    val globeContours: List<GpuLayer> = emptyList(),      // the contour lines of the globe drawn by the GPU, with the field
    val detail: DetailLayer? = null,
    val globe: Boolean = false,
    val worldwide: Boolean = false,                 // the globe takes the whole world at 1 degree instead of the cropped 0.25 degree box of the page's area
    val cam: GlobeCamera = GlobeCamera(38.0, -97.0, 380.0),
    val focus: simplemodelview.MapFocus? = null,      // the part of the next map picture to zoom to (set on leaving the globe), cleared once applied
    val history: Boolean = false,             // the frames are the analyses (hour 0) of the runs of the past days, not one run's forecast hours
    val historyDays: Int = 5,
    val historyRange: Pair<Long, Long>? = null,   // a hand-picked span (epoch seconds); null = the past [historyDays] days
    val since: Long? = null,                  // the start (epoch seconds) of the precipitation-since product
    val polar: PolarCamera? = null,           // set: the globe page shows this polar stereographic map instead of the sphere
    val other: GfsPick? = null,               // what was shown before this: the compare shows it under this one, at the same time
    val compare: Boolean = false,
    val activePane: Int = 0,                  // the compare pane the product controls change: 0 above, 1 below (a tap on a pane selects it)
    val paneB: List<Bitmap>? = null,          // that product's own field and, over it, the shared lines
    val gpuB: GpuPane? = null,                // the second pane's field and lines when the GPU draws them (paneB then holds only what goes over)
    val paneBLoading: Boolean = false,         // that picture is being made (the pane says so)
    val titleB: String? = null,
    val diff: Boolean = false,                // the lower pane shows the upper one minus the lower one (same grid and units)
    val favorites: Set<String> = emptySet(),   // the starred products of the picker
    val otherCycle: NbmCycle? = null,         // the run the lower pane is read from (null: the run above's): the same valid time from another run
    val styleB: Style? = null,
) {
    val file: NbmFile? get() = frames.getOrNull(index)
}

/**
 * The GFS page: the Global Forecast System to 16 days, with the upper air in front (height contours and wind barbs at 250 to 850 mb over a color of your
 * choice) and a few surface fields. It follows the NBM page: runs, frames, a loop, a tap read-out, sectors, sharing a picture.
 */
class GfsViewModel(app: Application) : AndroidViewModel(app) {
    private val core = AppContainer.core
    private val handoff = GlobeHandoff(core)
    /** The map: what is on screen, the finer redraw, and what the GPU draws (shared by every model page). */
    private val map = MapViewport(core, MapRenderer(core, AppContainer.lines), viewModelScope)
    private val gpu: GpuMapEngine get() = map.gpu
    private val viewport: FloatArray get() = map.viewport

    /** The line layers for the GPU map, for the flat map only (the globe stays a bitmap); null when off. */
    fun gpuLayers(): List<GpuLayer>? = if (_state.value.globe) null else map.layers(shown?.third, dark, _state.value.settings.counties)

    private fun outlines(v: View, gf: GpuField?, draws: List<AlertDraw>): List<AlertDraw> = map.outlines(v, gf, draws)
    private fun gpuContoursOn(): Boolean = map.contoursOwned()

    /** The contours' labels, drawn by the GPU. */
    fun gpuText(): List<GpuTextLayer> = map.text(shown?.third)

    /** True when a wind product's color plane and vorticity layer can be drawn by the GPU (heights and barbs stay in the bitmap over them). */
    private fun windOnGpu(product: Product, values: FloatArray): Boolean {
        val st = _state.value
        return !gpu.off && gpu.mode() == 4 && !st.compare && !st.globe &&
            simplemodelview.WindProducts.planeLevel(product.id) != null && simplemodelview.WindProducts.hasPlanes(values, product.grid.cells)
    }

    private fun gpuWindFieldsFor(product: Product, values: FloatArray, v: View, vort: Pair<FloatArray, GfsStyleHolder>?, vorticityOn: Boolean): List<GpuField>? {
        if (!windOnGpu(product, values)) return null
        val base = gpu.field(product.style, values.copyOfRange(0, product.grid.cells), v) ?: return null
        if (!vorticityOn || vort == null) return if (vorticityOn) null else listOf(base)
        val layer = gpu.field(vort.second.style, vort.first, v) ?: return null
        return listOf(base, layer)
    }

    /** The GPU could not draw: back to the bitmap, contours and field included, for the rest of the run. */
    fun gpuFailed() {
        if (gpu.off) return
        map.fail()
        update { it.copy(gpuField = null, gpuFields = emptyList(), gpuParticles = null) }
        if (shown != null && !_state.value.globe) showFrame()
    }
    private val prefs = AppContainer.prefs
    private val repo = AppContainer.gfs
    private val renderer = MapRenderer(core, AppContainer.lines)
    private var dark = false

    /** The state borders the GPU draws on the globe, with the live camera, so a turn moves them at once (empty: not on, or the polar map). */
    fun globeGpuLines(st: GfsState): List<GpuLayer> = if (!st.globe) emptyList() else globeKit.borders(globeW, globeH, st.polar?.radius ?: st.cam.radius, dark, st.settings.counties, st.polar)

    /** How much of the globe the GPU draws (the one GPU switch): 0 none, 2 the borders, 3 the borders, the field, the contours and the barbs. */
    private fun globeGpuMode(): Int = globeKit.mode()

    /** Whether the GPU draws this globe's frames (a loop's too: only the field changes, nothing is drawn ahead and kept); the polar maps keep whole pictures. */
    private fun gpuGlobeFrames(st: GfsState) = globeGpuMode() >= 3
    private var frameJob: Job? = null
    private var preloadJob: Job? = null
    private var mapRegion: String? = null           // the region the picture on screen (or the bare map standing in) is of
    private var shownIndex = 0                      // the frame shown before this one: preloading goes the way of travel
    private var forward = true
    private var playJob: Job? = null
    private var shown: Triple<Product, FloatArray, View>? = null
    private var globeShown: Pair<Product, FloatArray>? = null           // what the globe shows: the product and its values on GFS's own grid
    private val globeRenderer = GlobeRenderer(core, AppContainer.lines)
    private val globeKit = GlobeGpuKit(core, globeRenderer, { gpu })
    // the cropped globe is kept on its data (locked to the box that was downloaded); the worldwide one turns freely
    private val globe = GlobeDriver(viewModelScope, { renderGlobeNow(it) }, { turn -> update { it.copy(cam = turn(it.cam)) } }, { if (globeRegion(_state.value) != null) GlobeDomains.of(core, globeShown?.first?.grid) else null }, { _state.value.globeField != null })
    private val globeW get() = globe.w
    private val globeH get() = globe.h
    // whole-globe frames are big (4 or 8 planes of a million cells): only a few are kept
    private val globalComputed = object : LinkedHashMap<String, GfsGlobal>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GfsGlobal>?) = size > 4
    }
    // behind the few kept for certain: more decoded frames held softly, which the system takes back when memory is short (a loop's later passes find most of their frames)
    private val globalSoft = object : LinkedHashMap<String, java.lang.ref.SoftReference<GfsGlobal>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, java.lang.ref.SoftReference<GfsGlobal>>?) = size > 60
    }
    /**
     * Whole drawn pictures of globe and polar frames, for playing a loop at one view, kept on the phone's storage (not in memory): a loop draws each frame once
     * (while it loads), writes its pixels to a file, and then only reads pictures back (a raw picture of 15 MB reads in a few milliseconds from flash). The key names
     * everything a picture depends on (frame, product, view, size, look, outlook). The folder is emptied when the page starts.
     */
    private class StoredFrame(val file: File, val bytes: Long, val width: Int, val height: Int, val product: Product, val title: String)
    private val frameDir = File(getApplication<Application>().cacheDir, "loop-frames").apply { deleteRecursively(); mkdirs() }
    private val frameCache = LinkedHashMap<String, StoredFrame>(32, 0.75f, true)
    private var frameCacheBytes = 0L
    private var frameSerial = 0

    /** How much storage the pictures may take: a quarter of what is free, from 256 MB to 2 GB (a 24 hour loop on a high-resolution screen is about 400 MB). */
    private val frameBudget: Long = try { (frameDir.usableSpace / 4).coerceIn(FRAME_BUDGET, 2048L * 1024 * 1024) } catch (_: Exception) { FRAME_BUDGET }

    private fun cacheHasRoom(bytes: Long) = synchronized(frameCache) { frameCacheBytes + bytes <= frameBudget }

    private fun cacheGet(key: String): StoredFrame? = synchronized(frameCache) { frameCache[key] }

    /**
     * Writes a picture and keeps it. [evict]: make room by deleting the least recently used ones; without it (a loop playing) a picture that does not fit is not
     * kept, since a loop shows its frames in a circle and dropping the oldest would drop exactly the one wanted next: the frames that fit stay, every pass.
     */
    private fun cachePut(key: String, bitmap: Bitmap, product: Product, title: String, evict: Boolean = true) {
        val bytes = bitmap.byteCount.toLong()
        if (!evict && !cacheHasRoom(bytes) && cacheGet(key) == null) return
        val file = synchronized(frameCache) { File(frameDir, "f${frameSerial++}.argb") }
        try {
            val buffer = java.nio.ByteBuffer.allocateDirect(bitmap.byteCount)
            bitmap.copyPixelsToBuffer(buffer)
            buffer.flip()
            java.io.FileOutputStream(file).channel.use { ch -> while (buffer.hasRemaining()) ch.write(buffer) }
        } catch (_: Exception) { file.delete(); return } catch (_: OutOfMemoryError) { file.delete(); return }
        val dropped = ArrayList<File>()
        synchronized(frameCache) {
            frameCache.put(key, StoredFrame(file, bytes, bitmap.width, bitmap.height, product, title))?.let { frameCacheBytes -= it.bytes; dropped += it.file }
            frameCacheBytes += bytes
            val it = frameCache.entries.iterator()
            while (frameCacheBytes > frameBudget && frameCache.size > 1 && it.hasNext()) {
                val eldest = it.next()
                if (eldest.key == key) continue
                frameCacheBytes -= eldest.value.bytes
                dropped += eldest.value.file
                it.remove()
            }
        }
        dropped.forEach { it.delete() }
    }

    /** A stored picture read back (mapped from its file straight into a new bitmap), or null when the file is gone. */
    private fun readStored(f: StoredFrame): Bitmap? = try {
        java.io.RandomAccessFile(f.file, "r").channel.use { ch ->
            val map = ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, ch.size())
            createBitmap(f.width, f.height).also { it.copyPixelsFromBuffer(map) }
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    override fun onCleared() {
        super.onCleared()
        frameDir.deleteRecursively()
    }

    private fun pictureKey(st: GfsState, file: NbmFile) =
        "${frameKeyOf(st, file)}|${st.cam}|${st.polar}|${globeW}x$globeH|$dark|${globeGpuMode().coerceAtLeast(1) / 2}|${st.settings.contours}|${st.settings.barbDensity}|${st.settings.counties}|${outlook.state.value.version}|${ColorChoices.version.value}|${movingOnGlobe(st)}"

    /** The globe and polar map show the moving wind (and no 500 mb barbs) when it is on, except while a loop plays: its stored pictures keep their barbs. */
    private fun movingOnGlobe(st: GfsState) = WindDraw.particles && !st.playing

    private var globeFrameKey: String? = null            // the name of the globe frame shown: its contour lines are kept under it
    private var prepareJob: Job? = null
    private var lastLoad = 0L
    private var pickedCycle: NbmCycle? = null
    private val grids = HashMap<String, Grid>()
    private var fallbackShown = false
    private val computed = object : LinkedHashMap<String, FloatArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 40
    }

    private val _state = MutableStateFlow(
        GfsState(
            product = if (prefs.getBoolean("gfs_aifs", false)) prefs.getString("aifs_product", null)?.takeIf { id -> id == "hw" || AifsCatalog.products.any { it.id == id } } ?: AifsCatalog.DEFAULT else (prefs.getString("gfs_product", "hw") ?: "hw").let { if (it == GfsHistory.SINCE_ID) "hw" else it },      // the since product needs a start time, which is not kept
            level = prefs.getInt("gfs_level", 500).takeIf { it in GfsCatalog.levels || it == WindProducts.STACK } ?: 500,
            color = prefs.getString("gfs_color", "speed")?.takeIf { k -> WindProducts.colors.any { it.key == k } } ?: "speed",
            vorticity = prefs.getBoolean("gfs_vorticity", false),
            sector = GFS_SECTORS.firstOrNull { it.name == prefs.getString("gfs_sector", null) } ?: GFS_SECTORS[0],
            globe = AppContainer.alphaGlobe,
            settings = readSettings(),
            aifs = prefs.getBoolean("gfs_aifs", false),
            loopSpanHours = prefs.getInt("gfs_loop_hours", 24),      // a day of hourly frames: enough to see the movement
            historyDays = prefs.getInt("gfs_history_days", 5),
        )
    )
    val state: StateFlow<GfsState> = _state

    // the saved places are one list for every page: this page's copy follows it
    init { viewModelScope.launch { AppContainer.places.places.collect { p -> update { it.copy(places = p) } } } }

    private val compareMemory = CompareMemory("gfs_compare")      // "product|level|color" (a precipitation-since total is not kept: its start is not)
    init { compareMemory.follow(viewModelScope, _state) { s -> s.other?.takeIf { s.compare && it.since == null }?.let { "${it.product}|${it.level}|${it.color}" } } }

    init { rememberedPick()?.let { last -> update { it.copy(other = last) } } }
    init { update { it.copy(favorites = prefs.getStringSet("favorites", emptySet()).orEmpty()) } }

    /** Stars or unstars a product of the picker. */
    fun toggleFavorite(id: String) { val favorites = toggleFavorite(prefs, _state.value.favorites, id); update { it.copy(favorites = favorites) } }

    private fun rememberedPick(): GfsPick? {
        val parts = compareMemory.saved?.split('|') ?: return null
        if (parts.size != 3 || parts[0] != "hw" && GfsCatalog.surfaceById(parts[0]) == null) return null
        val level = parts[1].toIntOrNull()?.takeIf { it in GfsCatalog.levels || it == WindProducts.STACK } ?: return null
        return GfsPick(parts[0], level, parts[2].takeIf { k -> WindProducts.colors.any { it.key == k } } ?: return null, null)
    }
    private inline fun update(f: (GfsState) -> GfsState) { _state.value = f(_state.value) }

    private fun readSettings() = PageSettings.read(prefs)

    private val outlook = AppContainer.outlook

    init {
        load(); promptForContact()
        // a newly read (or changed) SPC outlook is drawn at once
        viewModelScope.launch { overlayChanges(lightning = false).collect { if (!_state.value.playing && (shown != null || globeShown != null)) { if (_state.value.globe) requestGlobe(coarse = false) else showFrame() } } }
    }

    // ---- runs and frames ----
    /** A model's runs and frames as last listed, for going back and forth between the two without listing them again; and the run chosen by hand. */
    private class Listed(val cycles: List<NbmCycle>, val cycle: NbmCycle?, val frames: List<NbmFile>, val following: Boolean, val picked: NbmCycle?, val at: Long)
    private val listed = HashMap<Boolean, Listed>()

    /** What the last switch left and what it gave for it: going back without having changed the field returns to the one left. */
    private var switched: Pair<simplemodelview.ModelPick, simplemodelview.ModelPick>? = null

    /** The time asked for came from the other model: say so when this one has not got it. */
    private var matching = false

    /**
     * AIFS or GFS on this page, to compare the two: the same time (the nearest the other has) and the same field where both have it ([simplemodelview.ModelSwitch]).
     * What AIFS has no data for (history, compare, the polar and worldwide views) is left.
     */
    fun setAifs(on: Boolean) {
        val st = _state.value
        if (st.aifs == on) return
        val valid = if (st.history) null else st.file?.valid ?: wantedValid
        if (!st.history && st.frames.isNotEmpty()) listed[st.aifs] = Listed(st.cycles, st.cycle, st.frames, st.following, pickedCycle, lastLoad)
        val shown = simplemodelview.ModelPick(st.product, st.level, st.color)
        val id = if (on) prefs.getString("aifs_product", null)?.takeIf { id -> id == "hw" || AifsCatalog.products.any { it.id == id } } ?: AifsCatalog.DEFAULT
            else prefs.getString("gfs_product", null)?.takeIf { it == "hw" || GfsCatalog.surfaceById(it) != null } ?: "hw"
        val pick = switched?.takeIf { it.second == shown }?.first ?: simplemodelview.ModelSwitch.counterpart(shown, on, shown.copy(product = id))
        switched = shown to pick
        leaveFor(on, pick.product)
        prefs.edit { putString(if (on) "aifs_product" else "gfs_product", pick.product) }
        update { it.copy(level = pick.level, color = pick.color, switching = true) }
        this.shown = null; globeShown = null          // (a tap must not read the other model's values under this one's name)
        wantedValid = valid
        matching = valid != null
        val back = listed[on]
        pickedCycle = back?.picked
        if (back == null || System.currentTimeMillis() - back.at > 10 * 60 * 1000) { load(); return }
        lastLoad = back.at
        val index = valid?.let { v -> simplemodelview.ModelSwitch.nearest(back.frames.map { it.valid }, v) } ?: 0
        update { it.copy(cycles = back.cycles, cycle = back.cycle, frames = back.frames, following = back.following, index = index, notice = matchNote(back.frames[index].valid)) }
        wantedValid = null
        showFrame()
    }

    /** Said once after a switch, when the other model's time is not among this one's. */
    private fun matchNote(got: Long): String? {
        val wanted = wantedValid.takeIf { matching } ?: return null
        matching = false
        return simplemodelview.ModelSwitch.note(if (_state.value.aifs) "AIFS" else "GFS", wanted, got) { LocalTimes.day(it) }
    }

    private fun leaveFor(on: Boolean, product: String) {
        stopPlaying()
        prefs.edit { putBoolean("gfs_aifs", on) }
        pickedCycle = null
        framesB = null
        update { it.copy(aifs = on, product = product, cycles = emptyList(), cycle = null, following = true, frames = emptyList(), index = 0, history = false, historyRange = null,
            compare = false, diff = false, other = null, otherCycle = null, paneB = null, paneBLoading = false, titleB = null, styleB = null, activePane = 0, worldwide = false, polar = null,
            source = null, notice = null, crosshair = null, readout = null, tapLatLon = null) }
        // AIFS has fewer levels and colors: what was chosen for the GFS may not be there
        if (on) update { st ->
            val level = st.level.takeIf { simplemodelview.AifsOpenData.has(it, "speed") } ?: 500
            st.copy(level = level, color = st.color.takeIf { simplemodelview.AifsOpenData.has(level, it) } ?: "speed")
        }
    }

    fun load() {
        stopPlaying()
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            placeholder()
            var failure: Exception? = null
            for (attempt in 0..3) {
                try {
                    val now = System.currentTimeMillis() / 1000
                    if (_state.value.history) {
                        val range = _state.value.historyRange ?: ((now - _state.value.historyDays * 86400L) to now)
                        val frames = repo.listHistory(range.first, range.second, "gfs")
                        if (frames.isEmpty()) throw IllegalStateException("No GFS analyses found for those days.")
                        lastLoad = System.currentTimeMillis()
                        val keep = _state.value.file?.valid
                        val index = keep?.let { v -> frames.indices.minByOrNull { kotlin.math.abs(frames[it].valid - v) } } ?: frames.lastIndex
                        update { it.copy(frames = frames, index = index, cycle = null, following = true) }
                        showCurrent()
                        return@launch
                    }
                    val cycles = repo.listCycles(now, useAifs = _state.value.aifs)
                    if (cycles.isEmpty()) throw IllegalStateException("No recent GFS runs on the server.")
                    val hand = pickedCycle?.takeIf { it in cycles }
                    var note: String? = null
                    var chosen: Pair<NbmCycle, List<NbmFile>>? = null
                    if (hand != null) repo.listFrames(hand, "gfs").takeIf { it.isNotEmpty() }?.let { chosen = hand to it }
                    if (chosen == null) {
                        val first = cycles.first()
                        val firstFrames = repo.listFrames(first, "gfs")
                        val second = cycles.getOrNull(1)?.let { it to repo.listFrames(it, "gfs") }
                        // a run still being written has few frames: show the one before it until it catches up
                        chosen = if (second == null || firstFrames.size >= second.second.size * 0.9) first to firstFrames else second.also { note = "The ${first.shortLabel} run is still being written; showing ${it.first.shortLabel}." }
                    }
                    val picked = chosen ?: throw IllegalStateException("No recent GFS data.")
                    if (picked.second.isEmpty()) throw IllegalStateException("The newest GFS run has no files yet.")
                    lastLoad = System.currentTimeMillis()
                    val keep = wantedValid ?: _state.value.file?.valid
                    val frames = picked.second
                    val index = keep?.let { v -> frames.indices.minByOrNull { kotlin.math.abs(frames[it].valid - v) } } ?: frames.indexOfFirst { it.valid >= now - 1800 }.let { if (it < 0) frames.size - 1 else it }
                    val other = matchNote(frames[index].valid)
                    wantedValid = null
                    update { it.copy(cycles = cycles, cycle = picked.first, following = hand == null, frames = frames, index = index, notice = listOfNotNull(note, other).joinToString(" ").ifEmpty { null } ?: it.notice) }
                    showCurrent()
                    return@launch
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    failure = e
                    if (attempt < 3) delay(2000L shl attempt)
                }
            }
            update { it.copy(busy = false, error = failure?.message ?: "Something went wrong") }
        }
    }

    /** While the page is on screen: every few minutes, whether a run that should be here by now is not. */
    fun watchLate(): Job = viewModelScope.launch {
        while (true) { checkLate(); delay(5 * 60 * 1000L) }
    }

    private val begun = HashSet<Long>()

    private suspend fun checkLate() {
        val now = System.currentTimeMillis() / 1000
        val lateness = simplemodelview.Lateness
        // the last hour a run has (its folder alone says nothing: observations are put there before the forecast)
        suspend fun last(run: Long): Int? = repo.listFrames(NbmCycle.ofEpoch(run, simplemodelview.GfsBucket.VERSION), "gfs").lastOrNull()?.leadHours
        try {
            var late: simplemodelview.Late? = null
            val started = lateness.newestDue(now, 6) { lateness.gfs }
            if (started != null && started !in begun) {
                if (last(started) == null) late = simplemodelview.Late(started, started + lateness.gfs) else begun += started
            }
            update { it.copy(late = late) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* a failed check says nothing */ }
    }

    fun refreshIfStale() {
        val st = _state.value
        if (System.currentTimeMillis() - lastLoad < 30 * 60 * 1000 || st.playing || st.busy || !st.following) return
        load()
    }

    private var framesB: Pair<NbmCycle, List<NbmFile>>? = null

    /** The file of [run] valid at [valid] (within half an hour), or null: the lower pane of a run compare. */
    private suspend fun fileInRun(run: NbmCycle, valid: Long): NbmFile? {
        val frames = framesB?.takeIf { it.first == run }?.second ?: repo.listFrames(run, "gfs").also { framesB = run to it }
        return frames.minByOrNull { kotlin.math.abs(it.valid - valid) }?.takeIf { kotlin.math.abs(it.valid - valid) <= 1800 }
    }

    /** The run menu: in a compare with the lower pane selected it picks that pane's run (the same valid time from another run), otherwise the page's run. */
    fun pickCycleActive(cycle: NbmCycle?) {
        val st = _state.value
        if (st.compare && st.activePane == 1 && st.other != null && !st.history) {
            update { it.copy(otherCycle = (cycle ?: st.cycles.firstOrNull()).takeIf { c -> c != st.cycle }, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
            showFrame()
        } else pickCycle(cycle)
    }

    /** The lower pane as the difference of the two (the upper one minus the lower one), or as itself again. */
    fun setDifference(on: Boolean) {
        if (_state.value.diff == on) return
        update { it.copy(diff = on, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
        showFrame()
    }

    private fun runTag(c: NbmCycle, valid: Long) = " \u00B7 ${c.shortLabel} f${(valid - c.epoch) / 3600}"

    fun pickCycle(cycle: NbmCycle?) { pickedCycle = cycle; update { it.copy(history = false) }; load() }

    /** The analyses of the past [days] days (a frame per run) in place of one run's forecast hours: play it, or save it as a loop video. 0 leaves history. */
    fun setHistory(days: Int) {
        if (days > 0) prefs.edit { putInt("gfs_history_days", days) }
        stopPlaying()
        update { it.copy(history = days > 0, historyDays = if (days > 0) days else it.historyDays, historyRange = null, frames = if (days > 0) emptyList() else it.frames, index = 0) }
        load()
    }

    /** The analyses from [from] to [to] (epoch seconds; the bucket reaches back to 2021-03-23): every run for a few weeks, thinned beyond that. */
    fun setHistoryRange(from: Long, to: Long) {
        stopPlaying()
        update { it.copy(history = true, historyRange = from to to, frames = emptyList(), index = 0) }
        load()
    }

    // the extended point view asks for the synoptic set up at a valid time: Heights & Winds at 500 mb at the frame nearest it
    private var wantedValid: Long? = null

    /** Shows heights and winds at 500 mb at the frame nearest [valid] (epoch seconds); done when the run's frames are listed, otherwise as soon as they are. */
    fun showValid(valid: Long) {
        val wasAifs = _state.value.aifs
        if (wasAifs) leaveFor(false, "hw")
        wantedValid = valid
        stopPlaying()
        prefs.edit { putString("gfs_product", "hw").putInt("gfs_level", 500) }
        update { it.copy(product = "hw", level = 500, crosshair = null, readout = null) }
        val frames = _state.value.frames
        if (wasAifs) { load(); return }
        if (frames.isEmpty()) return
        wantedValid = null
        update { it.copy(index = frames.indices.minByOrNull { i -> kotlin.math.abs(frames[i].valid - valid) } ?: 0) }
        showFrame()
    }

    /**
     * The heights and winds view of the REFS page, at its valid time: area, level, color, vorticity switch and time in one step. Nothing is redrawn until the frames are listed (a redraw
     * started now would cancel the page's first load, which runs on the same job); the load then honors the time asked for.
     */
    fun showView(valid: Long, level: Int, colorKey: String, vorticity: Boolean, sector: Sector?) {
        val wasAifs = _state.value.aifs
        if (wasAifs) leaveFor(false, "hw")
        stopPlaying()
        val lvl = level.takeIf { it in GfsCatalog.levels || it == WindProducts.STACK } ?: 500
        val color = colorKey.takeIf { k -> WindProducts.colors.any { it.key == k } } ?: "speed"
        prefs.edit { putString("gfs_product", "hw").putInt("gfs_level", lvl).putString("gfs_color", color).putBoolean("gfs_vorticity", vorticity) }.also { if (sector != null) prefs.edit { putString("gfs_sector", sector.name) } }
        update { it.copy(product = "hw", level = lvl, color = color, vorticity = vorticity, sector = sector ?: it.sector, globe = false, polar = null, crosshair = null, readout = null, tapLatLon = null) }
        val frames = _state.value.frames
        if (frames.isEmpty()) { wantedValid = valid; if (wasAifs) load(); return }
        wantedValid = null
        update { it.copy(index = frames.indices.minByOrNull { i -> kotlin.math.abs(frames[i].valid - valid) } ?: 0) }
        showFrame()
    }

    // ---- what is shown ----
    /** In a compare with the pane below selected: [pick] replaces that pane only (the time and zoom stay). True when it did. */
    private fun forPaneB(pick: (GfsPick) -> GfsPick): Boolean {
        val st = _state.value
        val o = st.other ?: return false
        if (!st.compare || st.activePane != 1) return false
        update { it.copy(other = pick(o), paneB = null, paneBLoading = true, titleB = null, styleB = null) }
        showFrame()
        return true
    }

    /** What the controls are showing: the pick of the selected pane. */
    fun activePick(st: GfsState = _state.value): GfsPick = if (st.compare && st.activePane == 1 && st.other != null) st.other else GfsPick(st.product, st.level, st.color, st.since)

    fun selectPane(i: Int) { if (_state.value.activePane != i) update { it.copy(activePane = i) } }

    /** In a compare: the two panes change places (the one above becomes the one below). */
    fun swapPanes() {
        val st = _state.value
        val o = st.other ?: return
        stopPlaying()
        prefs.edit { putString("gfs_product", o.product).putInt("gfs_level", o.level).putString("gfs_color", o.color) }
        update { it.copy(product = o.product, level = o.level, color = o.color, since = o.since, other = GfsPick(st.product, st.level, st.color, st.since), paneB = null, paneBLoading = true, titleB = null, styleB = null) }
        showFrame()
    }

    fun pickHeightsAndWinds() { if (forPaneB { it.copy(product = "hw") }) return; prefs.edit { putString(if (_state.value.aifs) "aifs_product" else "gfs_product", "hw") }; update { it.copy(product = "hw") }; showFrame() }
    private fun sinceTitle(st: GfsState, file: NbmFile) = "Precipitation from ${formatUtc((st.since ?: 0L) / 21600L * 21600L)} to ${formatUtc(file.valid)}"

    /** Precipitation from [start] (epoch seconds, back to 2021-03-23) to the time of the frame shown: it follows the slider and plays as a loop. */
    fun pickPrecipSince(start: Long) {
        if (forPaneB { it.copy(product = GfsHistory.SINCE_ID, since = start) }) return
        prefs.edit { putString("gfs_product", GfsHistory.SINCE_ID) }
        update { it.copy(product = GfsHistory.SINCE_ID, since = start, crosshair = null, readout = null) }
        showFrame()
    }

    fun pickSurface(id: String) { if (forPaneB { it.copy(product = id) }) return; prefs.edit { putString(if (_state.value.aifs) "aifs_product" else "gfs_product", id) }; update { it.copy(product = id) }; showFrame() }
    fun pickLevel(level: Int) { if (forPaneB { it.copy(product = "hw", level = level) }) return; prefs.edit { putInt("gfs_level", level) }; update { it.copy(level = level, product = "hw") }; showFrame() }
    fun pickColor(key: String) { if (forPaneB { it.copy(product = "hw", color = key) }) return; prefs.edit { putString("gfs_color", key) }; update { it.copy(color = key, product = "hw") }; showFrame() }

    fun setVorticity(on: Boolean) { prefs.edit { putBoolean("gfs_vorticity", on) }; update { it.copy(vorticity = on) }; showFrame() }

    /**
     * The absolute vorticity at the level of the heights and winds, drawn translucent over the picture (under the height lines and barbs): the strong values (a trough, a shortwave, a
     * jet streak) in color, the rest clear. At the same pixels as the picture, so it is smooth between the cells. Null when it is not wanted, or cannot be read (the picture is then as before).
     */
    private var shownVort: Pair<FloatArray, GfsStyleHolder>? = null          // the vorticity of the picture shown, for the finer redraw of a zoomed-in part
    private class GfsStyleHolder(val style: Style)

    private fun vorticityOverlay(values: FloatArray, style: Style, view: View): Overlay {
        val argb = IntArray(view.pixelWidth * view.pixelHeight)
        core.render(values, view, style, IntArray(10), argb)
        return Overlay(android.graphics.Bitmap.createBitmap(argb, view.pixelWidth, view.pixelHeight, android.graphics.Bitmap.Config.ARGB_8888), android.graphics.RectF(0f, 0f, view.pixelWidth.toFloat(), view.pixelHeight.toFloat()), bold = false, source = OverlaySource(values, style, null, smooth = true))
    }

    private suspend fun vorticityLayer(st: GfsState, file: NbmFile, target: Grid, view: View, build: Boolean = true): Overlay? {
        shownVort = null
        val (values, style) = vorticityField(st, file, target) ?: return null
        shownVort = values to GfsStyleHolder(style)
        if (!build) return null
        return withContext(Dispatchers.Default) { vorticityOverlay(values, style, view) }
    }

    /** The vorticity values and their colors for what [st] shows, or null when the layer is off or not for it, or cannot be read. */
    private suspend fun vorticityField(st: GfsState, file: NbmFile, target: Grid): Pair<FloatArray, Style>? {
        if (st.aifs || !st.vorticity || st.product != "hw" || st.color == "absv") return null
        val level = if (st.level == WindProducts.STACK) 500 else st.level
        val style = GfsCatalog.colorStyle("absv").copy(opacity = 0.75)
        val product = simplemodelview.GfsProduct("absv_layer", "Absolute vorticity", GfsCatalog.SURFACE, style, simplemodelview.FloatMap { it * 1e5f }, simplemodelview.GfsMessage("ABSV", "$level mb"))
        val key = "${file.url}|absv|$level|${st.sector.name}"
        val values = try {
            computed[key] ?: withContext(Dispatchers.Default) { repo.loadField(file, product, target, statusHandler(), regionFor(st), st.settings.gfsCrop) }.also { computed[key] = it }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        return values to style
    }

    fun pickSector(sector: Sector) {
        prefs.edit { putString("gfs_sector", sector.name) }
        stopPlaying()
        update { it.copy(sector = sector, globe = false, polar = null, crosshair = null, readout = null, tapLatLon = null) }
        showFrame()
    }

    /** What the page shows, for the next model page ([PageLink]). */
    fun linkOut(): PageLink? = _state.value.let { st -> st.file?.valid?.let { PageLink(it, st.sector.name) } }

    /** The time and area of another model page: the nearest frame (kept for when the frames are listed), the area when this page has it. */
    fun linkIn(link: PageLink) {
        GFS_SECTORS.firstOrNull { it.name == link.sector }?.takeIf { it.name != _state.value.sector.name }?.let(::pickSector)
        val frames = _state.value.frames
        if (frames.isEmpty()) wantedValid = link.valid
        else pickIndex(frames.indices.minByOrNull { kotlin.math.abs(frames[it].valid - link.valid) } ?: 0)
    }

    fun pickIndex(index: Int) { update { it.copy(index = index.coerceIn(0, maxOf(0, it.frames.size - 1))) }; showFrame() }

    /** The color bar's range or colors changed: the same picture drawn again. */
    fun colorsChanged() { if (shown != null || globeShown != null) showFrame() }

    fun setDark(isDark: Boolean) { if (dark == isDark) return; dark = isDark; if (shown != null || globeShown != null) showFrame() }

    fun dismissNotice() = update { it.copy(notice = null) }
    fun reportNotice(text: String) = update { it.copy(notice = text) }

    /** The box the sector needs: the sector and a margin (its Lambert box bends). NOMADS crops to it; AWS is read down to its south edge. */
    private fun regionFor(st: GfsState): DoubleArray = boxOf(st.sector)
    private fun boxOf(sector: Sector): DoubleArray = sector.let { doubleArrayOf(maxOf(-180.0, it.west - 3), maxOf(-90.0, it.south - 3), minOf(180.0, it.east + 3), minOf(90.0, it.north + 3)) }

    private fun gridFor(sector: Sector): Grid = grids.getOrPut(sector.name) { core.planLambertBox(sector.west, sector.south, sector.east, sector.north, 25_000.0) }

    /** With a frame on screen, the ones the arrows would show next are downloaded (not while a loop runs, which downloads its own). */
    private fun preload() {
        val st = _state.value
        if (st.index != shownIndex) { forward = st.index > shownIndex; shownIndex = st.index }
        preloadJob?.cancel()
        if (st.playing || (prefs.getBoolean("wifi_only", false) && AppContainer.isMetered())) return
        val next = simplemodelview.preloadFrames(TimeStep.frames(st.frames.map { it.valid }, upperAir(st)), st.index, forward)
        preloadJob = viewModelScope.launch {
            for (i in next) {
                if (st.product != GfsHistory.SINCE_ID) {
                    val surface = GfsCatalog.surfaceById(st.product)
                    try { if (st.globe) repo.prefetch(globeFile(st, st.frames[i]), st.level, st.color, surface, globeRegion(st), globeRegion(st) != null) else repo.prefetch(st.frames[i], st.level, st.color, surface, regionFor(st), st.settings.gfsCrop) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                }
            }
            // last, the frame on screen for all of CONUS (50 to 130 KB), so backing out of a region shows it at once: this frame only, and only as NOMADS's small cropped file
            val conus = GFS_SECTORS[0]
            val file = st.frames.getOrNull(st.index)
            if (file != null && !st.aifs && !st.history && st.product != GfsHistory.SINCE_ID && st.polar == null && !st.worldwide && st.settings.gfsCrop && st.sector.isWithin(conus)) {
                delay(1500)          // (a pan through the frames cancels this before it asks)
                try { repo.prefetch(file, st.level, st.color, GfsCatalog.surfaceById(st.product), boxOf(conus), crop = true, cropOnly = true) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
        }
    }

    private fun showFrame() {
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            try { showCurrent() } catch (e: CancellationException) { throw e } catch (e: Exception) { update { it.copy(busy = false, loadStatus = null, error = e.message) } }
        }
    }

    private fun statusHandler(): (String) -> Unit = { text ->
            when {
                text.startsWith("Source: ") -> {
                    update { it.copy(source = text.removePrefix("Source: ")) }
                    if (text.startsWith("Source: NOMADS")) fallbackShown = false
                }
                // NOMADS did not deliver: say so once (the frames after it take the same slower road), until it works again
                text.startsWith("NOMADS:") -> update {
                    val reason = text.removePrefix("NOMADS: ").substringBefore(". Using")
                    it.copy(loadStatus = text, notice = if (fallbackShown) it.notice else "NOMADS did not answer ($reason). Loading the whole fields from AWS instead: bigger downloads and slower.")
                }.also { fallbackShown = true }
                else -> update { it.copy(loadStatus = text) }
            }
        }

    /** The product shown for the state's choice on [grid], and its title. */
    private fun productFor(st: GfsState, surface: simplemodelview.GfsProduct?, grid: Grid): Pair<Product, String> {
        if (surface != null) return Product(surface.id, surface.title, surface.group, surface.style, false, null, grid) to surface.title
        val id = GfsCatalog.windId(st.level, st.color) ?: "wind${st.level}_mean"
        val color = WindProducts.colors.firstOrNull { it.key == st.color }
        val top = if (st.level == WindProducts.STACK) 500 else st.level
        val title = (if (st.level == WindProducts.STACK) "500 mb Height with 850 / 700 / 500 mb Wind Barbs" else "${st.level} mb Height and Wind Barbs") + if (color == null || color.source == null) "" else " over ${if (color.key == "tlev" || color.key == "rhlev") color.title.replace("the level", "$top mb") else color.title}"
        return Product(id, title, GfsCatalog.HEIGHTS_AND_WINDS, GfsCatalog.colorStyle(st.color, top), false, null, grid) to title
    }

    private fun frameKeyOf(st: GfsState, file: NbmFile) = "${file.url}|${st.product}|${st.since}|${st.level}|${st.color}|${globeRegion(st)?.joinToString(",") ?: "world"}"

    /** The file the globe reads: the page's own 0.25 degree one, or for the worldwide view the 1 degree file of the same run and hour (about a sixth of the download of the 0.25 degree whole fields: 174 KB against 1.9 MB for the 500 mb winds). */
    private fun globeFile(st: GfsState, file: NbmFile): NbmFile {
        if (!st.worldwide) return file
        // (the 1 degree files exist every 3 hours only: the nearest one is read)
        val lead = Regex("\\.f(\\d{3})$").find(file.key)?.groupValues?.get(1)?.toInt() ?: return file
        val near = ((lead + 1) / 3) * 3
        return file.copy(key = file.key.replace("pgrb2.0p25", "pgrb2.1p00").replace(Regex("\\.f\\d{3}$"), ".f" + near.toString().padStart(3, '0')), valid = file.run + near * 3600L)
    }

    /**
     * The box of data the globe takes: the page's area, cropped on NOMADS (about a seventeenth of the download of whole fields, measured for the 500 mb winds), when the GFS crop
     * is on; null (whole fields, from AWS) for the polar maps or with the crop off.
     */
    private fun globeRegion(st: GfsState): DoubleArray? = if (st.aifs || (st.polar == null && st.settings.gfsCrop && !st.worldwide)) regionFor(st) else null

    /** The decoded whole-globe fields of a frame: kept for the last few frames, else read (the messages are on the device once downloaded) and decoded. */
    private suspend fun globalData(st: GfsState, wanted: NbmFile): GfsGlobal {
        val file = globeFile(st, wanted)
        val since = st.product == GfsHistory.SINCE_ID
        val surface = GfsCatalog.surfaceById(if (since) "apcptot_gfs" else st.product)
        val status = statusHandler()
        val key = frameKeyOf(st, wanted)
        synchronized(globalComputed) { globalComputed[key] ?: globalSoft[key]?.get()?.also { globalComputed[key] = it } }?.let { return it }
        return withContext(Dispatchers.Default) {
            Timings.timed("data") {
                if (since) {
                    var grid: Grid? = null
                    val values = repo.precipitationSince(st.since ?: throw IllegalStateException("no start time"), file, "gfs", "globe|${globeRegion(st)?.joinToString(",") ?: "world"}", { f, p -> repo.loadFieldGlobal(f, p, status, globeRegion(st)).also { grid = it.grid }.values }, { d, n -> status("Precipitation: $d of $n runs…") })
                    GfsGlobal(grid ?: Grid.REFS, values)
                } else if (st.product == "apcp6_gfs") {
                    var grid: Grid? = null
                    val values = repo.precipitationLast6(file, "gfs") { f, p -> repo.loadFieldGlobal(f, p, status, globeRegion(st)).also { grid = it.grid }.values }
                    GfsGlobal(grid ?: Grid.REFS, values)
                } else if (surface != null) repo.loadFieldGlobal(file, surface, status, globeRegion(st)) else repo.loadWindGlobal(file, st.level, st.color, status, globeRegion(st))
            }
        }.also { synchronized(globalComputed) { globalComputed[key] = it; globalSoft[key] = java.lang.ref.SoftReference(it) } }
    }

    /**
     * Gets the next frame of a loop ready while this one is shown (its fields decoded, its contour lines traced and turned into places), so the turn to it is
     * only the drawing. A flat map keeps every frame of a loop already; this is for the globe and the polar maps.
     */
    private suspend fun prepareFrame(index: Int, render: Boolean = false) {
        val st = _state.value
        if (!st.globe) return
        val file = st.frames.getOrNull(index) ?: return
        val since = st.product == GfsHistory.SINCE_ID
        val surface = GfsCatalog.surfaceById(if (since) "apcptot_gfs" else st.product)
        val data = globalData(st, file)
        val (product, title0) = productFor(st, surface, data.grid)
        if (st.settings.contours) globeRenderer.warmContours(data.grid, data.values, product.style, product, frameKeyOf(st, file), globeRenderer.contourEvery(data.grid, st.cam, globeW, globeH))
        // the whole picture too: drawn once, here, written to storage, and played from there (as many frames as the storage budget holds)
        if (render && globeW > 0 && !gpuGlobeFrames(st)) {
            val key = pictureKey(st, file)
            if (cacheGet(key) == null && cacheHasRoom(globeW.toLong() * globeH * 4)) {
                val title = if (since) sinceTitle(st, file) else title0
                withContext(Dispatchers.Default) {
                    val bitmap = renderGlobeBitmap(st, product, data.values, file, frameKeyOf(st, file), 1)
                    cachePut(key, bitmap, product, title, evict = false)
                    bitmap.recycle()                // (never on screen: only its file is kept)
                }
            }
        }
    }

    /** The whole globe for the frame: whole fields on GFS's own grid (no crop), drawn on the sphere. */
    private suspend fun showGlobeFrame(st: GfsState, file: NbmFile) {
        if (st.playing && !gpuGlobeFrames(st)) cacheGet(pictureKey(st, file))?.let { c ->
            // a loop playing: the picture drawn ahead, read back from storage, nothing decoded (a tap waits until it is paused: see stopPlaying)
            val bitmap = withContext(Dispatchers.IO) { Timings.timed("stored") { readStored(c) } }
            if (bitmap != null) {
                globeShown = null
                globeFrameKey = frameKeyOf(st, file)
                update { it.copy(map = bitmap, style = c.product.style, title = c.title, busy = false, loadStatus = null, gpuParticles = null) }
                return
            }
        }
        val since = st.product == GfsHistory.SINCE_ID
        val surface = GfsCatalog.surfaceById(if (since) "apcptot_gfs" else st.product)
        val data = globalData(st, file)
        globeFrameKey = frameKeyOf(st, file)
        val (product, title0) = productFor(st, surface, data.grid)
        val title = if (since) sinceTitle(st, file) else title0
        globeShown = product to data.values
        update { it.copy(style = product.style, title = title, loadStatus = null) }
        if (globeW > 0) renderGlobeNow(1) else update { it.copy(busy = false) }
    }

    // ---- the globe ----
    fun onGlobeTap(px: Float, py: Float) {
        val (product, values) = globeShown ?: return
        val st = _state.value
        val ll = if (st.polar != null) st.polar.inverse(globeW, globeH, px.toDouble(), py.toDouble()) else globeInverse(st.cam, globeW, globeH, px.toDouble(), py.toDouble())
        if (ll == null) { clearTap(); return }
        val grid = product.grid
        val (c, r) = core.latLonToGrid(grid, ll[0], ll[1])
        val column = Math.round(c).toInt().coerceIn(0, grid.columns - 1)
        val row = Math.round(r).toInt().coerceIn(0, grid.rows - 1)
        update { it.copy(readout = readout(core, product, values, emptyList(), column, row, trueFrameWinds = true) + (outlook.readoutAt(ll[0], ll[1], _state.value.file?.valid, _state.value.file?.run)?.let { t -> "   \u00B7 $t" } ?: ""), tapLatLon = ll[0] to ll[1]) }
    }

    fun setGlobe(on: Boolean) {
        if (_state.value.globe == on && _state.value.polar == null) return
        stopPlaying()
        val cam = handoff.switching(on && !_state.value.globe, shown?.third, viewport, globeW, globeH)
        update { it.copy(globe = on, polar = null, cam = cam ?: it.cam, crosshair = null, readout = null, tapLatLon = null) }
        showFrame()
    }

    /** Back to the flat map from the globe: the sector that holds what the globe shows, zoomed to it. */
    /** A region picked while on the globe: the camera zooms to the region's extent and the globe stays free to turn (it is not locked to the region). */
    /** The worldwide view: the globe takes the whole world at 1 degree (a small file) and turns freely; off: the cropped 0.25 degree box of the page's area, locked to its data. */
    fun setWorldwide(on: Boolean) {
        if (_state.value.worldwide == on) return
        stopPlaying()
        update { it.copy(worldwide = on, crosshair = null, readout = null, tapLatLon = null) }
        showFrame()
    }

    fun zoomGlobeTo(sector: Sector) {
        if (globeW == 0) { pickSector(sector); return }
        if (_state.value.worldwide) {         // (the data is the whole world already: only the camera goes)
            val cam = handoff.fit(doubleArrayOf(sector.west, sector.south, sector.east, sector.north), globeW, globeH).let(globe::fitted)
            update { it.copy(cam = cam, crosshair = null, readout = null, tapLatLon = null) }
            globe.request(false)
            return
        }
        val cam = handoff.fit(doubleArrayOf(sector.west, sector.south, sector.east, sector.north), globeW, globeH).let(globe::fitted)
        prefs.edit { putString("gfs_sector", sector.name) }
        stopPlaying()
        // (the sector is also what the globe's data is cropped to: a new region is a new download, kept for the next time)
        update { it.copy(sector = sector, polar = null, cam = cam, crosshair = null, readout = null, tapLatLon = null) }
        showFrame()
    }

    fun showMapHere() { handoff.leaving(_state.value.cam, globeW, globeH, GFS_SECTORS)?.let { pickSector(it) } }

    fun focusApplied() = update { it.copy(focus = null) }

    /** The globe turned to look straight down on a pole. */
    fun setGlobePole(north: Boolean) {
        stopPlaying()
        val wasGlobe = _state.value.globe && _state.value.polar == null
        update { it.copy(globe = true, polar = null, cam = it.cam.copy(lat = if (north) 90.0 else -90.0, lon = if (north) -100.0 else 80.0), crosshair = null, readout = null, tapLatLon = null) }
        if (wasGlobe && globeShown != null) requestGlobe(coarse = false) else showFrame()
    }

    /** The polar stereographic map of one hemisphere (the pole in the middle, out to 20 degrees). */
    fun setPolar(north: Boolean) {
        stopPlaying()
        val wasGlobe = _state.value.globe
        val radius = if (globeW > 0) 0.48 * minOf(globeW, globeH) else 300.0
        update { it.copy(globe = true, polar = PolarCamera(north, if (north) -100.0 else 80.0, radius), crosshair = null, readout = null, tapLatLon = null) }
        if (wasGlobe && globeShown != null) requestGlobe(coarse = false) else showFrame()
    }

    fun polarGesture(dx: Float, dy: Float, zoom: Float, cx: Float, cy: Float) {
        val minR = 0.3 * minOf(globeW, globeH)
        update { st -> st.polar?.let { st.copy(polar = it.turned(dx.toDouble(), dy.toDouble(), cx.toDouble(), cy.toDouble(), globeW, globeH).zoomed(zoom.toDouble(), minR, minR * 30)) } ?: st }
        globe.settle()
    }

    fun setGlobeSize(w: Int, h: Int) = globe.setSize(w, h, onFirst = { w, h -> update { it.copy(cam = handoff.enter?.let { b -> handoff.fit(b, w, h) } ?: it.cam.copy(radius = 0.49 * minOf(w, h)), polar = it.polar?.copy(radius = 0.48 * minOf(w, h))) } }, after = { handoff.enter = null }, ready = { _state.value.globe && globeShown != null })

    fun globeGesture(dx: Float, dy: Float, zoom: Float, px: Float, py: Float) = globe.gesture(dx, dy, zoom, px, py)

    private fun requestGlobe(coarse: Boolean) = globe.request(coarse)

    /** A place on the globe or polar map as the page has it now (null where it is not shown). */
    private fun globeProjection(st: GfsState, width: Int, height: Int): PlaceProjection =
        { lat, lon -> st.polar?.project(width, height, lat, lon) ?: if (st.polar == null) globeForward(st.cam, width, height, lat, lon) else null }

    /** One picture of a frame's globe or polar map at the view [st] has (GFS's winds are east and north already: no map axes to turn from). */
    private fun renderGlobeBitmap(st: GfsState, product: Product, values: FloatArray, file: NbmFile?, frameKey: String?, stride: Int, gpuField: Boolean = false, gpuContours: Boolean = false, gpuBarbs: Boolean = false): Bitmap {
        val valid = file?.valid
        val run = file?.run
        outlook.want(valid, run)
        return globeRenderer.render(
            product.grid, values, product.style, emptyList(), st.cam, globeW, globeH, stride, dark, product, st.settings.contours, st.settings.barbDensity, windInTrueFrame = true,
            polar = st.polar, counties = st.settings.counties, frameKey = frameKey, alerts = if (gpuField) emptyList() else outlookDrawsOn(outlook, valid, run, globeProjection(st, globeW, globeH)),
            windBarbs = !(movingOnGlobe(st) && !(simplemodelview.WindProducts.hasColorField(product.id) && !st.settings.particleColor)), gpuField = gpuField, gpuContours = gpuContours, gpuBarbs = gpuBarbs,
            gpuStates = globeGpuMode() >= 2, gpuBorders = globeGpuMode() >= 2,
        )
    }

    /** The contour lines of the globe's frame for the GPU: a halo under each line, ordinary levels then the bold ones, sized and colored as the picture's own. */
    /** Whether the globe's picture has barbs at all now (not where moving particles show the wind instead). */
    private fun windBarbsOnGlobe(st: GfsState, product: Product) = !(movingOnGlobe(st) && !(simplemodelview.WindProducts.hasColorField(product.id) && !st.settings.particleColor))

    private suspend fun renderGlobeNow(stride: Int) {
        val (product, values) = globeShown ?: return
        if (globeW == 0 || values.size < product.grid.cells) return
        val st = _state.value
        val file = st.file
        val frameKey = globeFrameKey
        var under: Bitmap? = null
        val plan = withContext(Dispatchers.Default) {
            globeKit.plan(product.grid, values, product.style, product, st.cam, globeW, globeH, dark, st.settings.contours, st.settings.barbDensity, null, frameKey = frameKey, barbsOn = windBarbsOnGlobe(st, product), polar = st.polar)
        }
        val gf = plan?.field
        val contours = plan?.contours ?: emptyList()
        val barbs = plan?.barbs ?: emptyList()
        // (the outlook shapes go with the field to the GPU)
        val alertGpu = if (gf == null) emptyList() else withContext(Dispatchers.Default) { globeKit.alertLayers(globeW, st.polar?.radius ?: st.cam.radius) { outlookDrawsOn(outlook, file?.valid, file?.run, it) } }
        val bitmap = withContext(Dispatchers.Default) { renderGlobeBitmap(st, product, values, file, frameKey, stride, gpuField = gf != null, gpuContours = contours.isNotEmpty(), gpuBarbs = barbs.isNotEmpty()).also { if (gf != null) under = globeRenderer.splitUnder } }
        if (stride == 1 && file != null && frameKey != null && gf == null) {
            val key = pictureKey(st, file)
            val title = st.title
            // written beside the screen (the picture is only read): the next pass of a loop, or a turn back to this frame, reads it instead of drawing it
            viewModelScope.launch(Dispatchers.IO) { if (cacheGet(key) == null) cachePut(key, bitmap, product, title, evict = !st.playing) }
        }
        // the moving wind once the picture has settled (a turn or a zoom draws coarse pictures first, without it)
        val particles = if (stride == 1) withContext(Dispatchers.Default) { globeParticles(st, product, values) } else null
        if (!_state.value.globe) return      // (the view went back to the flat map while this was being drawn: its picture must not replace the map's)
        update { it.copy(map = bitmap, mapCam = st.cam, mapPolar = st.polar, busy = false, gpuParticles = particles, globeField = gf, globeUnder = under, globeContours = contours + alertGpu, globeBarbs = barbs) }
        // the tapped place keeps its read-out through a new time or product
        if (_state.value.polar == null) _state.value.tapLatLon?.let { (la, lo) -> globeForward(_state.value.cam, globeW, globeH, la, lo)?.let { onGlobeTap(it[0].toFloat(), it[1].toFloat()) } }
    }

    /** The globe's or the polar map's wind (true east / north) as moving particles, laid out on the picture's pixels; null as on the flat maps (not Moving, not the wind-speed color). */
    private fun globeParticles(st: GfsState, product: Product, values: FloatArray): GpuParticles? {
        if (!movingOnGlobe(st) || (simplemodelview.WindProducts.hasColorField(product.id) && !st.settings.particleColor) || globeW <= 0 || globeH <= 0) return null
        val level = simplemodelview.WindProducts.planeLevel(product.id) ?: return null
        val cells = product.grid.cells
        val stack = level == simplemodelview.WindProducts.STACK && simplemodelview.WindProducts.isStackFrame(values, cells)
        val k = simplemodelview.WindProducts.stackLevels.indexOf(500)
        val (up, vp) = if (stack) simplemodelview.WindProducts.stackU(k) to simplemodelview.WindProducts.stackV(k) else simplemodelview.WindProducts.U to simplemodelview.WindProducts.V
        if (values.size < cells * (maxOf(up, vp) + 1)) return null
        val w = globeW; val h = globeH
        val polar = st.polar
        val pw = if (polar != null) simplemodelview.earthWindOnPicture(core, product.grid, values, values, cells * up, cells * vp, w, h, { x, y -> polar.inverse(w, h, x, y) }, { la, lo -> polar.project(w, h, la, lo) })
        else simplemodelview.earthWindOnPicture(core, product.grid, values, values, cells * up, cells * vp, w, h, { x, y -> globeInverse(st.cam, w, h, x, y) }, { la, lo -> globeForward(st.cam, w, h, la, lo) })
        return GpuParticles.of(pw, dark, st.settings)
    }

    private var shownPick: GfsPick? = null

    /** The field of what [st] says is shown at [file], on [target]'s grid: its values, product and title. */
    private suspend fun fieldFor(st: GfsState, file: NbmFile, target: Grid): Triple<FloatArray, Product, String> {
        val since = st.product == GfsHistory.SINCE_ID
        val surface = GfsCatalog.surfaceById(if (since) "apcptot_gfs" else st.product)
        val status = statusHandler()
        val key = "${file.url}|${st.product}|${st.since}|${st.level}|${st.color}|${st.sector.name}"
        val region = regionFor(st)
        val values = computed[key] ?: withContext(Dispatchers.Default) {
            Timings.timed("data") {
                if (since) repo.precipitationSince(st.since ?: throw IllegalStateException("no start time"), file, "gfs", "sector|${st.sector.name}|${st.settings.gfsCrop}", { f, p -> repo.loadField(f, p, target, status, region, st.settings.gfsCrop) }, { d, n -> status("Precipitation: $d of $n runs…") })
                else if (st.product == "apcp6_gfs") repo.precipitationLast6(file, "gfs") { f, p -> repo.loadField(f, p, target, status, region, st.settings.gfsCrop) }
                else if (surface != null) repo.loadField(file, surface, target, status, region, st.settings.gfsCrop) else repo.loadWind(file, st.level, st.color, target, status, region, st.settings.gfsCrop)
            }
        }.also { computed[key] = it }
        val (product, title0) = productFor(st, surface, target)
        return Triple(values, product, if (since) sinceTitle(st, file) else title0)
    }

    /** Shows the previous product under this one (or back to one picture). */
    /** The pane the next product picked goes into (the picker's 1 / 2): the second one starts the compare when it is off. */
    fun usePane(i: Int) {
        if (AppMode.simple || i != 1 || _state.value.compare) { selectPane(i); return }
        update { it.copy(compare = true, activePane = 1, other = it.other ?: GfsPick(it.product, it.level, it.color, it.since), paneB = null, paneBLoading = true, titleB = null, styleB = null) }
    }

    fun setCompare(on: Boolean) {
        if (_state.value.compare == on) return
        val last = if (on) rememberedPick()?.takeIf { it != _state.value.let { s -> GfsPick(s.product, s.level, s.color, s.since) } } else null      // the second pane as it was last
        update { it.copy(compare = on, paneB = null, paneBLoading = true, titleB = null, styleB = null, activePane = 0, other = last ?: it.other, otherCycle = if (on) it.otherCycle else null, diff = if (on) it.diff else false) }
        if (on && _state.value.globe) { showMapHere(); return }      // the globe has no compare: on to the flat map of the region it is looking at
        if (on) showFrame()
    }

    /** The compare's second picture: the other product at this same frame, as its own field only, with the lines and alerts over it once. */
    private val SECOND: (SecondPane?, String?) -> Unit = { p, notice -> update { it.copy(paneBLoading = false, loadStatus = null, paneB = p?.bitmaps(), gpuB = p?.gpu, titleB = p?.title, styleB = p?.style, notice = notice ?: it.notice) } }

    /** What a compare's lower picture holds, for the tapped read-out. */
    private var secondShown: SecondShown? = null

    /** The part of the picture's width on screen, and what the lower pane was last drawn from and for: its barbs are sized to the zoom. */
    private fun zoomNow() = (viewport[2] - viewport[0]).coerceIn(0.1f, 1f)
    private var paneZoom = 1f
    private var paneSource: (suspend () -> Unit)? = null
    private var paneJob: Job? = null

    private suspend fun computePaneB(product: Product, values: FloatArray, view: View, file: NbmFile, target: Grid, quiet: Boolean = false, gf: GpuField? = null, overA: Bitmap? = null) {
        secondShown = null
        paneSource = { computePaneB(product, values, view, file, target, quiet = true, gf = gf, overA = overA) }
        paneZoom = zoomNow()
        val barbZoom = paneZoom
        val st = _state.value
        val b = st.other
        if (st.compare && !st.playing && b != null) update { it.copy(paneBLoading = !quiet) }
        showSecondPane(st.compare && !st.playing && b != null, st.paneB != null, SECOND) {
            val runB = st.otherCycle?.takeIf { it != st.cycle && !st.history }
            val fileB = if (runB == null) file else fileInRun(runB, file.valid) ?: throw NoSecondPane("No ${runB.shortLabel} run frame near this time.")
            val (valuesB0, productB0, titleB0) = fieldFor(st.copy(product = b!!.product, level = b.level, color = b.color, since = b.since), fileB, target)
            val titleB1 = titleB0 + (runB?.let { runTag(it, fileB.valid) } ?: "")
            // a difference: the upper field minus this one, on the same grid and in the same units
            val diffVals = if (!st.diff) null else (if (valuesB0.size == values.size && simplemodelview.ModelDifference.comparable(product.style, productB0.style) && simplemodelview.WindProducts.planeLevel(productB0.id) == null && simplemodelview.WindProducts.planeLevel(product.id) == null) simplemodelview.ModelDifference.values(values, valuesB0, simplemodelview.ModelDifference.echoFloor(product.style)) else null)
                ?: throw NoSecondPane("The difference needs two plain fields on one grid and in the same units.")
            val productB = if (diffVals == null) productB0 else productB0.copy(id = "difference", title = (if (product.id == productB0.id) "1 minus 2 \u00B7 $titleB1" else "${st.title} minus $titleB1"), style = simplemodelview.ModelDifference.style(product.style, diffVals))
            val valuesB = diffVals ?: valuesB0
            val titleB = if (diffVals != null) productB.title else titleB1
            val settings = st.settings
            secondShown = SecondShown(productB, valuesB)
            withContext(Dispatchers.Default) {
                // the GPU draws this pane too when it draws the first: its field, its own contours, the shared lines (what goes over is the first's bitmap)
                val gfB = if (gf != null && overA != null) map.field(productB, productB.style, valuesB, view, allows = true) else null
                if (gfB != null && overA != null) {
                    val cB = if (diffVals != null) null else map.traceContours(productB, productB.style, valuesB, view, dark, settings.contours)
                    val layersB = map.secondLayers(view, dark, settings.counties, contoursOf = cB)
                    if (layersB != null) return@withContext SecondPane(overA, overA, titleB, productB.style, GpuPane(layersB, listOf(gfB), cB?.labels?.let { listOf(it) } ?: emptyList()))
                }
                SecondPane(
                    renderer.render(productB, productB.style, valuesB, emptyList(), view, dark, contours = settings.contours && diffVals == null, barbDensity = settings.barbDensity, barbZoom = barbZoom, part = RenderPart.Field),
                    renderer.render(product, product.style, values, emptyList(), view, dark, alerts = outlookDraws(core, outlook, view, file.valid, file.run), counties = settings.counties, part = RenderPart.Over),
                    titleB, productB.style,
                )
            }
        }
    }

    /** Until there is a picture of the chosen region, its bare map stands in (stepping and changing products keep the picture there is). */
    private suspend fun placeholder() {
        val st = _state.value
        if (st.globe || st.compare || st.playing || (st.map != null && mapRegion == st.sector.name)) return
        val night = systemDark(getApplication())
        val bare = try { withContext(Dispatchers.Default) { renderer.basemap(gridFor(st.sector).let { g -> View(st.sector.name, 0, 0, g.columns, g.rows, (1400 / g.columns).coerceIn(2, 8), 1, g) }, night, st.settings.counties) } }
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
        if (st.globe) { showGlobeFrame(st, file); update { it.copy(switching = false) }; preload(); return }
        placeholder()
        val target = gridFor(st.sector)
        // what is shown now against what was before: the compare keeps the one before
        val pick = GfsPick(st.product, st.level, st.color, st.since)
        if (pick != shownPick) { if (!st.compare) shownPick?.let { before -> update { it.copy(other = before) } }; shownPick = pick }
        val (values, product, title) = fieldFor(st, file, target)
        val scale = (1400 / target.columns).coerceIn(2, 8)
        val view = View(st.sector.name, 0, 0, target.columns, target.rows, scale, 1, target)
        outlook.want(file.valid, file.run)
        val gpuWind = windOnGpu(product, values)
        val vort = vorticityLayer(st, file, target, view, build = !gpuWind)
        val windFields = if (gpuWind) gpuWindFieldsFor(product, values, view, shownVort, shownVort != null) else null
        // a loop played zoomed in has no finer redraw: its barbs are laid out (and sized) for the part on screen
        val barbZoom = if (st.playing) (viewport[2] - viewport[0]).coerceIn(0.1f, 1f) else 1f
        map.contours = withContext(Dispatchers.Default) { map.traceContours(product, product.style, values, view, dark, st.settings.contours) }
        val gf = map.field(product, product.style, values, view, allows = !st.globe && vort == null) ?: windFields?.firstOrNull()
        val wl = simplemodelview.WindProducts.planeLevel(product.id)
        val particles = if (windFields != null) GpuParticles.forGridWind(product, values, view, dark, st.settings) else null
        map.barbs = if (windFields != null && particles == null && !(WindDraw.streamlines && (wl == 500 || wl == simplemodelview.WindProducts.STACK))) withContext(Dispatchers.Default) { gpu.windBarbs(product, values, view, dark, st.settings.barbDensity) }?.let { view to it } else null
        val vortBitmap = if (windFields != null) null else vort
        val bitmap = withContext(Dispatchers.Default) {
            renderer.render(product, product.style, values, emptyList(), view, dark, extras = map.bitmapExtras(), overlays = listOfNotNull(vortBitmap), alerts = outlines(view, gf, outlookDraws(core, outlook, view, file.valid, file.run)), contours = st.settings.contours && !gpuContoursOn(), counties = st.settings.counties, barbDensity = st.settings.barbDensity, barbZoom = barbZoom, part = if (gf != null) RenderPart.Over else RenderPart.All, borders = !gpu.linesOwned(), windBarbs = map.barbs == null && particles == null)
        }
        // zoomed in: the part on screen is drawn for this frame before the picture changes. The whole picture alone, magnified, shows its barbs (laid out for the
        // whole region) several times too large until the finer redraw arrives.
        val sameArea = shown?.third == view
        val (l, t, r, b) = viewport.toList()
        val window = if (st.playing || !sameArea || (gf != null && windFields == null)) null else zoomWindow(view, l, t, r, b)
        val detail = window?.let { w -> try { detailLayer(product, values, w, file.valid, file.run) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
        map.detail.cancel()                // (a redraw of the frame before is of no use now)
        shown = Triple(product, values, view)
        mapRegion = st.sector.name
        update { it.copy(switching = false, map = bitmap, gpuField = gf, gpuFields = windFields ?: emptyList(), gpuParticles = particles, style = product.style, title = title, busy = false, loadStatus = null, detail = detail, focus = handoff.takeFocus(view)) }
        computePaneB(product, values, view, file, target, gf = gf.takeIf { windFields == null }, overA = bitmap)
        _state.value.crosshair?.let { (fx, fy) -> onTap(fx, fy) }
        preload()
    }

    // ---- taps ----

    /** The UI reports which part of the picture is on screen: once the zoom has settled, only the cells on screen are drawn again, finer, over the overview. */
    fun setViewport(left: Float, top: Float, right: Float, bottom: Float) {
        map.setViewport(left, top, right, bottom)
        if (_state.value.detail?.covers(viewport) == false) update { it.copy(detail = null) }
        map.detail.cancel()
        val st = _state.value
        val (product, values, base) = shown ?: return
        // the compare's lower picture has no finer redraw: drawn again when the zoom has changed, so its barbs stay the size of the upper one's
        paneJob?.cancel()
        if (st.compare && !st.playing && !st.globe && kotlin.math.abs(zoomNow() - paneZoom) > paneZoom * 0.15f) paneJob = viewModelScope.launch {
            delay(400)
            try { paneSource?.invoke() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        val window = if (st.globe || st.playing) null else zoomWindow(base, left.coerceIn(0f, 1f), top.coerceIn(0f, 1f), right.coerceIn(0f, 1f), bottom.coerceIn(0f, 1f))
        if (st.gpuField != null && st.gpuFields.isEmpty()) { if (st.detail != null) update { it.copy(detail = null) }; return }      // (the GPU draws the zoomed picture itself)
        if (window == null) { if (st.detail != null) update { it.copy(detail = null) }; return }
        map.detail.schedule(250) {
            fun show(layer: DetailLayer) { if (shown?.second === values) update { it.copy(detail = layer) } }
            show(detailLayer(product, values, window, _state.value.file?.valid, _state.value.file?.run, DetailStages({ _state.value.detail }, ::show)::stage))
        }
    }

    /**
     * What to redraw when zoomed in: the cells on screen, finer. A small region is already drawn at the usual finest scale, so it may go finer still: without a
     * redraw its barbs, laid out for the whole region, show several times too large.
     */
    private fun zoomWindow(base: View, l: Float, t: Float, r: Float, b: Float): DetailWindow? = detailWindow(base, l, t, r, b, maxScale = 32)

    /** The cells of [window] drawn finer (contours, barbs and lines at that scale), with the vorticity layer when it is on. */
    private suspend fun detailLayer(product: Product, values: FloatArray, window: DetailWindow, valid: Long?, run: Long?, first: (DetailLayer) -> Unit = {}): DetailLayer {
        val settings = _state.value.settings
        val vort = shownVort
        val windOver = _state.value.gpuFields.isNotEmpty()        // (the GPU draws the color and vorticity; the heights and barbs are laid out again for the zoom)
        val field = if (windOver) createBitmap(1, 1) else withContext(Dispatchers.Default) {
            renderer.render(product, product.style, values, emptyList(), window.view, dark, symbolWiden = window.widen, overlays = listOfNotNull(vort?.let { vorticityOverlay(it.first, it.second.style, window.view) }), contours = settings.contours && !gpuContoursOn(), barbDensity = settings.barbDensity, part = RenderPart.Field)
        }
        if (!windOver) first(detailParts(window, 25.0, dark, field))
        val text = withContext(Dispatchers.Default) {
            renderer.render(product, product.style, values, emptyList(), window.view, dark, extras = map.bitmapExtras(), symbolWiden = window.widen, alerts = outlookDraws(core, outlook, window.view, valid, run), contours = windOver && settings.contours && !gpuContoursOn(), barbDensity = settings.barbDensity, counties = settings.counties, part = RenderPart.Over, borders = !gpu.linesOwned(), windBarbs = map.barbs == null && _state.value.gpuParticles == null)
        }
        return detailParts(window, 25.0, dark, field, listOf(text), !windOver)
    }

    fun onTap(fx: Float, fy: Float) {
        val (product, values, v) = shown ?: return
        val (column, row) = map.cellAt(v, fx, fy) ?: run { clearTap(); return }
        val (lat, lon) = core.gridToLatLon(product.grid, column.toDouble(), row.toDouble())
        update { it.copy(crosshair = fx to fy, readout = paneReadout(readout(core, product, values, emptyList(), column, row), core, secondShown.takeIf { _state.value.compare }, lat, lon) + (outlook.readoutAt(lat, lon, _state.value.file?.valid, _state.value.file?.run)?.let { t -> "   \u00B7 $t" } ?: ""), tapLatLon = lat to lon) }
    }

    fun clearTap() = update { it.copy(crosshair = null, readout = null, tapLatLon = null) }

    // ---- places (bookmarks): the list is shared by every page ----

    /** The shown field's value at a place, as a line of text, without moving the map or the crosshair. */
    fun readAt(lat: Double, lon: Double): String {
        val st = _state.value
        val (product, values) = (if (st.globe) globeShown else shown?.let { it.first to it.second }) ?: return "Nothing is shown yet"
        return readAtPlace(core, product, values, emptyList(), lat, lon, trueFrameWinds = true) +
            (outlook.readoutAt(lat, lon, st.file?.valid, st.file?.run)?.let { t -> "   \u00B7 $t" } ?: "")
    }

    /** Puts the crosshair on a saved place (the sector that holds it opens when the current one does not). [follow]: a live fix, which only moves the crosshair. */
    fun goToPlace(place: simplemodelview.Place, follow: Boolean = false) {
        val st = _state.value
        if (st.globe) {
            update { it.copy(cam = it.cam.copy(lat = place.lat, lon = place.lon), tapLatLon = place.lat to place.lon) }
            requestGlobe(coarse = false)
            return
        }
        fun holds(s: Sector) = place.lon in s.west..s.east && place.lat in s.south..s.north
        val inSector = holds(st.sector)
        if (follow && !inSector) return
        viewModelScope.launch {
            if (!inSector) {
                val sector = GFS_SECTORS.firstOrNull { holds(it) } ?: return@launch
                update { it.copy(sector = sector) }
                try { showCurrent() } catch (e: CancellationException) { throw e } catch (e: Exception) { update { it.copy(busy = false, loadStatus = null, error = e.message) }; return@launch }
            }
            val (product, _, v) = shown ?: return@launch
            val (c, r) = core.latLonToGrid(product.grid, place.lat, place.lon)
            onTap(((c - v.col0 + 0.5) / v.cols).toFloat(), ((v.row0 + v.rows - r - 0.5) / v.rows).toFloat())
        }
    }

    // ---- settings ----
    fun setSettings(settings: Settings) {
        PageSettings.save(prefs, settings)
        val redraw = settings.contours != _state.value.settings.contours || settings.displayDiffers(_state.value.settings) || settings.gfsCrop != _state.value.settings.gfsCrop
        update { it.copy(settings = settings) }
        if (redraw && shown != null) showFrame()
    }

    fun reloadFromPrefs() = setSettings(readSettings())



    /** True when display or source choices were imported: the app restarts to take them up. */
    suspend fun importSettings(resolver: android.content.ContentResolver, uri: android.net.Uri): Boolean {
        val b = PageSettings.import(resolver, uri, prefs, _state.value.settings, { n -> update { it.copy(notice = n) } }, ::setSettings) ?: return false
        val extras = SettingsTransfer.apply(prefs, b)
        update { it.copy(notice = PageSettings.importedNotice(b, extras)) }
        return extras > 0
    }


    fun promptForContact() { if (AppContainer.contactPromptDue(_state.value.settings.contactEmail)) update { it.copy(contactPrompt = true) } }

    fun dismissContactPrompt() = update { it.copy(contactPrompt = false) }

    // ---- loop ----
    fun setLoopSpan(hours: Int) {
        prefs.edit { putInt("gfs_loop_hours", hours) }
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

    fun togglePlay() { if (_state.value.playing) stopPlaying() else startPlaying() }

    private fun stopPlaying() {
        val fromPictures = _state.value.playing && _state.value.globe && globeShown == null       // the frame on screen was a kept picture: its fields are read again for taps
        playJob?.cancel(); playJob = null; prepareJob?.cancel(); prepareJob = null
        update { it.copy(playing = false, prefetch = null) }
        if (fromPictures) { frameJob?.cancel(); frameJob = viewModelScope.launch { try { showCurrent() } catch (e: CancellationException) { throw e } catch (_: Exception) { } } }
    }

    private fun startPlaying() {
        val st = _state.value
        val window = loopFramesFor(st)
        if (window.count() < 2) return
        outlook.wantAllAs(window.map { st.frames[it].valid to st.frames[it].run })      // the outlook of every day the loop reaches, ready when the loop gets there
        frameJob?.cancel()
        update { it.copy(playing = true, switching = false) }
        playJob = viewModelScope.launch {
            try {
                // download the frames' messages first (they are kept, so playing them is fast), then play
                val surface = GfsCatalog.surfaceById(st.product)
                val count = window.count()
                var done = 0
                for (i in window) {
                    if (st.product == GfsHistory.SINCE_ID) Unit else if (st.globe) repo.prefetch(globeFile(st, st.frames[i]), st.level, st.color, surface, globeRegion(st), globeRegion(st) != null) else repo.prefetch(st.frames[i], st.level, st.color, surface, regionFor(st), st.settings.gfsCrop)
                    if (st.globe) prepareFrame(i, render = true)           // the contour lines and the whole picture of every frame (as many as fit the memory) are made while it loads
                    done += 1
                    update { it.copy(prefetch = if (done == count) null else done / count.toFloat()) }
                }
                while (true) {
                    for (i in window) {
                        update { it.copy(index = i) }
                        showCurrent()
                        val upcoming = window.firstOrNull { it > i } ?: window.first()
                        prepareJob?.cancel()
                        prepareJob = viewModelScope.launch(Dispatchers.Default) { try { prepareFrame(upcoming) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
                        delay(maxOf(if (st.history || TimeStep.hours(upperAir(st)) > 1) 450L else nbmDwellMillis(_state.value.frames, i, 150L), if (i == window.last()) 1200L else 0L))
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(playing = false, prefetch = null, busy = false, error = e.message) }
            }
        }
    }

    /** Heights and winds: they have a time step of their own. */
    fun upperAir(st: GfsState): Boolean = st.product != GfsHistory.SINCE_ID && GfsCatalog.surfaceById(st.product) == null

    /** The frames Play and a loop video show: those of the time step, within the range chosen on the time bar, else (a history loop: all of them) the span from the start or from the frame shown. */
    fun loopFramesFor(st: GfsState): List<Int> = modelLoopFrames(st.frames, upperAir(st), st.loopTimes, st.loopSpanHours, st.index, st.history, AppContainer.loopFromShown.value)

    /** From the first to the last of [loopFramesFor], for the range bar. */
    fun loopWindowFor(st: GfsState): IntRange = modelLoopWindow(loopFramesFor(st))

    /** A running loop starts over (after the time step changed). */
    fun restartLoop() { if (_state.value.playing) { stopPlaying(); startPlaying() } }

    /**
     * The loop (all the analyses in history, else the loop span) as an MP4, drawn from what the page showed when it was asked for: switching products,
     * turning the globe or leaving the page does not change it. A compare has both panes in every frame. [onProgress] gets (done, total).
     */
    suspend fun buildLoopFile(area: ShareArea, size: simplemodelview.VideoSize, onProgress: (Int, Int) -> Unit): File? {
        val st = _state.value
        val window = loopFramesFor(st)
        if (window.count() < 2) return null
        // (reading the frames reports on the page's status line: cleared when done, unless the page is loading something of its own)
        return try { exporter.loop(exportJob(st, window, area, shown?.third, viewport.copyOf()), size, onProgress) } finally { clearExportStatus() }
    }

    // ---- sharing ----
    private val exporter = Exporter(renderer, { map.gpu }, ::reportNotice, { videoDir(getApplication()) }) { exportDir(getApplication()) }

    /**
     * What an export of the frames at [indices] is, taken from [st]: the extractor of each pane (the frame's field on the sector's grid; in a compare the
     * other product), the outlook drawn on it, the sector's window. On the globe or polar map the page's own drawing of it is used.
     */
    private suspend fun exportJob(st: GfsState, indices: List<Int>, area: ShareArea, shownView: View?, port: FloatArray): ExportJob {
        val settings = st.settings.forExport()
        val globeSize = minOf(globeW, globeH)
        val files = indices.mapNotNull { i -> st.frames.getOrNull(i)?.let { i to it } }
        val other = st.other?.takeIf { st.compare && !st.globe }
        suspend fun field(s: GfsState, file: NbmFile, upper: Boolean = true): PaneField {
            val target = gridFor(s.sector)
            val (values, product, _) = fieldFor(s, file, target)
            outlook.ensure(file.valid, file.run)
            val vort = if (upper) vorticityField(s, file, target) else null          // (on the screen the layer is on the upper picture)
            return PaneField(target, values, product, extras = { v ->
                RenderExtras(
                    overlays = listOfNotNull(vort?.let { vorticityOverlay(it.first, it.second, v) }), alerts = outlookDraws(core, outlook, v, file.valid, file.run),
                    keys = listOfNotNull(vort?.let { ColorKey("Absolute vorticity", it.second.copy(opacity = 1.0)) }),
                )
            })
        }
        val otherState = other?.let { st.copy(product = it.product, level = it.level, color = it.color, since = it.since) }
        // a run compare: the lower pane's file is the one of its own run at each frame's valid time
        val runB = st.otherCycle?.takeIf { otherState != null && it != st.cycle && !st.history }
        val filesB = if (runB == null) files.map { it.second } else files.map { (_, f) -> fileInRun(runB, f.valid) }      // (null: that run has no such hour)
        val titleB = otherState?.let { o -> files.firstOrNull()?.let { (i, _) -> (filesB.firstOrNull { it != null } ?: throw NoSecondPane("No ${runB?.shortLabel} run frame near this time.")).let { fb -> fieldFor(o.copy(index = i), fb, gridFor(o.sector)).third + (runB?.let { runTag(it, fb.valid) } ?: "") } } }.orEmpty()
        val panes = buildList {
            val first = ExportPane(st.title + (if (runB != null) st.cycle?.let { runTag(it, files[0].second.valid) } ?: "" else "")) { k -> field(st.copy(index = files[k].first), files[k].second) }
            add(first)
            if (otherState != null) add(ExportPane((if (st.diff) "${st.title} minus " else "") + titleB) { k ->
                val pb = filesB[k]?.let { field(otherState.copy(index = files[k].first), it, upper = false) }
                if (st.diff) differenceOf(first.field(k), pb) else pb
            })
        }
        val globe: (suspend (Int, Int) -> Pair<Bitmap, PaneField>)? = if (st.globe && globeSize > 0) { k, side ->
            val (i, file) = files[k]
            val fst = st.copy(index = i)
            outlook.ensure(file.valid, file.run)
            val since = fst.product == GfsHistory.SINCE_ID
            val surface = GfsCatalog.surfaceById(if (since) "apcptot_gfs" else fst.product)
            val data = globalData(fst, file)
            val (product, _) = productFor(fst, surface, data.grid)
            val f = side.toDouble() / globeSize
            // the cropped globe is framed tight on its region, a worldwide one as turned now; the polar map as it is
            val fr = if (fst.polar == null) GlobeGpuKit.exportFraming(fst.cam, globeW, globeH, if (globeRegion(fst) != null) fst.sector else null, side) else simplemodelview.GlobeFraming(fst.cam.copy(radius = fst.cam.radius * f), side, side)
            val cam = fr.cam; val w = fr.width; val h = fr.height
            val polar = fst.polar?.let { it.copy(radius = it.radius * f) }
            val scaled = fst.copy(cam = cam, polar = polar)
            val frameKey = frameKeyOf(fst, file)
            val alerts = outlookDrawsOn(outlook, file.valid, file.run, globeProjection(scaled, w, h))
            // the same renderer as the screen: the GPU draws the field, contours, barbs and borders (a picture off screen), the picture holds the sphere under and the rest over
            val plan = if (polar == null) withContext(Dispatchers.Default) { globeKit.plan(product.grid, data.values, product.style, product, cam, w, h, false, settings.contours, settings.barbDensity, null, frameKey = frameKey) } else null
            val gpuBitmap = if (plan == null) null else {
                val over = withContext(Dispatchers.Default) {
                    globeRenderer.render(
                        data.grid, data.values, product.style, emptyList(), cam, w, h, 1, false, product, settings.contours, settings.barbDensity, windInTrueFrame = true,
                        polar = null, counties = settings.counties, frameKey = frameKey, alerts = alerts, gpuField = true, gpuContours = plan.flags.contours, gpuBarbs = plan.flags.barbs, gpuStates = true,
                    )
                }
                GpuExport.composite(w, h, globeRenderer.splitUnder, over, globeKit.borders(maxOf(w, h), maxOf(w, h), cam.radius, false) + plan.contours + plan.barbs, listOf(plan.field), cam)
            }
            val bitmap = gpuBitmap ?: withContext(Dispatchers.Default) {
                globeRenderer.render(
                    data.grid, data.values, product.style, emptyList(), cam, w, h, 1, false, product, st.settings.contours, settings.barbDensity, windInTrueFrame = true,
                    polar = polar, counties = settings.counties, frameKey = frameKey, alerts = alerts,
                )
            }
            bitmap to PaneField(data.grid, data.values, product)
        } else null
        val frames = files.map { (_, file) ->
            ExportFrame({ simplemodelview.ExportCaption.header(listOf(simplemodelview.ExportCaption.GFS), simplemodelview.ExportCaption.valid(file.valid, if (st.history) "(analysis)" else "(+${file.leadHours} h)"), if (st.history) null else "Run ${st.cycle?.label ?: ""}" + (runB?.let { " / ${it.label}" } ?: "")) })
        }
        return ExportJob(
            frames, panes, { g -> exportWindow(core, area, g, shownView?.takeIf { it.grid === g } ?: View(st.sector.name, 0, 0, g.columns, g.rows, 1, 1, g), port, GFS_MAX_PER_CELL) }, Drawing(st.settings.contours, settings.counties, settings.barbDensity),
            { ext ->
                val c = simplemodelview.civilFromEpoch(files.first().second.valid)
                val stamp = "${c[0]}${c[1].toString().padStart(2, '0')}${c[2].toString().padStart(2, '0')}${c[3].toString().padStart(2, '0')}"
                if (files.size > 1) "gfs_loop_${st.product}_${files.last().second.valid}.$ext" else "gfs_${st.product}_$stamp.$ext"
            }, globe = globe,
        )
    }

    suspend fun buildShareFile(area: ShareArea, size: simplemodelview.VideoSize?): File? {
        val st = _state.value
        if (st.file == null) return null
        return try { exporter.picture(exportJob(st, listOf(st.index), area, shown?.third, viewport.copyOf()), size) } finally { clearExportStatus() }
    }

    /** Estimated size of a loop video of the picture shown over [area], for the share dialog. */
    fun estimateLoopMegabytes(area: ShareArea, size: simplemodelview.VideoSize): Double {
        val v = shown?.third ?: return 0.0
        val w = exportWindow(core, area, v.grid, v, viewport.copyOf(), GFS_MAX_PER_CELL)
        return simplemodelview.VideoSize.estimateMegabytes(size, w.pixelWidth, w.pixelHeight * (if (_state.value.compare && !_state.value.globe) 2 else 1) + w.pixelWidth / 6, loopFramesFor(_state.value).size, frameMillis = 250)
    }

    private fun clearExportStatus() {
        if (!_state.value.busy) update { it.copy(loadStatus = null) }
    }
}

/** The most pixels a cell of the GFS grid (about 0.25 degrees) is drawn with in an export: the grid is coarse, a sector small. */
private const val GFS_MAX_PER_CELL = 32
