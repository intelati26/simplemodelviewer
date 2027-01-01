package io.github.intelati26.simplemodelview

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import simplemodelview.Cycle
import simplemodelview.CycleStore
import simplemodelview.GlobeCamera
import simplemodelview.Contours
import simplemodelview.Grid
import simplemodelview.PaintballLines
import simplemodelview.globeForward
import simplemodelview.globeInverse
import simplemodelview.BackupPlace
import simplemodelview.Place
import simplemodelview.loopWindowAnchored
import simplemodelview.playWhileLoading
import simplemodelview.VideoSize
import simplemodelview.SettingsBackup
import simplemodelview.isValidEmail
import simplemodelview.Product
import simplemodelview.decodePlaces
import simplemodelview.placeLabel
import simplemodelview.RefsException
import simplemodelview.Sector
import simplemodelview.WindProducts
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.formatUtc
import simplemodelview.epochSeconds
import simplemodelview.readout
import simplemodelview.withAutoStops
import java.io.File
import kotlin.math.floor
import androidx.core.graphics.createBitmap
import androidx.core.content.edit

/** What part of the map an export covers. */
sealed class ShareArea {
    /** Whatever is on the screen right now (the zoomed / panned part of the picture). */
    object Screen : ShareArea()
    /** The whole picture currently selected (CONUS or the chosen sector). */
    object Whole : ShareArea()
    /** The globe as it is turned now (only offered in globe mode). */
    object Globe : ShareArea()
    /** A meso sector, whatever is shown now. */
    data class Meso(val sector: Sector) : ShareArea()
}

data class Settings(val wifiOnlyLoop: Boolean = false, val cacheMegabytes: Int = 150, val contactEmail: String = "", val contours: Boolean = true, val minimalUi: Boolean = false,
    val barbDensity: Int = DEFAULT_BARB_DENSITY, val counties: Int = 0, val optionsInExport: Boolean = false, val gfsCrop: Boolean = true, val showTimings: Boolean = false, val streamlines: Boolean = false, val refsVorticity: Boolean = false,
    /** The wind drawn as moving particles (the REFS page, on the GPU; first pass). */
    val windParticles: Boolean = false,
    /** The moving particles' density and trail length, 1 to 5 (3: the defaults). */
    val particleDensity: Int = simplemodelview.WindParticleSettings.DEFAULT_LEVEL, val particleTrail: Int = simplemodelview.WindParticleSettings.DEFAULT_LEVEL,
    val particleSize: Int = simplemodelview.WindParticleSettings.DEFAULT_LEVEL,
    /** The trails colored by the wind's speed (and drawn over any field, in place of barbs). */
    val particleColor: Boolean = false) {
    /** What an export is drawn with: the screen's wind barb spacing and county lines only when [optionsInExport] is on, else the defaults. */
    fun forExport(): Settings = if (optionsInExport) this else copy(barbDensity = DEFAULT_BARB_DENSITY, counties = 0, streamlines = false, refsVorticity = false, windParticles = false)
    fun displayDiffers(o: Settings) = barbDensity != o.barbDensity || counties != o.counties || streamlines != o.streamlines || refsVorticity != o.refsVorticity || windParticles != o.windParticles || particleDensity != o.particleDensity || particleTrail != o.particleTrail || particleSize != o.particleSize || particleColor != o.particleColor
}

const val DEFAULT_BARB_DENSITY = 3

fun Settings.withDisplayPrefs(prefs: android.content.SharedPreferences) =
    copy(barbDensity = prefs.getInt("barb_density", DEFAULT_BARB_DENSITY).coerceIn(1, 5), counties = prefs.getInt("counties", 0).coerceIn(0, 2), optionsInExport = prefs.getBoolean("options_in_export", false), gfsCrop = prefs.getBoolean("gfs_crop", true), showTimings = prefs.getBoolean("show_timings", false), streamlines = prefs.getBoolean("wind_streamlines", false).also { WindDraw.streamlines = it }, refsVorticity = prefs.getBoolean("refs_vorticity", false).also { WindDraw.vorticity = it }, windParticles = prefs.getBoolean("wind_particles", false).also { WindDraw.particles = it }, particleDensity = prefs.getInt("wind_particle_density", simplemodelview.WindParticleSettings.DEFAULT_LEVEL).coerceIn(1, simplemodelview.WindParticleSettings.LEVELS), particleTrail = prefs.getInt("wind_particle_trail", simplemodelview.WindParticleSettings.DEFAULT_LEVEL).coerceIn(1, simplemodelview.WindParticleSettings.LEVELS), particleSize = prefs.getInt("wind_particle_size", simplemodelview.WindParticleSettings.DEFAULT_LEVEL).coerceIn(1, simplemodelview.WindParticleSettings.LEVELS), particleColor = prefs.getBoolean("wind_particle_color", false))

fun android.content.SharedPreferences.Editor.putDisplay(s: Settings): android.content.SharedPreferences.Editor =
    putInt("barb_density", s.barbDensity).putInt("counties", s.counties).putBoolean("options_in_export", s.optionsInExport).putBoolean("gfs_crop", s.gfsCrop).putBoolean("show_timings", s.showTimings).putBoolean("wind_streamlines", s.streamlines).putBoolean("refs_vorticity", s.refsVorticity).putBoolean("wind_particles", s.windParticles).putInt("wind_particle_density", s.particleDensity).putInt("wind_particle_trail", s.particleTrail).putInt("wind_particle_size", s.particleSize).putBoolean("wind_particle_color", s.particleColor).also { WindDraw.streamlines = s.streamlines; WindDraw.vorticity = s.refsVorticity; WindDraw.particles = s.windParticles }

data class UiState(
    val gpuFields: List<GpuField> = emptyList(),
    /** The wind as moving particles, on the GPU over the field (Settings > Map > Wind drawn as: Moving). */
    val gpuParticles: GpuParticles? = null,   // wind products: the speed (or color) field, then the vorticity layer, both drawn by the GPU
    val gpuField: GpuField? = null,            // the field drawn by the GPU under the picture (the bitmap then holds only what goes over it)
    val detail: DetailLayer? = null,           // a finer picture of the zoomed-in part, drawn after the zoom settles
    val busy: Boolean = true,
    val error: String? = null,
    val cycles: List<Cycle> = emptyList(),
    val cycle: Cycle? = null,
    val products: List<Product> = emptyList(),
    val product: Product? = null,
    val members: List<String> = emptyList(),
    val member: Int = 0,
    val times: List<Long> = emptyList(),
    val timeIndex: Int = 0,
    val sector: Sector = Sector.all[0],
    val map: Bitmap? = null,
    val style: Style? = null,
    val crosshair: Pair<Float, Float>? = null,   // fractions (0..1) of the picture
    val readout: String? = null,
    val playing: Boolean = false,
    val prefetch: Float? = null,                 // 0..1 while a loop is being downloaded
    val favorites: Set<String> = emptySet(),
    val settings: Settings = Settings(),
    val places: List<Place> = emptyList(),
    val tapLatLon: Pair<Double, Double>? = null,
    val newerCycle: Cycle? = null,
    val globe: Boolean = false,
    val globeField: GpuField? = null,             // the globe's field, contour lines and barbs drawn by the GPU (see GlobeGpuKit), with the sphere under the field
    val globeUnder: android.graphics.Bitmap? = null,
    val globeUhFill: GpuField? = null,             // a member's updraft helicity, the faint fill over its composite reflectivity on the globe
    val globeContours: List<GpuLayer> = emptyList(),
    val mapCam: simplemodelview.GlobeCamera? = null,       // the camera the globe's picture was drawn for
    val globeBarbs: List<GpuLayer> = emptyList(),
    val cam: GlobeCamera = GlobeCamera(38.0, -97.0, 380.0),
    val focus: simplemodelview.MapFocus? = null,      // the part of the next map picture to zoom to (set on leaving the globe), cleared once applied
    val fileTime: Long? = null,                  // when the shown frame's file was uploaded (server Last-Modified, epoch s)
    val nextRun: simplemodelview.NextRun? = null,   // the run that has not begun to arrive
    val late: simplemodelview.Late? = null,      // a run that should be here and is not (see Lateness)
    val lateMember: simplemodelview.Late? = null,      // the same for the member M04, which comes from another server
    val later: List<Product> = emptyList(),      // products the run does not hold yet: the run before of its kind did
    val progress: simplemodelview.RunProgress? = null,   // how far the run is with a product: done when, or when it should be
    val contactPrompt: Boolean = false,          // the "please enter your email" dialog is showing
    val memberNote: String? = null,              // the member probability: the members it did not count at this time (HRRR after its last hour, M04 not on AWS yet)
    val notice: String? = null,                  // a short message over a working map (the error field replaces the map)
    val loopLength: Int = 0,                     // how many frames Play and a loop video cover (the first N); 0 = all
    val loopTimes: Pair<Long, Long>? = null,     // the loop as a range of valid times chosen on the time bar (overrides the length / span below)
    val windLevel: Int = 500,                    // the Heights & Winds product: the level (mb) and the key of what is in color under it
    val windColor: String = "speed",
    val other: Product? = null,                  // the product shown before this one (the compare shows it under this one)
    val compare: Boolean = false,
    val activePane: Int = 0,                     // the compare pane the product controls change: 0 above, 1 below (a tap on a pane selects it)
    val overlay: simplemodelview.RefsGuidance? = null,   // REFS guidance drawn as lines over the picture
    val overlayNote: String? = null,             // what those lines are from and for
    val paneB: List<Bitmap>? = null,             // the other product's own field and, over it, the shared lines
    val gpuB: GpuPane? = null,                   // the second pane's field and lines when the GPU draws them (paneB then holds only what goes over)
    val paneBLoading: Boolean = false,         // that picture is being made (the pane says so)
    val titleB: String? = null,
    val diff: Boolean = false,                   // the lower pane shows the upper one minus the lower one (same grid and units)
    val otherMember: Int? = null,                // the member the lower pane's product is read from (null: the one above's): another member at the same valid time
    val otherCycle: Cycle? = null,               // the run the lower pane's product is read from (null: the run above's): the same valid time from another run
    val styleB: Style? = null,
) {
    val validLabel: String
        get() = times.getOrNull(timeIndex)?.let { formatUtc(it) } ?: ""
    val forecastHour: Int?
        get() = cycle?.let { c -> times.getOrNull(timeIndex)?.let { ((it - c.epochSeconds) / 3600).toInt() } }
}

/** How often an open page looks at the server again. */
private const val RECHECK_MILLIS = 5 * 60 * 1000L

/** A run younger than this may still be being written. */
private const val YOUNG_RUN_SECONDS = 10 * 3600L

/** The level of the synoptic set up the extended point view opens. */
private const val WIND_LEVEL_FOR_SETUP = 500

/** The store's per-member 2-5 km updraft helicity: the maximum of the four hours ending at each time, from f04. */

/** The member the member viewer opens on: the RRFS control member (shown as "RRFS Ctl"). */
private const val DEFAULT_MEMBER = "RRFS"

private data class Four<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

class RefsViewModel(app: Application) : AndroidViewModel(app) {
    private val core = AppContainer.core
    private val handoff = GlobeHandoff(core)
    private val prefs = AppContainer.prefs
    private val repo = AppContainer.repo
    private val lines = AppContainer.lines
    private val renderer = MapRenderer(core, lines)
    private val globeRenderer = GlobeRenderer(core, lines)
    private val globe = GlobeDriver(viewModelScope, { renderGlobeNow(it) }, { turn -> update { it.copy(cam = turn(it.cam)) } }, { GlobeDomains.of(core, _state.value.product?.grid) }, { _state.value.globeField != null })
    private val globeW get() = globe.w
    private val globeH get() = globe.h

