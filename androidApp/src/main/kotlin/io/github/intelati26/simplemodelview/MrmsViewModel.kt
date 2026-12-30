package io.github.intelati26.simplemodelview

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import simplemodelview.showsCurrentAlerts
import simplemodelview.GridField
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import simplemodelview.WinterRadar
import simplemodelview.AnalysisCatalog
import simplemodelview.Underlay
import simplemodelview.Contours
import simplemodelview.SurfacePick
import simplemodelview.BackupPlace
import simplemodelview.FrameTarget
import simplemodelview.Grid
import simplemodelview.RefsException
import simplemodelview.gridCoverBox
import simplemodelview.lambertCellMeters
import simplemodelview.GlobeCamera
import simplemodelview.MrmsCatalog
import simplemodelview.MrmsFile
import simplemodelview.MrmsFrame
import simplemodelview.MrmsProduct
import simplemodelview.MrmsWindow
import simplemodelview.Place
import simplemodelview.Product
import simplemodelview.Sector
import simplemodelview.SettingsBackup
import simplemodelview.Style
import simplemodelview.Units
import simplemodelview.styleIn
import simplemodelview.VideoSize
import simplemodelview.View
import simplemodelview.decodePlaces
import simplemodelview.formatClock
import simplemodelview.loopWindowEndingAt
import simplemodelview.loopWindowFromShown
import simplemodelview.AlertKind
import kotlinx.coroutines.flow.drop
import simplemodelview.AlertTypes
import simplemodelview.AlertShape
import simplemodelview.OverlayLayer
import simplemodelview.shapesAt
import simplemodelview.OverlayPresets
import simplemodelview.OverlaySpec
import simplemodelview.decodeOverlays
import simplemodelview.encodeOverlays
import simplemodelview.nearestFile
import simplemodelview.overlayName
import simplemodelview.overlayIsMarker
import simplemodelview.overlayMarkerColor
import simplemodelview.overlayMarkerScale
import simplemodelview.overlayIsSparse
import simplemodelview.overlayThresholdChoices
import simplemodelview.overlayToleranceSeconds
import simplemodelview.defaultOverlayThresholdIndex
import simplemodelview.shownValue
import simplemodelview.fixed
import simplemodelview.playWhileLoading
import simplemodelview.globeForward
import simplemodelview.globeInverse
import simplemodelview.isValidEmail
import simplemodelview.mrmsHasHalo
import simplemodelview.City
import simplemodelview.WindProducts
import simplemodelview.mrmsStep
import simplemodelview.placeLabel
import simplemodelview.readout
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt
import androidx.core.content.edit

/** A finer picture of the part of the map that is zoomed into, drawn over the whole-sector picture; the edges are fractions of that picture (top-down). */
class DetailLayer(val bitmap: Bitmap, val left: Float, val top: Float, val right: Float, val bottom: Float, val cellKilometers: Double,
    /** Further see-through parts of the same area, drawn over [bitmap] in this order, each made once. */
    val above: List<Bitmap> = emptyList(),
    /** A color under them all, which takes the overview away; null leaves it showing where they are empty. */
    val backing: Int? = null)

/**
 * Whether the finer drawing still covers all of the visible part [vp] (left, top, right, bottom). One that no longer does is dropped at once: left up, it shows as a
 * patch with its own symbol sizes beside the magnified overview, until the new one is ready.
 */
internal fun DetailLayer.covers(vp: FloatArray): Boolean = left <= vp[0] + 0.002f && top <= vp[1] + 0.002f && right >= vp[2] - 0.002f && bottom >= vp[3] - 0.002f

/**
 * What one pane of the compare shows: a scan product, or a rainfall total (a long-total product, or [since] for one from a chosen time). Panes are alike for the
 * compare whatever they hold: each is asked for its field at a time (see MrmsViewModel.fieldOf).
 */
data class PaneSpec(val product: MrmsProduct, val since: Long? = null) {
    val isTotal: Boolean get() = since != null || product.rainDays > 0
}

/** The MRMS page: a product, a sector (or the globe), the newest scans of that product and the one being shown. */
data class MrmsState(
    val busy: Boolean = true,
    val error: String? = null,
    val notice: String? = null,
    val missing: Set<Long> = emptySet(),         // analysis times found to have no file
    val product: MrmsProduct = MrmsCatalog.default,
    val sector: Sector = Sector.all[0],
    val files: List<MrmsFile> = emptyList(),
    val index: Int = 0,
    val map: Bitmap? = null,
    val globeFields: List<GpuField> = emptyList(),           // the globe's fields drawn by the GPU, the temperature fill (when on) under the radar, with the sphere under them
    val globeUnder: Bitmap? = null,
    val globeBarbs: List<GpuLayer> = emptyList(),
    val globeText: List<GpuTextLayer> = emptyList(),    // the names and station texts the GPU draws on the globe
    val globeBlank: Boolean = false,                    // the globe's picture has nothing on it (the GPU draws everything): the screen leaves it out
    val mapCam: simplemodelview.GlobeCamera? = null,       // the camera the globe's picture was drawn for

    val gpuText: List<GpuTextLayer> = emptyList(),    // the place names and station texts drawn by the GPU (chosen for what is on screen)
    val gpuOver: Boolean = false,                    // the GPU draws what goes over the picture (lines, plots, alerts, reports, names), with or without its field
    val gpuAlerts: List<GpuLayer> = emptyList(),      // the alert, outlook and storm-track outlines drawn by the GPU
    val gpuMarks: List<GpuLayer> = emptyList(),       // the station wind barbs drawn by the GPU
    val gpuField: GpuField? = null,       // the scan drawn by the GPU (then [map] holds only what goes over it)
    val gpuFields: List<GpuField> = emptyList(),   // all the fields the GPU draws, in order: under the radar, the radar, its overlays
    val gpuParticles: GpuParticles? = null,        // the surface analysis' wind as moving particles (Surface > Barbs: Moving)
    val detail: DetailLayer? = null,
    val style: Style? = null,
    val crosshair: Pair<Float, Float>? = null,   // fractions (0..1) of the picture
    val tapLatLon: Pair<Double, Double>? = null,
    val readout: String? = null,
    /** The SPC storm reports near the tapped point, newest first (shown as one line that opens). */
    val nearReports: List<simplemodelview.StormReport> = emptyList(),
    val playing: Boolean = false,
    val prefetch: Float? = null,                 // 0..1 while a loop is being downloaded
    val cellKilometers: Double? = null,          // resolution of the shown picture (after any decimation)
    val globe: Boolean = false,
    val cam: GlobeCamera = GlobeCamera(38.0, -97.0, 380.0),
    val focus: simplemodelview.MapFocus? = null,      // the part of the next map picture to zoom to (set on leaving the globe), cleared once applied
    val favorites: Set<String> = emptySet(),
    val places: List<Place> = emptyList(),
    val settings: Settings = Settings(),
    val contactPrompt: Boolean = false,
    val units: Units = Units(),
    val live: Boolean = false,                   // the page is on screen and checks for newer scans by itself
    val frames15: Boolean = false,                // a radar loop follows the analysis times (every 15 minutes, 6 hours) instead of every scan
    val loopLength: Int = 0,                     // how many of the newest scans Play and a loop video cover; 0 = all
    val loopTimes: Pair<Long, Long>? = null,     // the loop as a range of valid times chosen on the time bar (overrides the length / span below)
    val rotationChoice: String = OverlayPresets.DEFAULT_ROTATION,   // the product of the Rotation switch
    val hailChoice: String = OverlayPresets.DEFAULT_HAIL,   // the product of the Hail switch
    val overlays: List<OverlayLayer> = emptyList(),   // other products drawn over the first, in order (the last on top)
    val history: Pair<Long, Long>? = null,            // a span of the past (epoch seconds) in hourly frames, in place of the newest scans
    val historyNative: Boolean = false,               // ... or, from the time picker, the scans of the span at the product's own cadence
    val frameSource: String? = null,                  // what the shown analysis frame was read from ("RTMA-RU", "RTMA", "URMA")
    val loadStatus: String? = null,                   // what an analysis frame being loaded is doing ("Downloading TMP (5800 kB)...")
    val overlayFiles: Map<String, List<MrmsFile>> = emptyMap(),   // per overlay product directory: the files in the span of the radar frames
    val overlayStyles: List<Style> = emptyList(),     // as drawn (units, minimum, opacity), for the legend
    val overlayInfo: String? = null,                  // which overlay files are on the picture, or why one is missing
    val underTemp: Boolean = false,                   // a surface analysis field drawn under the radar (a translucent fill): [underFill] says which
    val underFill: String = Underlay.DEFAULT_FILL,    // the analysis field of that fill (an id of the analysis page's products)
    val underBarbs: String = "off",                   // barbs of the analysis over the picture: "off", "wind" or "gust"; or "moving": its wind as moving particles
    val underDew: Boolean = false,                    // surface dewpoint lines over the picture
    val underTLines: Boolean = false,                 // surface temperature lines over the picture
    val underRh: Boolean = false,                     // surface relative humidity lines (worked out from the temperature and dewpoint)
    val rotationMin: Double = 4.0,                    // the weakest shear the main picture draws (x10^-3 /s): the noise floor is 2, ordinary storm shear lies under 4
    val rotationEcho: Boolean = true,                 // rotation (the shear, the tracks of the last hour) shows only where the radar saw an echo
    val rotationVil: Boolean = false,                 // rotation shows only near a VIL swath (the stricter check, any track length)
    val winter: Boolean = false,                      // the reflectivity colored by MRMS' precipitation type (rain, snow, hail)
    val iceNote: String? = null,                      // winter mode: what the hatched ice is from, or why there is none
    val refsGuidance: simplemodelview.RefsGuidance? = null,   // REFS probability contours over the picture
    val underHeight: Boolean = false,                 // the 500 mb height (REFS, the hour nearest the analysis) as lines
    val underHeight850: Boolean = false,              // the 850 mb height, the same way
    val stations: Boolean = false,                    // METAR station plots over everything (aviationweather.gov)
    val stationDensity: Int = 2,                      // 1 as before, 2 and 3 closer up and down
    val station: StationDetail? = null,               // the station whose reports are open (from the read-out's button)
    val nearStation: simplemodelview.Metar? = null,  // the station plot under the last tap: the read-out offers its reports
    val activePane: Int = 0,                          // the compare pane the product controls change: 0 above, 1 below (a tap on a pane selects it)
    val compare: Boolean = false,                     // the previous product shown under this one (same area, same time), sharing zoom and crosshair
    val paneB: List<Bitmap>? = null,                  // the second product's own field and, over it, the shared lines (null: not ready or no scan near this time)
    val gpuB: GpuField? = null,                       // the second pane's field when the GPU draws it (paneB then holds only what goes over; the lines and names are the first pane's)
    val titleB: String? = null,
    val styleB: Style? = null,
    val other: PaneSpec? = null,                      // what was shown before this: the A/B button flips back to it, and the compare shows it under this one
    val rainSince: Long? = null,                      // the rainfall total from this time to now is shown instead of the radar (epoch seconds)
    val rainInfo: String? = null,                     // the span the total covers and its sources, or what is missing
    val alertKinds: Set<AlertKind> = emptySet(),      // which alert layers are on (none by default)
    val alertShapes: List<AlertShape> = emptyList(),  // everything read for those layers
    val alertsAsOf: Long? = null,                     // when they were read (epoch seconds)
    val alertNote: String? = null,                    // why a layer could not be read
    val alertsUnread: Set<AlertKind> = emptySet(),    // the kinds chosen that the archive did not give for the (past) frame shown
    val alertRegion: Sector? = null,                  // the region an opened alert or discussion lies in (for the dialog's zoom button)
    val alertHits: List<AlertShape> = emptyList(),    // the outlines under the tapped point
    val alertImage: android.graphics.Bitmap? = null,   // the graphic of the discussion being read
    val alertDetail: Pair<String, String?>? = null,   // title and text of the alert being read (text null: loading)
) {
    /** Any surface line layer (dewpoint, temperature, humidity) is on. */
    val underLines: Boolean get() = underDew || underTLines || underRh || underHeight || underHeight850
    /** Any surface layer at all is on: the fill or a line. */
    val underAny: Boolean get() = underTemp || underLines || underBarbs != "off"
    val overlayName: String get() = overlayName(overlays)
    val file: MrmsFile? get() = files.getOrNull(index)
}

/** The state without the layers the GPU draws of the last flat picture. */
private fun MrmsState.withoutGpu() = copy(gpuField = null, gpuFields = emptyList(), gpuParticles = null, gpuOver = false, gpuAlerts = emptyList(), gpuText = emptyList(), gpuMarks = emptyList())

/** The cells a playing loop's winds are kept on, in meters: closer than the barbs of any but the closest view. */
private const val LOOP_WIND_CELL = 7500.0

/** What the winds of a loop may hold together: about 24 analyses (6 hours of them), half as many with the gust. */
private const val LOOP_WIND_BYTES = 40_000_000

/** How long a layer may take before the picture so far is shown while it loads (see MrmsViewModel.showCurrent). */
private const val STAGE_WAIT_MS = 120L

/** A tapped station: its report, then its last day of reports and its 5-minute wind as they arrive. */
data class StationDetail(val metar: simplemodelview.Metar, val history: List<simplemodelview.Metar>?, val fiveMinute: List<simplemodelview.FiveMinute>?, val error: String?)

/** The most cells of one field kept around the zoomed-in redraw: 4 bytes each, 10 MB. Twice this is kept over all fields. */
/** Whether the frame shown is one of now, with the warnings and discussions in force; any other has those of its own time. */
internal val MrmsState.atNow: Boolean get() = file?.let { showsCurrentAlerts(index == files.lastIndex, history != null, it.validTime, System.currentTimeMillis() / 1000) } ?: true

/** How far from a tap a lightning strike still counts (the crosses on the map are about this wide). */
private const val STRIKE_REACH_KM = 8.0

private const val AROUND_CELLS = 2_500_000

private const val NO_STATIONS = "no station reports near this time"

/** How long the map must rest before the zoomed-in redraw begins. */
private const val DETAIL_WAIT_MS = 80L

private const val PEAK_WAIT_MS = 900L
private const val PEAK_FLOOR_DBZ = 5.0
/** How much stronger a peak off the screen must be to be worth a mark of its own (one step of the bar, so the two numbers never run together as "52–55"). */
private const val PEAK_MARGIN_DBZ = 5f

/** One thread of the lowest priority, for work nobody waits for (the radar's peak): it gives way to everything else. */
internal object LeastUrgent {
    val dispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { job ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST); job.run() }, "least-urgent").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}

/** The 850 mb height lines: brown, apart from the 500 mb ones. */
private const val HEIGHT850_COLOR = 0x8D5A2B

class MrmsViewModel(app: Application) : AndroidViewModel(app) {
    private val core = AppContainer.core
    private val handoff = GlobeHandoff(core)
    private val prefs = AppContainer.prefs
    private val repo = AppContainer.mrms
    private val rainDays = AppContainer.rainDays
    private val alertsRepo = AppContainer.alerts
    private val outlook = AppContainer.outlook
    private val renderer = MapRenderer(core, AppContainer.lines)
    private val globeRenderer = GlobeRenderer(core, AppContainer.lines)
    private val globeKit = GlobeGpuKit(core, globeRenderer, { gpu }, fieldsKept = 12)       // (the wide and the sharp set, up to six fields each)

    /** The borders the GPU draws on the globe (its field and the sphere under it come with the frame). */
    fun globeGpuLines(st: MrmsState): List<GpuLayer> = if (st.globe && GLOBE_ON_GPU) globeKit.borders(globeW, globeH, st.cam.radius, dark, st.settings.counties, roads = false) else emptyList()

    /** The MRMS globe on the GPU (it closed the app at the first touch until the sphere picture stopped being recycled while drawn). */
    private val GLOBE_ON_GPU = true

    /** How many overlay fields the radar globe draws on the GPU. */
    private val GPU_OVERLAYS = 4

    private var dark = false
    private var frameJob: Job? = null
    /** The [load] that has not listed its scans yet (null once it has, or has given up): a redraw must not cancel it, or nothing ever lists them. */
    private var listJob: Job? = null
    private var preloadJob: Job? = null
    private var mapRegion: String? = null           // the region the picture on screen (or the bare map standing in) is of
    private var shownIndex = 0                      // the frame shown before this one: preloading goes the way of travel
    private var forward = true
    private var playJob: Job? = null
    private var shown: Pair<Product, FloatArray>? = null     // what the picture shows, for the read-out
    private var shownGrid: Grid? = null                      // the grid of what the (flat or globe) picture shows
    private var view: View? = null
    /** The map: what is on screen, the finer redraw, and what the GPU draws (shared by every model page). */
    private val map = MapViewport(core, renderer, viewModelScope)
    private val gpu: GpuMapEngine get() = map.gpu
    private val viewport: FloatArray get() = map.viewport

    /** The scan as a GPU field (preference "gpu_lines_test" = 4), for a plain picture the GPU can draw as the core would: banded or blended colors, no halo, no contours or barbs of the field's own. */
    private fun gpuFieldFor(synthetic: Product, values: FloatArray, v: View, product: MrmsProduct): GpuField? {
        if (_state.value.globe) return null
        if (WindProducts.planeLevel(synthetic.id) != null) return null
        if (_state.value.settings.contours && Contours.specFor(synthetic.id, synthetic.style.units) != null && !map.contoursOwned()) return null      // (the field's own contour lines go to the GPU too; without it the bitmap draws them with the field)
        return gpu.fieldOn(synthetic.style, values, v.grid, v, null, if (mrmsHasHalo(product)) 1 else 0, false)
    }

    private var textJob: Job? = null

    /**
     * The place names for the GPU map, chosen as wX does: the list is in population order, names show only when the screen is under about 800 km across (wX: zoom 0.5),
     * and the first places of the list that are on screen (a little more than on screen, so a drag has them ready) get a name unless it would land on a name already
     * chosen or on a station plot. A bigger place always wins; zooming in lets smaller ones in as the bigger ones leave the screen.
     */
    private fun scheduleText() {
        textJob?.cancel()
        val st = _state.value
        val v = view
        if (!st.gpuOver || v == null) { if (st.gpuText.isNotEmpty() || st.gpuMarks.isNotEmpty()) update { it.copy(gpuText = emptyList(), gpuMarks = emptyList()) }; return }
        val vp = viewport.copyOf()
        val dark = dark
        val reports = if (st.stations) lastReports else emptyList()
        val wantCities = AppContainer.extras.state.value.cities
        val storm = lastStorm
        textJob = viewModelScope.launch {
            delay(60)
            val (texts, marks, tap, cityLayer, repMarks, repTexts) = withContext(Dispatchers.Default) {
                val pl = if (reports.isNotEmpty()) gpu.plots(reports, v, vp, st.units.celsius, st.stationDensity, dark) else null
                val c = if (wantCities) gpu.cities(v, vp, dark, pl?.tapPlots ?: emptyList()) else null
                val rp = if (storm.isNotEmpty()) gpu.reports(storm, v, vp, dark) else (emptyList<GpuLayer>() to emptyList())
                Quad(pl?.texts ?: emptyList(), pl?.marks ?: emptyList(), pl?.tapPlots ?: emptyList(), c, rp.first, rp.second)
            }
            if (view === v && _state.value.gpuOver) {
                shownPlots = tap
                update { it.copy(gpuText = repTexts + texts + listOfNotNull(cityLayer) + map.text(v), gpuMarks = repMarks + marks) }
            }
        }
    }

    private class Quad(val a: List<GpuTextLayer>, val b: List<GpuLayer>, val c: List<StationPlot>, val d: GpuTextLayer?, val e: List<GpuLayer>, val f: List<GpuTextLayer>) { operator fun component5() = e; operator fun component6() = f; operator fun component1() = a; operator fun component2() = b; operator fun component3() = c; operator fun component4() = d }

    private var lastReports: List<simplemodelview.Metar> = emptyList()
    private var lastStorm: List<simplemodelview.StormReport> = emptyList()

    /** The GPU could not draw (no surface, a driver that fails): the page goes back to the bitmap, field and lines in it, for good. */
    fun gpuFailed() {
        if (gpu.off) return
        map.fail()
        update { it.copy(gpuField = null, gpuFields = emptyList(), gpuParticles = null, gpuOver = false, gpuAlerts = emptyList(), gpuText = emptyList(), gpuMarks = emptyList()) }
        if (shown != null) showFrame()
    }

    /**
     * The line layers for the GPU map (first slice, behind the "gpu_lines_test" preference: 1 as the lines look, 2 in magenta to compare with the bitmap lines). The
     * same layers, colors and weights as [MapLines.draw]; which show is decided by the zoom (counties under about 1500 km across, highways under [ROADS_MAX_KM]).
     * Null when off.
     */
    fun gpuLayers(): List<GpuLayer>? = if (_state.value.globe) null else map.layers(view, dark, _state.value.settings.counties, roads = AppContainer.extras.state.value.roads)
    private val globe = GlobeDriver(viewModelScope, { renderGlobeNow(it) }, { turn -> update { it.copy(cam = turn(it.cam)) } }, { GlobeDomains.of(core, shownGrid) }, { _state.value.globeFields.isNotEmpty() }, onRest = { scheduleGlobeDetail(rested = true) })
    private val globeW get() = globe.w
    private val globeH get() = globe.h
    private var lastLoad = 0L

    // decoded windows, newest use last; the budget keeps a loop from filling the heap (4 bytes per cell)
    private val decoded = LinkedHashMap<String, MrmsFrame>(16, 0.75f, true)
    // at most a quarter of the heap the app is allowed (4 bytes a cell), and never more than 20 million cells
    private val cellBudget = minOf(20_000_000L, Runtime.getRuntime().maxMemory() / 16)

    // the zoomed-in redraw's cells, as read from the files (not yet put on a picture's grid): a screen's width and height more on every side than was asked for, so
    // that a pan or a further zoom within it is cut from memory instead of unpacking the whole file again
    private class Around(val box: DoubleArray, val window: MrmsWindow)
    private val around = LinkedHashMap<String, Around>(8, 0.75f, true)

    // (the Analysis page's choices come first, so the initial state below reads them)
    private val analysisChoicesTaken = takeAnalysisChoices(prefs)

    private val _state = MutableStateFlow(
        MrmsState(
            product = withSavedLevel(MrmsCatalog.byId(prefs.getString("mrms_product", null)) ?: MrmsCatalog.default),
            sector = Sector.all.firstOrNull { it.name == prefs.getString("mrms_sector", null) } ?: Sector.all[0],
            globe = AppContainer.alphaGlobe,
            favorites = prefs.getStringSet("favorites", emptySet()).orEmpty(),
            rotationChoice = prefs.getString("overlay_rotation", null)?.takeIf { it in OverlayPresets.rotationChoices } ?: OverlayPresets.DEFAULT_ROTATION,
            hailChoice = prefs.getString("overlay_hail", null)?.takeIf { it in OverlayPresets.hailChoices } ?: OverlayPresets.DEFAULT_HAIL,
            places = decodePlaces(prefs.getString("places", "").orEmpty()),
            settings = readSettings(),
            units = readUnits(),
            loopLength = prefs.getInt("mrms_loop_frames", 0),
            frames15 = prefs.getBoolean("mrms_frames_15m", false),
            underTemp = prefs.getBoolean("mrms_under_t", false),
            underFill = AnalysisCatalog.byId(prefs.getString("mrms_under_field", null))?.id ?: Underlay.DEFAULT_FILL,
            underBarbs = prefs.getString("mrms_under_barbs", null)?.takeIf { v -> Underlay.BARBS.any { it.first == v } } ?: "off",
            underDew = prefs.getBoolean("mrms_under_td", false),
            underTLines = prefs.getBoolean("mrms_under_tl", false),
            underRh = prefs.getBoolean("mrms_under_rh", false),
            underHeight = prefs.getBoolean("mrms_under_z500", false),
            underHeight850 = prefs.getBoolean("mrms_under_z850", false),
            refsGuidance = simplemodelview.RefsGuidance.of(prefs.getString("mrms_refs", null)),
            rotationEcho = prefs.getBoolean("mrms_rot_echo", true),
            rotationVil = prefs.getBoolean("mrms_rot_vil", false),
            winter = prefs.getBoolean("mrms_winter", false),
            rotationMin = prefs.getFloat("mrms_rot_min", 4f).toDouble(),
            stations = prefs.getBoolean("mrms_stations", false),
            stationDensity = prefs.getInt("mrms_station_density", 2).coerceIn(1, 3),
        )
    )
    val state: StateFlow<MrmsState> = _state

    // the saved places are one list for every page: this page's copy follows it
    // memory is short (the system says so): the decoded windows and the surface fields are let go; they are read again when the page needs them
    private val trim: () -> Unit = { synchronized(underValues) { underValues.clear() }; synchronized(underWinds) { underWinds.clear() }; synchronized(loopWinds) { loopWinds.clear() }; decoded.clear(); around.clear() }
    init { MemoryTrim.callbacks += trim }
    override fun onCleared() { MemoryTrim.callbacks -= trim; super.onCleared() }

    init { viewModelScope.launch { AppContainer.places.places.collect { p -> update { it.copy(places = p) } } } }

    private val compareMemory = CompareMemory("mrms_compare")     // a product id (its height is kept with the product; a total from a chosen time is not kept)
    init { compareMemory.follow(viewModelScope, _state) { s -> s.other?.takeIf { s.compare && it.since == null }?.product?.id } }

    private fun rememberedPane(): PaneSpec? = MrmsCatalog.byId(compareMemory.saved)?.let { PaneSpec(withSavedLevel(it)) }

    private inline fun update(f: (MrmsState) -> MrmsState) { _state.value = f(_state.value) }

    private fun withSavedLevel(product: MrmsProduct) =
        if (product.levels.isEmpty()) product else product.copy(level = prefs.getInt("mrms_level_${product.id}", product.level).coerceIn(0, product.levels.size - 1))

    init { rememberedPane()?.takeIf { it.product.id != _state.value.product.id }?.let { last -> update { it.copy(other = last) } } }

    private fun readSettings() = PageSettings.read(prefs)

    private fun readUnits() = PageSettings.readUnits(prefs)

    private fun styleOf(product: MrmsProduct) = product.styleIn(_state.value.units)

    /** The style of the main picture: the product's own, and for rotation nothing below the chosen minimum (an overlay has its own minimum: see [styleForLayer]). */
    private fun winterOn(product: MrmsProduct) = _state.value.winter && WinterRadar.applies(product)

    private fun baseStyle(product: MrmsProduct) = if (winterOn(product)) WinterRadar.style else styleOf(product).let { if (product.group == MrmsCatalog.ROTATION) it.copy(hideBelow = maxOf(it.hideBelow, _state.value.rotationMin)) else it }

    /** Switches rain / hail (in or mm), temperature (F or C) and height (kft or km) units; the picture is redrawn from the cached data. */
    fun setUnits(units: Units) {
        PageSettings.saveUnits(prefs, units)
        update { it.copy(units = units) }
        if (shown != null) showFrame()
    }