    private var store: CycleStore? = null
    private val held = HeldFrame()
    /** The shown product's frame; null while it is still loading (the one before it is another product's: see [HeldFrame]). */
    private val values: FloatArray? get() = held.of(_state.value.product?.id)
    private var memberUh: FloatArray? = null        // the 2-5 km updraft helicity of the member on screen (its 4-hour maximum), on the composite reflectivity only
    private var view: View = View.CONUS
    private var dark = false
    /** The map: what is on screen, the finer redraw, and what the GPU draws (shared by every model page). */
    private val map = MapViewport(core, renderer, viewModelScope)
    private val gpu: GpuMapEngine get() = map.gpu
    private val globeKit = GlobeGpuKit(core, globeRenderer, { gpu })

    /** The state borders the GPU draws on the globe (empty where the picture holds them). */
    fun globeGpuLines(st: UiState): List<GpuLayer> = if (st.globe) globeKit.borders(globeW, globeH, st.cam.radius, dark, st.settings.counties) else emptyList()
    private val viewport: FloatArray get() = map.viewport

    /** The line layers for the GPU map; null when the GPU does not draw them. */
    fun gpuLayers(): List<GpuLayer>? = map.layers(view, dark, _state.value.settings.counties)

    private fun outlines(v: View, gf: GpuField?, draws: List<AlertDraw>): List<AlertDraw> =
        // on a member-probability product the lines share the outlook's colors: a light edge tells the outlook apart
        map.outlines(v, gf, draws, outlineEdge())

    private fun outlineEdge(): Int = if (_state.value.product?.id?.let(PaintballLines::isPaintballLines) != true) 0 else if (systemDark(getApplication())) 0xB3FFFFFF.toInt() else 0xB3000000.toInt()   // (light on a dark map, dark on a light one)
    private fun gpuContoursOn(): Boolean = map.contoursOwned()

    /** The contours' labels, drawn by the GPU. */
    fun gpuText(): List<GpuTextLayer> = map.text(view)

    /** The field as a GPU field when the GPU draws this picture whole: no globe, no member paintball. */
    private fun gpuFieldFor(product: Product, style: Style, values: FloatArray, v: View): GpuField? {
        val st = _state.value
        // a member-probability (paintball lines) product: the members' cells as a translucent paintball field, its lines GPU layers ([MapViewport.gpuPaintballLines]); not in a compare
        val paint = PaintballLines.isPaintballLines(product.id)
        return map.field(product, if (paint) Style(simplemodelview.Kind.Paintball, units = "members", opacity = 0.56) else style, values, v, allows = !st.globe && !(paint && st.compare), members = st.members)
    }

    /**
     * The GPU fields of a REFS wind product: the color plane (speed, or the temperature and so on), then the vorticity layer when it is on. The heights and barbs stay in the
     * bitmap, which holds only what goes over the picture. Null (all bitmap) unless every layer can be drawn by the GPU.
     */
    private fun gpuWindFieldsFor(product: Product, style: Style, values: FloatArray, v: View): List<GpuField>? {
        val st = _state.value
        if (gpu.off || gpu.mode() != 4 || st.compare || st.globe) return null
        if (simplemodelview.WindProducts.planeLevel(product.id) == null || !simplemodelview.WindProducts.hasPlanes(values, product.grid.cells)) return null
        val base = gpu.field(style, values.copyOfRange(0, product.grid.cells), v) ?: return null
        val zeta = if (WindDraw.vorticity) renderer.vorticityOf(product, values) else null
        if (!WindDraw.vorticity) return listOf(base)
        val vort = zeta?.let { gpu.field(VORTICITY_STYLE, it, v) } ?: return null
        return listOf(base, vort)
    }


    /** True when the wind product is drawn with streamlines (the 500 mb level and the stack), which the bitmap keeps. */
    private fun windStreamlines(product: Product): Boolean {
        val l = simplemodelview.WindProducts.planeLevel(product.id) ?: return false
        return WindDraw.streamlines && (l == 500 || l == simplemodelview.WindProducts.STACK)
    }

    /** The GPU could not draw: back to the bitmap, contours and field included, for the rest of the run. */
    fun gpuFailed() {
        if (gpu.off) return
        map.fail()
        update { it.copy(gpuField = null, gpuFields = emptyList()) }
        if (values != null && !_state.value.globe) viewModelScope.launch { rerender() }
    }
    private var frameJob: Job? = null
    private var preloadJob: Job? = null
    private var mapRegion: String? = null           // the region the picture on screen (or the bare map standing in) is of
    private var shownIndex = 0                      // the frame shown before this one: preloading goes the way of travel
    private var forward = true
    private val guidanceDrawer = GuidanceDrawer()
    private var playJob: Job? = null

    private val _state = kotlinx.coroutines.flow.MutableStateFlow(
        UiState(
            favorites = simplemodelview.Folds.foldIds(simplemodelview.Amounts.foldIds(simplemodelview.RefsHazard.foldIds(migrateWindFavorites(prefs.getStringSet("favorites", emptySet()).orEmpty())))),
            overlay = simplemodelview.RefsGuidance.of(prefs.getString("refs_overlay", null)),
            settings = Settings(prefs.getBoolean("wifi_only", false), prefs.getInt("cache_mb", 150), prefs.getString("contact_email", "").orEmpty(), prefs.getBoolean("contours", true), prefs.getBoolean("minimal_ui", false)).withDisplayPrefs(prefs),
            places = decodePlaces(prefs.getString("places", "").orEmpty()),
            sector = Sector.all.firstOrNull { it.name == prefs.getString("sector", null) } ?: Sector.all[0],
            globe = AppContainer.alphaGlobe,
            loopLength = prefs.getInt("loop_frames", 0),
            windLevel = prefs.getInt("wind_level", 500).takeIf { it in WindProducts.levels || it == WindProducts.STACK } ?: 500,
            windColor = prefs.getString("wind_color", "speed")?.takeIf { k -> WindProducts.colors.any { it.key == k } } ?: "speed",
        )
    )
    val state: kotlinx.coroutines.flow.StateFlow<UiState> = _state

    // the saved places are one list for every page: this page's copy follows it
    init { viewModelScope.launch { AppContainer.places.places.collect { p -> update { it.copy(places = p) } } } }

    private val compareMemory = CompareMemory("refs_compare")
    init { compareMemory.follow(viewModelScope, _state) { s -> s.other?.takeIf { s.compare }?.id } }

    private fun rememberedProduct(): Product? = compareMemory.saved?.let { id -> _state.value.products.firstOrNull { it.id == id } }

    private inline fun update(f: (UiState) -> UiState) { _state.value = f(_state.value) }

    /** The MRMS page may have changed favorites, places or settings while this page was away. */
    fun reloadFromPrefs() {
        update { it.copy(favorites = prefs.getStringSet("favorites", emptySet()).orEmpty(), places = decodePlaces(prefs.getString("places", "").orEmpty())) }
        setSettings(PageSettings.read(prefs))
    }

    private val outlook = AppContainer.outlook

    // the extended point view asks for the synoptic set up at a valid time: Heights & Winds (500 mb) at the time step nearest it
    private var wantedValid: Long? = null
    private var wantWind = false
    private var wantSevere = false          // the stack over the 2-m dewpoint is wanted when a run opens (the Jet + dew widget's view)
    private var wantedProduct: String? = null          // a product asked for by name (a widget's), opened as soon as a run is
    private var wantedCycle: Cycle? = null

    /**
     * Shows Heights & Winds at 500 mb at the time step nearest [valid] (epoch seconds), from [run] when it is given (the one the extended view found to have the time);
     * done when the run is open, otherwise as soon as it is.
     */
    fun showValid(valid: Long, run: Cycle? = null) {
        wantedValid = valid
        wantWind = true
        stopPlaying()
        if (run != null && run != _state.value.cycle) {
            wantedCycle = run
            if (store != null) viewModelScope.launch {
                update { it.copy(busy = true, error = null) }
                try { wantedCycle = null; openCycle(run) } catch (e: CancellationException) { throw e } catch (e: Exception) { update { it.copy(busy = false, error = e.message) } }
            }
            return
        }
        if (store != null && _state.value.products.isNotEmpty()) pickWindLevel(WIND_LEVEL_FOR_SETUP)
    }

    /**
     * The Jet + dew widget's picture as a page: the stack (500 mb height, 850 / 700 / 500 mb barbs) over the 2-m dewpoint, on [sector], at the time step nearest [valid].
     * Done when a run is open, otherwise as soon as one is.
     */
    fun showSevere(valid: Long, sector: Sector) {
        wantedValid = valid
        stopPlaying()
        prefs.edit { putString("sector", sector.name) }
        update { it.copy(sector = sector, crosshair = null, readout = null, globe = false) }
        if (store != null && _state.value.products.isNotEmpty()) pickSevereWind() else wantSevere = true
    }