    private val wifiOnlyLoop get() = prefs.getBoolean("wifi_only", false)

    init {
        update { it.copy(overlays = layersFrom(decodeOverlays(prefs.getString("mrms_overlays", null))), alertKinds = savedAlertKinds()) }
        // a change of the warning types shown draws the picture again (the first value is the one read above)
        viewModelScope.launch { AppContainer.hiddenWarnings.drop(1).collect { if (AlertKind.Warning in _state.value.alertKinds && shown != null) showFrame() } }
        load(); promptForContact()
        // a newly read (or changed) SPC outlook is drawn at once
        viewModelScope.launch { overlayChanges().collect { if (shown != null && !_state.value.playing) { if (_state.value.globe) requestGlobe(coarse = false) else showFrame() } } }
        if (_state.value.alertKinds.isNotEmpty()) viewModelScope.launch { refreshAlerts(force = true); showFrameIfNewest() }
    }

    // ---- the peak of the radar on screen, and a stronger one elsewhere: the page's least urgent work
    /** The radar's highest dBZ on screen and elsewhere, and the lowest and highest of the surface fill on screen (in its bar's unit), with the [peakKey] of the picture they are of (another picture's are not to be shown). */
    class Peaks(val key: String, val radar: simplemodelview.FieldPeak?, val fill: List<Float>)
    private val _peak = MutableStateFlow<Peaks?>(null)
    val peak: StateFlow<Peaks?> = _peak
    fun peakKey(s: MrmsState) = "${s.file?.key}|${s.product.id}|${s.product.level}|${s.globe}|${s.sector.name}|${s.underFill.takeIf { s.underTemp }}|${s.units.celsius}"
    private val viewMoved = MutableStateFlow(0)
    private var blockPeaks: Pair<java.lang.ref.WeakReference<FloatArray>, simplemodelview.BlockPeaks>? = null       // of the picture shown: a pan only asks which blocks are in view

    /** The surface fill shown and its grid; and its highest and lowest (as the highest of the negated values) by block. */
    private var shownFill: Pair<Grid, UnderFill>? = null
    private var fillBlocks: Triple<java.lang.ref.WeakReference<FloatArray>, simplemodelview.BlockPeaks, simplemodelview.BlockPeaks>? = null

    private data class PeakAsk(val key: String, val cam: Any?, val ready: Boolean, val moved: Int)
    init {
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(_state, viewMoved) { s, moved ->
                PeakAsk(peakKey(s), if (s.globe) s.cam else null, !s.busy && !s.playing && s.rainSince == null && (s.style?.units == "dBZ" || s.underTemp) && s.file != null, moved)
            }.distinctUntilChanged().collectLatest { ask ->
                if (!ask.ready) return@collectLatest
                delay(PEAK_WAIT_MS)          // (a pan, a zoom or the next frame starts the wait again)
                val (product, values) = shown ?: return@collectLatest
                val grid = shownGrid ?: return@collectLatest
                if (values.size < grid.columns * grid.rows) return@collectLatest
                val s = _state.value
                val vp = viewport.copyOf(); val w = globeW; val h = globeH; val v = view
                val fill = shownFill?.takeIf { s.underTemp }
                val fillRect = if (fill != null && !s.globe && v != null) rectOn(fill.first, v) else null
                fun onGlobe(g: Grid, c: Double, r: Double) = core.gridToLatLon(g, c, r).let { globeForward(s.cam, w, h, it[0], it[1]) }?.let { it[0] >= 0 && it[0] <= w && it[1] >= 0 && it[1] <= h } == true
                fun inView(x: Double, y: Double) = x in vp[0].toDouble()..vp[2].toDouble() && y in vp[1].toDouble()..vp[3].toDouble()
                try {
                    _peak.value = withContext(LeastUrgent.dispatcher) {
                        val job = coroutineContext
                        val radar = if (s.style?.units != "dBZ") null else {
                            val blocks = blockPeaks?.takeIf { it.first.get() === values }?.second
                                ?: simplemodelview.BlockPeaks(values, grid.columns, grid.rows, WinterRadar::plain) { job.ensureActive() }.also { blockPeaks = java.lang.ref.WeakReference(values) to it }
                            blocks.peak(maxOf(product.style.hideBelow ?: PEAK_FLOOR_DBZ, PEAK_FLOOR_DBZ).toFloat(), PEAK_MARGIN_DBZ) { c, r ->
                                if (s.globe) onGlobe(grid, c, r) else inView((c + 0.5) / grid.columns, (grid.rows - 0.5 - r) / grid.rows)
                            }
                        }
                        val range = if (fill == null || (fillRect == null && !s.globe)) emptyList() else {
                            val (g, f) = fill
                            val (_, high, low) = fillBlocks?.takeIf { it.first.get() === f.values }
                                ?: Triple(java.lang.ref.WeakReference(f.values), simplemodelview.BlockPeaks(f.values, g.columns, g.rows) { job.ensureActive() }, simplemodelview.BlockPeaks(f.values, g.columns, g.rows, { -it }) { job.ensureActive() }).also { fillBlocks = it }
                            val visible = { c: Double, r: Double ->
                                if (s.globe) onGlobe(g, c, r)
                                else inView((fillRect!!.left + (c + 0.5) / g.columns * fillRect.width()) / v!!.pixelWidth, (fillRect.top + (g.rows - 0.5 - r) / g.rows * fillRect.height()) / v.pixelHeight)
                            }
                            fun inUnit(x: Float) = if (f.celsius && !s.units.celsius) x * 9f / 5f + 32f else x
                            listOfNotNull(low.peak(-Float.MAX_VALUE, Float.POSITIVE_INFINITY, visible)?.here?.let { inUnit(-it) }, high.peak(-Float.MAX_VALUE, Float.POSITIVE_INFINITY, visible)?.here?.let { inUnit(it) })
                        }
                        Peaks(ask.key, radar, range)
                    }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
        }
    }

    /** The SPC page may have changed favorites, places or settings while this page was away. */
    fun reloadFromPrefs() {
        update { it.copy(favorites = prefs.getStringSet("favorites", emptySet()).orEmpty(), places = decodePlaces(prefs.getString("places", "").orEmpty())) }
        setSettings(readSettings())
        readUnits().let { if (it != _state.value.units) setUnits(it) }
        prefs.getBoolean("mrms_frames_15m", false).let { if (it != _state.value.frames15) setFrames15(it) }
    }

    /** Whether the newest scans on show are the quarter-hour ones. */
    private fun spacedNow(st: MrmsState = _state.value) = st.frames15 && st.history == null && simplemodelview.canSpaceFrames(st.product)

    /** The newest files of [product]: every scan, or with the loop following the analysis times one a quarter hour over a longer span. */
    private suspend fun newestScans(product: MrmsProduct, now: Long): List<MrmsFile> =
        if (_state.value.frames15 && simplemodelview.canSpaceFrames(product)) repo.listSpaced(product, now) else repo.listFiles(product, now)

    /** The header's frame spacing: every radar scan, or the analysis times. The time on show is kept. */
    fun setFrames15(on: Boolean) {
        if (on == _state.value.frames15) return
        prefs.edit { putBoolean("mrms_frames_15m", on) }
        stopPlaying()
        otherFiles.clear()
        synchronized(gateListings) { gateListings.clear() }
        val shown = _state.value.file?.validTime
        update { it.copy(frames15 = on, loopTimes = null) }
        if (_state.value.history == null) { keepTime = shown; load() }
    }

    private var keepTime: Long? = null
    private var pickTime: Long? = null          // the time chosen on the time picker: the scan nearest it is the one shown when the frames are in

    /**
     * The view of the radar widget: the composite reflectivity of the scan at [valid] on [sector], over the surface temperature with the 500 mb height lines, as its
     * picture shows it. The overlays chosen on the page stay on.
     */
    fun showWidgetView(sector: Sector, valid: Long) {
        val composite = MrmsCatalog.byId("MergedReflectivityQCComposite_00.50") ?: return
        stopPlaying()
        prefs.edit { putString("mrms_product", composite.id).putString("mrms_sector", sector.name)
            .putBoolean("mrms_under_t", true).putString("mrms_under_field", Underlay.DEFAULT_FILL).putBoolean("mrms_under_z500", true)
            .putBoolean("mrms_under_td", false).putBoolean("mrms_under_tl", false).putBoolean("mrms_under_rh", false) }
        update {
            it.copy(
                product = composite, sector = sector, globe = false, history = null, rainSince = null, rainInfo = null, compare = false, paneB = null, files = emptyList(), index = 0,
                underTemp = true, underFill = Underlay.DEFAULT_FILL, underHeight = true, underDew = false, underTLines = false, underRh = false,
                crosshair = null, readout = null, tapLatLon = null,
            )
        }
        keepTime = valid
        load()
    }

    /** (Re)reads the list of newest files and shows the latest one. */
    fun load() {
        stopPlaying()
        if (_state.value.product.rainDays > 0) { showFrame(); return }      // (a long total has no files of its own to list)
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            listJob = coroutineContext[Job]
            update { it.copy(busy = true, error = null) }
            placeholder()
            var failure: Exception? = null
            for (attempt in 0..3) {       // a network that is not ready yet fixes itself: retry a few times
                try {
                    val past = _state.value.history
                    val now = System.currentTimeMillis() / 1000
                    val files = if (past == null) newestScans(_state.value.product, now)
                        else if (_state.value.historyNative) repo.listWindow(_state.value.product, past.first, past.second, now)
                        else repo.listHistory(_state.value.product, past.first, past.second, now)
                    if (files.isEmpty()) throw IllegalStateException(if (past != null) "No ${_state.value.product.title} files in that span." else "No recent ${_state.value.product.title} files on the MRMS server.")
                    lastLoad = System.currentTimeMillis()
                    // another product picked while looking at a scan: the one nearest that time (the newest when none is close)
                    // (a time before the newest listing, an old widget picture: that scan itself is looked up and put in front)
                    val wanted = keepTime
                    val early = if (wanted != null && past == null && files.first().validTime - wanted > 600) repo.fileNear(_state.value.product, wanted, 600) else null
                    if (early != null && files.first().validTime - early.validTime > 3 * 3600L) {
                        // (hours or years before the newest scans: a loop over both would make no sense, so the scans around it are read, as for a time picked)
                        setHistory(windowAround(_state.value.product, early.validTime, now), native = true, at = early.validTime)
                        return@launch
                    }
                    val listed = listOfNotNull(early) + files
                    val tolerance = maxOf(600L, _state.value.product.cadenceMinutes * 60L)
                    val near = wanted?.let { t -> listed.indices.minByOrNull { kotlin.math.abs(listed[it].validTime - t) }?.takeIf { kotlin.math.abs(listed[it].validTime - t) <= tolerance } }
                    keepTime = null
                    val picked = pickTime
                    pickTime = null
                    val pickedIndex = picked?.let { t -> listed.indices.minByOrNull { kotlin.math.abs(listed[it].validTime - t) } }
                    update { it.copy(files = listed, index = pickedIndex ?: near ?: (listed.size - 1)) }
                    listedOf = _state.value.product.directory
                    listJob = null
                    refreshOverlayFiles()
                    showCurrent()
                    preload()
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                    if (attempt < 3) delay(2000L shl attempt)
                }
            }
            listJob = null
            // the scans still listed are another product's: left there, the next redraw would show one of them under this product's name
            if (listedOf != _state.value.product.directory) update { it.copy(files = emptyList(), index = 0) }
            failed(failure?.message ?: "Something went wrong")
        }
    }

    /** The product directory the listed scans are of. */
    private var listedOf: String? = null

    /** Says what went wrong. A picture of something else than what is chosen now goes with it: no try after this may start from it. */
    private fun failed(message: String?) {
        val st = _state.value
        if (st.rainSince != null || shown?.first?.id != st.product.directory) {
            shown = null; secondShown = null; shownOverlays = emptyList(); shownPlots = emptyList()
            map.detail.cancel()
            update { it.withoutGpu().copy(map = null, paneB = null, gpuB = null, titleB = null, styleB = null, detail = null, globeFields = emptyList(), globeText = emptyList(), globeBarbs = emptyList(), crosshair = null, readout = null, tapLatLon = null) }
        }
        update { it.copy(busy = false, error = message ?: "Something went wrong") }
    }

    private var resumeJob: Job? = null
    private var leftAt = 0L      // when the page was last left (0: it has not been)

    /**
     * Coming back to the page (the app restored, or another page left): look for newer scans and alerts at once, not at the next tick of [setLive]. After half a
     * minute or more away the loop stops and the newest scan is shown, as a live radar is expected to (a picked date's history stays as it was); a shorter
     * absence (a share sheet, a glance elsewhere) keeps the loop and the frame. A page left on an error loads again; a check that fails (the network not back yet)
     * is tried once more.
     */
    fun resume() {
        resumeJob?.cancel()
        val away = leftAt > 0 && System.currentTimeMillis() - leftAt >= 30_000
        leftAt = 0
        val st = _state.value
        if (away && st.history == null) {
            stopPlaying()
            if (st.files.isNotEmpty() && st.index != st.files.lastIndex) { update { it.copy(index = st.files.lastIndex) }; showFrame() }
        }
        resumeJob = viewModelScope.launch {
            if (_state.value.error != null) { load(); return@launch }
            if (System.currentTimeMillis() - lastLoad < 30_000) return@launch      // (just read)
            for (attempt in 0..1) {
                var waited = 0
                while (_state.value.busy && waited++ < 40) delay(500)      // (the frame left behind is being drawn again)
                if (checkForNewer()) break
                delay(5_000)
            }
            if (_state.value.alertKinds.isNotEmpty()) { refreshAlerts(force = false); showFrameIfNewest() }
        }
    }

    /** One look at the server: if a newer scan exists, add it (and follow it when the newest was on screen). Never shows an error; false when the server could not be read. */
    private suspend fun checkForNewer(): Boolean {
        val st = _state.value
        if (st.playing || st.busy || st.error != null || st.files.isEmpty() || st.rainSince != null || st.history != null) return true
        try {
            val files = newestScans(st.product, System.currentTimeMillis() / 1000)
            lastLoad = System.currentTimeMillis()
            val now = _state.value
            if (files.isEmpty() || files.last().key == st.files.last().key) return true
            // the page went on to something else while the server answered (another product or height, a picked time, a loop): the list is not for it
            if (now.files !== st.files || now.product.directory != st.product.directory || now.frames15 != st.frames15 || now.playing || now.rainSince != null || now.history != null) return true
            val atNewest = now.index == now.files.size - 1
            val keep = now.file?.key
            // an older scan being looked at that the new listing no longer reaches stays in front
            val older = now.file?.takeIf { !atNewest && it.validTime < files.first().validTime }
            val listed = listOfNotNull(older) + files
            update { it.copy(files = listed, index = if (atNewest) listed.size - 1 else listed.indexOfFirst { f -> f.key == keep }.coerceAtLeast(0)) }
            refreshOverlayFiles()
            if (atNewest) showFrame()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return false }      // (a failed check is not an error to show)
        return true
    }

    private var liveJob: Job? = null

    /**
     * While the page is on screen, look for newer scans by itself: about every half cadence, at least once a minute and at most every five
     * (a 2-minute product is checked each minute, an hourly one every five), so a viewer left open follows the radar.
     */
    fun setLive(on: Boolean) {
        liveJob?.cancel()
        liveJob = null
        update { it.copy(live = on) }
        if (!on) { resumeJob?.cancel(); leftAt = System.currentTimeMillis(); return }
        liveJob = viewModelScope.launch {
            while (true) {
                delay((_state.value.product.cadenceMinutes * 30L).coerceIn(60L, 300L) * 1000)
                // (a page left on an error, a connection lost for a moment, comes back by itself)
                if (_state.value.error != null && _state.value.history == null) {
                    if (System.currentTimeMillis() / 1000 - (keepTime ?: 0L) > 600) keepTime = null      // (to the newest scan, not to the time of the one before a long gap)
                    load()
                } else checkForNewer()
                AppContainer.lightning.refreshIfStale()
                AppContainer.probSevere.refreshIfStale()
                if (_state.value.alertKinds.isNotEmpty()) { refreshAlerts(force = false); showFrameIfNewest() }
            }
        }
    }

    /** Shows the previous product under this one (or back to one picture). */
    /** The pane the next product picked goes into (the picker's 1 / 2): the second one starts the compare when it is off. */
    fun usePane(i: Int) {
        if (AppMode.simple || i != 1 || _state.value.compare) { selectPane(i); return }
        update { it.copy(compare = true, activePane = 1, other = it.other ?: specOf(it), paneB = null, titleB = null, styleB = null) }
    }

    fun setCompare(on: Boolean) {
        if (_state.value.compare == on) return
        val last = if (on) rememberedPane()?.takeIf { it != specOf(_state.value) } else null      // the second pane as it was last
        // (a first compare, with no second product yet, starts with the same one in the lower pane, to be changed there)
        update { it.copy(compare = on, paneB = null, titleB = null, styleB = null, activePane = 0, notice = null, other = last ?: it.other ?: if (on) specOf(it) else null) }
        if (on && _state.value.globe) { showMapHere(); return }      // the globe has no compare: on to the flat map of the region it is looking at
        if (on) showFrame()
    }

    private val otherFiles = HashMap<String, Pair<Long, List<MrmsFile>>>()

    /** One pane's field: what [spec] is at [validTime] on the sector's grid (a scan: the one nearest within [tolerance]; a total: the sum from its start to now). Null: nothing near. */
    private class SpecField(val values: FloatArray, val grid: Grid, val product: Product, val halo: Boolean, val note: String = "")

    private suspend fun fieldOf(spec: PaneSpec, validTime: Long, tolerance: Long, sector: Sector): SpecField? {
        val now = System.currentTimeMillis() / 1000
        if (spec.isTotal) {
            val since = spec.since ?: (now / 3600 * 3600 - spec.product.rainDays * 86400L)
            val r = rainTotal(sector, since, report = false) ?: return null
            return SpecField(r.values, r.grid, r.product, halo = false, note = if (r.missing > 0) " (${r.missing} of ${r.plan.pieces.size} pieces missing)" else "")
        }
        val product = spec.product
        val cacheKey = "${product.id}|${product.level}"
        val cached = otherFiles[cacheKey]?.takeIf { now - it.first < 90 }?.second
        val files = if (_state.value.history != null) listOfNotNull(repo.fileNear(product, validTime, maxOf(600L, tolerance))) else cached ?: newestScans(product, now).also { otherFiles[cacheKey] = now to it }
        val file = nearestFile(files, validTime, tolerance) ?: return null
        val frame = decode(product, file, sector.name, sectorBox(sector), stepFor(product, sector), target = FrameTarget.Planned)
        return SpecField(frame.window.values, frame.window.grid, synthetic(product, frame.window.grid), mrmsHasHalo(product))
    }

    /** The compare's second picture: [spec] drawn as its own field only (see-through), with the lines and stations [over] it once. */
    /** What a compare's lower picture holds, for the tapped read-out. */
    private var secondShown: SecondShown? = null

    private class PaneBDrawn(val bitmaps: List<Bitmap>, val title: String, val style: Style, val gpu: GpuField? = null)

    /** [gpuOver]: the first pane is drawn by the GPU with [v] and this is its picture (what goes over); the second pane's field then goes to the GPU too when it can. */
    private suspend fun paneBFor(spec: PaneSpec, validTime: Long, tolerance: Long, sector: Sector, over: Bitmap?, v: View? = null, gpuOver: Bitmap? = null): PaneBDrawn? {
        if (over == null) return null
        val f = fieldOf(spec, validTime, tolerance, sector) ?: return null
        val g = f.grid
        if (v != null && gpuOver != null && WindProducts.planeLevel(f.product.id) == null && !(_state.value.settings.contours && Contours.specFor(f.product.id, f.product.style.units) != null)) {
            val gf = gpu.fieldOn(f.product.style, f.values, g, v, rectOn(g, v), if (f.halo) 1 else 0, g.id != v.grid.id)
            if (gf != null) { secondShown = SecondShown(f.product, f.values); return PaneBDrawn(listOf(gpuOver), specTitle(spec) + f.note, f.product.style, gf) }
        }
        val bv = View(sector.name, 0, 0, g.columns, g.rows, pixelScale(g), 1, g)
        val field = withMemory { withContext(Dispatchers.Default) { renderer.render(f.product, f.product.style, f.values, emptyList(), bv, dark, halo = f.halo, part = RenderPart.Field) } }
        secondShown = SecondShown(f.product, f.values)
        return PaneBDrawn(listOf(field, over), specTitle(spec) + f.note, f.product.style)
    }

    /** The A/B button: back to the product shown before this one, at the same time, with the same zoom, crosshair and overlays. */
    fun flipProduct() = swapPanes()

    /** What the arrows beside the product chip step through: the surface analysis fields among themselves, else the whole catalog. */
    private fun stepList(product: MrmsProduct) = if (product.analysisId != null) MrmsCatalog.all.filter { it.analysisId != null } else MrmsCatalog.all

    /** Where the product the controls work on stands in what the arrows step through, and how many there are. */
    fun stepPosition(st: MrmsState = _state.value): Pair<Int, Int> {
        val p = activeProduct(st)
        val list = stepList(p)
        return list.indexOfFirst { it.id == p.id } to list.size
    }

    /** The product [delta] places along (the arrows beside the product chip). */
    fun stepProduct(delta: Int) {
        val all = stepList(activeProduct())
        val at = all.indexOfFirst { it.id == activeProduct().id }
        all.getOrNull(at + delta)?.let { pickProduct(it) }
    }

    /** The last [hours] hours of an analysis field at its own cadence (every 15 minutes), more than the page's newest three hours. */
    fun setRecent(hours: Int) {
        val now = System.currentTimeMillis() / 1000
        setHistory(now - hours * 3600L to now, native = true)
    }

    /** The product the controls are working on: the one above, or in a compare the one of the selected pane. */
    fun activeProduct(st: MrmsState = _state.value): MrmsProduct = if (st.compare && st.activePane == 1) st.other?.product ?: st.product else st.product

    /** What the product chip says: the selected pane's. */
    fun activeTitle(st: MrmsState = _state.value): String = specTitle(if (st.compare && st.activePane == 1) st.other ?: specOf(st) else specOf(st))

    fun specTitle(spec: PaneSpec): String = if (spec.since != null) "Rainfall since ${formatClock(spec.since, 0)}" else spec.product.displayTitle

    private fun specOf(st: MrmsState) = PaneSpec(st.product, st.rainSince.takeIf { st.product.rainDays == 0 })

    /** Shows [spec] as the page's picture (in place of what is shown), keeping [otherAfter] as the one to flip back to. */
    private fun showSpec(spec: PaneSpec, otherAfter: PaneSpec?) {
        stopPlaying(); frameJob?.cancel()
        val st = _state.value
        keepTime = st.file?.validTime.takeIf { st.rainSince == null && !spec.isTotal }
        val cleared = { m: MrmsState -> m.copy(other = otherAfter, paneB = null, titleB = null, styleB = null, rainInfo = null) }
        when {
            spec.since != null -> { update { cleared(it).copy(product = spec.product, rainSince = spec.since, globe = false) }; showFrame() }
            spec.product.rainDays > 0 -> {
                val end = System.currentTimeMillis() / 1000 / 3600 * 3600
                update { cleared(it).copy(product = spec.product, rainSince = end - spec.product.rainDays * 86400L, globe = false) }
                showFrame()
            }
            else -> { prefs.edit { putString("mrms_product", spec.product.id) }; update { cleared(it).copy(product = spec.product, rainSince = null) }; load() }
        }
    }

    fun selectPane(i: Int) { if (_state.value.activePane != i) update { it.copy(activePane = i) } }

    /** In a compare: the two panes change places (the one above becomes the one below). */
    fun swapPanes() {
        val st = _state.value
        val o = st.other ?: return
        showSpec(o, specOf(st))
    }

    fun pickProduct(picked: MrmsProduct) {
        val cur = _state.value
        if (cur.compare && cur.activePane == 1 && cur.other != null) {
            // the pane below: only that picture is replaced (the time, zoom and everything on the other pane stay)
            update { it.copy(other = PaneSpec(withSavedLevel(picked)), paneB = null, titleB = null, styleB = null) }
            showFrame()
            return
        }
        if (picked.rainDays > 0) {
            if (cur.history != null) update { it.copy(history = null) }
            // a long rainfall total: added up from the newest whole hour back (not kept as the product to open with: it is not on the server)
            stopPlaying(); frameJob?.cancel()
            val end = System.currentTimeMillis() / 1000 / 3600 * 3600
            if (!cur.compare && specOf(cur) != PaneSpec(picked)) update { it.copy(other = specOf(cur)) }
            update { it.copy(product = picked, rainSince = end - picked.rainDays * 86400L, rainInfo = null, globe = false, crosshair = null, readout = null, tapLatLon = null) }
            showFrame()
            return
        }
        val product = withSavedLevel(picked)      // a 3D mosaic field comes back at the height last used for it
        prefs.edit { putString("mrms_product", product.id) }
        val before = _state.value
        if (!before.compare && specOf(before) != PaneSpec(product)) { keepTime = before.file?.validTime.takeIf { before.rainSince == null }; update { it.copy(other = specOf(before)) } }
        update { it.copy(product = product, rainSince = null, rainInfo = null) }      // the crosshair stays: showCurrent reads the new product there
        load()
    }

    /** The total on screen again from the newest data (a long total is counted back from the newest hour again). */
    fun updateRain() {
        val st = _state.value
        if (st.product.rainDays > 0) pickProduct(st.product) else setRainSince(st.rainSince)
    }

    /** Chooses the height of a 3D mosaic field (an index into its levels): the newest scans of that height's directory are loaded. */
    fun pickLevel(index: Int) {
        val st = _state.value
        if (st.compare && st.activePane == 1 && st.other != null) {
            val o = st.other.product
            if (o.levels.isEmpty()) return
            val l = index.coerceIn(0, o.levels.size - 1)
            if (l == o.level) return
            prefs.edit { putInt("mrms_level_${o.id}", l) }
            update { it.copy(other = PaneSpec(o.copy(level = l)), paneB = null) }
            showFrame()
            return
        }
        val current = _state.value.product
        if (current.levels.isEmpty()) return
        val level = index.coerceIn(0, current.levels.size - 1)
        if (level == current.level) return
        prefs.edit { putInt("mrms_level_${current.id}", level) }
        update { it.copy(product = current.copy(level = level)) }
        load()
    }

    // ---- alerts: warnings, watches and discussions drawn over the newest frame ----
    private fun savedAlertKinds(): Set<AlertKind> =
        prefs.getString("mrms_alerts", "").orEmpty().split(',').mapNotNull { n -> AlertKind.entries.firstOrNull { it.name == n } }.toSet()

    private var lastDiscussionRead = 0L

    /** Turns the alert layers on or off (all off by default); the chosen ones are read at once and refreshed while the page is on screen. */
    /** Opened from an alert (the Overview's): the composite reflectivity over the region the alert lies in, with the earlier overlays and the warning layer on so its outline is there. */
    fun showAlertArea(sector: Sector) {
        // the composite reflectivity, with the overlays that were chosen before (they stay on when the product changes): the radar behind the alert, not whatever was shown last
        val composite = MrmsCatalog.byId("MergedReflectivityQCComposite_00.50")
        val cur = _state.value
        if (composite != null && (cur.product.id != composite.id || cur.rainSince != null || cur.compare)) {
            if (cur.compare) setCompare(false)
            pickProduct(composite)
        }
        pickSector(sector)
        if (AlertKind.Warning !in _state.value.alertKinds) setAlertKinds(_state.value.alertKinds + AlertKind.Warning)
    }

    fun setAlertKinds(kinds: Set<AlertKind>) {
        prefs.edit { putString("mrms_alerts", kinds.joinToString(",") { it.name }) }
        update { it.copy(alertKinds = kinds, alertShapes = it.alertShapes.filter { s -> s.kind in kinds }, alertHits = emptyList(), alertNote = null) }
        viewModelScope.launch { refreshAlerts(force = true); showFrameIfNewest() }
    }

    // ---- warnings and watches of the past: a frame that is not the newest shows what was in force at its own time (from the archive) ----
    private val archivedAlerts = LinkedHashMap<String, List<AlertShape>>()

    private fun isNewest(file: MrmsFile): Boolean = _state.value.let { showsCurrentAlerts(it.files.lastOrNull()?.key == file.key, it.history != null, file.validTime, System.currentTimeMillis() / 1000) }

    private fun archiveKey(file: MrmsFile, kind: AlertKind) = "${file.validTime / 600}|$kind"        // frames ten minutes apart share one reading

    /** The warnings and watches to draw on [file]'s picture without waiting for anything: the live ones on the newest frame, an archived reading already made otherwise. */
    private fun alertShapesNow(file: MrmsFile): List<AlertShape> {
        val st = _state.value
        val kinds = st.alertKinds
        if (kinds.isEmpty()) return emptyList()
        val hidden = AppContainer.hiddenWarnings.value
        if (isNewest(file)) return st.alertShapes.filter { it.kind in kinds && AlertTypes.shown(it, hidden) }
        return (kinds - AlertKind.Discussion).sorted().flatMap { archivedAlerts[archiveKey(file, it)].orEmpty() }
            .filter { AlertTypes.shown(it, hidden) && (it.issued ?: 0L) <= file.validTime && (it.expires ?: Long.MAX_VALUE) > file.validTime }
    }

    /** [alertShapesNow], reading the archive first when this frame has no reading yet (a loop that is playing keeps to what has been read, so it does not stall). */
    private suspend fun alertShapesFor(file: MrmsFile, st: MrmsState = _state.value): List<AlertShape> {
        val past = if (isNewest(file)) emptySet() else st.alertKinds - AlertKind.Discussion
        if (past.isNotEmpty() && !st.playing) readArchivedAlerts(file, past)
        val unread = past.filter { archiveKey(file, it) !in archivedAlerts }.toSet()
        if (!st.playing && _state.value.file?.key == file.key && _state.value.alertsUnread != unread) update { it.copy(alertsUnread = unread) }
        return if (st.alertKinds.isEmpty()) emptyList() else alertShapesNow(file)
    }

    /** Reads the [kinds] not read yet, each by itself: one that fails is asked for again the next time, and does not pass for "none" beside the other. */
    private suspend fun readArchivedAlerts(file: MrmsFile, kinds: Set<AlertKind>) = coroutineScope {
        for (kind in kinds) {
            val key = archiveKey(file, kind)
            if (key !in archivedAlerts) launch {
                val shapes = try { withTimeoutOrNull(12_000L) { alertsRepo.archived(file.validTime, setOf(kind)) } }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return@launch
                archivedAlerts[key] = shapes
                while (archivedAlerts.size > 120) archivedAlerts.remove(archivedAlerts.keys.first())
            }
        }
    }

    /** Before a loop plays: the archived warnings of its frames, read a few at a time, so every frame has them when it is shown. */
    private suspend fun prefetchArchivedAlerts(files: List<MrmsFile>) {
        val kinds = _state.value.alertKinds - AlertKind.Discussion
        if (kinds.isEmpty()) return
        for (file in files.filter { !isNewest(it) }.distinctBy { it.validTime / 600 }) readArchivedAlerts(file, kinds)
    }

    private fun showFrameIfNewest() { val st = _state.value; if (st.files.isNotEmpty() && st.index == st.files.lastIndex && !st.playing) showFrame() }

    /** Reads the enabled layers: watches / warnings every call, discussions at most every five minutes (unless [force]). A failure is a note, never an error screen. */
    private suspend fun refreshAlerts(force: Boolean) {
        val kinds = _state.value.alertKinds
        if (kinds.isEmpty()) { update { it.copy(alertShapes = emptyList(), alertsAsOf = null, alertNote = null, alertHits = emptyList()) }; return }
        val now = System.currentTimeMillis() / 1000
        val notes = ArrayList<String>()
        val shapes = ArrayList<AlertShape>()
        var asOf: Long? = now
        val issued = kinds - AlertKind.Discussion
        if (issued.isNotEmpty()) {
            try {
                val missing = ArrayList<String>()
                shapes += alertsRepo.warningsAndWatches(now) { missing += it }.filter { it.kind in issued }
                // (in force, but without an outline in the backup: the outlines read before stay up)
                val bare = missing.filter { AlertTypes.kindOf(it) in issued }
                shapes += simplemodelview.stillInForce(_state.value.alertShapes, issued, now).filter { b -> bare.any { b.title.startsWith(it) } }
                if (bare.isNotEmpty()) notes += "In force, outlines could not be read: " + bare.joinToString(", ")
            }
            catch (e: CancellationException) { throw e } catch (_: Exception) {
                // the ones read before stay up while they are in force: a lost connection must not take a warning off the map
                val kept = simplemodelview.stillInForce(_state.value.alertShapes, issued, now)
                shapes += kept
                asOf = _state.value.alertsAsOf
                notes += if (asOf != null) "Watches and warnings as of ${LocalTimes.clock(asOf, now)}, not refreshed" else "Watches and warnings could not be read"
            }
        }
        if (AlertKind.Discussion in kinds) {
            val before = simplemodelview.stillInForce(_state.value.alertShapes, setOf(AlertKind.Discussion), now)
            if (force || now - lastDiscussionRead > 300) {
                try {
                    val missing = ArrayList<String>()
                    shapes += alertsRepo.discussions(now) { missing += it }
                    // (those of a center that did not answer stay up while they are in force, and are asked for again the next time)
                    shapes += before.filter { b -> missing.any { b.title.startsWith(it) } && shapes.none { it.title == b.title } }
                    if (missing.isNotEmpty()) notes += "${missing.joinToString(" and ")} discussions could not be read"
                    lastDiscussionRead = if (missing.isEmpty()) now else 0
                }
                catch (e: CancellationException) { throw e } catch (_: Exception) { shapes += before; lastDiscussionRead = 0; notes += "Discussions could not be read" }
            } else shapes += before
        }
        update { it.copy(alertShapes = AlertTypes.drawOrder(shapes), alertsAsOf = asOf, alertNote = notes.joinToString(". ").ifEmpty { null }) }
    }

    /** Opens the full text of an alert (a warning's text is fetched from the NWS; a discussion's is already known). */
    fun showAlertText(shape: AlertShape) {
        update { it.copy(alertDetail = shape.title to shape.text, alertImage = null, alertRegion = simplemodelview.regionFor(shape.rings, Sector.all)) }
        if (shape.imageUrl != null) viewModelScope.launch {
            val bytes = try { alertsRepo.image(shape) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return@launch
            val bitmap = withContext(Dispatchers.Default) { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } ?: return@launch
            update { st -> if (st.alertDetail?.first == shape.title) st.copy(alertImage = bitmap) else st }
        }
        if (shape.text != null) return
        viewModelScope.launch {
            val text = try { alertsRepo.text(shape) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            update { st -> if (st.alertDetail?.first == shape.title) st.copy(alertDetail = shape.title to (text ?: "No text is available for this alert.")) else st }
        }
    }

    fun dismissAlertText() = update { it.copy(alertDetail = null, alertImage = null, alertRegion = null) }

    /** The outlines to draw on the picture [base]: only on the newest frame (they are of now, not of an older scan). */
    private fun alertDraws(base: View, shapes: List<AlertShape>): List<AlertDraw> {
        val s = base.scale.toFloat()
        return alertDrawsWith(shapes, wide = wideOn(kilometersAcross(core, base)), project = { lat, lon ->
            val g = core.latLonToGrid(base.grid, lat, lon)
            doubleArrayOf((g[0] + 0.5) * s, (base.rows - 0.5 - g[1]) * s)
        })
    }

    /** [AlertDraw.wide] for a picture of [km] across. */
    private fun wideOn(km: Double) = if (km <= simplemodelview.WarningLook.WIDE_KM) 2 else 1

    // ---- overlay: other products over the first ----
    private fun overlayIndexFor(p: MrmsProduct): Int {
        val choices = overlayThresholdChoices(styleOf(p))
        if (choices.isEmpty()) return 0
        val saved = prefs.getInt("mrms_overlay_idx_${p.id}", -1)
        return if (saved in choices.indices) saved else defaultOverlayThresholdIndex(p, choices.size)
    }

    /** A layer's style as drawn: its own palette, units and colors, nothing below its minimum, at its opacity. */
    private fun styleForLayer(layer: OverlayLayer): Style {
        val style = styleOf(layer.product)
        val choices = overlayThresholdChoices(style)
        val min = if (choices.isEmpty()) style.hideBelow else maxOf(style.hideBelow, choices[layer.thresholdIndex.coerceIn(0, choices.size - 1)])
        return style.copy(hideBelow = min, opacity = layer.opacity)
    }

    private fun layersFrom(specs: List<OverlaySpec>): List<OverlayLayer> = specs.mapNotNull { sp ->
        val base = MrmsCatalog.byId(sp.id) ?: return@mapNotNull null
        val product = if (base.levels.isEmpty()) base else base.copy(level = sp.level.coerceIn(0, base.levels.size - 1))
        OverlayLayer(product, if (sp.index >= 0) sp.index else overlayIndexFor(product), sp.opacity)
    }

    /** Sets the whole stack (empty: none), saves it, lists the overlay files in the span of the radar frames and redraws. */
    private fun setOverlays(layers: List<OverlayLayer>) {
        stopPlaying()
        prefs.edit { putString("mrms_overlays", encodeOverlays(layers.map { OverlaySpec(it.product.id, it.product.level, it.thresholdIndex, it.opacity) })) }
        shownOverlays = emptyList()
        update { it.copy(overlays = layers, overlayFiles = emptyMap(), overlayStyles = emptyList(), overlayInfo = null) }
        if (listJob?.isActive == true) return      // (the load under way reads the layers' files and draws them)
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            refreshOverlayFiles()
            try { showCurrent(); preload() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e.message) }
        }
    }

    /** One product as the overlay (null: none). */
    fun pickOverlay(picked: MrmsProduct?) {
        val layers = picked?.let { withSavedLevel(it) }?.let { listOf(OverlayLayer(it, overlayIndexFor(it))) } ?: emptyList()
        setOverlays(layers)
    }

    /** The overlays panel's Radar fields switch: off keeps what was on, on brings it back (rotation the first time). */
    fun switchOverlays(on: Boolean) {
        if (!on) {
            prefs.edit { putString("mrms_overlays_last", prefs.getString("mrms_overlays", null)) }
            pickOverlay(null)
        } else {
            val last = layersFrom(decodeOverlays(prefs.getString("mrms_overlays_last", null)))
            if (last.isEmpty()) pickOverlayCombo(rotation = true, hail = false, lightning = false) else setOverlays(last)
        }
    }

    /** Any mix of rotation, hail and lightning (none: no overlay); a switch that is already on keeps its product. */
    fun pickOverlayCombo(rotation: Boolean, hail: Boolean, lightning: Boolean) {
        val st = _state.value
        val now = OverlayPresets.comboOf(st.overlays.map { it.product.id })
        val specs = OverlayPresets.combo(if (rotation) now?.rotation ?: st.rotationChoice else null, if (hail) now?.hail ?: st.hailChoice else null, lightning)
        if (specs.isEmpty()) pickOverlay(null) else setOverlays(layersFrom(specs))
    }

    /** The product of the Rotation switch (saved); the stack is redrawn with it when rotation is on. */
    fun setRotationChoice(id: String) {
        if (id !in OverlayPresets.rotationChoices) return
        prefs.edit { putString("overlay_rotation", id) }
        val now = OverlayPresets.comboOf(_state.value.overlays.map { it.product.id })
        update { it.copy(rotationChoice = id) }
        if (now?.rotation != null) setOverlays(layersFrom(OverlayPresets.combo(id, now.hail, now.lightning)))
    }

    /** The product of the Hail switch (saved); the stack is redrawn with it when hail is on. */
    fun setHailChoice(id: String) {
        if (id !in OverlayPresets.hailChoices) return
        prefs.edit { putString("overlay_hail", id) }
        val now = OverlayPresets.comboOf(_state.value.overlays.map { it.product.id })
        update { it.copy(hailChoice = id) }
        if (now?.hail != null) setOverlays(layersFrom(OverlayPresets.combo(now.rotation, id, now.lightning)))
    }

    /** A ready-made stack, such as the lightning nest (strikes of the last 30 min / 5 min / 1 min at 20 / 50 / 100 % opacity). */
    fun pickOverlayPreset(name: String) {
        OverlayPresets.specs(name)?.let { setOverlays(layersFrom(it)) }
    }

    /** Limits a single overlay to values from the chosen minimum up (an index into its choices). */
    fun setOverlayThreshold(index: Int) {
        val layers = _state.value.overlays
        val only = layers.singleOrNull() ?: return
        prefs.edit { putInt("mrms_overlay_idx_${only.product.id}", index) }
        val updated = listOf(only.copy(thresholdIndex = index))
        prefs.edit { putString("mrms_overlays", encodeOverlays(updated.map { OverlaySpec(it.product.id, it.product.level, it.thresholdIndex, it.opacity) })) }
        update { it.copy(overlays = updated) }
        showFrame()
    }

    private suspend fun refreshOverlayFiles() {
        val st = _state.value
        val first = st.files.firstOrNull() ?: return
        if (st.overlays.isEmpty() || st.history != null) return          // (in history each frame looks up its own overlay scans)
        val now = System.currentTimeMillis() / 1000
        val lists = HashMap<String, List<MrmsFile>>()
        for (layer in st.overlays) {
            // a listing that fails (a network that is not ready) is tried again; one that still fails leaves no entry, and each frame then looks its file up by itself
            for (attempt in 0..2) {
                try { lists[layer.product.directory] = repo.listFilesSince(layer.product, first.validTime - 120, now); break }
                catch (e: CancellationException) { throw e } catch (_: Exception) { if (attempt < 2) delay(1000L shl attempt) }
            }
        }
        update { it.copy(overlayFiles = lists) }
    }

    private fun overlayFileFor(layer: OverlayLayer, base: MrmsFile): MrmsFile? =
        nearestFile(_state.value.overlayFiles[layer.product.directory].orEmpty(), base.validTime, overlayToleranceSeconds(layer.product))

    private val pastOverlays = HashMap<String, MrmsFile?>()        // "directory|frame time" -> the overlay's scan for that frame of a history span

    /** The overlay's file for a frame: from the listing of the newest scans, or (in history, and when there is no listing) looked up at the frame's time. */
    private suspend fun overlayFile(layer: OverlayLayer, base: MrmsFile, st: MrmsState): MrmsFile? {
        if (st.history == null && layer.product.directory in _state.value.overlayFiles) return overlayFileFor(layer, base)
        val key = "${layer.product.directory}|${base.validTime}"
        synchronized(pastOverlays) { if (pastOverlays.containsKey(key)) return pastOverlays[key] }
        val found = try { repo.fileNear(layer.product, base.validTime, maxOf(600L, overlayToleranceSeconds(layer.product))) } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        synchronized(pastOverlays) { pastOverlays[key] = found; while (pastOverlays.size > 600) pastOverlays.remove(pastOverlays.keys.first()) }
        return found
    }

    /** Shows the hourly frames of a span of the past (null: back to the newest scans). Rainfall totals added up to now have no history: the radar takes their place. */
    fun setHistory(range: Pair<Long, Long>?, native: Boolean = false, at: Long? = null) {
        stopPlaying()
        frameJob?.cancel()
        keepTime = null
        val product = _state.value.product.takeIf { it.rainDays == 0 } ?: MrmsCatalog.default
        update { it.copy(history = range, historyNative = native && range != null, product = product, rainSince = null, rainInfo = null, files = emptyList(), index = 0, overlayFiles = emptyMap(), crosshair = null, readout = null, tapLatLon = null) }
        pickTime = at          // (the scan nearest this time is the one shown)
        load()
    }