    /** The view of the REFS widget: its product on [sector], at the time step nearest [valid]. Done when a run is open, otherwise as soon as one is. */
    fun showWidgetView(productId: String, valid: Long, sector: Sector) {
        wantedValid = valid
        wantWind = false; wantSevere = false
        stopPlaying()
        prefs.edit { putString("product", productId).putString("sector", sector.name) }
        update { it.copy(sector = sector, crosshair = null, readout = null, globe = false, compare = false, paneB = null) }
        val product = _state.value.products.firstOrNull { it.id == productId }
        if (store != null && product != null) viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            try { selectProductInternal(product, keepHour = true) } catch (e: CancellationException) { throw e } catch (e: Exception) { update { it.copy(busy = false, error = e.message) } }
        } else wantedProduct = productId
    }

    init {
        load(); promptForContact()
        // a newly read (or changed) SPC outlook is drawn at once
        viewModelScope.launch { overlayChanges(lightning = false).collect { if (values != null) rerender() } }
    }

    fun load() {
        viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            placeholder()
            // a network that is not ready yet (just after boot, a train tunnel) fixes itself: try again a few times before giving up
            var failure: Exception? = null
            for (attempt in 0..3) {
                try {
                    val cycles = repo.findCycles(System.currentTimeMillis() / 1000)
                    if (cycles.isEmpty()) throw RefsException("Could not reach SPC's REFS data. Check the connection and try again.")
                    update { it.copy(cycles = cycles) }
                    openCycle(wantedCycle?.takeIf { it in cycles }?.also { wantedCycle = null } ?: cycles.first())
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                    if (attempt < 3) delay(2000L shl attempt)      // 2 s, 4 s, 8 s
                }
            }
            update { it.copy(busy = false, error = failure?.message ?: "Something went wrong") }
        }
    }

    private var storeB: CycleStore? = null

    /** The run menu: in a compare with the lower pane selected it picks that pane's run (the same valid time from another run), otherwise the page's run. */
    fun pickCycleActive(cycle: Cycle) {
        val st = _state.value
        if (st.compare && st.activePane == 1 && st.other != null) {
            update { it.copy(otherCycle = cycle.takeIf { c -> c != st.cycle }, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
            viewModelScope.launch { rerender() }
        } else pickCycle(cycle)
    }

    fun pickCycle(cycle: Cycle) {
        stopPlaying()
        viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            try { openCycle(cycle) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, error = e.message) }
            }
        }
    }

    private suspend fun openCycle(cycle: Cycle) {
        val opened = repo.open(cycle)
        store = opened
        lastCheck = System.currentTimeMillis()
        val last = prefs.getString("product", null)
        val severe = if (!wantSevere) null else opened.products.firstOrNull { it.id == WindProducts.id(WindProducts.STACK, WindProducts.colors.first { c -> c.key == "td2m" }) }.also { if (it != null) wantSevere = false }
        val wind = if (severe != null) severe else if (!wantWind) null else {
            val color = WindProducts.colors.firstOrNull { it.key == _state.value.windColor } ?: WindProducts.colors.first()
            (opened.products.firstOrNull { it.id == WindProducts.id(WIND_LEVEL_FOR_SETUP, color) } ?: opened.products.firstOrNull { it.id == WindProducts.id(WIND_LEVEL_FOR_SETUP) }).also { if (it != null) wantWind = false }
        }
        val named = wantedProduct?.let { id -> opened.products.firstOrNull { it.id == id } }.also { if (it != null) wantedProduct = null }
        // (a run without the 24-hour files: the same hazard over 4 hours, not another product)
        val sameHazard = simplemodelview.RefsGuidance.of(last)?.let { g -> simplemodelview.RefsGuidance.pick(g.hazard, g.window, opened.products.mapTo(HashSet()) { it.id }) }
        val product = named ?: wind ?: opened.products.firstOrNull { it.id == last }
            ?: sameHazard?.let { g -> opened.products.firstOrNull { it.id == g.productId } }
            ?: opened.products.firstOrNull { it.id == "cref" } ?: opened.products.firstOrNull { it.id == "cref_max" } ?: opened.products.first()   // (starts at F000 / F001, unlike the 4-h products)
        val members = repo.members(opened) + simplemodelview.PaintballLines.extrasShown(mpasOn(prefs))          // (REFS M04 from AWS, and NSSL's MPAS runs when they are on, as more members of the reflectivity)
        // a (new) run always opens at its earliest time step: F000 / F001, not wherever the previous run's slider was
        // the member shown is remembered by name (default: the RRFS control member, "RRFS Ctl"), so it survives a new run
        val wanted = prefs.getString("member_name", DEFAULT_MEMBER)
        val memberIndex = members.indexOf(wanted).takeIf { it >= 0 } ?: members.indexOf(DEFAULT_MEMBER).takeIf { it >= 0 } ?: 0
        update { it.copy(cycle = cycle, products = opened.products, members = members, member = memberIndex, timeIndex = 0) }
        // the second pane as it was last, ready for the compare (the products are known only once a run is open)
        if (_state.value.other == null) rememberedProduct()?.takeIf { it.id != product.id }?.let { last -> update { it.copy(other = last) } }
        selectProductInternal(product, keepHour = false)
    }

    /** The virtual product of the level and color chosen with the chips, when the cycle has it. */
    private fun windProduct(level: Int, colorKey: String): Product? {
        val color = WindProducts.colors.firstOrNull { it.key == colorKey } ?: return null
        val id = WindProducts.id(level, color)
        return _state.value.products.firstOrNull { it.id == id }
    }

    fun pickWindLevel(level: Int) {
        val st = _state.value
        val product = windProduct(level, st.windColor) ?: windProduct(level, "speed") ?: return
        prefs.edit { putInt("wind_level", level) }
        update { it.copy(windLevel = level, windColor = WindProducts.parse(product.id)?.second?.key ?: it.windColor) }
        pickProduct(product)
    }

    /** The severe-weather setup: the stack (500 mb height, 850 / 700 / 500 mb barbs) over the 2-m dewpoint. */
    fun pickSevereWind() {
        val product = windProduct(WindProducts.STACK, "td2m") ?: return
        prefs.edit { putInt("wind_level", WindProducts.STACK).putString("wind_color", "td2m") }
        update { it.copy(windLevel = WindProducts.STACK, windColor = "td2m") }
        pickProduct(product)
    }

    fun pickWindColor(colorKey: String) {
        val st = _state.value
        val product = windProduct(st.windLevel, colorKey) ?: return
        prefs.edit { putString("wind_color", colorKey) }
        update { it.copy(windColor = colorKey) }
        pickProduct(product)
    }

    /** Favorites made before the wind products were folded into one picker entry now point at that entry. */
    private fun migrateWindFavorites(favorites: Set<String>): Set<String> {
        if (favorites.none { WindProducts.isWind(it) }) return favorites
        val migrated = favorites.filter { !WindProducts.isWind(it) }.toSet() + WindProducts.CHOOSER_ID
        prefs.edit { putStringSet("favorites", migrated) }
        return migrated
    }

    /** What a winter amount entry opens: the product last used there, else its default (see [simplemodelview.Amounts.open]). */
    private fun amountProduct(family: simplemodelview.AmountFamily, probability: Boolean): Product? {
        val products = _state.value.products
        val chosen = simplemodelview.Amounts.open(family, probability, simplemodelview.Amounts.among(products.map { it.id }), prefs.getString("amount_${simplemodelview.Amounts.chooserId(family, probability)}", null)) ?: return null
        return products.firstOrNull { it.id == chosen.id }
    }

    /** What a folded entry opens: the product last used there, else its default (see [simplemodelview.Folds.open]). */
    private fun foldProduct(entry: simplemodelview.FoldEntry): Product? {
        val products = _state.value.products
        val id = simplemodelview.Folds.open(entry, products.map { it.id }, prefs.getString("fold_${entry.id}", null)) ?: return null
        return products.firstOrNull { it.id == id }
    }

    fun pickProduct(picked: Product) {
        // the picker's single Heights & Winds entry opens the level and color last used
        // a hazard's single entry opens the window last used (4 hours when it has no such window)
        val hazard = simplemodelview.RefsHazard.ofChooser(picked.id)
        // a snowfall, freezing rain or ice entry opens the duration, statistic and value last used there
        val amount = simplemodelview.Amounts.ofChooser(picked.id)
        val fold = simplemodelview.Folds.entryOf(picked.id)
        val product = if (picked.id == WindProducts.CHOOSER_ID) windProduct(_state.value.windLevel, _state.value.windColor) ?: windProduct(_state.value.windLevel, "speed") ?: return
            else if (hazard != null) hazardProduct(hazard) ?: return
            else if (amount != null) amountProduct(amount.first, amount.second) ?: return
            else if (fold != null) foldProduct(fold) ?: return
            else picked
        simplemodelview.Amounts.parse(product.id)?.let { a -> prefs.edit { putString("amount_${a.chooserId}", product.id) } }
        simplemodelview.Folds.parse(product.id)?.let { f -> prefs.edit { putString("fold_${f.entry.id}", product.id) } }
        val cur = _state.value
        if (cur.compare && cur.activePane == 1 && cur.other != null) {
            // the pane below: only that picture is replaced (the time, zoom and the other pane stay)
            update { it.copy(other = product, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
            viewModelScope.launch { rerender() }
            return
        }
        stopPlaying()
        if (!cur.compare) cur.product?.takeIf { it.id != product.id }?.let { before -> update { it.copy(other = before) } }
        viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            try { selectProductInternal(product, keepHour = true) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, error = e.message) }
            }
        }
    }

    /**
     * Opens [product] at a sensible time: the same forecast hour as before when [keepHour] and the new product has it, otherwise
     * its earliest time step (F000 / F001 for most products).
     */
    private suspend fun selectProductInternal(product: Product, keepHour: Boolean) {
        val s = store ?: return
        prefs.edit { putString("product", product.id) }
        simplemodelview.RefsGuidance.of(product.id)?.let { prefs.edit { putString("refs_window", it.window.name) } }
        WindProducts.parse(product.id)?.let { (level, color) -> update { it.copy(windLevel = level, windColor = color.key) } }
        val times = repo.validTimes(s, product)
        val before = _state.value
        val hour = if (keepHour) before.forecastHour else null
        val wanted = wantedValid
        // a run that is still being written has not reached the time asked for: the run before it (and so on back) is the one that shows it
        if (wanted != null && times.isNotEmpty() && times.last() < wanted - 3599) {
            val older = _state.value.cycles.dropWhile { it != s.cycle }.drop(1).firstOrNull()
            if (older != null) {
                wantedProduct = product.id                // the same product from the older run
                openCycle(older)
                return
            }
        }
        val index = if (wanted != null && times.isNotEmpty()) {
            wantedValid = null
            times.indices.minByOrNull { kotlin.math.abs(times[it] - wanted) } ?: 0
        } else if (hour == null) 0 else times.indexOfFirst { (it - s.cycle.epochSeconds) / 3600 == hour.toLong() }.coerceAtLeast(0)
        update { it.copy(product = product, times = times, timeIndex = index) }
        checkProgress(s)
        loadFrame()
    }

    /** Shows the previous product under this one (or back to one picture). */
    /** The pane the next product picked goes into (the picker's 1 / 2): the second one starts the compare when it is off. */
    fun usePane(i: Int) {
        if (AppMode.simple || i != 1 || _state.value.compare) { selectPane(i); return }
        update { it.copy(compare = true, activePane = 1, other = it.other ?: it.product, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
    }

    fun setCompare(on: Boolean) {
        if (_state.value.compare == on) return
        val last = if (on) rememberedProduct()?.takeIf { it.id != _state.value.product?.id } else null      // the second pane as it was last
        update { it.copy(compare = on, paneB = null, paneBLoading = true, titleB = null, styleB = null, activePane = 0, other = last ?: it.other, otherCycle = if (on) it.otherCycle else null, otherMember = if (on) it.otherMember else null, diff = if (on) it.diff else false) }
        if (on && _state.value.globe) { showMapHere(); return }      // the globe has no compare: on to the flat map of the region it is looking at
        if (on) viewModelScope.launch { rerender() }
    }

    /** The compare's second picture: the other product at the time nearest the one shown, as its own field only, with the lines and alerts over it once. */
    private val SECOND: (SecondPane?, String?) -> Unit = { p, notice -> update { it.copy(paneBLoading = false, paneB = p?.bitmaps(), gpuB = p?.gpu, titleB = p?.title, styleB = p?.style, notice = notice ?: it.notice) } }

    private suspend fun computePaneB(product: Product, data: FloatArray, v: View, valid: Long?, gf: GpuField?, overA: Bitmap) {
        val st = _state.value
        val s = store
        val b = st.other
        if (st.compare && !st.playing && s != null && b != null && valid != null) update { it.copy(paneBLoading = true) }
        showSecondPane(st.compare && !st.playing && s != null && b != null && valid != null, st.paneB != null, SECOND) {
            // the lower pane's run: the page's own, or another one picked for that pane (its product of the same id)
            val runB = st.otherCycle?.takeIf { it != s!!.cycle }
            val sB = if (runB == null) s!! else (storeB?.takeIf { it.cycle == runB } ?: repo.open(runB).also { storeB = it })
            val b = if (runB == null) b!! else sB.products.firstOrNull { it.id == b!!.id } ?: throw NoSecondPane("${b!!.title} is not in the ${runB.label} run.")
            val times = repo.validTimes(sB, b)
            val idx = times.indices.minByOrNull { kotlin.math.abs(times[it] - valid!!) }?.takeIf { kotlin.math.abs(times[it] - valid!!) <= 1800 }
                ?: throw NoSecondPane("${b.title} has no time near this one" + (runB?.let { " in the ${it.label} run" } ?: "") + ".")
            val memberB = st.otherMember ?: st.member
            val frame = repo.readFrameTimed(sB, b, idx, memberB)
            val uhB = if (st.diff) null else loadMemberUh(sB, b, idx, memberB)      // (its own helicity lines, never the first pane's)
            val bTitle0 = b.title + memberTag(st, st.otherMember) + (runB?.let { " \u00B7 ${it.hour.toString().padStart(2, '0')}Z f${(times[idx] - it.epochSeconds) / 3600}" } ?: "")
            val sector = st.sector
            val settings = st.settings
            val guide = overlayLines(valid, product.grid)
            // a difference: the upper field minus this one, on the same grid and in the same units
            val diffVals = if (!st.diff) null else (if (b.grid == product.grid && simplemodelview.ModelDifference.comparable(product.style, b.style) && WindProducts.planeLevel(b.id) == null && WindProducts.planeLevel(product.id) == null) simplemodelview.ModelDifference.values(data, frame.values, simplemodelview.ModelDifference.echoFloor(product.style)) else null)
                ?: throw NoSecondPane("The difference needs two plain fields on one grid and in the same units.")
            val bp = if (diffVals == null) b else b.copy(id = "difference", title = (if (product.id == b.id) "1 minus 2 \u00B7 ${b.title}" else "${product.title} minus ${b.title}") + (runB?.let { " \u00B7 ${it.hour.toString().padStart(2, '0')}Z f${(times[idx] - it.epochSeconds) / 3600}" } ?: ""), hasMembers = false, style = simplemodelview.ModelDifference.style(product.style, diffVals))
            val bvals = diffVals ?: frame.values
            val bTitle = if (diffVals != null) bp.title else bTitle0
            withContext(Dispatchers.Default) {
                val bv = if (b.grid == product.grid) v else if (sector.name == "CONUS") View.whole(b.grid) else sector.view(core, b.grid)
                val style = if (diffVals != null) bp.style else withAutoStops(b.style, frame.values)
                secondShown = SecondShown(bp, bvals, st.members)
                // the GPU draws this pane too when it draws the first and the two share one view: its field, its own contours, the shared lines (what goes over is the first's bitmap)
                val gfB = if (gf != null && bv === v && !PaintballLines.isPaintballLines(b.id)) map.field(bp, style, bvals, bv, allows = true, members = st.members) else null
                if (gfB != null) {
                    val cB = if (diffVals != null) null else map.traceContours(b, style, frame.values, bv, dark, settings.contours)
                    val linesB = if (diffVals != null) null else map.traceFieldLines(uhLines(b.grid, uhB, "${sB.cycle.label}|$idx|$memberB"), bv, dark)
                    val layersB = map.secondLayers(bv, dark, settings.counties, contoursOf = cB, linesOf = linesB)
                    if (layersB != null) return@withContext SecondPane(overA, overA, bTitle, style, GpuPane(layersB, listOf(gfB), cB?.labels?.let { listOf(it) } ?: emptyList()))
                }
                SecondPane(
                    renderer.render(bp, style, bvals, st.members, bv, dark, contours = settings.contours && diffVals == null, barbDensity = settings.barbDensity, part = RenderPart.Field),
                    renderer.render(product, product.style, data, st.members, v, dark, alerts = outlookDraws(core, outlook, v, valid!!), counties = settings.counties, part = RenderPart.Over, fieldLines = listOfNotNull(guide?.lines)),
                    bTitle, style,
                )
            }
        }
    }

    /** The product [delta] places along in the picker's order (the arrows beside the product chip). */
    /** What a compare's lower picture holds, for the tapped read-out. */
    private var secondShown: SecondShown? = null

    /** The product the controls are working on: the one above, or in a compare the one of the selected pane. */
    fun activeProduct(st: UiState = _state.value): Product? = if (st.compare && st.activePane == 1) st.other ?: st.product else st.product

    fun selectPane(i: Int) { if (_state.value.activePane != i) update { it.copy(activePane = i) } }

    /** In a compare: the two panes change places (the one above becomes the one below). */
    fun swapPanes() {
        val st = _state.value
        val o = st.other ?: return
        val mine = st.product ?: return
        stopPlaying()
        update { it.copy(other = mine, paneB = null, paneBLoading = true, titleB = null, styleB = null, busy = true, error = null) }
        viewModelScope.launch {
            try { selectProductInternal(o, keepHour = true) } catch (e: CancellationException) { throw e } catch (e: Exception) { update { it.copy(busy = false, error = e.message) } }
        }
    }

    private fun hazardProduct(hazard: simplemodelview.RefsHazard, window: simplemodelview.RefsWindow? = null): Product? {
        val st = _state.value
        val wanted = window ?: simplemodelview.RefsGuidance.of(activeProduct(st)?.id)?.window
            ?: simplemodelview.RefsWindow.entries.firstOrNull { it.name == prefs.getString("refs_window", null) } ?: simplemodelview.RefsWindow.Four
        val found = simplemodelview.RefsGuidance.pick(hazard, wanted, st.products.mapTo(HashSet()) { it.id }) ?: return null
        return st.products.firstOrNull { it.id == found.productId }
    }

    /** The products the arrows step through: one per hazard (the window of the one shown, else the usual one), the others as they are. */
    fun steppable(st: UiState = _state.value): List<Product> {
        val shown = activeProduct(st)?.id
        val listed = HashSet<simplemodelview.RefsHazard>()
        return st.products.mapNotNull { p ->
            val hazard = simplemodelview.RefsGuidance.of(p.id)?.hazard ?: return@mapNotNull p
            if (!listed.add(hazard)) null
            else if (simplemodelview.RefsGuidance.of(shown)?.hazard == hazard) st.products.firstOrNull { it.id == shown } else hazardProduct(hazard)
        }
    }

    fun stepProduct(delta: Int) {
        val st = _state.value
        val list = steppable(st)
        val at = list.indexOfFirst { it.id == activeProduct(st)?.id }
        list.getOrNull(at + delta)?.let { pickProduct(it) }
    }

    /** The guidance drawn as lines over the picture (null: none). */
    fun setOverlay(guidance: simplemodelview.RefsGuidance?) {
        prefs.edit { putString("refs_overlay", guidance?.productId ?: "") }
        update { it.copy(overlay = guidance, overlayNote = null) }
        viewModelScope.launch { rerender() }
    }

    /** The overlay's lines for [valid] on a picture of [target] (null: the globe, on the guidance's own grid). */
    private suspend fun overlayLines(valid: Long?, target: Grid?, guidance: simplemodelview.RefsGuidance? = _state.value.overlay): GuidanceLines? =
        if (guidance == null || valid == null) null else guidanceDrawer.at(guidance, valid, target, ending = true, low = true)

    /**
     * The frame that is valid now: from the newest run (opened when another run is shown), the time step nearest the current time (the last one
     * if the run has not reached it, the first if it is not due yet).
     */
    fun goToNow() {
        stopPlaying()
        viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            try {
                // assume nothing: ask the server again which runs exist, and read the newest run's files again
                AppContainer.outlook.refreshAll()
                val cycles = repo.findCycles(System.currentTimeMillis() / 1000)
                val newest = cycles.firstOrNull()
                if (newest == null) { update { it.copy(busy = false, error = "Could not reach SPC's REFS data. Check the connection and try again.") }; return@launch }
                update { it.copy(cycles = cycles, newerCycle = null) }
                openCycle(newest)
                val now = System.currentTimeMillis() / 1000
                val times = _state.value.times
                val index = times.indices.minByOrNull { kotlin.math.abs(times[it] - now) } ?: 0
                update { it.copy(timeIndex = index, busy = false) }
                loadFrame()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, error = e.message) }
            }
        }
    }

    /** The lower pane as the difference of the two (the upper one minus the lower one), or as itself again. */
    fun setDifference(on: Boolean) {
        if (_state.value.diff == on) return
        update { it.copy(diff = on, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
        viewModelScope.launch { rerender() }
    }

    /** The member menu: in a compare with the lower pane selected it picks that pane's member (the same product and time from another member), otherwise the page's member. */
    /** Which members the reflectivity member probability looks at (see [PaintballLines.BOTH]): kept, and the frame made again. */
    fun setMemberView(which: Int) {
        prefs.edit { putInt("mpas_which", which) }
        viewModelScope.launch { loadFrame() }
    }

    fun pickMemberActive(index: Int) {
        val st = _state.value
        if (st.compare && st.activePane == 1 && st.other != null) {
            update { it.copy(otherMember = index.takeIf { m -> m != st.member }, paneB = null, paneBLoading = true, titleB = null, styleB = null) }
            viewModelScope.launch { rerender() }
        } else pickMember(index)
    }

    private fun memberTag(st: UiState, index: Int?) = index?.let { st.members.getOrNull(it) }?.let { " \u00B7 " + simplemodelview.Palettes.memberDisplayName(it) }.orEmpty()

    fun pickMember(index: Int) {
        _state.value.members.getOrNull(index)?.let { prefs.edit { putString("member_name", it) } }
        update { it.copy(member = index) }
        showFrame()
    }

    /** What the page shows, for the next model page ([PageLink]). */
    fun linkOut(): PageLink? = _state.value.let { st -> st.times.getOrNull(st.timeIndex)?.let { PageLink(it, st.sector.name) } }

    /** The time and area of another model page: the nearest time this run has (kept for when the run is listed), the area when this page has it. */
    fun linkIn(link: PageLink) {
        Sector.all.firstOrNull { it.name == link.sector }?.takeIf { it.name != _state.value.sector.name }?.let(::pickSector)
        val times = _state.value.times
        if (times.isEmpty()) wantedValid = link.valid
        else pickTime(times.indices.minByOrNull { kotlin.math.abs(times[it] - link.valid) } ?: 0)
    }

    fun pickTime(index: Int) {
        update { it.copy(timeIndex = index.coerceIn(0, maxOf(0, it.times.size - 1))) }
        showFrame()
    }

    /** Before [showValid] from the GFS page: the color and vorticity switch of that view, and its area when REFS has it. */
    fun prepareWind(colorKey: String, vorticity: Boolean, sector: Sector?) {
        val color = colorKey.takeIf { k -> WindProducts.colors.any { it.key == k && it.key != "absv" } } ?: "speed"
        prefs.edit { putString("wind_color", color) }
        update { it.copy(windColor = color) }
        setSettings(_state.value.settings.copy(refsVorticity = vorticity))
        if (sector != null) pickSector(sector)
    }

    fun pickSector(sector: Sector) {
        prefs.edit { putString("sector", sector.name) }
        update { it.copy(sector = sector, crosshair = null, readout = null) }
        viewModelScope.launch { placeholder(); rerender() }
    }

    /** The color bar's range or colors changed: the same picture drawn again. */
    fun colorsChanged() { if (values != null) viewModelScope.launch { rerender() } }

    fun setDark(isDark: Boolean) {
        if (dark == isDark) return
        dark = isDark
        if (values != null) viewModelScope.launch { rerender() }
    }

    fun toggleFavorite(product: Product) {
        val favorites = toggleFavorite(prefs, _state.value.favorites, product.id)
        update { it.copy(favorites = favorites) }
    }

    /** Frame for the current selection; a newer request replaces one still loading. */
    private fun showFrame() {
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            try { loadFrame() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, error = e.message) }
            }
        }
    }

    /** Until there is a picture of the chosen region, its bare map stands in (stepping and changing products keep the picture there is). */
    private suspend fun placeholder() {
        val st = _state.value
        if (st.globe || st.compare || st.playing || (st.map != null && mapRegion == st.sector.name)) return
        val night = systemDark(getApplication())
        val bare = try { withContext(Dispatchers.Default) { renderer.basemap(if (st.sector.name == "CONUS") View.whole(st.product?.grid ?: Grid.REFS) else st.sector.view(core, st.product?.grid ?: Grid.REFS), night, st.settings.counties) } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { return } catch (_: OutOfMemoryError) { return }
        if (_state.value.sector != st.sector) return
        mapRegion = st.sector.name
        update { it.copy(map = bare, detail = null, busy = true) }
    }

    private suspend fun loadFrame() {
        val s = store ?: return
        val st = _state.value
        val product = st.product ?: return
        preloadJob?.cancel()
        update { it.copy(busy = true, error = null) }
        placeholder()
        Timings.mpasLeftOut.value = false
        val frame = Timings.timed("data") { repo.readFrameTimed(s, product, st.timeIndex, st.member) }
        kotlinx.coroutines.coroutineScope {
            // an MPAS member's helicity is several MB, read out of the middle of NSSL's files: the reflectivity does not wait for it, except in a loop (which has it by then)
            val helicity = async { loadMemberUh(s, product, st.timeIndex, st.member) }
            val mpas = product.id == "cref" && isMpas(st.member)
            memberUh = if (mpas && !st.playing) kotlinx.coroutines.withTimeoutOrNull(300) { helicity.await() } else helicity.await()
            held.put(product.id, frame.values)
            val late = !helicity.isCompleted
            val note = memberNoteFor(product, frame.values, st.member)
            fun mpasNote() = note ?: if (mpas && memberUh == null) "No updraft helicity from this MPAS run for this time" else null
            update { it.copy(fileTime = frame.fileTime, memberNote = if (late) note ?: "Updraft helicity is loading from NSSL\u2026" else mpasNote()) }
            rerender()
            if (late) {
                memberUh = helicity.await()
                update { it.copy(memberNote = mpasNote()) }
                if (memberUh != null) rerender()
            }
        }
        preload()
    }

    /**
     * The helicity to lay over a member's composite reflectivity: the strongest of the four hours ending at the frame's time (SPC's store holds each member's so; M04
     * and the MPAS runs are made the same way from their hourly files). Null on other products, before f04, or when it cannot be read.
     */
    private suspend fun loadMemberUh(s: CycleStore, product: Product, timeIndex: Int, member: Int): FloatArray? {
        if (product.id != "cref" || !product.hasMembers) return null
        return try {
            val valid = repo.validTimes(s, product).getOrNull(timeIndex) ?: return null
            if (member < PaintballLines.STORE_MEMBERS) {
                val uh = s.products.firstOrNull { it.id == simplemodelview.MEMBER_HELICITY } ?: return null
                val at = repo.validTimes(s, uh).indexOf(valid).takeIf { it >= 0 } ?: return null
                repo.readFrame(s, uh, at, member)
            } else MpasPaintball.helicity(s.cycle, valid, member - PaintballLines.STORE_MEMBERS)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("RefsUh", "the member helicity could not be read: $e"); null }
    }

    private fun isMpas(member: Int) = member >= PaintballLines.STORE_MEMBERS + PaintballLines.MPAS_FIRST

    /** Its lines, 50 (thin) and 100 (heavy), as on the HRRR page. */
    private fun uhLines(grid: Grid, uh: FloatArray?, key: String): List<FieldLines> =
        if (uh == null) emptyList() else listOf(FieldLines(uh, grid, Style(simplemodelview.Kind.Banded, simplemodelview.Palettes.updraftHelicity, hideBelow = 25.0, units = "m2/s2", digits = 0), simplemodelview.HourlyCatalog.uhLines, "uh|$key", labeled = false))

    private fun uhNote(product: Product, column: Int, row: Int): String =
        memberUh?.getOrNull(row * product.grid.columns + column)?.takeIf { !it.isNaN() && it >= 1f }?.let { "   \u00B7 UH ${it.toInt()} m\u00B2/s\u00B2 (4 h max)" } ?: ""

    /** With a frame on screen, the ones the arrows would show next are downloaded (not while a loop runs, which downloads its own). */
    private fun preload() {
        val s = store ?: return
        val st = _state.value
        val product = st.product ?: return
        if (st.timeIndex != shownIndex) { forward = st.timeIndex > shownIndex; shownIndex = st.timeIndex }
        if (st.playing || (st.settings.wifiOnlyLoop && AppContainer.isMetered())) return
        val next = simplemodelview.preloadFrames(TimeStep.frames(st.times, upperAir(st)), st.timeIndex, forward)
        preloadJob = viewModelScope.launch {
            for (t in next) {
                try { repo.prefetchFrame(s, product, t, st.member) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                if (!isMpas(st.member) || !AppContainer.isMetered()) loadMemberUh(s, product, t, st.member)          // (MPAS: about 3 MB a step, not ahead of time on mobile data)
                val valid = st.times.getOrNull(t)
                if (valid != null) st.overlay?.let { guidanceDrawer.ready(it, valid, ending = true) }
            }
        }
    }

    private suspend fun rerender() {
        if (_state.value.globe) { renderGlobeNow(1); return }
        val product = _state.value.product ?: return
        val data = values ?: return
        if (data.size < product.grid.cells) return   // the frame of the previous product is still loaded (another grid)
        val sector = _state.value.sector
        val members = _state.value.members
        val valid = _state.value.times.getOrNull(_state.value.timeIndex)
        outlook.want(valid)
        val overlay = _state.value.overlay
        val guide = overlayLines(valid, product.grid)
        var windFields: List<GpuField>? = null
        var particles: GpuParticles? = null
        var uhFill: GpuField? = null
        val uh = memberUh
        val (bitmap, style, v, gf) = withContext(Dispatchers.Default) {
            val g = product.grid
            val v = if (sector.name == "CONUS") View.whole(g) else sector.view(core, g)
            val style = withAutoStops(product.style, data)
            map.contours = map.traceContours(product, style, data, v, dark, _state.value.settings.contours)
            windFields = gpuWindFieldsFor(product, style, data, v)
            particles = if (windFields != null) GpuParticles.forGridWind(product, data, v, dark, _state.value.settings) else null
            map.barbs = if (windFields != null && !windStreamlines(product) && particles == null) gpu.windBarbs(product, data, v, dark, _state.value.settings.barbDensity)?.let { v to it } else null
            if (!PaintballLines.isPaintballLines(product.id)) map.noPaintballLines()
            var gf = gpuFieldFor(product, style, data, v) ?: windFields?.firstOrNull()
            if (gf != null && PaintballLines.isPaintballLines(product.id) && !map.gpuPaintballLines(product, data, members.size, v, dark)) gf = null
            // the member's helicity: a faint fill (a second GPU field) and its lines, GPU layers where they can be, else on the picture
            uhFill = if (uh != null && gf != null && !_state.value.compare && !gpu.off && gpu.mode() == 4 && map.contoursOwned()) gpu.field(UH_FILL_STYLE, uh, v) else null
            val rotation = uhLines(product.grid, uh, "${_state.value.cycle?.label}|${_state.value.timeIndex}|${_state.value.member}")
            val rotationOnGpu = map.gpuFieldLines(if (gf != null) rotation else emptyList(), v, dark) && gf != null
            val picture = renderer.render(product, style, data, members, v, dark, extras = map.bitmapExtras(), alerts = outlines(v, gf, outlookDraws(core, outlook, v, valid)), contours = _state.value.settings.contours && !gpuContoursOn(), counties = _state.value.settings.counties, barbDensity = _state.value.settings.barbDensity, fieldLines = listOfNotNull(guide?.lines) + (if (rotationOnGpu) emptyList() else rotation), part = if (gf != null) RenderPart.Over else RenderPart.All, borders = !gpu.linesOwned(), windBarbs = map.barbs == null && particles == null)
            Four(picture, style, v, gf)
        }
        view = v
        mapRegion = sector.name
        update { it.copy(map = bitmap, gpuField = gf, gpuFields = windFields ?: (uhFill?.let { fill -> gf?.let { listOf(it, fill) } } ?: emptyList()), gpuParticles = particles, style = style, busy = false, detail = null, focus = handoff.takeFocus(v), overlayNote = overlayNote(overlay, guide)) }
        computePaneB(product, data, v, valid, gf, bitmap)
        scheduleDetail()
        _state.value.crosshair?.let { (fx, fy) -> onTap(fx, fy) }
    }

    /** "Not counted: HRRR (ended), REFS M04" over the members that are not in the probability's count at this time; null when all are, or when only one kind of member is looked at. */
    private fun memberNoteFor(product: Product, mask: FloatArray, member: Int): String? {
        // (an empty map is not calm weather: the members from other sources have the reflectivity and the helicity only)
        if (product.hasMembers && member >= PaintballLines.STORE_MEMBERS && mask.all { it.isNaN() })
            return "No ${product.title} from ${simplemodelview.Palettes.memberDisplayName(_state.value.members.getOrElse(member) { "this member" })} for this time"
        if (!PaintballLines.isPaintballLines(product.id)) return null
        val mpas = mpasOn(prefs)
        val which = PaintballLines.effective(prefs.getInt("mpas_which", PaintballLines.SPC_ONLY), mpas)
        if (product.id == "pbl_cref" && which == PaintballLines.MPAS_ONLY) return null
        // (the extra members exist for the reflectivity probability only: the helicity one is the store's members)
        val shown = if (product.id == "pbl_cref") PaintballLines.extrasFor(which, mpas) else emptyList()
        val missing = PaintballLines.missing(mask, _state.value.members, shown)
        return if (missing.isEmpty()) null else "Not counted at this time: " + missing.joinToString(", ") { simplemodelview.Palettes.memberDisplayName(it) } + " (" + (PaintballLines.STORE_MEMBERS + shown.size - missing.size) + " of " + (PaintballLines.STORE_MEMBERS + shown.size) + " members)"
    }

    private fun overlayNote(overlay: simplemodelview.RefsGuidance?, guide: GuidanceLines?): String? =
        if (overlay == null) null else guide?.note ?: "No ${overlay.title} for this time."

    // ---- the globe ----
    /** Turns the globe view on or off (a sector choice turns it off). */
    fun setGlobe(on: Boolean) {
        if (_state.value.globe == on) return
        val cam = handoff.switching(on, view, viewport, globeW, globeH)
        update { it.copy(globe = on, cam = cam?.let(globe::fitted) ?: it.cam, crosshair = null, readout = null, tapLatLon = null) }
        if (values != null) viewModelScope.launch { rerender() }
    }

    /** Back to the flat map from the globe: the sector that holds what the globe shows, zoomed to it. */
    /** A region picked while on the globe: the camera zooms to the region's extent and the globe stays free to turn (it is not locked to the region). */
    fun zoomGlobeTo(sector: Sector) {
        if (globeW == 0) return
        val cam = handoff.fit(doubleArrayOf(sector.west, sector.south, sector.east, sector.north), globeW, globeH).let(globe::fitted)
        update { it.copy(cam = cam, crosshair = null, readout = null, tapLatLon = null) }
        globe.request(false)
    }

    fun showMapHere() {
        val sector = handoff.leaving(_state.value.cam, globeW, globeH) ?: return
        prefs.edit { putString("sector", sector.name) }
        update { it.copy(sector = sector, globe = false, crosshair = null, readout = null, tapLatLon = null) }
        viewModelScope.launch { rerender() }
    }

    fun focusApplied() = update { it.copy(focus = null) }

    /** The globe's drawing area in pixels; the first call also fits the globe to the screen. */
    fun setGlobeInsets(top: Int, bottom: Int) = globe.setInsets(top, bottom)
    fun setGlobeSize(w: Int, h: Int) = globe.setSize(w, h, onFirst = { w, h -> update { it.copy(cam = (handoff.enter?.let { b -> handoff.fit(b, w, h) } ?: handoff.lambertDefault(it.sector, w, h)).let(globe::fitted)) } }, after = { handoff.enter = null  }, ready = { _state.value.globe && values != null })

    fun globeGesture(dx: Float, dy: Float, zoom: Float, px: Float, py: Float) = globe.gesture(dx, dy, zoom, px, py)

    fun onGlobeTap(px: Float, py: Float) {
        val product = _state.value.product ?: return
        val data = values ?: return
        val ll = globeInverse(_state.value.cam, globeW, globeH, px.toDouble(), py.toDouble())
        if (ll == null) { clearTap(); return }
        val grid = product.grid
        val (c, r) = core.latLonToGrid(grid, ll[0], ll[1])
        val column = Math.round(c).toInt()
        val row = Math.round(r).toInt()
        if (column !in 0 until grid.columns || row !in 0 until grid.rows) {
            update { it.copy(tapLatLon = ll[0] to ll[1], readout = "%.2f%s %.2f%s   outside the REFS area".format(
                kotlin.math.abs(ll[0]), if (ll[0] >= 0) "N" else "S", kotlin.math.abs(ll[1]), if (ll[1] < 0) "W" else "E")) }
            return
        }
        update { it.copy(readout = readout(core, product, data, it.members, column, row) + uhNote(product, column, row), tapLatLon = ll[0] to ll[1]) }
    }

    private fun requestGlobe(coarse: Boolean) = globe.request(coarse)

    private suspend fun renderGlobeNow(stride: Int) {
        val product = _state.value.product ?: return
        val data = values ?: return
        if (globeW == 0 || data.size < product.grid.cells) return
        val st = _state.value
        val valid = st.times.getOrNull(st.timeIndex)
        outlook.want(valid)
        val guide = overlayLines(valid, null)
        class Drawn(val bitmap: Bitmap, val style: Style, val field: GpuField?, val under: Bitmap?, val contours: List<GpuLayer>, val barbs: List<GpuLayer>, val uhFill: GpuField?)
        val uh = memberUh
        val rotation = uhLines(product.grid, uh, "${st.cycle?.label}|${st.timeIndex}|${st.member}")
        val drawn = withContext(Dispatchers.Default) {
            val style = withAutoStops(product.style, data)
            // the GPU draws the field (and with it the contour lines and the barbs) when it can; the picture then holds what goes over them
            val plan = globeKit.plan(product.grid, data, style, product, st.cam, globeW, globeH, dark, st.settings.contours, st.settings.barbDensity, null, members = st.members)
            val f = plan?.flags
            // (what the GPU draws with the field - the outlook shapes too - is left off the picture)
            val alertGpu = if (plan != null) globeKit.alertLayers(globeW, st.cam.radius, outlineEdge()) { outlookDrawsOn(outlook, valid, it) } else emptyList()
            val alerts = if (plan != null) emptyList() else outlookDrawsOn(outlook, valid) { lat, lon -> globeForward(st.cam, globeW, globeH, lat, lon) }
            val bitmap = globeRenderer.render(
                product.grid, data, style, st.members, st.cam, globeW, globeH, stride, dark, product, st.settings.contours, st.settings.barbDensity, alerts = alerts, counties = st.settings.counties,
                fieldLines = listOfNotNull(guide?.lines) + rotation, gpuField = f != null, gpuContours = f?.contours == true, gpuBarbs = f?.barbs == true, gpuStates = globeKit.mode() >= 2, gpuBorders = globeKit.mode() >= 2,
            )
            Drawn(bitmap, style, plan?.field, if (plan != null) globeRenderer.splitUnder else null, (plan?.contours ?: emptyList()) + alertGpu, plan?.barbs ?: emptyList(), if (plan != null && uh != null) globeKit.field(product.grid, UH_FILL_STYLE, uh) else null)
        }
        if (!_state.value.globe) return      // (the view went back to the flat map while this was being drawn: its picture must not replace the map's)
        update { it.copy(map = drawn.bitmap, mapCam = st.cam, style = drawn.style, busy = false, overlayNote = overlayNote(st.overlay, guide), globeField = drawn.field, globeUnder = drawn.under, globeContours = drawn.contours, globeBarbs = drawn.barbs, globeUhFill = drawn.uhFill) }
        // the tapped place keeps its read-out through a new time, product or member (the flat map does this at the end of its own draw)
        _state.value.tapLatLon?.let { (la, lo) ->
            val (c, r) = core.latLonToGrid(product.grid, la, lo)
            val column = Math.round(c).toInt(); val row = Math.round(r).toInt()
            if (column in 0 until product.grid.columns && row in 0 until product.grid.rows) update { it.copy(readout = readout(core, product, data, it.members, column, row) + uhNote(product, column, row)) }
        }
    }

    /** A tap on the picture, given as fractions of its width and height. */
    fun onTap(fx: Float, fy: Float) {
        val product = _state.value.product ?: return
        val data = values ?: return
        val (column, row) = map.cellAt(view, fx, fy) ?: run { update { it.copy(crosshair = null, readout = null) }; return }
        val (lat, lon) = core.gridToLatLon(product.grid, column.toDouble(), row.toDouble())
        update { it.copy(crosshair = fx to fy, readout = paneReadout(readout(core, product, data, it.members, column, row), core, secondShown.takeIf { _ -> it.compare }, lat, lon) + uhNote(product, column, row), tapLatLon = lat to lon) }
    }

    fun clearTap() = update { it.copy(crosshair = null, readout = null, tapLatLon = null) }

    // ---- settings ----
    fun setSettings(settings: Settings) {
        PageSettings.save(prefs, settings)
        val redraw = settings.contours != _state.value.settings.contours || settings.displayDiffers(_state.value.settings)
        update { it.copy(settings = settings) }
        if (redraw && values != null) viewModelScope.launch { rerender() }
    }

    // ---- settings export / import ----


    /** Reads a settings file the user chose, validates it and applies it. Nothing changes if it is not a simplemodelview backup. */
    /** True when display or source choices were imported: the app restarts to take them up. */
    suspend fun importSettings(resolver: android.content.ContentResolver, uri: android.net.Uri): Boolean {
        val b = PageSettings.import(resolver, uri, prefs, _state.value.settings, { n -> update { it.copy(notice = n) } }, ::setSettings) ?: return false
        update { it.copy(favorites = simplemodelview.Folds.foldIds(simplemodelview.Amounts.foldIds(simplemodelview.RefsHazard.foldIds(b.favorites.toSet()))), places = b.places.map { p -> Place(p.name, p.lat, p.lon) }) }
        if (isValidEmail(_state.value.settings.contactEmail)) dismissContactPrompt()
        val extras = SettingsTransfer.apply(prefs, b)
        Sector.all.firstOrNull { it.name == b.sector }?.let { setGlobe(false); pickSector(it) }
        val product = b.product?.let { id -> _state.value.products.firstOrNull { it.id == id } }
        if (product != null) pickProduct(product) else b.product?.let { prefs.edit { putString("product", it) } }
        update { it.copy(notice = PageSettings.importedNotice(b, extras)) }
        return extras > 0
    }

    // ---- places ----


    /** The shown field's value at a place, as a line of text, without moving the map or the crosshair. */
    fun readAt(lat: Double, lon: Double): String {
        val product = _state.value.product ?: return "Nothing is shown yet"
        val data = values ?: return "Nothing is shown yet"
        return readAtPlace(core, product, data, _state.value.members, lat, lon, outside = "outside the REFS area")
    }


    /** Puts the crosshair on a saved place (switching to CONUS when the current sector does not contain it). */
    /** [follow]: a live fix; it only moves the crosshair, and never reloads another sector to reach it. */
    fun goToPlace(place: Place, follow: Boolean = false) {
        val (c, r) = core.latLonToGrid(_state.value.product?.grid ?: Grid.REFS, place.lat, place.lon)
        var inView = c >= view.col0 && c <= view.col0 + view.cols - 1 && r >= view.row0 && r <= view.row0 + view.rows - 1
        if (follow && !inView) return
        if (!inView && _state.value.sector.name != "CONUS") {
            update { it.copy(sector = Sector.all[0]) }
            viewModelScope.launch { rerender(); tapCell(c, r) }
        } else tapCell(c, r)
    }

    private fun tapCell(c: Double, r: Double) {
        val fx = ((c - view.col0 + 0.5) / view.cols).toFloat()
        val fy = ((view.row0 + view.rows - r - 0.5) / view.rows).toFloat()
        onTap(fx, fy)
    }

    // ---- a newer run on the server, and more of the one on show ----
    private var lastCheck = 0L
    private var declinedCycle: Cycle? = null
    private var progressJob: Job? = null
    private val earlierRuns = HashMap<Cycle, CycleStore>()

    /** For as long as the page is on show: every five minutes, look for a newer run and for more of a run still being written. */
    fun watchRuns(): Job = viewModelScope.launch {
        launch {
            while (_state.value.cycle == null) kotlinx.coroutines.delay(1_000)
            while (true) { checkLate(); checkMemberLate(); kotlinx.coroutines.delay(RECHECK_MILLIS) }
        }
        while (true) {
            val wait = if (_state.value.cycle == null) 5_000L else lastCheck + RECHECK_MILLIS - System.currentTimeMillis()
            if (wait > 0) kotlinx.coroutines.delay(wait) else checkRuns()
        }
    }

    private val withSevere = HashSet<Cycle>()      // runs seen to have them: not asked about again

    /** Whether a run that should be here by now is not. Says nothing when the server could not be read. */
    private suspend fun checkLate() {
        val now = System.currentTimeMillis() / 1000
        try {
            val newest = repo.findCycles(now, wanted = 1).firstOrNull() ?: return
            update { it.copy(nextRun = simplemodelview.Lateness.nextRefs(newest.epochSeconds)) }
            fun cycle(start: Long): Cycle? { var c = newest; repeat(8) { if (c.epochSeconds <= start) return c.takeIf { it.epochSeconds == start }; c = c.previous() }; return null }
            var late = simplemodelview.Lateness.notBegun(now, 6, newest.epochSeconds) { simplemodelview.Lateness.refs }
            if (late == null) {
                val severe = simplemodelview.Lateness.newestDue(now, 6) { simplemodelview.Lateness.refsSevere }?.let(::cycle)
                if (severe != null && severe !in withSevere) {
                    if (repo.open(severe).products.any { it.id.endsWith("tor_prob") }) withSevere += severe
                    else late = simplemodelview.Late(severe.epochSeconds, severe.epochSeconds + simplemodelview.Lateness.refsSevere, severe = true)
                }
            }
            update { it.copy(late = late) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* a failed check says nothing */ }
    }

    private val memberBegun = HashSet<Long>()      // M04's runs seen to have begun: not asked about again

    /** Whether the member M04 (NOAA's AWS, not SPC's store) should have begun and has not. */
    private suspend fun checkMemberLate() {
        val now = System.currentTimeMillis() / 1000
        val lateness = simplemodelview.Lateness
        try {
            var late: simplemodelview.Late? = null
            val started = lateness.newestDue(now, 6) { lateness.m04(it) }
            if (started != null && started !in memberBegun) {
                if (AppContainer.awsMember.lastLead(started, 4) == null) late = simplemodelview.Late(started, started + lateness.m04(started), what = "M04") else memberBegun += started
            }
            update { it.copy(lateMember = late) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* a failed check says nothing */ }
    }

    /** The products the run of [s] should still get: what the run twelve hours before it (the same kind of run) holds and it does not. */
    private suspend fun comingLater(s: CycleStore): List<Product> {
        if (System.currentTimeMillis() / 1000 - s.cycle.epochSeconds > 6 * 3600L) return emptyList()
        val c = s.cycle.previous().previous()
        val before = earlierRuns[c] ?: try { repo.open(c).also { earlierRuns[c] = it } } catch (e: simplemodelview.RefsException) { return emptyList() }
        val here = s.products.mapTo(HashSet()) { it.id }
        return before.products.filter { it.id !in here }
    }

    private suspend fun checkRuns() {
        val now = System.currentTimeMillis()
        lastCheck = now
        val current = _state.value.cycle ?: return
        try {
            val newest = repo.findCycles(now / 1000, wanted = 1).firstOrNull() ?: return
            if (newest.epochSeconds > current.epochSeconds && newest != declinedCycle) update { it.copy(newerCycle = newest) }
            growRunOnShow(current, now / 1000)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* a failed check is not an error to show */ }
    }

    /**
     * A run is written hour by hour for several hours (a full REFS run has 60): the page read its metadata when the run was opened, so it keeps the hours that existed then.
     * Read it again while the run is young and, when it has more hours, show them (the same product, the same forecast hour) without a reload.
     */
    private suspend fun growRunOnShow(current: Cycle, nowSeconds: Long) {
        if (nowSeconds - current.epochSeconds > YOUNG_RUN_SECONDS) return
        val reopened = repo.open(current)
        val s = store?.takeIf { it.cycle == current } ?: return          // (another run was opened meanwhile)
        val st = _state.value
        val product = st.product ?: return
        val fresh = reopened.products.firstOrNull { it.id == product.id } ?: return
        if (st.playing || st.times.isEmpty() || !reopened.arrays.keys.containsAll(s.arrays.keys)) { checkProgress(reopened); return }      // a loop is left alone
        // (products can arrive after the last hour has: the calibrated severe ones do)
        if (reopened.products.size > st.products.size) { store = reopened; update { it.copy(products = reopened.products) } }
        val grown = repo.validTimes(reopened, fresh).size > st.times.size
        store = reopened
        if (grown) {
            update { it.copy(products = reopened.products) }
            selectProductInternal(fresh, keepHour = true)
        } else {
            if (st.fileTime == null) showFrame()                         // the hour on show was listed before its file was there
            checkProgress(reopened)
        }
    }

    /** Works out, beside whatever else is loading, when the run of [s] was done with the product on show, or how far it has got and when it should be. */
    private fun checkProgress(s: CycleStore) {
        progressJob?.cancel()
        val product = _state.value.product ?: return
        val now = System.currentTimeMillis() / 1000
        progressJob = viewModelScope.launch {
            try {
                val progress = if (now - s.cycle.epochSeconds > YOUNG_RUN_SECONDS) repo.finishedRun(s, product.id)
                    else earlierRun(s.cycle, product.id)?.let { repo.runProgress(s, it, product.id, now) }
                update { it.copy(progress = progress) }
                val later = comingLater(s)
                update { it.copy(later = later) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { /* without it the line says nothing about the end */ }
        }
    }

    /** The run before [cycle] that has the product (the 24-hour ones are only in every other run). */
    private suspend fun earlierRun(cycle: Cycle, productId: String): CycleStore? {
        var c = cycle
        repeat(2) {
            c = c.previous()
            val run = earlierRuns[c] ?: try { repo.open(c).also { earlierRuns[c] = it } } catch (e: simplemodelview.RefsException) { null }
            if (run != null && run.products.any { it.id == productId }) return run
        }
        return null
    }

    fun loadNewerCycle() {
        val newer = _state.value.newerCycle ?: return
        update { it.copy(newerCycle = null, cycles = (listOf(newer) + it.cycles).distinct()) }
        pickCycle(newer)
    }


    /**
     * The contact address is optional but wanted (it goes into the User-Agent): without one, ask again at every launch and when the
     * app comes back after more than 30 minutes. Never blocks; "Not now" simply closes it.
     */
    fun promptForContact() { if (AppContainer.contactPromptDue(_state.value.settings.contactEmail)) update { it.copy(contactPrompt = true) } }

    fun dismissContactPrompt() = update { it.copy(contactPrompt = false) }

    /** Estimated size of a loop video of the current product and area, for the share dialog. */
    fun estimateLoopMegabytes(area: ShareArea, size: VideoSize): Double {
        val v = resolveView(area)
        val pictureW = if (area == ShareArea.Globe && globeW > 0) GLOBE_LOOP_SIDE else v.pixelWidth
        val pictureH = if (area == ShareArea.Globe && globeW > 0) GLOBE_LOOP_SIDE else v.pixelHeight
        return VideoSize.estimateMegabytes(size, pictureW, pictureH * (if (_state.value.compare && area != ShareArea.Globe) 2 else 1) + pictureW / 6, loopFramesFor(_state.value).size)   // + header and legend
    }

    fun reportNotice(text: String) = update { it.copy(notice = text) }

    fun dismissNotice() = update { it.copy(notice = null) }

    fun dismissNewerCycle() { declinedCycle = _state.value.newerCycle; update { it.copy(newerCycle = null) } }

    /** Chooses how many frames Play (and a loop video) covers: the first [frames], or 0 for the whole run. Restarts a running loop. */
    fun setLoopLength(frames: Int) {
        prefs.edit { putInt("loop_frames", frames) }
        val wasPlaying = _state.value.playing
        if (wasPlaying) stopPlaying()
        update { it.copy(loopLength = frames, loopTimes = null) }
        if (wasPlaying) startPlaying()
    }

    /** The loop as a range of valid times chosen on the time bar (null: the page's usual loop). It follows the times, so a new scan or run does not shift it. */
    fun setLoopTimes(range: Pair<Long, Long>?) {
        val wasPlaying = _state.value.playing
        if (wasPlaying) stopPlaying()
        update { it.copy(loopTimes = range) }
        if (wasPlaying) startPlaying()
    }

    /** Heights, upper-level temperatures and winds: these have a time step of their own. */
    fun upperAir(st: UiState): Boolean {
        val id = st.product?.id ?: return false
        return simplemodelview.WindProducts.isWind(id) || listOf("z500", "z700", "z850", "t500", "t700", "t850").any { id.startsWith(it) }
    }

    /** The frames Play and a loop video show: those of the time step, within the range chosen on the time bar, else the first N of them (or from the one shown). */
    fun loopFramesFor(st: UiState): List<Int> {
        val kept = TimeStep.frames(st.times, upperAir(st))
        st.loopTimes?.let { (a, b) -> simplemodelview.loopIndices(st.times, a, b) }?.let { range -> return kept.filter { it in range }.ifEmpty { range.toList() } }
        val shown = kept.indexOfFirst { it >= st.timeIndex }.let { if (it < 0) kept.lastIndex else it }
        return kept.slice(loopWindowAnchored(kept.size, st.loopLength, shown, AppContainer.loopFromShown.value))
    }

    /** From the first to the last of [loopFramesFor], for the range bar. */
    fun loopWindowFor(st: UiState): IntRange = loopFramesFor(st).let { if (it.isEmpty()) IntRange.EMPTY else it.first()..it.last() }

    /** A running loop starts over (after the time step changed). */
    fun restartLoop() { if (_state.value.playing) { stopPlaying(); startPlaying() } }

    fun togglePlay() { if (_state.value.playing) stopPlaying() else startPlaying() }

    private fun stopPlaying() {
        playJob?.cancel()
        playJob = null
        update { it.copy(playing = false, prefetch = null) }
    }

    private fun startPlaying() {
        val s = store ?: return
        val st = _state.value
        val product = st.product ?: return
        if (st.times.size < 2) return
        if (st.settings.wifiOnlyLoop && AppContainer.isMetered()) {
            update { it.copy(notice = "Loops are set to download on Wi-Fi only. Connect to Wi-Fi or change this in Settings.") }
            return
        }
        playJob = viewModelScope.launch {
            update { it.copy(playing = true, prefetch = 0f) }
            val window = loopFramesFor(st)
            outlook.wantAll(window.map { st.times[it] })      // the outlook of every day the loop reaches, ready when the loop gets there
            try {
                // downloaded in order, a few at a time (politely), while the slideshow runs on the frames that have arrived (the HTTP cache then serves each pass)
                playWhileLoading(window, st.times.size, { _state.value.timeIndex },
                    fetch = { t -> repo.prefetchFrame(s, product, t, st.member); loadMemberUh(s, product, t, st.member); true },
                    onProgress = { p -> update { it.copy(prefetch = p) } },
                    show = { next -> update { it.copy(timeIndex = next) }; loadFrame() },
                    dwell = { 250L })
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(playing = false, prefetch = null, busy = false, error = e.message) }
            }
        }
    }

    /** The UI reports which part of the picture is on screen (after pinch-zoom / pan): a finer picture of it is drawn once the zoom settles. */
    fun setViewport(left: Float, top: Float, right: Float, bottom: Float) {
        map.setViewport(left, top, right, bottom)
        if (_state.value.detail?.covers(viewport) == false) update { it.copy(detail = null) }
        scheduleDetail()
    }


    /** After the zoom has rested a moment, only the cells on screen are drawn again, finer (contours, barbs and lines at the finer scale too), over the overview. */
    private fun scheduleDetail() {
        map.detail.cancel()
        val st = _state.value
        val product = st.product
        val data = values
        val v = view
        val (l, t, r, b) = viewport.toList()
        val window = if (product == null || data == null || st.globe || st.playing || data.size < product.grid.cells) null else detailWindow(v, l, t, r, b)
        val windOver = st.gpuFields.isNotEmpty() && WindProducts.planeLevel(product?.id ?: "") != null       // (the GPU draws the fields; the heights and barbs are laid out again for the zoom)
        if (st.gpuField != null && !windOver) { if (st.detail != null) update { it.copy(detail = null) }; return }      // (the GPU draws the zoomed picture itself)
        if (window == null) { if (st.detail != null) update { it.copy(detail = null) }; return }
        map.detail.schedule(250) {
            run {
                val valid = st.times.getOrNull(st.timeIndex)
                val settings = _state.value.settings
                val style = withAutoStops(product!!.style, data!!)
                fun show(layer: DetailLayer) { if (view === v && values === data && _state.value.product == product) update { it.copy(detail = layer) } }
                val field = if (windOver) createBitmap(1, 1) else withContext(Dispatchers.Default) {
                    renderer.render(product, style, data, st.members, window.view, dark, symbolWiden = window.widen, contours = settings.contours && !gpuContoursOn(), barbDensity = settings.barbDensity, part = RenderPart.Field)
                }
                val stages = DetailStages({ _state.value.detail }, ::show)
                if (!windOver) stages.stage(detailParts(window, 3.0, dark, field))
                val text = withContext(Dispatchers.Default) {
                    renderer.render(product, style, data, st.members, window.view, dark, extras = map.bitmapExtras(), symbolWiden = window.widen, alerts = outlines(window.view, null, outlookDraws(core, outlook, window.view, valid)), contours = settings.contours && !gpuContoursOn(), barbDensity = settings.barbDensity, counties = settings.counties, part = RenderPart.Over, borders = !gpu.linesOwned(), windBarbs = map.barbs == null && st.gpuParticles == null)
                }
                stages.stage(detailParts(window, 3.0, dark, field, listOf(text), !windOver))
                // the guidance lines last, as they take a fetch of their own
                val guide = overlayLines(valid, product.grid) ?: return@run show(detailParts(window, 3.0, dark, field, listOf(text), !windOver))
                val lines = withContext(Dispatchers.Default) {
                    renderer.render(product, style, data, st.members, window.view, dark, extras = map.bitmapExtras(), symbolWiden = window.widen, fieldLines = listOf(guide.lines), part = RenderPart.Over, borders = false)
                }
                show(detailParts(window, 3.0, dark, field, listOf(lines, text), !windOver))
            }
        }
    }

    /** The grid window an export covers, drawn at a resolution that suits its size (about 1800 px wide, at most 8 px per cell). */
    private fun resolveView(area: ShareArea): View = when (area) {
        ShareArea.Globe -> view   // (the globe is drawn by buildArea, not as a grid window)
        ShareArea.Whole -> if (view.step > 1) View.whole(view.grid) else view
        is ShareArea.Meso -> if (area.sector.name == "CONUS") View.whole(view.grid) else area.sector.view(core, view.grid)
        ShareArea.Screen -> {
            var (l, t, r, b) = viewport.toList()
            if (_state.value.compare && !MinimalUi.on) {
                // a compare is exported at the minimal interface's pane size, whichever interface is on: its panes are far taller than the default's cramped ones, so the same
                // width of the picture is taken with more height (about the same center), the way the minimal screen shows it
                val dm = getApplication<Application>().resources.displayMetrics
                val w = minOf(dm.widthPixels, dm.heightPixels).toFloat(); val h = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
                val wanted = w / (h * 0.43f)                                   // (a pane: the screen's width by about 0.43 of its height)
                val tall = (r - l) * view.cols / wanted / view.rows            // (the picture's cells are square: its aspect is columns to rows)
                if (tall > b - t) {
                    val mid = (t + b) / 2f
                    val half = minOf(tall, 1f) / 2f
                    val top = (mid - half).coerceIn(0f, 1f - 2 * half)
                    t = top; b = top + 2 * half
                }
            }
            val c0 = view.col0 + l * view.cols
            val c1 = view.col0 + r * view.cols
            val r0 = view.row0 + (1f - b) * view.rows      // image top is north
            val r1 = view.row0 + (1f - t) * view.rows
            val g = view.grid
            val col0 = floor(c0).toInt().coerceIn(0, g.columns - 2)
            val row0 = floor(r0).toInt().coerceIn(0, g.rows - 2)
            val cols = (kotlin.math.ceil(c1).toInt() - col0).coerceIn(2, g.columns - col0)
            val rows = (kotlin.math.ceil(r1).toInt() - row0).coerceIn(2, g.rows - row0)
            View("Screen area", col0, row0, cols, rows, (1800f / cols).toInt().coerceIn(1, if (g == Grid.REFS) 8 else 32), 1, g)
        }
    }

    private val exporter = Exporter(renderer, { map.gpu }, ::reportNotice, { videoDir(getApplication()) }) { exportDir(getApplication()) }

    /**
     * What an export of the forecast times [ts] is, taken from [st]: the extractor of each pane (the product's frame read from the store; in a compare the
     * other product at the time nearest it), the outlook drawn on it, the area's window. The globe is drawn here. [picture]: the shown time, from memory.
     */
    private suspend fun exportJob(area: ShareArea, ts: List<Int>, st: UiState, picture: Boolean): ExportJob? {
        val s = store ?: return null
        val product = st.product ?: return null
        val cycle = st.cycle ?: return null
        val settings = st.settings.forExport()
        val v0 = resolveView(area)
        val other0 = st.other?.takeIf { st.compare && area != ShareArea.Globe }
        // the lower pane's run (a run compare): its own store and its product of the same id, named with the run and hour like the screen's titles
        val runB = st.otherCycle?.takeIf { other0 != null && it != cycle }
        val sB = if (runB == null) s else (storeB?.takeIf { it.cycle == runB } ?: repo.open(runB).also { storeB = it })
        val other = if (runB == null) other0 else sB.products.firstOrNull { it.id == other0!!.id } ?: throw NoSecondPane("${other0!!.title} is not in the ${runB.label} run.")
        val timesB = other?.let { repo.validTimes(sB, it) } ?: emptyList()
        fun runTag(c: Cycle, valid: Long?) = " \u00B7 ${c.hour.toString().padStart(2, '0')}Z" + (valid?.let { " f${(it - c.epochSeconds) / 3600}" } ?: "")
        // the vorticity layer (drawn on the winds of the REFS grid) is on the exported picture too: it gets a color key
        fun extras(valid: Long?, drawn: Product, rotation: List<FieldLines> = emptyList()): suspend (View) -> RenderExtras = { v ->
            val vorticity = WindDraw.vorticity && drawn.grid == Grid.REFS && WindProducts.planeLevel(drawn.id) != null
            RenderExtras(alerts = outlookDraws(core, outlook, v, valid), fieldLines = listOfNotNull(overlayLines(valid, v.grid, st.overlay)?.lines) + rotation, keys = if (vorticity) listOf(ColorKey("Absolute vorticity", simplemodelview.GfsCatalog.colorStyle("absv"))) else emptyList())
        }
        val panes = buildList {
            val first = ExportPane(product.title + memberTag(st, st.member.takeIf { st.otherMember != null }) + (if (runB != null) runTag(cycle, st.times.getOrNull(ts.first()).takeIf { ts.size == 1 }) else "")) { i ->
                val t = ts[i]
                val data = if (picture) values ?: return@ExportPane null else repo.readFrame(s, product, t, st.member)
                outlook.ensure(st.times.getOrNull(t))
                PaneField(product.grid, data, product, withAutoStops(product.style, data), st.members, extras(st.times.getOrNull(t), product, uhLines(product.grid, loadMemberUh(s, product, t, st.member), "${cycle.label}|$t|${st.member}")))
            }
            add(first)
            if (other != null) add(ExportPane((if (st.diff) (if (product.id == other.id) "1 minus 2 \u00B7 " else product.title + " minus ") else "") + other.title + memberTag(st, st.otherMember) + (if (runB != null) runTag(runB, st.times.getOrNull(ts.first()).takeIf { ts.size == 1 }) else "")) { i ->
                val valid = st.times.getOrNull(ts[i]) ?: return@ExportPane null
                val idx = timesB.indices.minByOrNull { kotlin.math.abs(timesB[it] - valid) }?.takeIf { kotlin.math.abs(timesB[it] - valid) <= 1800 } ?: return@ExportPane null
                val memberB = st.otherMember ?: st.member
                val data = repo.readFrameTimed(sB, other, idx, memberB).values
                val rotation = if (st.diff) emptyList() else uhLines(other.grid, loadMemberUh(sB, other, idx, memberB), "${sB.cycle.label}|$idx|$memberB")
                val pb = PaneField(other.grid, data, other, withAutoStops(other.style, data), st.members, extras(valid, other, rotation))
                if (st.diff) differenceOf(first.field(i), pb) else pb
            })
        }
        val globe: (suspend (Int, Int) -> Pair<Bitmap, PaneField>)? = if (area == ShareArea.Globe && globeW > 0) { i, side ->
            val pf = panes[0].field(i) ?: throw IllegalStateException("no ${product.title} for this time")
            val valid = st.times.getOrNull(ts[i])
            val fr = GlobeGpuKit.exportFraming(st.cam, globeW, globeH, st.sector, side)       // tight on the page's region when it is in view, else the globe as turned now
            val cam = fr.cam; val w = fr.width; val h = fr.height
            val alerts = outlookDrawsOn(outlook, valid) { la, lo -> globeForward(cam, w, h, la, lo) }
            val guide = listOfNotNull(overlayLines(valid, null, st.overlay)?.lines)
            // the same renderer as the screen: the GPU draws the field, contours, barbs and borders; the picture is what goes under and over them
            val bitmap = globeKit.picture(product.grid, pf.values, pf.style, product, cam, w, h, st.settings.contours, settings.barbDensity, null) { f ->
                withContext(Dispatchers.Default) {
                    globeRenderer.render(
                        product.grid, pf.values, pf.style, st.members, cam, w, h, 1, dark = false, product = product, contours = st.settings.contours, barbDensity = settings.barbDensity,
                        alerts = alerts, counties = settings.counties, fieldLines = guide, gpuField = f.field, gpuContours = f.contours, gpuBarbs = f.barbs, gpuStates = true,
                    )
                }
            } ?: withContext(Dispatchers.Default) {
                globeRenderer.render(
                    product.grid, pf.values, pf.style, st.members, cam, w, h, 1, dark = false, product = product, contours = st.settings.contours, barbDensity = settings.barbDensity,
                    alerts = alerts, counties = settings.counties, fieldLines = guide,
                )
            }
            bitmap to pf
        } else null
        val digits = cycle.label.filter { it.isDigit() }
        val id = product.id.filter { it.isLetterOrDigit() || it == '_' }.take(40)
        val frames = ts.map { t ->
            ExportFrame({
                val at = st.times.getOrNull(t)
                // (a run compare: the lower pane's run and hour too, for this frame)
                val lead = at?.let { "  (f${((it - cycle.epochSeconds) / 3600).toString().padStart(2, '0')}" + (runB?.let { b -> " / f${((at - b.epochSeconds) / 3600).toString().padStart(2, '0')}" } ?: "") + ")" }.orEmpty()
                val now = System.currentTimeMillis() / 1000
                // a probability's period, and the overlay's: the picture says both
                val period = at?.let { a -> simplemodelview.RefsGuidance.of(product.id)?.span(a, now) }?.let { "For $it" }
                val over = at?.let { a -> st.overlay?.let { g -> "+ ${g.title}" } }
                simplemodelview.ExportCaption.header(listOf(simplemodelview.ExportCaption.SPC), "Run ${cycle.label}" + (runB?.let { " / ${it.label}" } ?: ""), "Valid ${at?.let { simplemodelview.formatStamp(it) } ?: st.validLabel}$lead", period, over)
            })
        }
        return ExportJob(
            frames, panes, { g -> if (g == product.grid) v0 else View.whole(g) }, Drawing(st.settings.contours, settings.counties, settings.barbDensity),
            { ext -> if (picture) "spc_refs_${id}_${digits}_f${st.timeIndex}.$ext" else "spc_refs_loop_${id}_$digits.$ext" }, globe = globe,
        )
    }

    /** Renders every forecast time of the current product / sector into an MP4 and returns the file. [onProgress] gets (done, total). Frames come from the HTTP cache when the loop has been played. */
    suspend fun buildLoopFile(area: ShareArea, size: VideoSize, onProgress: (Int, Int) -> Unit): File? {
        val st = _state.value
        val window = loopFramesFor(st)
        if (window.count() < 2) return null
        val job = exportJob(area, window, st, picture = false) ?: return null
        return exporter.loop(job, size, onProgress)
    }

    /** Writes the shareable picture (header, map(s), color key(s)) and returns the file, or null when there is nothing to share. */
    suspend fun buildShareFile(area: ShareArea = ShareArea.Whole, size: VideoSize? = null): File? {
        val st = _state.value
        val job = exportJob(area, listOf(st.timeIndex), st, picture = true) ?: return null
        return exporter.picture(job, size)
    }
}