    /**
     * The time picker: shows the scan nearest [t]. One already listed (the newest scans, or the window of an earlier pick) is just selected; else a window of
     * scans at the product's own cadence around [t] is read from the archive (about a page of frames, half before and half after). A time that is now or later
     * goes back to the newest scans.
     */
    fun goToNow() {
        val st = _state.value
        if (st.history != null || st.rainSince != null) setHistory(null) else hardRefresh()
        // everything the page draws is looked at again, not only the scan list: the feeds, the alerts, the outlook
        AppContainer.lightning.refresh(); AppContainer.probSevere.refresh(); AppContainer.outlook.refreshAll()
        viewModelScope.launch { try { refreshAlerts(force = true); showFrameIfNewest() } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    }

    /**
     * Now is a hard refresh: whatever the page was doing (a stuck load, a stale list) is dropped, the scan list is read from the server again, the newest scan is shown
     * and the page's busy state is cleared by that load; the retries of [load] cover a network that is not ready.
     */
    private fun hardRefresh() {
        map.detail.cancel()
        keepTime = null; pickTime = null
        load()
    }

    fun goToTime(t: Long) {
        val st = _state.value
        val now = System.currentTimeMillis() / 1000
        val product = st.product.takeIf { it.rainDays == 0 } ?: MrmsCatalog.default
        val cadence = if (product.analysisId != null) 900L else product.cadenceMinutes * 60L
        val files = st.files
        val inWindow = st.rainSince == null && files.isNotEmpty() && t >= files.first().validTime - cadence &&
            (if (st.history == null) true else st.historyNative && t <= files.last().validTime + cadence)
        if (inWindow && product.analysisId == null && (!spacedNow(st) || files.any { kotlin.math.abs(it.validTime - t) <= cadence })) {         // (a radar scan listed is a scan there is)
            val i = files.indices.minByOrNull { kotlin.math.abs(files[it].validTime - t) } ?: return
            pickIndex(i)
            noteIfNotExact(product, t, files[i].validTime)
            return
        }
        viewModelScope.launch {
            // the time asked for may have no file (a gap in the archive, an analysis not posted): the closest one that has is shown, and it is said
            val target = try {
                if (product.analysisId != null) repo.closestAnalysis(t, now) else repo.fileNear(product, t, minOf(maxOf(3600L, product.cadenceMinutes * 1200L), 6 * 3600L))?.validTime
            } catch (e: CancellationException) { throw e } catch (_: Exception) { t }
            if (target == null) { reportNotice("No ${product.title} near ${formatClock(t, now)} on the server."); return@launch }
            val at = files.indexOfFirst { it.validTime == target }
            if (inWindow && at >= 0) pickIndex(at)
            else setHistory(windowAround(product, target, now), native = true, at = target)
            noteIfNotExact(product, t, target)
        }
    }

    /** About a page of frames of [product] at its own cadence, half before [target] and half after, none later than [now]. */
    private fun windowAround(product: MrmsProduct, target: Long, now: Long): Pair<Long, Long> {
        val cadence = if (product.analysisId != null) 900L else product.cadenceMinutes * 60L
        val count = product.frames.coerceIn(6, 60)
        val start = target - (count / 2) * cadence
        val late = maxOf(0L, start + (count - 1) * cadence - now)
        return start - late to start + (count - 1) * cadence - late
    }

    /** Said when the time picked has no scan of its own: a scan is in the minute it names (stamped a few seconds into it), an analysis is exactly on the time. */
    private fun noteIfNotExact(product: MrmsProduct, wanted: Long, found: Long) {
        if (found - wanted in -5L..59L) return
        val now = System.currentTimeMillis() / 1000
        reportNotice("No ${if (product.analysisId != null) "analysis" else "scan"} at ${formatClock(wanted, now)}: showing the closest, ${formatClock(found, now)}.")
    }

    /** A layer of the shown picture for the read-out: its values are not kept (they are as big as the picture), [values] gets them again when a tap needs them. */
    private class ShownOverlay(val name: String, val product: Product, val values: suspend () -> FloatArray)
    private class OverlayResult(val layer: Overlay, val shown: ShownOverlay, val info: String, val gpu: GpuField? = null, val marks: List<GpuLayer>? = null)
    private var shownOverlays: List<ShownOverlay> = emptyList()
    private var globeLayers: List<GlobeOverlay> = emptyList()           // the overlays as the globe draws them
    private var readoutJob: Job? = null

    /** What names a layer in the read-out and the file times: its own title, or only what tells the layers of a stack apart ("5 min"). */
    private fun layerLabel(layer: OverlayLayer, stack: Int) =
        layer.product.displayTitle.let { if (stack > 1) it.substringAfterLast(", ", it) else it.substringBefore(" (") }

    /**
     * The overlay layers for one radar frame, in drawing order. Each takes the overlay file nearest in time, cut from the same latitude / longitude box,
     * and is drawn with its own style (minimum, opacity) and placed on the base picture by where its cells fall (its grid can differ a little from the
     * base's: another cell size). A layer without a file nearby is skipped.
     */
    private suspend fun overlayLayers(baseFile: MrmsFile, label: String, box: DoubleArray, base: View, cache: Boolean, st: MrmsState = _state.value, stepOf: (MrmsProduct) -> Int): List<OverlayResult> {
        val layers = st.overlays
        val results = ArrayList<OverlayResult>()
        for (layer in layers) {
            val ov = layer.product
            val file = overlayFile(layer, baseFile, st) ?: continue
            val frame = try { decode(ov, file, "$label|overlay|${base.grid.id}", gridCoverBox(core, base.grid), stepOf(ov), cache, FrameTarget.Onto(base.grid)) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val g = frame.window.grid
            // (on the base's own grid: the picture is the base's, stretched over all of it)
            val dst = android.graphics.RectF(0f, 0f, (g.columns * base.scale).toFloat(), (g.rows * base.scale).toFloat())
            val style = styleForLayer(layer)
            val one = View("overlay", 0, 0, g.columns, g.rows, 1, 1, g)
            val argb = IntArray(g.columns * g.rows)
            withContext(Dispatchers.Default) { core.render(frame.window.values, one, style, IntArray(10), argb) }
            val bitmap = Bitmap.createBitmap(argb, g.columns, g.rows, Bitmap.Config.ARGB_8888)
            val shortName = layerLabel(layer, layers.size)
            val product = Product(ov.directory, ov.displayTitle, ov.group, style, hasMembers = false, timeDimension = null, grid = g)
            // (a translucent layer is not thickened: drawing it several times would stack its opacity)
            val bold = overlayIsSparse(ov) && layer.opacity >= 1.0
            // for the GPU (the main picture only): a grid layer is a field of its own, strike crosses are marks; what neither can take keeps the page on the bitmap
            val gpuField = if (cache && !overlayIsMarker(ov)) gpu.fieldOn(style, frame.window.values, g, base, null, if (mrmsHasHalo(ov)) 1 else if (bold) 2 else 0, false) else null
            val gpuMarks = if (cache && overlayIsMarker(ov)) gpu.markerLayers(bitmap, overlayMarkerScale(ov), overlayMarkerColor(ov)) else null
            results += OverlayResult(Overlay(bitmap, dst, bold, overlayIsMarker(ov), overlayMarkerScale(ov), halo = mrmsHasHalo(ov), markerColor = overlayMarkerColor(ov), source = if (overlayIsMarker(ov)) null else OverlaySource(frame.window.values, style, g)), ShownOverlay(shortName, product) { decode(ov, file, "$label|overlay|${base.grid.id}", gridCoverBox(core, base.grid), stepOf(ov), cache, FrameTarget.Onto(base.grid)).window.values }, "$shortName ${formatClock(file.validTime)}", gpuField, gpuMarks)
        }
        return results
    }

    /** The overlay fields for the globe: each decoded onto the globe's own grid [grid], with how it is drawn and what a tap reads from it. */
    private suspend fun globeOverlays(
        baseFile: MrmsFile, grid: Grid, st: MrmsState = _state.value,
        stepOf: (MrmsProduct) -> Int = { globeStep(it) }, label: String = "globe|overlay|${grid.id}", cache: Boolean = true,
    ): List<Pair<GlobeOverlay, ShownOverlay>> {
        val layers = st.overlays
        val out = ArrayList<Pair<GlobeOverlay, ShownOverlay>>()
        for (layer in layers) {
            val ov = layer.product
            val file = overlayFile(layer, baseFile, st) ?: continue
            val frame = try { decode(ov, file, label, gridCoverBox(core, grid), stepOf(ov), cache, FrameTarget.Onto(grid)) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val g = frame.window.grid
            val style = styleForLayer(layer)
            val shortName = layerLabel(layer, layers.size)
            val product = Product(ov.directory, ov.displayTitle, ov.group, style, hasMembers = false, timeDimension = null, grid = g)
            out += GlobeOverlay(g, frame.window.values, style, overlayIsMarker(ov), overlayMarkerScale(ov), mrmsHasHalo(ov), overlayMarkerColor(ov)) to
                ShownOverlay(shortName, product) { frame.window.values }
        }
        return out
    }

    private fun overlayInfoFor(results: List<OverlayResult>): String? {
        val layers = _state.value.overlays
        if (layers.isEmpty()) return null
        if (results.isEmpty()) return "No ${overlayName(layers)} data near this time"
        val note = if (results.size < layers.size) "  (${layers.size - results.size} without data)" else ""
        // (the lightning windows are not listed: they are about the time of the radar scan)
        return results.filter { !it.shown.product.id.startsWith("NLDN") }.joinToString("  \u00B7  ") { it.info }.let { if (it.isEmpty()) null else it + note }
    }

    // ---- under the radar: the surface analysis (RTMA, every 15 minutes; NBM when there is none), temperature as a fill and dewpoint as lines ----
    private val surface = AppContainer.surface
    private val underGrids = LinkedHashMap<Int, Grid>(8, 0.75f, true)          // a picture grid's id -> the coarse grid its surface fields are put on
    private val underValues = LinkedHashMap<String, FloatArray>(8, 0.75f, true) // a field put on a grid, by file, field and grid
    private var globeUnder: GlobeOverlay? = null
    private var globeLines: List<FieldLines> = emptyList()

    // ---- METAR stations: the last thing drawn, from the Aviation Weather Center ----
    private val metars = AppContainer.metars
    private var shownPlots: List<StationPlot> = emptyList()
    private var stationMarks = GlobeMarks.NONE
    private var cityMarks = GlobeMarks.NONE
    private var reportMarks = GlobeMarks.NONE
    private var globeReports: List<simplemodelview.Metar> = emptyList()       // the globe places its station plots afresh for every view
    private var globeWind: SurfaceWind? = null

    /** The part of the globe on screen drawn from the files' own cells, once zoomed in far enough that they show (see [scheduleGlobeDetail]). */
    private class GlobeDetail(val key: String, val box: DoubleArray, val product: Product, val values: FloatArray, val cellKilometers: Double, val overlays: List<GlobeOverlay>)
    private var globeDetail: GlobeDetail? = null
    private var globeDetailJob: Job? = null

    fun setStations(on: Boolean) {
        prefs.edit { putBoolean("mrms_stations", on) }
        update { it.copy(stations = on) }
        if (shown != null && !_state.value.playing) showFrame()
    }

    fun setStationDensity(level: Int) {
        prefs.edit { putInt("mrms_station_density", level) }
        update { it.copy(stationDensity = level) }
        if (shown != null && !_state.value.playing && _state.value.stations) showFrame()
    }

    /** The reports in force at [time] inside the lat / lon box [box] (west, south, east, north), the bulk file read again when it is a few minutes old. */
    private suspend fun stationReports(time: Long, box: DoubleArray): List<simplemodelview.Metar> {
        val now = System.currentTimeMillis() / 1000
        if (now - time < 3 * 3600) try { metars.refresh(now) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        return metars.at(time, box[0], box[1], box[2], box[3])
    }

    private suspend fun plotsFor(file: MrmsFile, v: View, box: DoubleArray, st: MrmsState = _state.value, grow: Float = 1f): List<StationPlot> {
        if (!st.stations) return emptyList()
        val reports = stationReports(file.validTime, box)
        if (grow == 1f) lastReports = reports
        return withContext(Dispatchers.Default) { stationPlots(core, reports, v, st.units.celsius, st.stationDensity, grow) }
    }

    /** Opens a station: its last day of reports (AWC) and its 5-minute wind (IEM, which AWC does not carry), for the chart. */
    fun openStation(m: simplemodelview.Metar) {
        update { it.copy(station = StationDetail(m, null, null, null)) }
        viewModelScope.launch {
            val now = System.currentTimeMillis() / 1000
            val history = try { metars.history(m.id, 24, now) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(station = it.station?.takeIf { s -> s.metar.id == m.id }?.copy(error = e.message ?: "could not read the reports")) }
                emptyList()
            }
            update { it.copy(station = it.station?.takeIf { s -> s.metar.id == m.id }?.copy(history = history)) }
            val five = try { metars.fiveMinute(m.id, now - 24 * 3600, now) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            update { it.copy(station = it.station?.takeIf { s -> s.metar.id == m.id }?.copy(fiveMinute = five)) }
        }
    }

    fun closeStation() = update { it.copy(station = null) }

    // ---- rainfall from a time to now: multi-sensor totals for the whole hours, radar-only for the rest ----
    /** Shows the rainfall total from [since] to now (null: back to the radar). On the flat map. */
    fun setRainSince(since: Long?) {
        if (since == null && _state.value.product.rainDays > 0) { pickProduct(MrmsCatalog.default); return }       // (back from a long total: to the radar)
        stopPlaying()
        if (since != null && _state.value.history != null) { setHistory(null) }       // (a total up to now has no history: back to the newest scans first)
        val before = _state.value
        if (since != null && !before.compare && specOf(before) != PaneSpec(before.product, since)) update { it.copy(other = specOf(before)) }
        update { it.copy(rainSince = since, rainInfo = null, crosshair = null, readout = null, tapLatLon = null) }
        showFrame()
    }

    /** The newest file time of an MRMS product (one listing), or null. */
    private suspend fun newestOf(id: String): Long? {
        val p = MrmsCatalog.byId(id) ?: return null
        return try { repo.listFiles(p, System.currentTimeMillis() / 1000).lastOrNull()?.validTime } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    /**
     * A whole UTC day from the day cache, filled (from the day's 24 h multi-sensor Pass 2 total, the final one) when it is not there yet; null when that file
     * is not available (not yet posted, no network) or cannot be read, and the caller falls back to ordinary files.
     */
    private suspend fun dayFrame(piece: simplemodelview.RainSince.Piece, box: DoubleArray, stepOf: (MrmsProduct) -> Int, grid: Grid?, first: FrameTarget): MrmsFrame? {
        val dir = "MultiSensor_QPE_24H_Pass2_00.00"
        val p = MrmsCatalog.byId(dir) ?: return null
        val file = MrmsFile(simplemodelview.RainSince.key(dir, piece.end), piece.end, null, 0)
        return try {
            var day = withContext(Dispatchers.IO) { rainDays.read(piece.end) }
            if (day == null) {
                val bytes = repo.download(file)
                day = withMemory { withContext(Dispatchers.Default) { simplemodelview.RainDayFile.build(core, bytes, DeflatePacker, p.missingAtOrBelow) } }
                val made = day
                withContext(Dispatchers.IO) { rainDays.write(piece.end, made) }
            }
            val d = day!!
            withMemory { withContext(Dispatchers.Default) { repo.loadFrameFromDay(p, file, d, DeflatePacker, box[0], box[1], box[2], box[3], stepOf(p), grid?.let { FrameTarget.Onto(it) } ?: first) } }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    /** A rainfall total's field: the pieces from [since] to now added up on the sector's grid. With [report], progress and failures are shown on the page. */
    private class RainOut(val values: FloatArray, val grid: Grid, val product: Product, val plan: simplemodelview.RainSince.Plan, val fellBack: Int, val missing: Int)

    private suspend fun rainTotal(sector: Sector, since: Long, report: Boolean): RainOut? =
        rainTotalOf(sectorBox(sector), sector.name, { p -> stepFor(p, sector) }, since, report, FrameTarget.Planned)

    /** [rainTotal] for any lat / lon [box] (the part of the map that is zoomed into), its cells [stepOf] a product's, the first piece placed as [first]. */
    private suspend fun rainTotalOf(box: DoubleArray, label: String, stepOf: (MrmsProduct) -> Int, since: Long, report: Boolean, first: FrameTarget): RainOut? {
        val styleProduct = MrmsCatalog.byId("MultiSensor_QPE_72H_Pass2_00.00") ?: _state.value.product
        withContext(Dispatchers.IO) { rainDays.expire() }
        val multiEnd = newestOf("MultiSensor_QPE_01H_Pass2_00.00") ?: newestOf("MultiSensor_QPE_01H_Pass1_00.00")
        val radarEnd = newestOf("RadarOnly_QPE_15M_00.00") ?: (System.currentTimeMillis() / 1000)
        val plan = simplemodelview.RainSince.plan(since, multiEnd, radarEnd)
        if (plan.pieces.isEmpty()) { if (report) update { it.copy(busy = false, rainInfo = "Nothing to add yet: the start is after the newest radar total.") }; return null }
        var grid: Grid? = null
        var sum: FloatArray? = null
        var missing = 0
        var fellBack = 0
        for ((k, piece) in plan.pieces.withIndex()) {
            if (report) update { it.copy(rainInfo = "Adding ${k + 1} of ${plan.pieces.size}: ${formatClock(piece.start)} \u2192 ${formatClock(piece.end)}") }
            var added = false
            if (piece.isDay) {
                val frame = dayFrame(piece, box, stepOf, grid, first)
                if (frame != null) {
                    if (grid == null) { grid = frame.window.grid; sum = frame.window.values.copyOf() } else simplemodelview.RainSince.addInto(sum!!, frame.window.values)
                    added = true
                }
            }
            if (!added) for ((n, dir) in piece.directories.withIndex()) {
                val p = MrmsCatalog.byId(dir) ?: continue
                val file = MrmsFile(simplemodelview.RainSince.key(dir, piece.end), piece.end, null, 0)
                val frame = try {
                    decode(p, file, "rain|$label", box, stepOf(p), cache = false, target = grid?.let { FrameTarget.Onto(it) } ?: first)
                } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
                if (grid == null) { grid = frame.window.grid; sum = frame.window.values.copyOf() } else simplemodelview.RainSince.addInto(sum!!, frame.window.values)
                if (piece.multiSensor && dir.startsWith("RadarOnly")) fellBack += 1
                added = true
                break
            }
            if (!added) missing += 1
        }
        val g = grid ?: run { if (report) update { it.copy(busy = false, rainInfo = "The rainfall totals could not be read.") }; return null }
        val product = Product("rain_since", "Rainfall since ${formatClock(plan.start, 0)}", styleProduct.group, styleOf(styleProduct), hasMembers = false, timeDimension = null, grid = g)
        return RainOut(sum!!, g, product, plan, fellBack, missing)
    }

    /** The pieces the total on screen lacks (it says so): a finer drawing that lacks more is not put over it. */
    private var rainMissing = 0

    private suspend fun showRain(st: MrmsState, since: Long) {
        update { it.copy(busy = true, error = null, rainInfo = "Finding the newest totals\u2026") }
        // on the globe the total covers everything the globe's radar does, at its cells
        val r = (if (st.globe) rainTotalOf(globeBox, "globe", { p -> globeStep(p) }, since, report = true, first = FrameTarget.LatLon) else rainTotal(st.sector, since, report = true)) ?: run { failed(_state.value.rainInfo); return }
        rainMissing = r.missing
        val sector = st.sector
        val g = r.grid; val values = r.values; val product = r.product; val plan = r.plan
        val sources = buildString {
            append("${formatClock(plan.start, 0)} \u2192 ${formatClock(plan.end, 0)}")
            if (plan.multiFrom != null && plan.multiTo != null) append("  \u00B7  multi-sensor ${formatClock(plan.multiFrom, 0)} \u2192 ${formatClock(plan.multiTo, 0)}, radar-only the rest") else append("  \u00B7  radar-only")
            if (r.fellBack > 0) append("  \u00B7  ${r.fellBack} multi-sensor total${if (r.fellBack > 1) "s" else ""} missing, radar-only used")
            if (r.missing > 0) append("  \u00B7  ${r.missing} piece${if (r.missing > 1) "s" else ""} missing (not counted)")
        }
        if (st.globe) {
            shownGrid = g
            shown = product to values
            globeDetail = null; globeDetailJob?.cancel()
            globeLayers = emptyList(); globeUnder = null; globeLines = emptyList(); globeWind = null; globeReports = emptyList(); shownPlots = emptyList(); shownOverlays = emptyList()
            update { it.copy(style = product.style, busy = false, rainInfo = sources, overlayStyles = emptyList(), overlayInfo = null) }
            if (globeW > 0) renderGlobeNow(1)
            _state.value.tapLatLon?.let { (lat, lon) -> globeForward(_state.value.cam, globeW, globeH, lat, lon)?.let { onGlobeScrub(it[0].toFloat(), it[1].toFloat()) } }
            return
        }
        val v = View(sector.name, 0, 0, g.columns, g.rows, pixelScale(g), 1, g)
        // the warnings, outlook, lightning and storm arrows over the total, as the globe's total has them (the newest scan's time)
        val over = st.file?.let { f -> alertDraws(v, alertShapesFor(f)) + outlookDraws(core, outlook, v, f.validTime) + lightningDraws(core, AppContainer.lightning.state.value, v, f.validTime) + iceDraws(core, iceFor(f.validTime), v) + probSevereDraws(core, AppContainer.probSevere.state.value, v, f.validTime) + stormDraws(core, AppContainer.stormMotion, v, f.validTime) } ?: emptyList()
        val bitmap = withMemory { withContext(Dispatchers.Default) { renderer.render(product, product.style, values, emptyList(), v, dark, alerts = over, contours = false, counties = _state.value.settings.counties, barbDensity = _state.value.settings.barbDensity) } }
        view = v
        shownGrid = g
        shown = product to values
        shownOverlays = emptyList()
        shownPlots = emptyList()          // (no station plots over the total)
        // (the radar's own layers on the GPU go: left there, the last scan and its fill were drawn with the total)
        update { it.withoutGpu().copy(map = bitmap, detail = null, focus = handoff.takeFocus(v), style = product.style, busy = false, rainInfo = sources, overlayStyles = emptyList(), overlayInfo = null) }
        // a compare: the other pane's field (a scan near now, or another total) on the same lines
        val other = _state.value.other
        if (st.compare && !_state.value.playing && other != null) {
            val over = withMemory { withContext(Dispatchers.Default) { renderer.render(product, product.style, values, emptyList(), v, dark, counties = _state.value.settings.counties, part = RenderPart.Over) } }
            var why: Exception? = null
            val b = try { paneBFor(other, System.currentTimeMillis() / 1000, 1800, sector, over) } catch (e: CancellationException) { throw e } catch (e: Exception) { why = e; null }
            update { it.copy(paneB = b?.bitmaps, gpuB = b?.gpu, titleB = b?.title, styleB = b?.style, notice = if (b == null) noSecond(specTitle(other), "near now", why) else it.notice) }
        } else if (_state.value.paneB != null) update { it.copy(paneB = null, gpuB = null, titleB = null, styleB = null) }
        _state.value.crosshair?.let { (fx, fy) -> onTap(fx, fy) }
    }

    fun setUnderTemp(on: Boolean) = setUnder { it.copy(underTemp = on) }
    fun setUnderFill(id: String) = setUnder { it.copy(underFill = id, underTemp = true) }      // (choosing a field turns the fill on)
    fun setUnderBarbs(kind: String) = setUnder { it.copy(underBarbs = kind) }
    fun setUnderDew(on: Boolean) = setUnder { it.copy(underDew = on) }
    fun setUnderTLines(on: Boolean) = setUnder { it.copy(underTLines = on) }
    fun setUnderRh(on: Boolean) = setUnder { it.copy(underRh = on) }
    fun setUnderHeight(on: Boolean) = setUnder { it.copy(underHeight = on) }
    fun setUnderHeight850(on: Boolean) = setUnder { it.copy(underHeight850 = on) }

    /** The weakest shear the main rotation picture draws (a style change: the decoded windows stay). */
    fun setRotationMin(value: Double) {
        prefs.edit { putFloat("mrms_rot_min", value.toFloat()) }
        update { it.copy(rotationMin = value) }
        if (shown != null && !_state.value.playing) showFrame()
    }

    /** Turns the radar-echo check of rotation on or off; the windows already decoded are let go (they were masked, or not, the other way). */
    fun setRotationEcho(on: Boolean) {
        prefs.edit { putBoolean("mrms_rot_echo", on) }
        update { it.copy(rotationEcho = on) }
        decoded.clear(); around.clear()
        if (shown != null && !_state.value.playing) showFrame()
    }

    /** Turns the VIL check of rotation on or off, the same way. */
    fun setRotationVil(on: Boolean) {
        prefs.edit { putBoolean("mrms_rot_vil", on) }
        update { it.copy(rotationVil = on) }
        decoded.clear(); around.clear()
        if (shown != null && !_state.value.playing) showFrame()
    }

    // winter mode's forecast ice, by the hour (a loop crosses an hour or two); a null value: asked, and nothing covers it
    private val iceHours = HashMap<Long, simplemodelview.IceArea?>()
    private var iceJob: Job? = null
    private var iceFailed = 0L
    private fun iceHour(at: Long) = (at + 1800) / 3600 * 3600
    private fun iceFor(at: Long): simplemodelview.IceArea? = if (_state.value.winter && WinterRadar.applies(_state.value.product)) iceHours[iceHour(at)] else null

    /** Reads the ice forecast of the hours on show that are not held yet, then draws again. Says which forecast, or that there is none: no hatching must not read as no ice. */
    private fun wantIce() {
        val st = _state.value
        if (!st.winter || !WinterRadar.applies(st.product)) return
        val at = st.file?.validTime ?: return
        val hours = (st.files.map { iceHour(it.validTime) } + iceHour(at)).distinct().filter { it !in iceHours }.takeLast(8)
        if (hours.isEmpty()) { noteIce(at); return }
        // (a failed read is not asked again with every redraw)
        if (iceJob?.isActive == true || System.currentTimeMillis() - iceFailed < 60_000) return
        update { it.copy(iceNote = "Ice forecast loading\u2026") }
        iceJob = viewModelScope.launch {
            try {
                for (hour in hours.asReversed()) iceHours[hour] = withMemory { withContext(Dispatchers.Default) { simplemodelview.WinterIce.load(AppContainer.nbm, core, hour, System.currentTimeMillis() / 1000) } }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                iceFailed = System.currentTimeMillis()
                update { it.copy(iceNote = "Ice forecast could not be read") }
                return@launch
            } catch (_: OutOfMemoryError) {
                update { it.copy(iceNote = "Ice forecast left out: not enough memory") }
                return@launch
            }
            noteIce(_state.value.file?.validTime ?: at)
            if (shown != null && !_state.value.playing) { if (_state.value.globe) requestGlobe(coarse = false) else showFrame() }
        }
    }

    private fun noteIce(at: Long) {
        if (iceHour(at) !in iceHours) return
        val ice = iceHours[iceHour(at)]
        val note = when {
            ice == null -> "No ice forecast for this time"
            ice.freezingRain.isEmpty() && ice.sleet.isEmpty() -> "No ice areas in the NBM forecast, which often misses light ice"
            else -> "Hatched: NBM forecast, a rough guide: freezing rain pink /, sleet purple \\"
        }
        if (_state.value.iceNote != note) update { it.copy(iceNote = note) }
    }

    /** Turns winter mode on or off; the windows already decoded are let go (their values carry the type, or do not). */
    fun setWinter(on: Boolean) {
        prefs.edit { putBoolean("mrms_winter", on) }
        update { it.copy(winter = on, readout = null, crosshair = null, tapLatLon = null) }
        decoded.clear(); around.clear()
        if (shown != null && !_state.value.playing) { if (_state.value.globe) requestGlobe(coarse = false) else showFrame() }
    }

    /** The radar over the synoptic picture in one step: the temperature fill and the 500 mb height lines, and no other surface lines. */
    fun setSynoptic() = setUnder { it.copy(underTemp = true, underFill = Underlay.DEFAULT_FILL, underHeight = true, underDew = false, underTLines = false, underRh = false) }

    private fun setUnder(change: (MrmsState) -> MrmsState) {
        update(change)
        val st = _state.value
        prefs.edit { putBoolean("mrms_under_t", st.underTemp).putBoolean("mrms_under_td", st.underDew).putBoolean("mrms_under_tl", st.underTLines).putBoolean("mrms_under_rh", st.underRh).putBoolean("mrms_under_z500", st.underHeight).putBoolean("mrms_under_z850", st.underHeight850).putString("mrms_under_field", st.underFill).putString("mrms_under_barbs", st.underBarbs) }
        if (shown != null && !_state.value.playing) showFrame()
    }

    /** The surface file for a scan (the newest analysis at or before it), or null when there is none (or no network). */
    private suspend fun underPick(base: MrmsFile): SurfacePick? =
        try { surface.pick(base.validTime, System.currentTimeMillis() / 1000) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** The grid the surface fields are put on for a picture's grid: cells of the analysis' own size (2.5 km: it needs no 1 km cells, and nothing is lost). The picture's own when it is not finer. */
    private fun underGridFor(grid: Grid): Grid = synchronized(underGrids) {
        underGrids[grid.id]?.let { return@synchronized it }
        val a = core.gridToLatLon(grid, grid.columns / 2.0, grid.rows / 2.0)
        val b = core.gridToLatLon(grid, grid.columns / 2.0 + 1.0, grid.rows / 2.0)
        val cellMeters = 111_000.0 * Math.hypot(b[0] - a[0], (b[1] - a[1]) * Math.cos(Math.toRadians(a[0])))
        val g = if (cellMeters >= 2500.0) grid
            else (try { core.planLambertCrop(grid, 0.0, 0.0, grid.columns - 1.0, grid.rows - 1.0, 2500.0) } catch (e: Exception) { null }) ?: grid
        underGrids[grid.id] = g
        while (underGrids.size > 8) underGrids.remove(underGrids.keys.first())
        g
    }

    /** Where the whole of [coarse] lies on the picture of [v], in its pixels (both grids are in the same projection: a scale and a shift). */
    private fun rectOn(coarse: Grid, v: View): android.graphics.RectF {
        if (coarse.id == v.grid.id) return android.graphics.RectF(0f, 0f, v.pixelWidth.toFloat(), v.pixelHeight.toFloat())
        val sw = core.gridToLatLon(coarse, -0.5, -0.5)
        val ne = core.gridToLatLon(coarse, coarse.columns - 0.5, coarse.rows - 0.5)
        val a = core.latLonToGrid(v.grid, sw[0], sw[1])
        val b = core.latLonToGrid(v.grid, ne[0], ne[1])
        val s = v.scale.toDouble() / v.step
        fun x(c: Double) = ((c - v.col0 + 0.5) * s).toFloat()
        fun y(r: Double) = ((v.row0 + v.rows - 0.5 - r) * s).toFloat()
        return android.graphics.RectF(x(a[0]), y(b[1]), x(b[0]), y(a[1]))
    }

    private val underEarly = java.util.concurrent.ConcurrentHashMap<String, Deferred<GridField?>>()     // surface fields being decoded ahead of their use

    /**
     * Starts decoding the surface temperature, and the dewpoint when it is shown, beside the picture's own field, so a step does not wait for one after another.
     * [underField] takes them; null there (it could not be had) means it tries again itself.
     */
    private fun startUnder(st: MrmsState, file: MrmsFile) {
        underEarly.values.forEach { it.cancel() }
        underEarly.clear()
        if (!st.underAny) return
        val dew = st.underDew || st.underRh || (st.underTemp && st.underFill == "td2m_anl")
        viewModelScope.launch {
            val pick = underPick(file) ?: return@launch
            for (isDew in if (dew) listOf(false, true) else listOf(false)) {
                val have = synchronized(underValues) { underValues.keys.any { it.startsWith("${pick.url}|${if (isDew) "td" else "t"}|") } }
                if (have) continue
                underEarly["${pick.url}|$isDew"] = viewModelScope.async(Dispatchers.IO) {
                    try { if (isDew) surface.dewpoint(pick) else surface.temperature(pick) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                }
            }
        }
    }

    /** One surface field of [pick] put on [grid] (C), downloaded and decoded as needed; null when it cannot be had. */
    private suspend fun underField(pick: SurfacePick, dew: Boolean, grid: Grid): FloatArray? {
        val key = "${pick.url}|${if (dew) "td" else "t"}|${grid.id}"
        synchronized(underValues) { underValues[key] }?.let { return it }
        val values = try {
            val field = underEarly.remove("${pick.url}|$dew")?.await() ?: withContext(Dispatchers.IO) { if (dew) surface.dewpoint(pick) else surface.temperature(pick) }
            withContext(Dispatchers.Default) { core.reproject(field.values, field.grid, grid) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null } catch (_: OutOfMemoryError) { return null }
        synchronized(underValues) { underValues[key] = values; while (underValues.size > 8) underValues.remove(underValues.keys.first()) }
        return values
    }

    private class UnderTemp(val values: FloatArray, val grid: Grid, val pick: SurfacePick)

    /** The surface temperature for a scan on [grid], or null when there is none near it. */
    private suspend fun underTemp(base: MrmsFile, grid: Grid): UnderTemp? {
        val pick = underPick(base) ?: return null
        return underField(pick, false, grid)?.let { UnderTemp(it, grid, pick) }
    }

    /** The dewpoint of the same file as [t], on its grid. */
    private suspend fun underDew(t: UnderTemp): FloatArray? = underField(t.pick, true, t.grid)

    private fun tempStyle() = MrmsCatalog.byId(Underlay.TEMP_STYLE)?.let { styleOf(it) } ?: Style()

    /** The field of the fill: its values on the surface grid, how they are colored, and its name in the read-out; [celsius] says they are temperatures in C. */
    private class UnderFill(val values: FloatArray, val style: Style, val title: String, val celsius: Boolean)

    /** The chosen fill for [t]'s analysis, or null when its field cannot be had. The temperature and dewpoint follow the page's units; the others are the analysis page's. */
    private suspend fun underFillField(st: MrmsState, t: UnderTemp): UnderFill? {
        if (st.underFill == Underlay.DEFAULT_FILL) return UnderFill(t.values, tempStyle(), "T", true)
        if (st.underFill == "td2m_anl") return underDew(t)?.let { UnderFill(it, tempStyle(), "Td", true) }
        val product = AnalysisCatalog.byId(st.underFill) ?: return null
        val key = "${t.pick.url}|${product.id}|${t.grid.id}"
        val cached = synchronized(underValues) { underValues[key] }
        val values = cached ?: try {
            val raw = withContext(Dispatchers.IO) { product.needs.map { surface.raw(t.pick, it) } }
            withContext(Dispatchers.Default) { core.reproject(product.make(raw.map { it.values }), raw[0].grid, t.grid) }
                .also { v -> synchronized(underValues) { underValues[key] = v; while (underValues.size > 8) underValues.remove(underValues.keys.first()) } }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null } catch (_: OutOfMemoryError) { return null }
        return UnderFill(values, product.style, product.title, false)
    }

    private val underWinds = LinkedHashMap<String, SurfaceWind>(4, 0.75f, true)

    /** The barbs of [t]'s analysis (the wind, with a red barb under each for the gust's excess for "gust"), or null when they are off or cannot be had. */
    private suspend fun underWind(st: MrmsState, t: UnderTemp, loop: Boolean = false): SurfaceWind? {
        if (st.underBarbs == "off") return null
        if (loop) return loopWind(st, t.pick)
        val key = "${t.pick.url}|${st.underBarbs}"
        synchronized(underWinds) { underWinds[key] }?.let { return it }
        val wind = Timings.timed("surface wind read") { try {
            // the gust choice draws the sustained wind as barbs with the gust (a second analysis download) as a red number under each
            val (from, speed) = withContext(Dispatchers.IO) { surface.raw(t.pick, "WDIR") to surface.raw(t.pick, "WIND") }
            val gust = if (st.underBarbs == "gust") withContext(Dispatchers.IO) { surface.raw(t.pick, "GUST") } else null
            withContext(Dispatchers.Default) { SurfaceWind(from.grid, Underlay.windPlanes(from.values, speed.values), gust?.let { Underlay.windPlanes(from.values, it.values) }) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null } catch (_: OutOfMemoryError) { return null } }
        // only one is kept: each is 60 MB on the analysis' grid (120 with the gust), and three of them in a loop took the heap most of the way to its limit
        synchronized(underWinds) { underWinds.clear(); underWinds[key] = wind }
        synchronized(movingWinds) { movingWinds.keys.removeAll { it.first !== wind } }          // (their keys would hold the old winds)
        return wind
    }

    /** The winds of a loop's analyses, small enough to keep them all (about 2 MB each, twice that with the gust); [loopWindLock] so that a frame and the reading ahead do not both read one. */
    private class LoopWind(val grid: Grid, val wind: simplemodelview.PackedWind, val gust: simplemodelview.PackedWind?) { val bytes get() = wind.bytes + (gust?.bytes ?: 0) }
    private val loopWinds = LinkedHashMap<String, LoopWind>(16, 0.75f, true)
    private val loopWindLock = kotlinx.coroutines.sync.Mutex()

    /**
     * The barbs of a playing loop for [pick]'s analysis, on every third cell or so of it ([LOOP_WIND_CELL]): read once, ahead of its frame, and kept for the next time round.
     * The whole analysis is 60 MB unpacked, so only one could be kept, and each new one held the loop up while it was read.
     */
    private suspend fun loopWind(st: MrmsState, pick: SurfacePick): SurfaceWind? {
        val key = "${pick.url}|${st.underBarbs}"
        synchronized(underWinds) { underWinds["$key|loop"] }?.let { return it }
        val kept = keepLoopWind(st, pick) ?: return null
        val wind = withContext(Dispatchers.Default) { SurfaceWind(kept.grid, kept.wind.planes(), kept.gust?.planes()) }
        synchronized(underWinds) { underWinds.clear(); underWinds["$key|loop"] = wind }
        synchronized(movingWinds) { movingWinds.keys.removeAll { it.first !== wind } }
        return wind
    }

    private suspend fun keepLoopWind(st: MrmsState, pick: SurfacePick): LoopWind? = loopWindLock.withLock {
        val key = "${pick.url}|${st.underBarbs}"
        synchronized(loopWinds) { loopWinds[key] }?.let { return it }
        val read = try {
            Timings.timed("surface wind read") {
                suspend fun raw(name: String) = withContext(Dispatchers.IO) { surface.raw(pick, name) }
                val from = raw("WDIR")
                val grid = loopWindGrid(from.grid)
                suspend fun packed(name: String): simplemodelview.PackedWind {
                    val speed = raw(name)
                    return withContext(Dispatchers.Default) {
                        val planes = Underlay.windPlanes(from.values, speed.values)
                        val n = from.grid.cells
                        fun part(k: Int) = core.reproject(planes.copyOfRange(n * k, n * (k + 1)), from.grid, grid)
                        simplemodelview.PackedWind.of(part(WindProducts.U), part(WindProducts.V))
                    }
                }
                LoopWind(grid, packed("WIND"), if (st.underBarbs == "gust") packed("GUST") else null)
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return null } catch (_: OutOfMemoryError) { return null }
        synchronized(loopWinds) {
            loopWinds[key] = read
            while (loopWinds.size > 1 && loopWinds.values.sumOf { it.bytes } > LOOP_WIND_BYTES) loopWinds.remove(loopWinds.keys.first())
        }
        read
    }

    private var loopGrid: Pair<Int, Grid>? = null

    /** The coarser grid the loop's winds are kept on, over the same area as the analysis' own ([grid]). */
    private fun loopWindGrid(grid: Grid): Grid = loopGrid?.takeIf { it.first == grid.id }?.second
        ?: ((try { core.planLambertCrop(grid, 0.0, 0.0, grid.columns - 1.0, grid.rows - 1.0, LOOP_WIND_CELL) } catch (_: Exception) { null }) ?: grid).also { loopGrid = grid.id to it }

    private val movingWinds = LinkedHashMap<Pair<SurfaceWind, View>, simplemodelview.ParticleWind>(4, 0.75f, true)

    /**
     * The analysis' wind as moving particles over [v]: its winds are true east / north on the analysis' own grid, so each is looked up and turned into the
     * picture's axes ([simplemodelview.earthWindOn]); kept for the last few pictures.
     */
    private suspend fun movingWind(wind: SurfaceWind, v: View): GpuParticles {
        val key = wind to v
        val pw = synchronized(movingWinds) { movingWinds[key] } ?: withContext(Dispatchers.Default) {
            val cells = wind.grid.cells
            simplemodelview.earthWindOn(core, wind.grid, wind.planes, wind.planes, cells * WindProducts.U, cells * WindProducts.V, v)
        }.also { pw -> synchronized(movingWinds) { movingWinds[key] = pw; while (movingWinds.size > 3) movingWinds.remove(movingWinds.keys.first()) } }
        return GpuParticles.of(pw, dark, _state.value.settings)
    }

    private fun fillShown(t: UnderTemp, f: UnderFill) =
        ShownOverlay(f.title, Product("surface_fill", "Surface ${f.title}", MrmsCatalog.MODEL, f.style, hasMembers = false, timeDimension = null, grid = t.grid)) { f.values }

    /** The coldest and warmest (lowest and highest) of a fill, in the unit its legend shows. */
    private fun fillMarks(f: UnderFill): List<Float> {
        if (f.celsius) return tempMarks(f.values)
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (v in f.values) if (!v.isNaN()) { if (v < lo) lo = v; if (v > hi) hi = v }
        return if (lo > hi) emptyList() else listOf(lo, hi)
    }

    /**
     * The fill as a picture of its own grid, translucent, stretched over [dst] of the picture. Three pixels to a cell, the values smoothed between the cells, so the edges
     * of the color bands stay sharp (a pixel to a cell, stretched, blurred them); fewer when the picture would pass about six million pixels.
     */
    private suspend fun underFill(grid: Grid, f: UnderFill, dst: android.graphics.RectF): Overlay {
        val scale = pixelScale(grid, most = 3)
        val view = View("under", 0, 0, grid.columns, grid.rows, scale, 1, grid)
        val argb = IntArray(view.pixelWidth * view.pixelHeight)
        withContext(Dispatchers.Default) { Timings.timed("surface fill picture") { core.render(f.values, view, f.style.copy(opacity = Underlay.FILL_OPACITY), IntArray(10), argb) } }
        return Overlay(Bitmap.createBitmap(argb, view.pixelWidth, view.pixelHeight, Bitmap.Config.ARGB_8888), dst, bold = false, source = OverlaySource(f.values, f.style.copy(opacity = Underlay.FILL_OPACITY), grid, smooth = true))
    }

    private class LaidBarbs(val wind: SurfaceWind, val view: View, val dark: Boolean, val density: Int, val layers: List<GpuLayer>)
    private var lastBarbs: LaidBarbs? = null

    /** The analysis' barbs over the picture of [v], laid out again only for another analysis, view, theme or density. */
    private fun barbsFor(wind: SurfaceWind, v: View, density: Int): List<GpuLayer>? {
        lastBarbs?.let { if (it.wind === wind && it.view == v && it.dark == dark && it.density == density) return it.layers }
        return Timings.timed("surface barbs") { gpu.surfaceWindBarbs(wind, v, dark, density) }.also { lastBarbs = it?.let { l -> LaidBarbs(wind, v, dark, density, l) } }
    }

    private var lastFill: Triple<UnderFill, View, GpuField>? = null

    /** The fill as a GPU field over the picture of [v]: the last one again while the analysis, its colors and the view are the same (a loop's scans of a quarter hour), so it is sent to the GPU once. */
    private fun fillGpuFor(grid: Grid, f: UnderFill, v: View): GpuField? {
        lastFill?.let { (was, view, field) -> if (was.values === f.values && was.style == f.style && view == v) return field }
        return gpu.fieldOn(f.style.copy(opacity = Underlay.FILL_OPACITY), f.values, grid, v, rectOn(grid, v), 0, true).also { lastFill = it?.let { g -> Triple(f, v, g) } }
    }

    private fun dewLines(t: UnderTemp, td: FloatArray, dst: android.graphics.RectF?) =
        FieldLines(td, t.grid, tempStyle(), Underlay.dewpointSpec(_state.value.units.celsius), "td|${t.pick.url}|${t.grid.id}", dst, name = "Dewpoint")

    private fun tempShown(t: UnderTemp) =
        ShownOverlay("T", Product("surface_t", "Surface temperature", MrmsCatalog.MODEL, tempStyle(), hasMembers = false, timeDimension = null, grid = t.grid)) { t.values }

    private fun dewShown(t: UnderTemp, td: FloatArray) =
        ShownOverlay("Td", Product("surface_td", "Surface dewpoint", MrmsCatalog.MODEL, tempStyle(), hasMembers = false, timeDimension = null, grid = t.grid)) { td }

    private fun humidityStyle() = Style(units = "%", digits = 0)

    private fun rhShown(t: UnderTemp, rh: FloatArray) =
        ShownOverlay("RH", Product("surface_rh", "Surface relative humidity", MrmsCatalog.MODEL, humidityStyle(), hasMembers = false, timeDimension = null, grid = t.grid)) { rh }

    /**
     * The surface line layers that are on, drawn over [dst] (null: the globe): the temperature (the file's own field), the dewpoint, and the relative humidity worked out from
     * both. Their read-out entries come with them. A field that cannot be had is left out and named in [missing].
     */
    private class UnderLineSet(val lines: List<FieldLines>, val shown: List<ShownOverlay>, val missing: List<String>, val info: List<String> = emptyList())

    private suspend fun underLineSet(st: MrmsState, t: UnderTemp, dst: android.graphics.RectF?): UnderLineSet {
        val lines = ArrayList<FieldLines>(); val shown = ArrayList<ShownOverlay>(); val missing = ArrayList<String>(); val info = ArrayList<String>()
        val td = if (st.underDew || st.underRh) underDew(t) else null
        if (st.underTLines) {
            lines += FieldLines(t.values, t.grid, tempStyle(), Underlay.temperatureSpec(st.units.celsius), "tl|${t.pick.url}|${t.grid.id}", dst, name = "Temperature")
            shown += tempShown(t)
        }
        if (st.underDew) { if (td == null) missing += "dewpoint" else { lines += dewLines(t, td, dst); shown += dewShown(t, td) } }
        if (st.underRh) {
            if (td == null) missing += "humidity"
            else {
                val rh = withContext(Dispatchers.Default) { Underlay.relativeHumidity(t.values, td) }
                lines += FieldLines(rh, t.grid, humidityStyle(), Underlay.humiditySpec(), "rh|${t.pick.url}|${t.grid.id}", dst, name = "Relative humidity")
                shown += rhShown(t, rh)
            }
        }
        if (st.underHeight) {
            val z = underHeight(t, 500)
            if (z == null) missing += "500 mb height"
            else {
                val spec = Contours.specFor("z500", "m")!!
                lines += FieldLines(z.values, z.grid, Style(), spec, "z5|${z.run}|${t.pick.valid / 3600}|${z.grid.id}", dst, name = "500 mb height")
                info += "500 mb REFS ${z.run.takeLast(3)} +${z.lead} h"
                shown += ShownOverlay("500 mb", Product("surface_z500", "500 mb height (REFS ${z.run}, +${z.lead} h)", MrmsCatalog.MODEL, Style(units = "m", digits = 0), hasMembers = false, timeDimension = null, grid = z.grid)) { z.values }
            }
        }
        if (st.underHeight850) {
            val z = underHeight(t, 850)
            if (z == null) missing += "850 mb height"
            else {
                val spec = Contours.specFor("z850", "m")!!.copy(color = HEIGHT850_COLOR)
                lines += FieldLines(z.values, z.grid, Style(), spec, "z8|${z.run}|${t.pick.valid / 3600}|${z.grid.id}", dst, name = "850 mb height")
                info += "850 mb REFS ${z.run.takeLast(3)} +${z.lead} h"
                shown += ShownOverlay("850 mb", Product("surface_z850", "850 mb height (REFS ${z.run}, +${z.lead} h)", MrmsCatalog.MODEL, Style(units = "m", digits = 0), hasMembers = false, timeDimension = null, grid = z.grid)) { z.values }
            }
        }
        return UnderLineSet(lines, shown, missing, info)
    }

    private val heights = SynopticHeights(AppContainer.repo)

    // ---- REFS guidance over the picture ----
    private val guidanceDrawer = GuidanceDrawer()

    fun setRefsGuidance(guidance: simplemodelview.RefsGuidance?) {
        prefs.edit { putString("mrms_refs", guidance?.productId ?: "") }
        update { it.copy(refsGuidance = guidance) }
        showFrame()
    }

    /** The guidance chosen, for the time of a scan (see [GuidanceDrawer.at]); null when off, or when no run has it. */
    private suspend fun guidanceLines(st: MrmsState, time: Long, target: Grid?, dst: android.graphics.RectF?): GuidanceLines? =
        st.refsGuidance?.let { guidanceDrawer.at(it, time, target, dst) }

    private val heightCache = LinkedHashMap<String, SynopticHeight?>()

    /** The REFS 500 mb height for the hour of [t]'s analysis, put on [t]'s grid (the lines are drawn from a field on the picture's own grid). */
    private suspend fun underHeight(t: UnderTemp, level: Int): SynopticHeight? {
        val key = "$level|${t.pick.valid / 3600}|${t.grid.id}"
        synchronized(heightCache) { if (heightCache.containsKey(key)) return heightCache[key] }
        val z = heights.at(t.pick.valid, System.currentTimeMillis() / 1000, level)?.let { raw ->
            try { SynopticHeight(withContext(Dispatchers.Default) { core.reproject(raw.values, raw.grid, t.grid) }, t.grid, raw.run, raw.lead, raw.valid) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }
        if (z != null) synchronized(heightCache) { heightCache[key] = z; while (heightCache.size > 6) heightCache.remove(heightCache.keys.first()) }
        return z
    }

    /** The surface layers of one flat picture, all at once (a zoomed-in detail, an export). */
    private class UnderParts(val fill: Overlay?, val lines: List<FieldLines>, val wind: SurfaceWind? = null, val fillKey: ColorKey? = null)

    private suspend fun underParts(base: MrmsFile, v: View, st: MrmsState = _state.value): UnderParts {
        val coarse = underGridFor(v.grid)
        val guide = guidanceLines(st, base.validTime, coarse, rectOn(coarse, v))
        guide?.let { exportSources["refs|${base.validTime}"] = it.note }
        val guided = listOfNotNull(guide?.lines)
        if (!st.underAny) return UnderParts(null, guided)
        val t = underTemp(base, coarse) ?: return UnderParts(null, guided)
        exportSources["surface|${base.validTime}"] = t.pick.label
        val dst = rectOn(t.grid, v)
        val field = if (st.underTemp) underFillField(st, t) else null
        val fill = field?.let { underFill(t.grid, it, dst) }
        val key = field?.let { ColorKey("${AnalysisCatalog.byId(st.underFill)?.title ?: "Surface"} (fill)", it.style, fillMarks(it)) }
        return UnderParts(fill, underLineSet(st, t, dst).lines + guided, underWind(st, t), key)
    }

    /** The coldest and warmest of a temperature field (given in C) in the chosen unit: " · T 12 to 68 F"; empty when there is none. */
    private fun tempMarks(values: FloatArray): List<Float> {
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (v in values) if (!v.isNaN()) { if (v < lo) lo = v; if (v > hi) hi = v }
        if (lo > hi) return emptyList()
        val c = _state.value.units.celsius
        fun f(x: Float) = (if (c) x else x * 9f / 5f + 32f)
        return listOf(f(lo), f(hi))
    }

    private fun noFill(st: MrmsState) = "no ${AnalysisCatalog.byId(st.underFill)?.title?.lowercase() ?: "fill"}"
    private fun noWind(st: MrmsState) = if (st.underBarbs == "moving") "no surface wind" else "no ${st.underBarbs} barbs"

    private fun joinInfo(overlays: String?, under: List<String>): String? =
        (listOfNotNull(overlays) + under).joinToString("  \u00B7  ").ifEmpty { null }

    fun pickSector(sector: Sector) {
        prefs.edit { putString("mrms_sector", sector.name) }
        stopPlaying()
        update { it.copy(sector = sector, globe = false, crosshair = null, readout = null, tapLatLon = null) }
        showFrame()
    }

    fun pickIndex(index: Int) {
        update { it.copy(index = index.coerceIn(0, maxOf(0, it.files.size - 1))) }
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
        val next = simplemodelview.preloadFrames(st.files.indices.toList(), st.index, forward)
        preloadJob = viewModelScope.launch {
            for (i in next) {
                val file = st.files[i]
                try { repo.prefetch(file) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                for (layer in st.overlays) overlayFile(layer, file, st)?.let { f -> try { repo.prefetch(f) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
                if (st.underAny) underPick(file)?.let { pick -> try { surface.prefetch(pick) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
                st.refsGuidance?.let { guidanceDrawer.ready(it, file.validTime) }
                if (st.alertKinds.isNotEmpty()) alertShapesFor(file, st)      // a past time's warnings are read from the archive: done here, not at the step
                try { ready(st, file) } catch (e: CancellationException) { throw e } catch (_: Exception) { } catch (_: OutOfMemoryError) { decoded.clear(); around.clear() }
            }
        }
    }

    /**
     * A frame next to the shown one that takes long to put together (an analysis, or radar with analysis layers), made ready as far as it can be without drawing it:
     * its field and the surface layers over it decoded and kept, their lines traced. Stepping to it then only has the picture to draw.
     */
    private suspend fun ready(st: MrmsState, file: MrmsFile) {
        val product = st.product
        if (product.analysisId == null && !st.underAny) return
        if (st.globe) {
            val grid = decode(product, file, "globe", globeBox, globeStep(product), quiet = true).window.grid
            if (st.underAny) underTemp(file, grid)
            return
        }
        startUnder(st, file)
        val sector = st.sector
        val grid = decode(product, file, sector.name, sectorBox(sector), stepFor(product, sector), target = FrameTarget.Planned, quiet = true).window.grid
        if (!st.underAny) return
        val v = View(sector.name, 0, 0, grid.columns, grid.rows, pixelScale(grid), 1, grid)
        val t = underTemp(file, underGridFor(grid)) ?: return
        if (st.underTemp) underFillField(st, t)
        if (st.underLines) {
            val lines = underLineSet(st, t, rectOn(t.grid, v)).lines
            withContext(Dispatchers.Default) { for (f in lines) renderer.prepare(f, v) }
        }
        if (st.underBarbs != "off") underWind(st, t)
    }

    private fun showFrame() {
        wantIce()
        // no scan list yet: the load reading it draws with what is chosen by then; one that was cut off (the page was left) starts again
        if (listJob != null && _state.value.rainSince == null) {
            if (listJob?.isActive != true) load()
            return
        }
        frameJob?.cancel()
        preloadJob?.cancel()
        frameJob = viewModelScope.launch {
            try { showCurrent(); preload() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e.message) }
        }
    }

    // a meso sector keeps every cell of the files (1 km, rotation 500 m); the whole of CONUS is too wide for that, and gets finer cells as it is zoomed into (see scheduleDetail)
    private fun stepFor(product: MrmsProduct, sector: Sector) =
        mrmsStep(product.cellDegrees, sector.west, sector.east, if (sector.east - sector.west > 30.0) 3500 else 3000)

    // the globe shows everything the files cover (20-55 N, 130-60 W) at about 1400 cells across
    private val globeBox = doubleArrayOf(-130.0, 20.0, -60.0, 55.0)
    private fun globeStep(product: MrmsProduct) = mrmsStep(product.cellDegrees, globeBox[0], globeBox[2], 1400)

    /** The decoded window of [file] for a box and step: cached for the shown sector and the globe, decoded on demand otherwise. */
    private suspend fun decode(
        product: MrmsProduct, file: MrmsFile, label: String, box: DoubleArray, step: Int, cache: Boolean = true, target: FrameTarget = FrameTarget.LatLon,
        quiet: Boolean = false,      // read ahead: the page says nothing about it
    ): MrmsFrame {
        val echo = _state.value.rotationEcho && MrmsCatalog.echoGated(product)
        // the main pictures only: the radar used as an overlay, for a rain total or for the rotation check keeps its plain values
        val winter = winterOn(product) && !label.startsWith("echo|") && !label.startsWith("rain|") && "overlay" !in label
        val vil = if (_state.value.rotationVil) MrmsCatalog.vilGateId(product) else null
        var key = "${file.key}|$label|$step" + (if (echo) "|echo" else if (winter) "|winter" else "") + if (vil != null) "|vil" else ""
        if (cache) decoded[key]?.let { return it }
        val analysis = product.analysisId != null
        val f = try {
            if (label.startsWith("detail") && target is FrameTarget.Onto && !analysis) fromAround(product, file, box, step, target.grid)
            else withMemory { withContext(Dispatchers.Default) { Timings.timed("data") { repo.loadFrame(product, file, box[0], box[1], box[2], box[3], step, target, if (analysis && !quiet) { t -> update { it.copy(loadStatus = t) } } else { _ -> }) } } }
        } finally { if (analysis && !quiet) update { it.copy(loadStatus = null) } }
        if (echo) dropWithoutEcho(f, product, file, step)
        if (vil != null) dropAwayFromVil(f, product, vil, file, step)
        // without its type file the frame stays plain and is not kept, so that the next look tries again
        val typed = !winter || foldType(f, product, file, step)
        if (winter && !quiet) { if (typed) untyped.remove(file.key) else untyped.add(file.key) }
        if (cache && typed) { decoded[key] = f; trimCache() }
        return f
    }

    /** [box] of [file] on [grid], cut from the cells kept around the last redraw when they cover it; read from the file, with a new margin, when they do not. */
    private suspend fun fromAround(product: MrmsProduct, file: MrmsFile, box: DoubleArray, step: Int, grid: Grid): MrmsFrame {
        val key = "${file.key}|$step"
        val kept = around[key]?.takeIf { it.box[0] <= box[0] && it.box[1] <= box[1] && it.box[2] >= box[2] && it.box[3] >= box[3] }
        val window = kept?.window ?: run {
            val width = box[2] - box[0]; val height = box[3] - box[1]
            val cell = product.cellDegrees * step
            // one box width and height on each side (nine times the area), or less of a margin when that would be more cells than are kept for one field
            val margin = ((sqrt(AROUND_CELLS / (width / cell * (height / cell))) - 1.0) / 2.0).coerceIn(0.0, 1.0)
            val wide = doubleArrayOf(box[0] - width * margin, box[1] - height * margin, box[2] + width * margin, box[3] + height * margin)
            val read = withMemory { withContext(Dispatchers.Default) { Timings.timed("data") { repo.loadFrame(product, file, wide[0], wide[1], wide[2], wide[3], step) } } }.window
            if (read.values.size <= AROUND_CELLS) {
                around[key] = Around(wide, read)
                var total = around.values.sumOf { it.window.values.size }
                val oldest = around.entries.iterator()
                while (total > 2 * AROUND_CELLS && oldest.hasNext()) { total -= oldest.next().value.window.values.size; oldest.remove() }
            }
            read
        }
        val values = withContext(Dispatchers.Default) { core.reproject(window.values, window.grid, grid) }
        return MrmsFrame(MrmsWindow(grid, values, window.validTime, window.sourceCellDegrees), file)
    }

    /** Winter mode: the scans drawn without their precipitation type, all in the rain colors (the page says so: snow must not pass for rain). */
    private val untyped = HashSet<String>()
    private fun typeNote(file: MrmsFile, product: MrmsProduct): String? =
        "No precipitation type for this scan: all drawn as rain".takeIf { winterOn(product) && file.key in untyped }

    /** Winter mode: puts MRMS' precipitation type of the scan's time into [f] (see [WinterRadar]); false when it could not be had. */
    private suspend fun foldType(f: MrmsFrame, product: MrmsProduct, file: MrmsFile, step: Int): Boolean {
        val flag = MrmsCatalog.byId(WinterRadar.FLAG_ID) ?: return false
        val grid = f.window.grid
        return try {
            val match = if (beforeListed(flag, file.validTime)) repo.fileNear(flag, file.validTime, 300)
                else gateFiles(flag).minByOrNull { Math.abs(it.validTime - file.validTime) }?.takeIf { Math.abs(it.validTime - file.validTime) <= 300 }
            if (match == null) return false
            val flagStep = maxOf(1, Math.round(step * product.cellDegrees / flag.cellDegrees).toInt())
            val types = decode(flag, match, "winter|${grid.id}", gridCoverBox(core, grid), flagStep, false, FrameTarget.Onto(grid)).window.values
            withContext(Dispatchers.Default) { WinterRadar.fold(f.window.values, types) }
            true
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }

    private val gateListings = HashMap<String, Pair<Long, List<MrmsFile>>>()

    /** The newest files of [product] (kept for a minute: every rotation frame of a loop asks). */
    private suspend fun gateFiles(product: MrmsProduct): List<MrmsFile> {
        val now = System.currentTimeMillis() / 1000
        synchronized(gateListings) { gateListings[product.id]?.let { if (now - it.first < 60) return it.second } }
        val files = try { newestScans(product, now) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
        synchronized(gateListings) { gateListings[product.id] = now to files }
        return files
    }

    /** Whether a scan at [time] is older than the newest files of [product] go back (a frame of history, an old widget picture, frames a quarter hour apart): its companion is looked up in the archive then. */
    private suspend fun beforeListed(product: MrmsProduct, time: Long, tolerance: Long = 300): Boolean =
        _state.value.history != null || gateFiles(product).firstOrNull()?.let { time < it.validTime - tolerance } == true

    /**
     * Rotation is only real where there was weather: shear with no radar echo under it is clear-air, bird or clutter noise. The cells of [f] (the shear now, or a track of the last
     * hour) are dropped where the composite reflectivity of the scan and of the hour before (the hourly maximum) never reached [MrmsCatalog.ECHO_GATE_DBZ]. When the scan's own cannot be had
     * (no network, a loop frame older than the listing) the frame is left as it is.
     */
    private suspend fun dropWithoutEcho(f: MrmsFrame, product: MrmsProduct, file: MrmsFile, step: Int) {
        val comp = MrmsCatalog.byId("MergedReflectivityQCComposite_00.50") ?: return
        val hourly = MrmsCatalog.byId("CREF_1HR_MAX_00.50") ?: return
        val grid = f.window.grid
        val box = gridCoverBox(core, grid)
        val past = beforeListed(comp, file.validTime)          // (then the echo files are those of the frame's time)
        suspend fun near(p: MrmsProduct) = try { repo.fileNear(p, file.validTime, 300) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        val compFile = if (past) near(comp) else gateFiles(comp).minByOrNull { Math.abs(it.validTime - file.validTime) }?.takeIf { Math.abs(it.validTime - file.validTime) <= 300 }
        val hourFile = if (past) near(hourly) else gateFiles(hourly).filter { it.validTime <= file.validTime + 300 }.maxByOrNull { it.validTime }?.takeIf { file.validTime - it.validTime <= 3 * 3600 }
        val gateStep = maxOf(1, Math.round(step * product.cellDegrees / comp.cellDegrees).toInt())
        if (compFile == null) return          // (the hour before alone would take away a storm that has just formed)
        val layers = listOfNotNull(comp to compFile, hourFile?.let { hourly to it }).mapNotNull { (p, gf) ->
            try { decode(p, gf, "echo|${grid.id}", box, gateStep, true, FrameTarget.Onto(grid)).window.values } catch (e: CancellationException) { throw e } catch (_: Exception) { if (p === comp) return; null }
        }
        val v = f.window.values
        val limit = MrmsCatalog.ECHO_GATE_DBZ
        withContext(Dispatchers.Default) {       // (a million cells: on the caller's thread they held up the touches)
            for (i in v.indices) {
                if (v[i].isNaN()) continue
                var seen = false
                for (l in layers) if (i < l.size && l[i] >= limit) { seen = true; break }
                if (!seen) v[i] = Float.NaN
            }
        }
    }

    /**
     * The stricter check (see [MrmsCatalog.VIL_GATE]): the cells of [f] with no VIL swath near them are dropped. The swath is written every half hour; when it cannot be had the
     * frame is left as it is.
     */
    private suspend fun dropAwayFromVil(f: MrmsFrame, product: MrmsProduct, swathId: String, file: MrmsFile, step: Int) {
        val swath = MrmsCatalog.byId(swathId) ?: return
        val grid = f.window.grid
        val match = try {
            if (beforeListed(swath, file.validTime, 1800)) repo.fileNear(swath, file.validTime, 1800)
            else gateFiles(swath).minByOrNull { Math.abs(it.validTime - file.validTime) }?.takeIf { Math.abs(it.validTime - file.validTime) <= 1800 }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return
        val swathStep = maxOf(1, Math.round(step * product.cellDegrees / swath.cellDegrees).toInt())
        // the first read of a swath takes a while: say what the wait is for
        val first = decoded["${match.key}|echo|${grid.id}|$swathStep"] == null
        if (first) update { it.copy(loadStatus = "Reading storm depth (VIL)\u2026") }
        val values = try { decode(swath, match, "echo|${grid.id}", gridCoverBox(core, grid), swathStep, true, FrameTarget.Onto(grid)).window.values }
            catch (e: CancellationException) { throw e } catch (_: Exception) { return } finally { if (first) update { it.copy(loadStatus = null) } }
        // the radius in cells of this picture, from the distance between two neighbouring cells at its middle
        val a = core.gridToLatLon(grid, grid.columns / 2.0, grid.rows / 2.0)
        val b = core.gridToLatLon(grid, grid.columns / 2.0 + 1, grid.rows / 2.0)
        val cellKm = Math.hypot((b[0] - a[0]) * 111.0, (b[1] - a[1]) * 111.0 * Math.cos(Math.toRadians(a[0])))
        val radius = if (cellKm > 0) Math.round(MrmsCatalog.VIL_GATE_KM / cellKm).toInt().coerceAtLeast(0) else 0
        withContext(Dispatchers.Default) { MrmsCatalog.dropAwayFromVil(f.window.values, values, grid.columns, radius) }
    }

    /** Runs [block]; when the heap is full it lets go of every cached window and tries once more, and then reports it as an error (not a crash). */
    private suspend fun <T> withMemory(block: suspend () -> T): T = try {
        block()
    } catch (e: OutOfMemoryError) {
        decoded.clear(); around.clear()
        System.gc()
        try { block() } catch (e: OutOfMemoryError) { throw RefsException("Not enough memory for this view. Zoom in, or turn off some overlays.") }
    }

    private fun sectorBox(sector: Sector, margin: Double = 0.05) =
        doubleArrayOf(sector.west - margin, sector.south - margin, sector.east + margin, sector.north + margin)

    /**
     * Shows the current file. The layers come in order of priority, each shown as soon as it is ready: the radar field, its overlays, the temperature
     * underneath, the dewpoint lines. A layer that is already at hand (cached) is not shown on its own; only one that has to be downloaded or decoded first
     * lets the picture so far be shown while it is fetched. A playing loop shows each frame once, whole.
     */
    /** Until there is a picture of the chosen region, its bare map stands in (stepping and changing products keep the picture there is). */
    private suspend fun placeholder() {
        val st = _state.value
        if (st.globe || st.compare || st.playing || (st.map != null && mapRegion == st.sector.name)) return
        val night = systemDark(getApplication())
        val bare = try { withContext(Dispatchers.Default) { renderer.basemap(plannedView(core, st.sector), night, if (st.settings.counties == 0 && st.sector.name == "CONUS") 2 else st.settings.counties) } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { return } catch (_: OutOfMemoryError) { return }
        if (_state.value.sector != st.sector) return
        mapRegion = st.sector.name
        update { it.copy(map = bare, detail = null, busy = true) }
    }

    private suspend fun showCurrent() {
        val asked = _state.value.file
        try { paintCurrent() } catch (e: simplemodelview.RefsException) {
            if (e.message != simplemodelview.NO_ANALYSIS || asked == null) throw e
            // no picture stands under a time that has none; the arrows and the loop go on to the times that do
            shown = null
            update { it.copy(busy = false, map = null, paneB = null, detail = null, missing = it.missing + asked.validTime) }
        }
    }

    private suspend fun paintCurrent() {
        val st = _state.value
        if (st.rainSince != null) { showRain(st, st.rainSince); return }
        val file = st.file ?: return
        val product = st.product
        update { it.copy(busy = true, error = null) }
        placeholder()
        val progressive = !st.playing
        if (st.globe) {
            outlook.want(file.validTime)
            if (st.playing) AppContainer.stormMotion.ensure(file.validTime) else AppContainer.stormMotion.want(file.validTime)
            if (st.playing) AppContainer.lightning.ensure(file.validTime) else AppContainer.lightning.want(file.validTime)
            if (st.playing) AppContainer.extras.ensure(file.validTime) else AppContainer.extras.want(file.validTime)
            val frame = decode(product, file, "globe", globeBox, globeStep(product))
            update { it.copy(frameSource = frame.source) }
            val grid = frame.window.grid
            shownGrid = grid
            shown = synthetic(product, grid) to frame.window.values
            globeDetail = null; globeDetailJob?.cancel()
            globeLayers = emptyList(); globeUnder = null; globeLines = emptyList(); globeWind = null; globeReports = emptyList(); shownPlots = emptyList(); shownOverlays = emptyList()
            update { it.copy(style = baseStyle(product), cellKilometers = frame.window.sourceCellDegrees * globeStep(product) * 111.0) }
            var dirty = true
            val under = ArrayList<ShownOverlay>()
            var overlayShown: List<ShownOverlay> = emptyList()
            var globeFillStyle: Style? = null
            var globeOverlayNote: String? = null
            val globeUnderNotes = arrayListOf(*listOfNotNull(typeNote(file, product)).toTypedArray())
            suspend fun paint(final: Boolean) {
                if (dirty) {
                    dirty = false
                    shownOverlays = overlayShown + under
                    // the color keys and the note under the map, as the flat map sets them
                    update { it.copy(overlayStyles = st.overlays.map { l -> styleForLayer(l) } + listOfNotNull(globeFillStyle), overlayInfo = joinInfo(globeOverlayNote, globeUnderNotes)) }
                    if (globeW > 0) renderGlobeNow(1, busy = !final)
                }
                if (final) update { it.copy(busy = false) }
            }
            suspend fun <T> stage(load: suspend () -> T): T = staged(progressive, { paint(final = false) }, load)
            // the radar first: on screen before any layer is read, however quickly the layers would come (the final paint draws again with them)
            if (progressive && (st.overlays.isNotEmpty() || st.underAny || st.refsGuidance != null || st.stations)) { paint(final = false); dirty = true }
            val layers = stage { globeOverlays(file, grid) }
            if (layers.isNotEmpty()) { globeLayers = layers.map { it.first }; overlayShown = layers.map { it.second }; dirty = true }
            if (st.overlays.isNotEmpty()) {
                globeOverlayNote = if (layers.isEmpty()) "No ${overlayName(st.overlays)} data near this time" else if (layers.size < st.overlays.size) "${st.overlays.size - layers.size} overlay(s) without data" else null
                dirty = true
            }
            if (st.underAny) {
                val t = stage { underTemp(file, grid) }
                if (t == null) { globeUnderNotes += "No surface temperature near this time"; dirty = true }
                if (t != null) {
                    under += tempShown(t)
                    globeUnderNotes += t.pick.label; dirty = true
                    if (st.underTemp) stage { underFillField(st, t) }.also { if (it == null) { globeUnderNotes += noFill(st); dirty = true } }?.let { f -> globeUnder = GlobeOverlay(t.grid, f.values, f.style.copy(opacity = Underlay.FILL_OPACITY)); globeFillStyle = f.style; shownFill = t.grid to f; under.removeAll { it.name == f.title }; under += fillShown(t, f); dirty = true }
                    if (st.underLines) stage { underLineSet(st, t, null) }.let { set ->
                        for (m in set.missing) globeUnderNotes += "no $m"
                        globeLines = set.lines; under += set.shown.filter { s -> under.none { it.name == s.name } }; dirty = true
                    }
                    if (st.underBarbs != "off") stage { underWind(st, t, loop = st.playing) }.let { if (it == null) globeUnderNotes += noWind(st) else globeWind = it; dirty = true }
                }
            }
            if (st.refsGuidance != null) stage { guidanceLines(st, file.validTime, null, null) }.let { if (it == null) globeUnderNotes += "no ${st.refsGuidance.title} for this time" else globeLines = globeLines + it.lines; dirty = true }
            if (st.stations) { globeReports = stage { stationReports(file.validTime, globeBox) }; if (globeReports.isEmpty()) globeUnderNotes += NO_STATIONS; dirty = true }       // (last, as on the flat map)
            paint(final = true)
            return
        }
        val sector = st.sector
        val step = stepFor(product, sector)
        startUnder(st, file)
        val frame = decode(product, file, sector.name, sectorBox(sector), step, target = FrameTarget.Planned)
        update { it.copy(frameSource = frame.source) }
        val window = frame.window
        val grid = window.grid
        val v = View(sector.name, 0, 0, grid.columns, grid.rows, pixelScale(grid), 1, grid)
        val synthetic = synthetic(product, grid)
        outlook.want(file.validTime)
        if (st.playing) AppContainer.stormMotion.ensure(file.validTime) else AppContainer.stormMotion.want(file.validTime)
        if (st.playing) AppContainer.lightning.ensure(file.validTime) else AppContainer.lightning.want(file.validTime)
        if (st.playing) AppContainer.extras.ensure(file.validTime) else AppContainer.extras.want(file.validTime)
        val alertShapes = alertShapesFor(file)
        view = v
        shownGrid = grid
        mapRegion = sector.name
        shown = synthetic to window.values
        var ov: List<OverlayResult> = emptyList()
        var fill: Overlay? = null              // (made only when the bitmap has to draw it)
        var fillField: Pair<UnderTemp, UnderFill>? = null
        var fillGpu: GpuField? = null
        var fillStyle: Style = tempStyle()
        var wind: SurfaceWind? = null
        var moving: GpuParticles? = null
        var lines: List<FieldLines> = emptyList()
        var plots: List<StationPlot> = emptyList()
        val under = ArrayList<ShownOverlay>()
        val underInfo = arrayListOf(*listOfNotNull(typeNote(file, product)).toTypedArray())
        var dirty = true
        val cmp = if (st.compare && !st.playing) st.other else null
        var over: Bitmap? = null
        suspend fun paint(final: Boolean) {
            if (dirty) {
                dirty = false
                // the GPU takes the scan with every layer over and under it when each can be drawn there (a grid layer, strike crosses, the surface fill); else the bitmap keeps them all
                map.contours = withContext(Dispatchers.Default) { map.traceContours(synthetic, synthetic.style, window.values, v, dark, _state.value.settings.contours) }
                val baseGpu = gpuFieldFor(synthetic, window.values, v, product)
                val gf = if (baseGpu != null && ov.all { it.gpu != null || it.marks != null } && (fillField == null || fillGpu != null)) baseGpu else null
                if (gf == null && fill == null) fill = fillField?.let { (t, f) -> underFill(t.grid, f, rectOn(t.grid, v)) }
                val fieldsAll = if (gf == null) emptyList() else listOfNotNull(fillGpu) + gf + ov.mapNotNull { it.gpu }
                lastStorm = AppContainer.extras.of(file.validTime).reports
                val allAlerts = alertDraws(v, alertShapes) + outlookDraws(core, outlook, v, file.validTime) + lightningDraws(core, AppContainer.lightning.state.value, v, file.validTime) + iceDraws(core, iceFor(file.validTime), v) + probSevereDraws(core, AppContainer.probSevere.state.value, v, file.validTime) + stormDraws(core, AppContainer.stormMotion, v, file.validTime)
                val over = gf != null || (cmp == null && gpu.linesOwned())
                val alertGpu = (if (gf != null) ov.flatMap { it.marks ?: emptyList() } else emptyList()) + (if (over) gpu.alertLayers(allAlerts, v) else emptyList<GpuLayer>())
                val alertsRest = if (over) emptyList() else allAlerts
                // the analysis' wind as moving particles when the GPU draws the picture; else (the bitmap alone, a compare) its barbs
                val particles = if (gf != null) moving else null
                val wind = wind.takeIf { particles == null }
                // the analysis' barbs (with the gust's red barbs on the wind's staff) and the lines of other fields (the model's dewpoint, the guidance) are GPU layers too when the GPU draws the field
                val barbsGpu = if (gf != null && wind != null) barbsFor(wind, v, _state.value.settings.barbDensity) else null
                val linesGpu = gf != null && withContext(Dispatchers.Default) { map.gpuFieldLines(lines, v, dark) }
                val bitmap = withMemory { withContext(Dispatchers.Default) { renderer.render(synthetic, synthetic.style, window.values, emptyList(), v, dark, ov.map { it.layer }, alertsRest, contours = _state.value.settings.contours && !map.contoursOwned(), counties = _state.value.settings.counties, barbDensity = _state.value.settings.barbDensity, halo = mrmsHasHalo(product), underlay = fill, surfaceWind = if (barbsGpu != null) null else wind, fieldLines = if (linesGpu) emptyList() else lines, stations = if (over) emptyList() else plots, barbZoom = if (st.playing) (viewport[2] - viewport[0]).coerceIn(0.1f, 1f) else 1f, extras = AppContainer.extras.of(file.validTime).let { if (over) MapExtras(false, emptyList(), emptyList()) else it }, part = if (gf != null) RenderPart.Over else RenderPart.All, borders = !over) } }
                shownOverlays = ov.map { it.shown } + under
                shownPlots = plots
                val styles = st.overlays.map { l -> styleForLayer(l) } + listOfNotNull(fillField?.let { fillStyle })
                update { it.copy(map = bitmap, gpuField = gf, gpuFields = fieldsAll, gpuParticles = particles, gpuOver = over, gpuAlerts = alertGpu + (barbsGpu ?: emptyList()), detail = null, focus = handoff.takeFocus(v), style = synthetic.style, busy = !final, cellKilometers = window.sourceCellDegrees * step * 111.0, overlayStyles = styles, overlayInfo = joinInfo(overlayInfoFor(ov), underInfo)) }
            } else if (final) update { it.copy(busy = false) }
        }
        suspend fun <T> stage(load: suspend () -> T): T = staged(progressive, { paint(final = false) }, load)
        ov = stage { overlayLayers(file, sector.name, sectorBox(sector), v, cache = true) { p -> stepFor(p, sector) } }
        if (ov.isNotEmpty()) dirty = true
        // priority: the surface temperature, then the station reports, then the dewpoint lines (drawn in their own places: the plots stay on top)
        val t = if (st.underAny) stage { underTemp(file, underGridFor(grid)) } else null
        if (st.underAny) {
            if (t == null) underInfo += "No surface temperature near this time"
            else {
                under += tempShown(t)
                underInfo += t.pick.label
                if (st.underTemp) {
                    val f = stage { underFillField(st, t) }
                    if (f == null) underInfo += noFill(st)
                    else { fill = null; fillField = t to f; fillGpu = fillGpuFor(t.grid, f, v); fillStyle = f.style; shownFill = t.grid to f; under.removeAll { it.name == f.title }; under += fillShown(t, f); dirty = true }
                }
            }
            dirty = true      // (the read-out note changes too)
        }
        if (st.stations) {
            plots = stage { plotsFor(file, v, sectorBox(sector, 0.5)) }
            if (lastReports.isEmpty()) underInfo += NO_STATIONS
            dirty = true
        } else shownPlots = emptyList()
        if (st.underLines && t != null) {
            val set = stage { underLineSet(st, t, rectOn(t.grid, v)) }
            for (m in set.missing) underInfo += "no $m"
            underInfo += set.info
            lines = set.lines; under += set.shown.filter { s -> under.none { it.name == s.name } }; dirty = true
        }
        if (st.underBarbs != "off" && t != null) {
            wind = stage { underWind(st, t, loop = st.playing) }
            if (wind == null) underInfo += noWind(st)
            else if (st.underBarbs == "moving" && cmp == null) moving = movingWind(wind, v)
            dirty = true
        }
        if (st.refsGuidance != null) {
            val coarse = underGridFor(grid)
            val guide = stage { guidanceLines(st, file.validTime, coarse, rectOn(coarse, v)) }
            if (guide == null) underInfo += "no ${st.refsGuidance.title} for this time"
            else { lines = lines + guide.lines; underInfo += guide.note }
            dirty = true
        }
        paint(final = true)
        if (cmp != null) {
            // the first pane on the GPU (its picture then holds only what goes over): the second pane's field goes to the GPU too when it can
            val gpuFirst = _state.value.takeIf { it.gpuField != null }?.map
            if (gpuFirst != null) {
                val b = try { paneBFor(cmp, file.validTime, 600, sector, gpuFirst, v, gpuFirst) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                if (b != null && b.gpu != null) {
                    update { it.copy(paneB = b.bitmaps, gpuB = b.gpu, titleB = b.title, styleB = b.style) }
                    _state.value.crosshair?.let { (fx, fy) -> onTap(fx, fy) }
                    scheduleDetail(); scheduleText()
                    return
                }
            }
            over = withMemory { withContext(Dispatchers.Default) { renderer.render(synthetic, synthetic.style, window.values, emptyList(), v, dark, emptyList(), alertDraws(v, alertShapes) + outlookDraws(core, outlook, v, file.validTime) + lightningDraws(core, AppContainer.lightning.state.value, v, file.validTime) + iceDraws(core, iceFor(file.validTime), v) + probSevereDraws(core, AppContainer.probSevere.state.value, v, file.validTime) + stormDraws(core, AppContainer.stormMotion, v, file.validTime), counties = _state.value.settings.counties, surfaceWind = wind, fieldLines = lines, stations = plots, part = RenderPart.Over, extras = AppContainer.extras.of(file.validTime)) } }
            var why: Exception? = null
            val b = try { paneBFor(cmp, file.validTime, 600, sector, over) } catch (e: CancellationException) { throw e } catch (e: Exception) { why = e; null }
            update { it.copy(paneB = b?.bitmaps, gpuB = b?.gpu, titleB = b?.title, styleB = b?.style, notice = if (b == null) noSecond(specTitle(cmp), "near this time", why) else it.notice) }
        } else if (_state.value.paneB != null) update { it.copy(paneB = null, gpuB = null, titleB = null, styleB = null) }
        _state.value.crosshair?.let { (fx, fy) -> onTap(fx, fy) }
        scheduleDetail()
        scheduleText()
    }

    /** Runs [load]; when it is not done within a moment (a download, a decode), [showSoFar] first shows what is ready. Not progressive: just [load]. */
    private suspend fun <T> staged(progressive: Boolean, showSoFar: suspend () -> Unit, load: suspend () -> T): T {
        if (!progressive) return load()
        return coroutineScope {
            val job = async { load() }
            withTimeoutOrNull(STAGE_WAIT_MS) { job.await() } ?: run { showSoFar(); job.await() }
        }
    }

    private fun synthetic(product: MrmsProduct, grid: Grid) =
        Product(product.directory, product.displayTitle, product.group, baseStyle(product), hasMembers = false, timeDimension = null, grid = grid)

    /** Whole pixels per cell: as large as keeps the picture under about 6 million pixels (and at most 4). */
    private fun pixelScale(grid: Grid, most: Int = 4): Int {
        var s = most
        while (s > 1 && grid.columns.toLong() * s * grid.rows * s > 6_000_000L) s -= 1
        return s
    }

    private fun trimCache() {
        var cells = decoded.values.sumOf { it.window.values.size.toLong() }
        val it = decoded.entries.iterator()
        while (cells > cellBudget && decoded.size > 1 && it.hasNext()) {
            val e = it.next()
            cells -= e.value.window.values.size
            it.remove()
        }
    }

    // ---- taps and read-outs ----
    /** A tap on the flat picture, given as fractions of its width and height. */
    fun onScrub(fx: Float, fy: Float) = onTap(fx, fy)

    /**
     * A tap on the map (or the crosshair read again after a new scan): the value, the storm, the warnings and, where a station plot is under it, that station,
     * which the read-out offers on a button. Nothing opens by itself: a tap meant for a storm must not be answered by the station beside it.
     */
    fun onMapTap(fx: Float, fy: Float) = onTap(fx, fy)

    fun onTap(fx: Float, fy: Float) {
        val (product, values) = shown ?: return
        val v = view ?: return
        if (fx !in 0f..1f || fy !in 0f..1f) { clearTap(); return }
        var station: simplemodelview.Metar? = null
        if (_state.value.stations && shownPlots.isNotEmpty()) {
            val px = fx * v.pixelWidth; val py = fy * v.pixelHeight
            // (a plot covers less of the picture the further it is zoomed into)
            val reach = stationTextSize(v.pixelWidth) * 1.6f * ((viewport[2] - viewport[0]) * ZOOMED_STATIONS).coerceIn(0.05f, 1f)
            shownPlots.minByOrNull { (it.x - px) * (it.x - px) + (it.y - py) * (it.y - py) }
                ?.takeIf { (it.x - px) * (it.x - px) + (it.y - py) * (it.y - py) <= reach * reach }?.let { station = it.metar }
        }
        val column = floor(fx * v.cols).toInt().coerceIn(0, v.cols - 1)
        val row = v.rows - 1 - floor(fy * v.rows).toInt().coerceIn(0, v.rows - 1)
        val (lat, lon) = core.gridToLatLon(product.grid, column.toDouble(), row.toDouble())
        var text = paneReadout(readout(core, product, values, emptyList(), column, row), core, secondShown.takeIf { _state.value.compare }, lat, lon)
        iceLine(lat, lon)?.let { text += "\n$it" }
        stormLine(lat, lon)?.let { text += "\n$it" }
        lightningLine(lat, lon)?.let { text += "\n$it" }
        val near = reportsNear(lat, lon, v.cols * v.step * 1.1 * (viewport[2] - viewport[0]) / 25.0)
        val st = _state.value
        val hits = st.file?.let { f -> shapesAt(alertShapesNow(f), lat, lon) } ?: emptyList()
        update { it.copy(crosshair = fx to fy, readout = text, nearReports = near, tapLatLon = lat to lon, alertHits = hits, nearStation = station) }
        appendOverlayReadouts(text, lat, lon)
    }

    /** The forecast's ice at a tap, in winter mode: said as a forecast, apart from what the radar saw. */
    private fun iceLine(lat: Double, lon: Double): String? {
        val ice = iceFor(_state.value.file?.validTime ?: return null) ?: return null
        return ice.kindsAt(lat, lon)?.let { "NBM forecast: $it (${LocalTimes.clock(ice.valid)})" }
    }

    /**
     * The ProbSevere storm under a tap (its chances, shear, hail and the closest working radar), when the storms are read (storm motion arrows or Check velocity on)
     * for the frame shown.
     */
    private fun stormLine(lat: Double, lon: Double): String? {
        val at = _state.value.file?.validTime ?: return null
        val storm = simplemodelview.stormAt(AppContainer.stormMotion.storms(at), lat, lon) ?: return null
        AppContainer.radarSites.want()
        val now = System.currentTimeMillis() / 1000
        val site = AppContainer.radarSites.sites.filter { it.active(now) }.minByOrNull { simplemodelview.distanceKm(storm.lat, storm.lon, it.lat, it.lon) }
        return simplemodelview.stormReadout(storm, site, site?.let { simplemodelview.distanceKm(storm.lat, storm.lon, it.lat, it.lon) })
    }

    /** LightningCast's chance at a tap, while its lines are drawn: the highest contour around the spot, of the scan drawn for the frame shown. */
    private fun lightningLine(lat: Double, lon: Double): String? {
        val cast = AppContainer.lightning.state.value
        if (!cast.enabled) return null
        val frame = cast.frameAt(_state.value.file?.validTime) ?: return null
        val percent = frame.contours.filter { simplemodelview.pointInRing(lat, lon, it.points) }.maxOfOrNull { it.percent }
        return simplemodelview.lightningReadout(percent, LocalTimes.clock(frame.start))
    }

    /** The storm reports within [km] of a tap, newest first, a line or two each. */
    private fun reportsNear(lat: Double, lon: Double, km: Double): List<simplemodelview.StormReport> {
        val at = _state.value.file?.validTime ?: return emptyList()
        val across = 111.0 * kotlin.math.cos(Math.toRadians(lat))
        return AppContainer.extras.reportsAt(at).filter { kotlin.math.hypot((it.lat - lat) * 111.0, (it.lon - lon) * across) <= maxOf(4.0, km) }
            .sortedByDescending { it.time }.take(40)
    }

    /** Alerts the read-out has shown before ("key|seconds", kept two days): their cards open collapsed to one line. */
    private fun alertKey(shape: AlertShape) = "${shape.kind}/${shape.tag}/${shape.title}/${shape.issued}".replace('|', '/')
    fun alertSeenBefore(shape: AlertShape): Boolean = prefs.getStringSet("seen_alerts", emptySet()).orEmpty().any { it.substringBeforeLast('|') == alertKey(shape) }
    fun markAlertSeen(shape: AlertShape) {
        val now = System.currentTimeMillis() / 1000
        val kept = prefs.getStringSet("seen_alerts", emptySet()).orEmpty().filter { (it.substringAfterLast('|').toLongOrNull() ?: 0L) > now - 2 * 86400 && it.substringBeforeLast('|') != alertKey(shape) }
        prefs.edit { putStringSet("seen_alerts", (kept + "${alertKey(shape)}|$now").toSet()) }
    }

    /** The overlay layers' values at a tap are fetched (from the cache, or decoded again from the downloaded file): the read-out follows a moment later. */
    private fun appendOverlayReadouts(text: String, lat: Double, lon: Double) {
        val layers = shownOverlays
        if (layers.isEmpty()) return
        readoutJob?.cancel()
        readoutJob = viewModelScope.launch {
            val read = ArrayList<simplemodelview.TapValue>()
            for (layer in layers) {
                val values = try { layer.values() } catch (e: CancellationException) { throw e } catch (_: Exception) { continue } catch (_: OutOfMemoryError) { continue }
                val op = layer.product
                val c = core.latLonToGrid(op.grid, lat, lon)
                var v = shownValue(op.style, values, Math.round(c[0]).toInt(), Math.round(c[1]).toInt(), op.grid)
                // strikes are points, drawn as crosses much larger than a cell: the tap takes the most within reach of the finger, not only the cell under it
                if (op.id.startsWith("NLDN_")) {
                    val a = core.gridToLatLon(op.grid, c[0], c[1]); val b = core.gridToLatLon(op.grid, c[0] + 1, c[1])
                    val cellKm = Math.hypot((b[0] - a[0]) * 111.0, (b[1] - a[1]) * 111.0 * Math.cos(Math.toRadians(a[0])))
                    val reach = if (cellKm > 0) Math.round(STRIKE_REACH_KM / cellKm).toInt() else 0
                    for (dy in -reach..reach) for (dx in -reach..reach) {
                        val near = shownValue(op.style, values, Math.round(c[0]).toInt() + dx, Math.round(c[1]).toInt() + dy, op.grid)
                        if (!near.isNaN() && (v.isNaN() || near > v)) v = near
                    }
                }
                read += simplemodelview.TapValue(op.id, layer.name, if (v.isNaN()) null else fixed(v, op.style.digits) + (if (op.style.units.isEmpty()) "" else " " + op.style.units))
                if (_state.value.tapLatLon == lat to lon) update { it.copy(readout = simplemodelview.tapReadout(text, read)) }
            }
        }
    }

    fun onGlobeTap(px: Float, py: Float) = globeRead(px, py)

    /** The held finger moving: the same read-out. */
    fun onGlobeScrub(px: Float, py: Float) = globeRead(px, py)

    private fun globeRead(px: Float, py: Float) {
        var (product, values) = shown ?: return
        globeDetailFor(_state.value)?.let { product = it.product; values = it.values }       // the cells that are drawn
        var station: simplemodelview.Metar? = null
        if (_state.value.stations && shownPlots.isNotEmpty()) {
            val reach = stationTextSize(globeW) * 1.6f
            shownPlots.minByOrNull { (it.x - px) * (it.x - px) + (it.y - py) * (it.y - py) }
                ?.takeIf { (it.x - px) * (it.x - px) + (it.y - py) * (it.y - py) <= reach * reach }?.let { station = it.metar }
        }
        val ll = globeInverse(_state.value.cam, globeW, globeH, px.toDouble(), py.toDouble())
        if (ll == null) { clearTap(); return }
        val grid = product.grid
        val (c, r) = core.latLonToGrid(grid, ll[0], ll[1])
        val column = Math.round(c).toInt()
        val row = Math.round(r).toInt()
        var text = if (column !in 0 until grid.columns || row !in 0 until grid.rows)
            "${placeLabel(ll[0], ll[1])}   outside the MRMS area" else readout(core, product, values, emptyList(), column, row)
        iceLine(ll[0], ll[1])?.let { text += "\n$it" }
        stormLine(ll[0], ll[1])?.let { text += "\n$it" }
        lightningLine(ll[0], ll[1])?.let { text += "\n$it" }
        val near = reportsNear(ll[0], ll[1], 6371.0 * globeW / _state.value.cam.radius / 25.0)
        val hits = _state.value.file?.let { f -> shapesAt(alertShapesNow(f), ll[0], ll[1]) } ?: emptyList()
        update { it.copy(readout = text, nearReports = near, tapLatLon = ll[0] to ll[1], alertHits = hits, nearStation = station) }
        appendOverlayReadouts(text, ll[0], ll[1])
    }

    fun clearTap() = update { it.copy(crosshair = null, readout = null, nearReports = emptyList(), tapLatLon = null, alertHits = emptyList()) }

    fun setViewport(left: Float, top: Float, right: Float, bottom: Float) {
        map.setViewport(left, top, right, bottom)
        viewMoved.value += 1
        if (_state.value.detail?.covers(viewport) == false) update { it.copy(detail = null) }
        scheduleDetail()
        scheduleText()
    }

    /**
     * When the picture is zoomed into and its cells are coarser than the files', decode the visible part afresh at the finest step that
     * fits (as an export of the screen area does) and show it over the overview once the zoom has settled. Meso sectors are already at
     * every cell, so this is mostly CONUS.
     */
    private fun scheduleDetail() {
        map.detail.cancel()
        val st = _state.value
        val v = view
        val file = st.file
        val (l, t, r, b) = viewport.toList()
        val area = (r - l) * (b - t)
        val zoomedIn = area < 0.5f
        if (st.gpuField != null) { if (st.detail != null) update { it.copy(detail = null) }; return }      // (the GPU field is sharp at any zoom)
        val rainSince = st.rainSince
        // the cells are coarser than the files' (CONUS), or the picture is zoomed in so far (a fifth of it or less) that a finer drawing of the part on screen, twice the pixels
        // to a cell and smoothed between them, shows better than the overview stretched: a rainfall total and a scan alike
        val step = if (rainSince != null) MrmsCatalog.byId("MultiSensor_QPE_72H_Pass2_00.00")?.let { stepFor(it, st.sector) } ?: 1 else stepFor(st.product, st.sector)
        if (!zoomedIn || v == null || (file == null && rainSince == null) || st.globe || st.playing || st.map == null || (step <= 1 && area >= 0.2f && !roadsDue(v, r - l))) {
            if (st.detail != null) update { it.copy(detail = null) }
            return
        }
        val product = st.product
        val sector = st.sector
        map.detail.schedule(DETAIL_WAIT_MS) {
            // shown only while it is still the picture that was asked for
            fun show(layer: DetailLayer?) {
                val now = _state.value
                val same = if (rainSince != null) now.rainSince == rainSince else now.file?.key == file!!.key && now.product == product
                if (same && now.sector == sector && !now.globe && view === v) update { it.copy(detail = layer) }
            }
            try {
                show(if (rainSince != null) rainDetailLayer(rainSince, v) else detailLayer(product, file!!, v, DetailStages({ _state.value.detail }, ::show)::stage))
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    /** Highways are on and what is on screen ([across]: its share of [v]'s width) is narrow enough for them, though the whole of [v] is too wide: only a redraw can show them. */
    private fun roadsDue(v: View, across: Float): Boolean {
        if (!AppContainer.extras.state.value.roads) return false
        val whole = renderer.kilometersAcross(v)
        return whole > ROADS_MAX_KM && whole * across <= ROADS_MAX_KM
    }

    /** The finer drawing of a rainfall total for the part of the map that is zoomed into: the same pieces added up again on the cells of that window, 8 pixels to a cell. */
    private suspend fun rainDetailLayer(since: Long, v: View): DetailLayer? {
        val w = visibleWindow(v)
        val ref = MrmsCatalog.byId("MultiSensor_QPE_72H_Pass2_00.00") ?: return null
        val coords = doubleArrayOf(w.west - 0.05, w.south - 0.05, w.east + 0.05, w.north + 0.05)
        val stepOf = { p: MrmsProduct -> mrmsStep(p.cellDegrees, w.west, w.east, 3500) }
        val crop = core.planLambertCrop(v.grid, w.colMin, w.rowMin, w.colMax, w.rowMax, lambertCellMeters(ref.cellDegrees * stepOf(ref), w.south, w.north)) ?: return null
        val r = rainTotalOf(coords, "rain-detail", stepOf, since, report = false, first = FrameTarget.Onto(crop))?.takeIf { it.missing <= rainMissing } ?: return null
        val box = View("Detail", 0, 0, r.grid.columns, r.grid.rows, pixelScale(r.grid, 8), 1, r.grid)
        val bitmap = withMemory { withContext(Dispatchers.Default) { renderer.render(r.product, r.product.style, r.values, emptyList(), box, dark, contours = false, counties = _state.value.settings.counties, barbDensity = _state.value.settings.barbDensity) } }
        val cols = v.grid.columns.toFloat(); val rows = v.grid.rows.toFloat()
        return DetailLayer(bitmap, (w.colMin / cols).toFloat(), (1.0 - (w.rowMax + 1.0) / rows).toFloat(), ((w.colMax + 1.0) / cols).toFloat(), (1.0 - w.rowMin / rows).toFloat(), ref.cellDegrees * stepOf(ref) * 111.0)
    }

    /** In steps: [first] gets the radar over the overview as soon as it is drawn, then (when there is a surface analysis) the same with lines, text and marks; the result adds the analysis. */
    private suspend fun detailLayer(product: MrmsProduct, file: MrmsFile, v: View, first: (DetailLayer) -> Unit): DetailLayer? {
        // drawn over more than the screen shows (a quarter of its size more on each side), so a drag stays on the sharp picture a good way before it must be made again
        val (wide, widen) = widenedViewport(viewport)
        val w = visibleWindow(v, wide)
        val step = mrmsStep(product.cellDegrees, w.west, w.east, 3500)
        val crop = core.planLambertCrop(v.grid, w.colMin, w.rowMin, w.colMax, w.rowMax, lambertCellMeters(product.cellDegrees * step, w.south, w.north)) ?: return null
        val coords = doubleArrayOf(w.west - 0.05, w.south - 0.05, w.east + 0.05, w.north + 0.05)
        val frame = decode(product, file, "detail", coords, step, cache = false, target = FrameTarget.Onto(crop))
        val g2 = frame.window.grid
        val box = View("Detail", 0, 0, g2.columns, g2.rows, pixelScale(g2, 8), 1, g2)
        val ov = overlayLayers(file, "detail", coords, box, cache = false) { p -> mrmsStep(p.cellDegrees, w.west, w.east, 3500) }
        // the surface analysis is the slow part to place (most of the first step when it was in it): it waits for the second, unless its fill lies under the radar
        val early = if (_state.value.underTemp) underParts(file, box) else null
        val synthetic = synthetic(product, g2)
        val settings = _state.value.settings
        val cols = v.grid.columns.toFloat(); val rows = v.grid.rows.toFloat()
        fun layer(bitmap: Bitmap, above: List<Bitmap> = emptyList(), backing: Int? = null) = DetailLayer(bitmap, (w.colMin / cols).toFloat(), (1.0 - (w.rowMax + 1.0) / rows).toFloat(), ((w.colMax + 1.0) / cols).toFloat(), (1.0 - w.rowMin / rows).toFloat(), frame.window.sourceCellDegrees * step * 111.0, above, backing)
        // (see-through where there is no data: the stretched overview's thick lines stay up to read by until the fine ones are drawn)
        val field = withMemory { withContext(Dispatchers.Default) {
            renderer.render(synthetic, synthetic.style, frame.window.values, emptyList(), box, dark, ov.map { it.layer }, contours = settings.contours, barbDensity = settings.barbDensity, halo = mrmsHasHalo(product), underlay = early?.fill, fieldLines = emptyList(), part = RenderPart.Field, symbolWiden = widen)
        } }
        first(layer(field))
        val gpuDetail = _state.value.gpuOver
        val plots = plotsFor(file, box, coords, grow = ZOOMED_STATIONS * widen)
        val alertShapes = alertShapesFor(file)
        val background = if (dark) 0xFF202428.toInt() else 0xFFEDEFF2.toInt()
        val extras = withContext(Dispatchers.IO) { AppContainer.extras.of(file.validTime) }
        // the borders, text and marks, and the surface analysis, are layers of their own: each is drawn once and laid over the radar
        val text = withMemory { withContext(Dispatchers.Default) {
            renderer.render(synthetic, synthetic.style, frame.window.values, emptyList(), box, dark, alerts = if (gpuDetail) emptyList() else alertDraws(box, alertShapes) + outlookDraws(core, outlook, box, file.validTime) + lightningDraws(core, AppContainer.lightning.state.value, box, file.validTime) + iceDraws(core, iceFor(file.validTime), box) + probSevereDraws(core, AppContainer.probSevere.state.value, box, file.validTime) + stormDraws(core, AppContainer.stormMotion, box, file.validTime), counties = settings.counties, stations = if (gpuDetail) emptyList() else plots, part = RenderPart.Over, borders = !gpuDetail, stationGrowth = ZOOMED_STATIONS * widen, extras = if (gpuDetail) MapExtras(false, emptyList(), emptyList()) else MapExtras(cities = extras.cities, reports = extras.reports), symbolWiden = widen)
        } }
        // lines and text first; the surface analysis, the slowest to place, after them, with the overview's stretched drawing of it showing until then
        if (!extras.roads && !_state.value.let { it.underAny || it.refsGuidance != null }) return layer(field, listOf(text), background)
        first(layer(field, listOf(text)))
        val under = early ?: underParts(file, box)
        val analysis = withMemory { withContext(Dispatchers.Default) {
            renderer.render(synthetic, synthetic.style, frame.window.values, emptyList(), box, dark, surfaceWind = under.wind.takeIf { _state.value.gpuParticles == null }, fieldLines = under.lines, part = RenderPart.Over, borders = false, extras = MapExtras(roads = extras.roads && !gpuDetail), symbolWiden = widen)
        } }
        return layer(field, listOf(analysis, text), background)       // (the stations stay over the analysis' lines)
    }

    /** The cells of the shown (Lambert) grid that are on screen, and the lat / lon box that surely covers them. */
    private class VisibleWindow(val colMin: Double, val rowMin: Double, val colMax: Double, val rowMax: Double, val south: Double, val north: Double, val west: Double, val east: Double)

    private fun visibleWindow(v: View, vp: FloatArray = viewport): VisibleWindow {
        val (l, t, r, b) = vp.toList()
        val g = v.grid
        val colMin = floor(l * g.columns).toDouble(); val colMax = ceil(r * g.columns) - 1.0
        val rowMin = floor((1f - b) * g.rows).toDouble(); val rowMax = ceil((1f - t) * g.rows) - 1.0
        var south = 90.0; var north = -90.0; var west = 360.0; var east = -360.0
        for (k in 0..24) {
            val f = k / 24.0
            for ((c, rr) in listOf(colMin + f * (colMax - colMin) to rowMin, colMin + f * (colMax - colMin) to rowMax, colMin to rowMin + f * (rowMax - rowMin), colMax to rowMin + f * (rowMax - rowMin))) {
                val ll = core.gridToLatLon(g, c, rr)
                south = minOf(south, ll[0]); north = maxOf(north, ll[0]); west = minOf(west, ll[1]); east = maxOf(east, ll[1])
            }
        }
        return VisibleWindow(colMin, rowMin, colMax, rowMax, south, north, west, east)
    }

    // ---- the globe ----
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

    /** Whether the GPU draws the radar field, on the screen and in a shared picture alike: the temperature fill under it is a field of its own on the GPU, and the swath halo is the field's own edge effect. */
    private fun gpuDrawsRadar(underlay: GlobeOverlay?, product: MrmsProduct): Boolean =
        GLOBE_ON_GPU && (underlay == null || globeKit.field(underlay.grid, underlay.style, underlay.values) != null)

    /** The temperature fill under the radar as a GPU field of its own (null: there is none, or the GPU cannot draw it and the picture has it). */
    private fun underField(underlay: GlobeOverlay?): GpuField? = underlay?.let { globeKit.field(it.grid, it.style, it.values) }

    private suspend fun renderGlobeNow(stride: Int, busy: Boolean = false) {
        if (stride == 1) wantIce()
        val (base, baseValues) = shown ?: return
        if (globeW == 0 || baseValues.size < base.grid.cells) return
        val st = _state.value
        val detail = globeDetailFor(st)
        val product = detail?.product ?: base
        val values = detail?.values ?: baseValues
        val file = st.file
        val project: PlaceProjection = { lat, lon -> globeForward(st.cam, globeW, globeH, lat, lon) }
        val alertShapes = if (file == null) emptyList() else alertShapesFor(file)
        val reports = if (st.stations) globeReports else emptyList()
        val width = globeW; val height = globeH
        class Drawn(val bitmap: Bitmap, val fields: List<GpuField>, val under: Bitmap?, val barbs: List<GpuLayer>, val texts: List<GpuTextLayer>, val blank: Boolean)
        val shownOverlays = detail?.overlays ?: globeLayers
        val gpuMarks = GLOBE_ON_GPU && globeKit.mode() >= 2 && shownOverlays.any { it.marker }
        val drawn = withContext(Dispatchers.Default) {
            val plots = if (reports.isEmpty() || stride > 1) emptyList() else stationPlotsOn(reports, width, height, st.units.celsius, st.stationDensity, project)       // (not while dragging)
            shownPlots = plots
            val amounts = st.rainSince != null || st.product.id.startsWith("MultiSensor_QPE") || st.product.id.startsWith("RadarOnly_QPE")
            val smooth = amounts && stride == 1 && st.cam.radius >= GLOBE_SMOOTH_ZOOM * 0.3 * minOf(width, height)
            val style = if (smooth) product.style.copy(cubic = true) else product.style
            // the GPU draws the radar field (the temperature fill under it is a field of its own, the swath halo an effect of the field), the zoomed-in detail frame too: the crash that held
            // it back was the recycled sphere picture (fixed with the touch crash)
            val plan = if (gpuDrawsRadar(globeUnder, st.product)) globeKit.plan(product.grid, values, style, null, st.cam, width, height, dark, false, st.settings.barbDensity, globeWind, effect = if (mrmsHasHalo(st.product)) 1 else 0) else null
            val gf = plan?.field
            val fillGpu = if (gf != null) underField(globeUnder) else null          // (the fill under the radar: a GPU field too, so a pinch turns both at once)
            val windGpu = plan?.wind ?: emptyList()
            // the overlays that are fields (a hail swath, a rotation track: with their halo) are GPU fields over the radar too; markers are GPU crosses. Each field is a grid in graphics memory and a pass over the screen, so past [GPU_OVERLAYS] they stay on the picture
            val overlayGpu = if (gf == null) emptyList() else shownOverlays.filter { !it.marker }.take(GPU_OVERLAYS).mapNotNull { o -> globeKit.field(o.grid, o.style, o.values, if (o.halo) 1 else 0)?.let { o to it } }
            val pictureOverlays = if (overlayGpu.isEmpty()) shownOverlays else shownOverlays.filter { o -> overlayGpu.none { it.first === o } }
            // (what the GPU draws with the field - warnings, watches, outlooks, LightningCast and ProbSevere outlines - and the storm motion arrows are left off the picture)
            val alertGpu = if (file == null || gf == null) emptyList() else globeKit.alertLayers(width, st.cam.radius) { p ->
                alertDrawsWith(alertShapes, p, 1) + outlookDrawsOn(outlook, file.validTime, p) + lightningDrawsOn(AppContainer.lightning.state.value, file.validTime, p) + iceDrawsOn(iceFor(file.validTime), p) + probSevereDrawsOn(AppContainer.probSevere.state.value, file.validTime, p) + stormDrawsOnSphere(AppContainer.stormMotion, file.validTime, width, st.cam.radius)
            }
            val alerts = if (file == null || gf != null) emptyList() else alertDrawsWith(alertShapes, project, wideOn(width / st.cam.radius * 6371.0)) + outlookDrawsOn(outlook, file.validTime, project) + lightningDrawsOn(AppContainer.lightning.state.value, file.validTime, project) + iceDrawsOn(iceFor(file.validTime), project) + probSevereDrawsOn(AppContainer.probSevere.state.value, file.validTime, project) + stormDrawsOn(AppContainer.stormMotion, file.validTime, width, project)
            val bitmap = globeRenderer.render(product.grid, values, style, emptyList(), st.cam, globeW, globeH, stride, dark, product, st.settings.contours, st.settings.barbDensity, alerts = alerts, counties = st.settings.counties, overlays = pictureOverlays, gpuMarkers = gpuMarks, baseHalo = mrmsHasHalo(st.product), underlay = if (gf != null) null else globeUnder, fieldLines = if (gf != null) emptyList() else globeLines, surfaceWind = globeWind, stations = if (gf != null) emptyList() else plots, extras = if (gf != null) null else file?.let { AppContainer.extras.of(it.validTime) }, gpuField = gf != null, gpuSurfaceWind = windGpu.isNotEmpty(), gpuStates = GLOBE_ON_GPU && globeKit.mode() >= 2, gpuBorders = GLOBE_ON_GPU && globeKit.mode() >= 2)
            // the stations on the GPU too, placed for this view; while the globe is dragged the last ones stay, turning with it
            if (gf == null || plots.isEmpty() && (stride == 1 || reports.isEmpty())) stationMarks = GlobeMarks.NONE
            else if (plots.isNotEmpty()) stationMarks = globeStations(gpu, plots, dark, (width * stationGrowth(width, st.cam.radius.toFloat())).toInt())
            // highways, city names and storm reports on the GPU too (chosen for this view; the names and reports wait while the globe is dragged, the last ones staying)
            val extras = if (gf == null) null else file?.let { AppContainer.extras.of(it.validTime) }
            val roads = if (extras?.roads == true && width / st.cam.radius * 6371.0 <= ROADS_MAX_KM) listOf(globeRoads(width, height, st.cam.radius)) else emptyList()
            val grow = stationGrowth(width, st.cam.radius.toFloat())
            val size = stationTextSize(width) * grow
            if (extras == null) { cityMarks = GlobeMarks.NONE; reportMarks = GlobeMarks.NONE }
            else if (stride == 1) {
                // (names only once the map is close enough for them to mean a place)
                cityMarks = if (grow > 1f) globeCities(extras.cities, project, width, height, size, dark, plots.map { it.x to it.y } + extras.reports.mapNotNull { rep -> project(rep.lat, rep.lon)?.let { it[0].toFloat() to it[1].toFloat() } }) else GlobeMarks.NONE
                reportMarks = globeReports(extras.reports, dark, size, labels = grow > 1f)
            }
            val lineMarks = if (gf == null) GlobeMarks.NONE else globeRenderer.fieldLineMarks(globeLines, st.cam, width, height, dark)
            val over = lineMarks.layers + windGpu + (if (gpuMarks) globeKit.markers(shownOverlays, width) else emptyList()) + roads + alertGpu + stationMarks.layers + reportMarks.layers
            Drawn(bitmap, listOfNotNull(fillGpu, gf) + overlayGpu.map { it.second }, if (gf != null) globeRenderer.splitUnder else null, over, lineMarks.texts + stationMarks.texts + cityMarks.texts + reportMarks.texts,
                blank = gf != null && pictureOverlays.all { it.marker && gpuMarks } && (windGpu.isNotEmpty() || globeWind == null) && !(st.settings.contours && globeRenderer.hasContours(product.grid, values, style, product)))
        }
        val bitmap = drawn.bitmap
        val km = detail?.cellKilometers ?: st.file?.let { st.product.cellDegrees * globeStep(st.product) * 111.0 }
        if (!_state.value.globe) return      // (the view went back to the flat map while this was being drawn: its picture must not replace the map's)
        update { it.copy(map = bitmap, mapCam = st.cam, busy = busy, cellKilometers = km ?: it.cellKilometers, globeFields = drawn.fields, globeUnder = drawn.under, globeBarbs = drawn.barbs, globeText = drawn.texts, globeBlank = drawn.blank) }
        if (stride == 1 && !busy) scheduleGlobeDetail()
    }

    /** The lat / lon box (west, south, east, north) of the MRMS area that is on screen when the globe is zoomed to [GLOBE_DETAIL_ZOOM] or closer. */
    private fun globeDetailView(cam: simplemodelview.GlobeCamera): DoubleArray? {
        if (globeW == 0 || cam.radius < GLOBE_DETAIL_ZOOM * 0.3 * minOf(globeW, globeH)) return null
        var west = 180.0; var south = 90.0; var east = -180.0; var north = -90.0
        for (i in 0..8) for (j in 0..8) {
            val ll = globeInverse(cam, globeW, globeH, globeW * i / 8.0, globeH * j / 8.0) ?: continue
            south = minOf(south, ll[0]); north = maxOf(north, ll[0]); west = minOf(west, ll[1]); east = maxOf(east, ll[1])
        }
        val box = doubleArrayOf(maxOf(west, globeBox[0]), maxOf(south, globeBox[1]), minOf(east, globeBox[2]), minOf(north, globeBox[3]))
        return box.takeIf { it[0] < it[2] && it[1] < it[3] }
    }

    private fun globeDetailKey(st: MrmsState) = "${st.file?.key}|${st.overlays.joinToString { it.product.directory + it.thresholdIndex + "@" + it.opacity }}|${st.product.id}|${st.rotationEcho}${st.rotationVil}|${winterOn(st.product)}"

    /** The finer drawing to use for this view: only while it still holds all that is on screen. */
    private fun globeDetailFor(st: MrmsState): GlobeDetail? {
        if (st.rainSince != null) return null
        val d = globeDetail ?: return null
        val v = globeDetailView(st.cam) ?: return null
        return d.takeIf { it.key == globeDetailKey(st) && v[0] >= it.box[0] && v[1] >= it.box[1] && v[2] <= it.box[2] && v[3] <= it.box[3] }
    }

    /** What the running [globeDetailJob] reads: the frame and layers, and the box. */
    private var detailComing: Pair<String, DoubleArray>? = null

    /**
     * Decodes what is on screen at the finest step that fits (1 km at these widths) once the view has rested, and draws the globe again with it. [rested]: the
     * fingers have just been still for a moment, so there is nothing more to wait for (a step to another frame may be one of several).
     */
    private fun scheduleGlobeDetail(rested: Boolean = false) {
        val st = _state.value
        // a sharp drawing that still holds the view needs nothing new, and the job that made it may still be reading its layers: leave it
        if (st.globe && !st.playing && globeDetailFor(st) != null) return
        // the same for one on its way that will hold the view (the redraw after a drag asks again for what was begun when the fingers rested)
        val coming = detailComing
        if (st.globe && !st.playing && globeDetailJob?.isActive == true && coming != null && coming.first == globeDetailKey(st))
            globeDetailView(st.cam)?.let { v -> val b = coming.second; if (v[0] >= b[0] && v[1] >= b[1] && v[2] <= b[2] && v[3] <= b[3]) return }
        globeDetailJob?.cancel()
        detailComing = null
        val file = st.file ?: return
        val product = st.product
        val view = globeDetailView(st.cam)
        if (view == null) { globeDetail = null; return }
        if (!st.globe || st.playing || st.rainSince != null || product.analysisId != null || globeStep(product) <= 1) return
        val key = globeDetailKey(st)
        // the cells are as fine as what is on screen (with a little over) calls for; around them, as on the flat map, a margin of up to the screen's width and
        // height on every side (less when that would be more cells than are kept for one field), so a drag or a further zoom keeps the sharp drawing
        val width = view[2] - view[0]; val height = view[3] - view[1]
        val east = view[2] + width * 0.15; val west = view[0] - width * 0.15
        val step = mrmsStep(product.cellDegrees, west, east, 3500)
        val cell = product.cellDegrees * step
        val margin = ((sqrt(AROUND_CELLS / (width / cell * (height / cell))) - 1.0) / 2.0).coerceIn(0.15, 1.0)
        val box = doubleArrayOf(view[0] - width * margin, view[1] - height * margin, view[2] + width * margin, view[3] + height * margin)
        detailComing = key to box
        globeDetailJob = viewModelScope.launch {
            if (!rested) delay(250)
            try {
                val frame = decode(product, file, "globe-detail", box, step, cache = false)
                // the radar first: its own cells go on screen with the overlays as they were, then the overlays are read at the same cells
                // (each waits while the fingers move: new grids on their way to the GPU would hold up the drag or pinch)
                suspend fun show(over: List<GlobeOverlay>): Boolean {
                    globe.rested()
                    val now = _state.value
                    if (!now.globe || globeDetailKey(now) != key) return false
                    globeDetail = GlobeDetail(key, box, synthetic(product, frame.window.grid), frame.window.values, frame.window.sourceCellDegrees * step * 111.0, over)
                    requestGlobe(coarse = false)
                    return true
                }
                if (!show(globeLayers) || st.overlays.isEmpty()) return@launch
                show(globeOverlays(file, frame.window.grid, st, { p -> mrmsStep(p.cellDegrees, west, east, 3500) }, "globe-detail|overlay", cache = false).map { it.first })
            } catch (e: CancellationException) { throw e } catch (_: Exception) { } catch (_: OutOfMemoryError) { globeDetail = null }
        }
    }

    // ---- places (bookmarks) ----


    /** The shown field's value at a place, as a line of text, without moving the map or the crosshair. */
    fun readAt(lat: Double, lon: Double): String {
        val (product, values) = shown ?: return "Nothing is shown yet"
        return readAtPlace(core, product, values, emptyList(), lat, lon) +
            (outlook.readoutAt(lat, lon, _state.value.file?.validTime)?.let { "   \u00B7 $it" } ?: "")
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
        val linesChanged = settings.contours != _state.value.settings.contours || settings.displayDiffers(_state.value.settings)
        update { it.copy(settings = settings) }
        if (linesChanged && shown != null) showFrame()
    }



    /** True when display or source choices were imported: the app restarts to take them up. */
    suspend fun importSettings(resolver: android.content.ContentResolver, uri: android.net.Uri): Boolean {
        val b = PageSettings.import(resolver, uri, prefs, _state.value.settings, { n -> update { it.copy(notice = n) } }, ::setSettings) ?: return false
        b.product?.let { prefs.edit { putString("product", it) } }       // (the SPC page's own choices)
        b.sector?.let { prefs.edit { putString("sector", it) } }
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
    /** Chooses how many of the newest scans Play (and a loop video) covers, or 0 for all of them. Restarts a running loop. */
    fun setLoopLength(frames: Int) {
        prefs.edit { putInt("mrms_loop_frames", frames) }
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

    /** The scans Play and a loop video cover: the range chosen on the time bar, else the newest N (or from the one shown). */
    fun loopWindowFor(st: MrmsState): IntRange =
        st.loopTimes?.let { (a, b) -> simplemodelview.loopIndices(st.files.map { it.validTime }, a, b) }
            ?: (if (AppContainer.loopFromShown.value) loopWindowFromShown(st.files.size, st.loopLength, st.index) else loopWindowEndingAt(st.files.size, st.loopLength, st.index))

    fun togglePlay() {
        if (!_state.value.playing) { startPlaying(); return }
        stopPlaying()
        if (_state.value.underBarbs != "off") showFrame()          // (the still picture has the whole analysis' barbs, not the loop's thinned ones)
    }

    private var asleep = false

    /**
     * The page was left: what it holds of the frames is let go (a few full grids of some 28 MB and the wind's 60 MB stayed behind, and another page ran out of memory
     * beside them). The picture stays in the state for the return, which reads the frame again ([wake]); the files are on the device.
     */
    fun sleep() {
        if (asleep || shown == null) return
        asleep = true
        stopPlaying()
        frameJob?.cancel(); preloadJob?.cancel(); readoutJob?.cancel(); globeDetailJob?.cancel()
        trim()
        synchronized(underWinds) { underWinds.clear() }
        synchronized(loopWinds) { loopWinds.clear() }
        lastFill = null; lastBarbs = null
        shown = null; secondShown = null; shownOverlays = emptyList(); shownPlots = emptyList()
        globeLayers = emptyList(); globeUnder = null; globeLines = emptyList(); globeWind = null; globeReports = emptyList(); globeDetail = null
        globeKit.drop()
        update { it.copy(gpuField = null, gpuFields = emptyList(), globeFields = emptyList(), globeText = emptyList(), globeBlank = false, gpuParticles = null, detail = null, crosshair = null, readout = null, tapLatLon = null) }
    }

    /** The page is shown again after [sleep]: the frame it was on is read and drawn anew. */
    fun wake() {
        if (!asleep) return
        asleep = false
        showFrame()
    }

    private fun stopPlaying() {
        playJob?.cancel()
        playJob = null
        update { it.copy(playing = false, prefetch = null) }
    }

    private fun startPlaying() {
        val st = _state.value
        if (st.files.size < 2) return
        if (wifiOnlyLoop && AppContainer.isMetered()) {
            update { it.copy(notice = "Loops are set to download on Wi-Fi only. Connect to Wi-Fi or change this in Settings.") }
            return
        }
        playJob = viewModelScope.launch {
            update { it.copy(playing = true, prefetch = 0f) }
            val window = loopWindowFor(st)
            try {
                val underOn = st.underAny
                val underFetched = java.util.Collections.synchronizedSet(HashSet<String>())
                playWhileLoading(window, st.files.size, { _state.value.index },
                    alongside = { prefetchArchivedAlerts(window.map { st.files[it] }) },          // the warnings and watches that were in force at each frame
                    fetch = { i ->
                        val there = repo.prefetch(st.files[i])
                        if (!there) update { it.copy(missing = it.missing + st.files[i].validTime) }
                        for (layer in st.overlays) overlayFile(layer, st.files[i], st)?.let { f -> try { repo.prefetch(f) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
                        // the surface analysis last: one file (two messages) serves the scans of a quarter hour
                        if (underOn) underPick(st.files[i])?.takeIf { underFetched.add(it.url) }?.let { pick ->
                            try {
                                surface.prefetch(pick, if (st.underTemp) AnalysisCatalog.byId(st.underFill)?.needs ?: emptyList() else emptyList())
                                if (st.underBarbs != "off" && pick.rtma) keepLoopWind(st, pick)          // (unpacked too, so its first frame does not wait for it)
                            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                        }
                        there
                    },
                    onProgress = { p -> update { it.copy(prefetch = p) } },
                    show = { next -> update { it.copy(index = next) }; Timings.timed("loop frame") { showCurrent() } },
                    dwell = { 150L })
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(playing = false, prefetch = null, busy = false, error = e.message) }
            }
        }
    }

    // ---- share / export ----
    /** The sector an export of [area] starts from (a meso area, or the one on screen). */
    private fun sectorOf(area: ShareArea) = (area as? ShareArea.Meso)?.sector ?: _state.value.sector

    /** Whole pixels per cell for an export: about 1800 px wide, at most 8 per cell, under about 8 million pixels. */
    private fun exportScale(cols: Int, rows: Int) = exportScale(cols, rows, 8)

    /**
     * The map picture of an export for one file. The screen area is decoded afresh at the finest step that suits its size, so a zoomed-in
     * export has 1 km (rotation 500 m) detail, not the cells of the screen's overview.
     */
    private fun exportCtx() = ExportCtx(_state.value, view, viewport.copyOf(), globeW, globeH, shownGrid)

    private val exporter = Exporter(renderer, { map.gpu }, ::reportNotice, { videoDir(getApplication()) }) { exportDir(getApplication()) }

    /** One scan for an export: decoded on the area's window (the sector, or the part on screen, put onto the shown grid), with the page's overlays, temperature under it, stations and alerts laid on by the exporter. Null when the area cannot be planned. */
    private suspend fun scanField(area: ShareArea, product: MrmsProduct, file: MrmsFile, x: ExportCtx<MrmsState>): PaneField? {
        val st = x.st
        val v = x.view
        val frame: MrmsFrame
        val coords: DoubleArray
        val label: String
        val viewName: String
        val cache: Boolean
        val stepOf: (MrmsProduct) -> Int
        if (area == ShareArea.Screen && v != null) {
            // the visible part: a window of the shown (Lambert) grid, with the lat / lon box that surely covers it decoded and put onto it
            val g = v.grid
            val w = visibleWindow(v, x.viewport)
            val step = mrmsStep(product.cellDegrees, w.west, w.east, 2400)
            val crop = core.planLambertCrop(g, w.colMin, w.rowMin, w.colMax, w.rowMax, lambertCellMeters(product.cellDegrees * step, w.south, w.north)) ?: return null
            coords = doubleArrayOf(w.west - 0.05, w.south - 0.05, w.east + 0.05, w.north + 0.05)
            frame = decode(product, file, "screen", coords, step, cache = false, target = FrameTarget.Onto(crop))
            label = "screen"; viewName = "Screen area"; cache = false
            stepOf = { p -> mrmsStep(p.cellDegrees, w.west, w.east, 2400) }
        } else {
            val sector = sectorOf(area)
            coords = sectorBox(sector)
            frame = decode(product, file, sector.name, coords, stepFor(product, sector), target = FrameTarget.Planned)
            label = sector.name; viewName = sector.name; cache = true
            stepOf = { p -> stepFor(p, sector) }
        }
        outlook.ensure(file.validTime)
        AppContainer.stormMotion.ensure(file.validTime)
        AppContainer.lightning.ensure(file.validTime)
        val grid = frame.window.grid
        frame.source?.let { exportSources["main|${file.validTime}"] = it }
        return PaneField(
            grid, frame.window.values, synthetic(product, grid), baseStyle(product),
            extras = { box ->
                val overlays = overlayLayers(file, label, coords, box, cache, st, stepOf)
                val under = underParts(file, box, st)
                val plots = plotsFor(file, box, gridCoverBox(core, box.grid), st)
                RenderExtras(
                    overlays.map { it.layer }, alertDraws(box, alertShapesFor(file, st)) + outlookDraws(core, outlook, box, file.validTime) + lightningDraws(core, AppContainer.lightning.state.value, box, file.validTime) + iceDraws(core, iceFor(file.validTime), box) + probSevereDraws(core, AppContainer.probSevere.state.value, box, file.validTime) + stormDraws(core, AppContainer.stormMotion, box, file.validTime),
                    under.fill, under.lines, plots, halo = mrmsHasHalo(product), surfaceWind = under.wind,
                    keys = overlayKeys(st) + listOfNotNull(under.fillKey),
                    lineKeys = LineKey.alerts(exportAlerts, coords),
                )
            },
            window = { g -> View(viewName, 0, 0, g.columns, g.rows, exportScale(g.columns, g.rows), 1, g) },
        )
    }

    /** A color key for every overlay chosen that has a scale (the strike crosses are colored by their age): the same on every frame of a video. */
    private fun overlayKeys(st: MrmsState): List<ColorKey> = st.overlays.filter { !it.product.id.startsWith("NLDN") }
        .map { l -> styleForLayer(l).let { style -> ColorKey(l.product.displayTitle, style.copy(stops = style.stops.filter { it.value >= style.hideBelow })) } }

    /** A rainfall total for an export: the total on the sector's grid, the part on screen or all of it. Drawn without contours. */
    private suspend fun totalField(area: ShareArea, spec: PaneSpec, validTime: Long, x: ExportCtx<MrmsState>): PaneField? {
        val st = x.st
        val sector = if (area is ShareArea.Meso) sectorOf(area) else st.sector
        val f = fieldOf(spec, validTime, 600, sector) ?: return null
        val settings = st.settings.forExport()
        return PaneField(
            f.grid, f.values, f.product, f.product.style,
            window = { g ->
                if (area == ShareArea.Screen) {
                    val (l, t, r, b) = x.viewport.toList()
                    val col0 = floor(l * g.columns).toInt().coerceIn(0, g.columns - 2)
                    val row0 = floor((1f - b) * g.rows).toInt().coerceIn(0, g.rows - 2)
                    val cols = (ceil(r * g.columns).toInt() - col0).coerceIn(2, g.columns - col0)
                    val rows = (ceil((1f - t) * g.rows).toInt() - row0).coerceIn(2, g.rows - row0)
                    View("Screen area", col0, row0, cols, rows, exportScale(cols, rows), 1, g)
                } else View("Rainfall", 0, 0, g.columns, g.rows, exportScale(g.columns, g.rows), 1, g)
            },
            drawing = Drawing(false, settings.counties, settings.barbDensity),
        )
    }

    /** The globe as turned now, drawn at export size with the page's overlays, temperature and alerts. */
    private suspend fun globeFrame(product: MrmsProduct, file: MrmsFile, x: ExportCtx<MrmsState>, side: Int): Pair<Bitmap, PaneField> {
        val st = x.st
        val style = baseStyle(product)
        val frame = decode(product, file, "globe", globeBox, globeStep(product))
        frame.source?.let { exportSources["main|${file.validTime}"] = it }
        outlook.ensure(file.validTime)
        AppContainer.stormMotion.ensure(file.validTime)
        AppContainer.lightning.ensure(file.validTime)
        val fr = GlobeGpuKit.exportFraming(st.cam, x.globeW, x.globeH, st.sector, side)       // tight on the page's region when it is in view, else the globe as turned now
        val cam = fr.cam; val w = fr.width; val h = fr.height
        val project: PlaceProjection = { la, lo -> globeForward(cam, w, h, la, lo) }
        val layers = globeOverlays(file, frame.window.grid, st).map { it.first }
        var underlay: GlobeOverlay? = null
        var fieldLines: List<FieldLines> = emptyList()
        var fillKey: ColorKey? = null
        var wind: SurfaceWind? = null
        if (st.underAny) {
            underTemp(file, frame.window.grid)?.let { t ->
                wind = underWind(st, t)
                exportSources["surface|${file.validTime}"] = t.pick.label
                if (st.underTemp) underFillField(st, t)?.let { f -> underlay = GlobeOverlay(t.grid, f.values, f.style.copy(opacity = Underlay.FILL_OPACITY)); fillKey = ColorKey("${AnalysisCatalog.byId(st.underFill)?.title ?: "Surface"} (fill)", f.style, fillMarks(f)) }
                if (st.underLines) fieldLines = underLineSet(st, t, null).lines
            }
        }
        guidanceLines(st, file.validTime, null, null)?.let { fieldLines = fieldLines + it.lines; exportSources["refs|${file.validTime}"] = it.note }
        val shapes = alertShapesFor(file, st)
        val settings = st.settings.forExport()
        val reports = if (st.stations) stationReports(file.validTime, globeBox) else emptyList()
        val alerts = withContext(Dispatchers.Default) { alertDrawsWith(shapes, project, wideOn(w / cam.radius * 6371.0)) + outlookDrawsOn(outlook, file.validTime, project) + lightningDrawsOn(AppContainer.lightning.state.value, file.validTime, project) + iceDrawsOn(iceFor(file.validTime), project) + probSevereDrawsOn(AppContainer.probSevere.state.value, file.validTime, project) + stormDrawsOn(AppContainer.stormMotion, file.validTime, maxOf(w, h), project) }
        val syn = synthetic(product, frame.window.grid)
        val plots = stationPlotsOn(reports, w, h, st.units.celsius, st.stationDensity, project)
        suspend fun draw(f: GlobeGpuKit.Flags?) = withContext(Dispatchers.Default) {
            globeRenderer.render(
                frame.window.grid, frame.window.values, style, emptyList(), cam, w, h, 1, dark = false, product = syn, contours = st.settings.contours, barbDensity = settings.barbDensity,
                alerts = alerts, counties = settings.counties, overlays = layers, baseHalo = mrmsHasHalo(product), underlay = if (f?.field == true) null else underlay, fieldLines = fieldLines,
                surfaceWind = wind, stations = plots,
                gpuField = f?.field ?: false, gpuContours = f?.contours ?: false, gpuBarbs = f?.barbs ?: false, gpuSurfaceWind = f?.surfaceWind ?: false, gpuStates = f != null,
            )
        }
        // the same renderer as the screen when it draws this picture (the temperature fill under the radar is a GPU field of its own and the swath halo an effect of the field)
        val gpuPicture = if (gpuDrawsRadar(underlay, product)) globeKit.picture(frame.window.grid, frame.window.values, style, null, cam, w, h, st.settings.contours, settings.barbDensity, wind, beneath = underField(underlay), effect = if (mrmsHasHalo(product)) 1 else 0) { f -> draw(f) } else null
        val bitmap = gpuPicture ?: draw(null)
        return bitmap to PaneField(frame.window.grid, frame.window.values, synthetic(product, frame.window.grid), style, keys = overlayKeys(st) + listOfNotNull(fillKey), globeLines = fieldLines, globeKeys = LineKey.alerts(exportAlerts, null))
    }

    /**
     * What an export of [files] (the shown product's scans) is, taken from [x]: each pane's extractor (a scan, or the other product's nearest one; a rainfall
     * total), the page's extras on it, and the page's own drawing of the globe.
     */
    /** What each frame of the export was read from, by scan time: the analysis field itself ("RTMA-RU"), and the analysis under the radar ("RTMA 21:00Z", or the NBM forecast when there is none). The header names them. */
    private val exportSources = HashMap<String, String>()
    /** The outlines of every frame of the export: one key for all of them, so a video's pictures stay the same shape. */
    private var exportAlerts: List<AlertShape> = emptyList()

    private suspend fun exportJob(area: ShareArea, asked: List<MrmsFile>, x: ExportCtx<MrmsState>): ExportJob {
        exportSources.clear()
        val st = x.st
        // a time with no analysis is left out of a loop, not drawn with another time's picture under its name
        val files = if (st.product.analysisId == null || st.rainSince != null) asked else asked.filter { repo.prefetch(it) }.ifEmpty { asked }
        val settings = st.settings.forExport()
        exportAlerts = files.flatMap { alertShapesFor(it, st) }
        // the ice of every hour the export covers, read before it is drawn: a frame must not go out without the hatching the page would show
        if (st.winter && WinterRadar.applies(st.product)) for (hour in files.map { iceHour(it.validTime) }.distinct()) if (hour !in iceHours) try {
            iceHours[hour] = withContext(Dispatchers.Default) { simplemodelview.WinterIce.load(AppContainer.nbm, core, hour, System.currentTimeMillis() / 1000) }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* drawn without it, and the caption then does not name the NBM */ }
        val spec = specOf(st)
        val cmp = compareOf(st, area)
        val now = System.currentTimeMillis() / 1000
        val filesB = cmp?.takeIf { !it.isTotal && st.history == null }?.let { newestScans(it.product, now) }
        val totals = HashMap<PaneSpec, PaneField>()       // a total is made once, for every frame
        suspend fun pane(sp: PaneSpec, file: MrmsFile?, valid: Long): PaneField? {
            if (sp.isTotal) return totals[sp] ?: totalField(area, sp, valid, x)?.also { totals[sp] = it }
            val use = file ?: (if (st.history != null) repo.fileNear(sp.product, valid, 600) else nearestFile(filesB ?: newestScans(sp.product, now), valid, 600)) ?: return null
            return scanField(area, sp.product, use, x)
        }
        val panes = buildList {
            add(ExportPane(specTitle(spec)) { i -> pane(spec, files[i], files[i].validTime) })
            if (cmp != null) add(ExportPane(specTitle(cmp)) { i -> pane(cmp, null, files[i].validTime) })
        }
        val globe: (suspend (Int, Int) -> Pair<Bitmap, PaneField>)? = if (area == ShareArea.Globe && x.globeW > 0) { i, side -> globeFrame(st.product, files[i], x, side) } else null
        return ExportJob(
            files.map { f -> ExportFrame({ header(f, st, barbs = area != ShareArea.Globe) }) }, panes, { g -> View("Area", 0, 0, g.columns, g.rows, exportScale(g.columns, g.rows), 1, g) },
            Drawing(st.settings.contours, settings.counties, settings.barbDensity),
            { ext -> fileName(st.product, files.last(), ext) }, globe = globe,
        )
    }

    private fun header(file: MrmsFile, st: MrmsState = _state.value, barbs: Boolean = true): String {
        val name = overlayName(st.overlays)
        val surface = listOfNotNull(
            "wind barbs (kt)".takeIf { barbs && (st.underBarbs == "wind" || st.underBarbs == "moving") }, "wind barbs, red = gust over wind (kt)".takeIf { barbs && st.underBarbs == "gust" },      // (the globe draws none)
        ).joinToString(", ")
        val radar = st.product.analysisId == null || st.overlays.any { it.product.analysisId == null }
        val analysis = st.product.analysisId != null || st.overlays.any { it.product.analysisId != null } || st.underAny
        val main = exportSources["main|${file.validTime}"]
        // (what is under it is the rapid update: when the field is too, at the same time, it is the same file, said once)
        val underRead = exportSources["surface|${file.validTime}"]?.takeUnless { s -> main == "RTMA-RU" && s == "RTMA " + simplemodelview.formatClock(file.validTime) }
        val read = listOfNotNull(main, underRead)
        val analysisCredit = simplemodelview.ExportCaption.ANALYSIS + if (read.isEmpty()) "" else " (${read.joinToString("; ")})"
        val sources = listOfNotNull(simplemodelview.ExportCaption.MRMS.takeIf { radar }, analysisCredit.takeIf { analysis }, "SPC REFS".takeIf { st.underHeight || st.underHeight850 || exportSources["refs|${file.validTime}"] != null },
            // (the picture has no key for the hatching, so the credit is it)
            "NOAA NBM forecast ice (pink / freezing rain, purple \\ sleet)".takeIf { iceFor(file.validTime)?.let { it.freezingRain.isNotEmpty() || it.sleet.isNotEmpty() } == true })
        // (the date in full: a picture of a day of the past is looked at later)
        return simplemodelview.ExportCaption.header(sources, simplemodelview.ExportCaption.valid(file.validTime), if (name.isNotEmpty()) "+ $name" else null, surface, exportSources["refs|${file.validTime}"]?.let { "+ $it" })
    }

    private fun fileName(product: MrmsProduct, file: MrmsFile, extension: String): String {
        val c = simplemodelview.civilFromEpoch(file.validTime)
        fun p(n: Int) = n.toString().padStart(2, '0')
        return "mrms_${product.directory.filter { it.isLetterOrDigit() || it == '_' }.take(44)}_${c[0]}${p(c[1])}${p(c[2])}${p(c[3])}${p(c[4])}.$extension"
    }

    /** The second pane when a compare is on and can be shared (not on the globe), else null. */
    private fun compareOf(st: MrmsState, area: ShareArea): PaneSpec? = st.other?.takeIf { st.compare && area != ShareArea.Globe }

    suspend fun buildShareFile(area: ShareArea = ShareArea.Whole, size: VideoSize? = null): File? = withContext(Dispatchers.Default) {
        val x = exportCtx()
        val st = x.st
        val file = st.file ?: return@withContext null
        // a rainfall total: the picture is the total on screen (the sector's grid), not a radar file
        if (st.rainSince != null && compareOf(st, area) == null) {
            val (p, values) = shown ?: return@withContext null
            val g = shownGrid ?: return@withContext null
            if (p.id != "rain_since") return@withContext null
            // the part of the total on screen, or the whole of it (the sector)
            val box = if (area == ShareArea.Screen) {
                val (l, t, r, b) = viewport.toList()
                val col0 = floor(l * g.columns).toInt().coerceIn(0, g.columns - 2)
                val row0 = floor((1f - b) * g.rows).toInt().coerceIn(0, g.rows - 2)       // the picture's top is north
                val cols = (ceil(r * g.columns).toInt() - col0).coerceIn(2, g.columns - col0)
                val rows = (ceil((1f - t) * g.rows).toInt() - row0).coerceIn(2, g.rows - row0)
                View("Screen area", col0, row0, cols, rows, exportScale(cols, rows), 1, g)
            } else View("Rainfall", 0, 0, g.columns, g.rows, exportScale(g.columns, g.rows), 1, g)
            val map = renderer.render(p, p.style, values, emptyList(), box, dark = false, contours = false, counties = st.settings.forExport().counties, barbDensity = st.settings.forExport().barbDensity)
            val info = st.rainInfo?.takeIf { it.isNotBlank() } ?: ""
            // the title says where the total starts: the line says where it ends and what it is made of
            val parts = info.split("  \u00B7  ")
            val through = parts.firstOrNull()?.substringAfter("\u2192 ", "")?.trim().orEmpty()
            val line = simplemodelview.ExportCaption.header(listOf(simplemodelview.ExportCaption.MRMS), "from ${simplemodelview.formatStamp(st.rainSince)}", "through $through".takeIf { through.isNotEmpty() }, *parts.drop(1).toTypedArray())
            val image = renderer.shareImage(map, p, p.style, line, emptyList())
            val out = File(exportDir(getApplication()), "mrms_rainfall_${simplemodelview.civilFromEpoch(st.rainSince).let { c -> "%04d%02d%02d%02d".format(c[0], c[1], c[2], c[3]) }}_to_${simplemodelview.civilFromEpoch(file.validTime).let { c -> "%04d%02d%02d%02d%02d".format(c[0], c[1], c[2], c[3], c[4]) }}.png")
            image.savePng(out)
            return@withContext out
        }
        // a compare has both panes on the picture
        exporter.picture(exportJob(area, listOf(file), x), size)
    }

    /** Renders every file of the loop into an MP4 and returns it. [onProgress] gets (done, total). Files come from the HTTP cache once played. */
    suspend fun buildLoopFile(area: ShareArea, size: VideoSize, onProgress: (Int, Int) -> Unit): File? {
        val x = exportCtx()      // what the page shows now: the loop follows this, not what the page is changed to meanwhile
        val st = x.st
        val window = loopWindowFor(st)
        if (window.count() < 2) return null
        return exporter.loop(exportJob(area, window.map { st.files[it] }, x), size, onProgress)
    }

    /** Estimated size of a loop video of the current product and area, for the share dialog. */
    fun estimateLoopMegabytes(area: ShareArea, size: VideoSize): Double {
        val g = shownGrid
        val (w, h) = when {
            area == ShareArea.Globe -> GLOBE_LOOP_SIDE to GLOBE_LOOP_SIDE
            g == null -> 1800 to 900
            else -> {
                val s = exportScale(g.columns, g.rows)
                g.columns * s to g.rows * s
            }
        }
        val panes = if (compareOf(_state.value, area) != null) 2 else 1
        return VideoSize.estimateMegabytes(size, w, h * panes + w / 6 * (panes + 1) / 2 + (if (panes == 2) w / 6 else 0), loopWindowFor(_state.value).count())   // + header and legend(s)
    }
}

/**
 * The Analysis page's choices, taken over once by the radar page (which has the analysis fields now): its T / Td / RH lines become the radar page's, and its second
 * compare pane (an analysis field) becomes the radar page's, each unless the radar page already has its own.
 */
private fun takeAnalysisChoices(prefs: android.content.SharedPreferences): Boolean {
    if (prefs.getBoolean("analysis_choices_taken", false)) return true
    prefs.edit {
        putBoolean("analysis_choices_taken", true)
    val lines = prefs.getString("analysis_lines", null)?.split(',').orEmpty()
    if (lines.isNotEmpty() && listOf("mrms_under_tl", "mrms_under_td", "mrms_under_rh").none { prefs.contains(it) }) {
        putBoolean("mrms_under_tl", "t" in lines).putBoolean("mrms_under_td", "td" in lines).putBoolean("mrms_under_rh", "rh" in lines)
    }
    val second = prefs.getString("analysis_compare", null)
    if (second != null && !prefs.contains("mrms_compare") && AnalysisCatalog.byId(second) != null) putString("mrms_compare", "ANL_$second")
    }
    return true
}
