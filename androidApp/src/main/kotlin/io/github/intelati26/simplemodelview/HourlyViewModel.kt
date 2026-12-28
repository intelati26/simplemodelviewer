package io.github.intelati26.simplemodelview

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import simplemodelview.epochSeconds
import simplemodelview.GfsProduct
import simplemodelview.GridField
import simplemodelview.Grid
import simplemodelview.HourlyCatalog
import simplemodelview.HourlyModel
import simplemodelview.HourlyRun
import simplemodelview.Product
import simplemodelview.Sector
import simplemodelview.VideoSize
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.WindProducts
import simplemodelview.readout
import kotlin.math.floor
import androidx.core.content.edit

/** What the hourly models page shows: HRRR or RRFS, a run, a forecast hour (1 to 18) and one of the GFS page's surface products. */
data class HourlyState(
    val model: HourlyModel = HourlyModel.HRRR,
    val runs: List<HourlyRun> = emptyList(),
    val nextRun: simplemodelview.NextRun? = null,   // the run that has not begun to arrive
    val late: simplemodelview.Late? = null,      // a run that should be here and is not
    val run: HourlyRun? = null,
    val uploads: Map<Int, Long> = emptyMap(),    // when each hour's file came
    val leads: List<Int> = emptyList(),          // the forecast hours the run has so far, within the 1 to 18 the page shows
    val index: Int = 0,
    val favorites: Set<String> = emptySet(),     // the starred products of the picker
    val products: List<GfsProduct> = HourlyCatalog.products(HourlyModel.HRRR),
    val product: GfsProduct = HourlyCatalog.products(HourlyModel.HRRR).first(),
    val sector: Sector = Sector.all[0],
    val map: Bitmap? = null,
    val style: Style? = null,
    val busy: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val readout: String? = null,
    val crosshair: Pair<Float, Float>? = null,
    val playing: Boolean = false,
    val notice: String? = null,
    val places: List<simplemodelview.Place> = emptyList(),
    val tapLatLon: Pair<Double, Double>? = null,
    val detail: DetailLayer? = null,             // a finer picture of the zoomed-in part, drawn after the zoom settles
    val gpuField: GpuField? = null,
    val gpuFields: List<GpuField> = emptyList(),    // a wind product: its color plane drawn by the GPU (its height lines and barbs are GPU layers too)
    val globe: Boolean = false,                  // the field on a globe that turns, in place of the flat map
    val globeField: GpuField? = null,             // the globe's field, contour lines and barbs drawn by the GPU (see GlobeGpuKit), with the sphere under the field
    val globeUnder: android.graphics.Bitmap? = null,
    val globeUhFill: GpuField? = null,             // the updraft helicity's faint fill over the composite reflectivity, on the globe
    val globeContours: List<GpuLayer> = emptyList(),
    val mapCam: simplemodelview.GlobeCamera? = null,       // the camera the globe's picture was drawn for
    val globeBarbs: List<GpuLayer> = emptyList(),
    val cam: simplemodelview.GlobeCamera = simplemodelview.GlobeCamera(38.0, -97.0, 380.0),
    val focus: simplemodelview.MapFocus? = null, // the part of the next map picture to zoom to (set on leaving the globe), cleared once applied
    val contours: Boolean = AppContainer.prefs.getBoolean("contours", true),      // the shared contours setting, for the map layers row              // the field drawn by the GPU under the picture (the bitmap then holds only what goes over it)
    val loopSpanHours: Int = 6,                  // how many hours of the run Play and a loop video show (0: all of them)
    val loopTimes: Pair<Long, Long>? = null,     // the loop as a range of valid times chosen on the time bar (overrides the span)
    val prefetch: Float? = null,                 // the share of a loop's hours read so far, while Play loads them
    val compare: Boolean = false,                // the other model's picture of the same product and time under this one (what: [beside])
    val beside: simplemodelview.HourlyBeside = simplemodelview.HourlyBeside.MODEL,
    val paneB: List<Bitmap>? = null,             // the other model's own field and, over it, the shared lines
    val gpuB: GpuPane? = null,                   // the second pane's field and lines when the GPU draws them (paneB then holds only what goes over)
    val paneBLoading: Boolean = false,           // that picture is being made (the pane says so)
    val titleB: String? = null,
    val styleB: Style? = null,
    val diff: Boolean = false,                   // the lower pane shows this model minus the other (the two share one grid: a plain field in the same units)
    val layersTick: Int = 0,                     // counts the changes of the GPU line layers that are not in the state (the barbs laid out again for a zoom)
    val settings: Settings = PageSettings.read(AppContainer.prefs),     // the display settings every model page shares (contours, barbs, counties, timings, wind drawing)
) {
    val lead: Int? get() = leads.getOrNull(index)

    /** The hours as the files the shared time controls take (only their times and run matter). */
    val frames: List<simplemodelview.NbmFile> get() = run?.let { r -> leads.map { simplemodelview.NbmFile(r.key(it), r.epoch, r.valid(it), null, 0L) } }.orEmpty()
}

class HourlyViewModel(app: Application) : AndroidViewModel(app) {
    private val core = AppContainer.core
    private val repo = HourlyRepository()
    private val renderer = MapRenderer(core, AppContainer.lines)
    private val prefs = AppContainer.prefs

    /** Stars or unstars a product of the picker. */
    fun toggleFavorite(id: String) { val favorites = toggleFavorite(prefs, _state.value.favorites, id); update { it.copy(favorites = favorites) } }
    private val _state = MutableStateFlow(initial())
    val state: StateFlow<HourlyState> = _state
    private var dark = systemDark(app)
    private var shown: Pair<Product, FloatArray>? = null
    private var view: View? = null
    private var job: Job? = null
    private val handoff = GlobeHandoff(core)
    private val globeRenderer = GlobeRenderer(core, AppContainer.lines)
    private val globe = GlobeDriver(viewModelScope, { renderGlobeNow(it) }, { turn -> update { it.copy(cam = turn(it.cam)) } }, { GlobeDomains.of(core, shown?.first?.grid) }, { _state.value.globeField != null })

    private fun HourlyRepository() = simplemodelview.HourlyRepository(AppContainer.http, core, AppContainer.gribStore, AppContainer.mpas)

    private fun initial(): HourlyState {
        val model = HourlyModel.of(prefs.getString("hourly_model", null))?.takeIf { it.mpas == null || mpasOn(prefs) } ?: HourlyModel.HRRR
        val products = HourlyCatalog.products(model)
        val product = products.firstOrNull { it.id == prefs.getString("hourly_product", null) } ?: HourlyCatalog.default(products)
        val sector = Sector.all.firstOrNull { it.name == prefs.getString("hourly_sector", null) } ?: Sector.all[0]
        return HourlyState(model = model, products = products, product = product, sector = sector, globe = AppContainer.alphaGlobe, loopSpanHours = prefs.getInt("hourly_loop_hours", 6))
    }

    /** The color bar's range or colors changed: the same picture drawn again. */
    fun colorsChanged() { if (shown != null) { job?.cancel(); job = viewModelScope.launch { showFrame() } } }

    fun setDark(isDark: Boolean) { if (dark != isDark) { dark = isDark; if (shown != null) { job?.cancel(); job = viewModelScope.launch { showFrame() } } } }

    /** Asks the server again which runs there are, and shows the newest run's hour 1 (what "Now" means on this page too). */
    fun load() = load(null)

    /** [keepValid]: the valid time on show, kept when the newest run that has it can (a model switch, a run pick); null opens the newest run's first hour. */
    private fun load(keepValid: Long?) {
        job?.cancel()
        job = viewModelScope.launch {
            update { it.copy(busy = true, error = null, status = "Looking for the newest run…") }
            try {
                val runs = repo.listRuns(_state.value.model, System.currentTimeMillis() / 1000)
                if (runs.isEmpty()) throw IllegalStateException("No ${_state.value.model.title} runs were found. Check the connection and try again.")
                update { it.copy(runs = runs) }
                val model = _state.value.model
                val same = keepValid?.let { valid ->
                    runs.take(6).firstOrNull { r -> val lead = ((valid - r.epoch) / 3600).toInt(); valid >= r.epoch && lead in r.viewLeads && lead in repo.leads(r) }
                }
                openRun(same ?: runs.first(), keepValid = if (same != null) keepValid else null)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, status = null, error = e.message ?: "Something went wrong") }
            }
        }
    }

    private suspend fun openRun(run: HourlyRun, keepValid: Long?) {
        val (all, uploads) = repo.leadsAndUploads(run)
        val leads = all.filter { it in run.viewLeads }
        if (leads.isEmpty()) throw IllegalStateException("${run.label} has no forecast hours yet.")
        val at = keepValid?.let { leads.indexOf(((it - run.epoch) / 3600).toInt()) }?.takeIf { it >= 0 }
            ?: (if (run.model.mpas != null) leads.indexOfFirst { run.valid(it) >= System.currentTimeMillis() / 1000 }.takeIf { it >= 0 } else null) ?: 0          // (an MPAS run is posted hours after its start: it opens at the present, not in the past)
        val products = HourlyCatalog.products(run)
        update { st -> st.copy(run = run, leads = leads, uploads = uploads, index = at, products = products, product = products.firstOrNull { it.id == st.product.id } ?: HourlyCatalog.default(products)) }
        showFrame()
    }

    fun pickModel(model: HourlyModel) {
        if (model == _state.value.model) return
        prefs.edit { putString("hourly_model", model.id) }
        val products = HourlyCatalog.products(model)
        val product = products.firstOrNull { it.id == _state.value.product.id } ?: HourlyCatalog.default(products)
        val valid = _state.value.let { st -> st.lead?.let { st.run?.valid(it) } }       // the time on show goes with the switch
        update { it.copy(model = model, products = products, product = product, runs = emptyList(), run = null, leads = emptyList(), map = null, readout = null, late = null, nextRun = null) }
        viewModelScope.launch { checkLate() }
        shown = null; view = null
        load(valid)
    }

    fun pickRun(run: HourlyRun) {
        job?.cancel()
        job = viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            try { openRun(run, keepValid = _state.value.let { st -> st.lead?.let { st.run?.valid(it) } }) } catch (e: CancellationException) { throw e } catch (e: Exception) { update { it.copy(busy = false, status = null, error = e.message) } }
        }
    }

    /** A region of the country (the shared chooser's): the same picture, redrawn over it. */
    fun pickSector(sector: Sector) {
        if (sector.name == _state.value.sector.name) return
        prefs.edit { putString("hourly_sector", sector.name) }
        stopPlaying()
        update { it.copy(sector = sector, globe = false, crosshair = null, readout = null, tapLatLon = null) }
        job?.cancel(); job = viewModelScope.launch { showFrame() }
    }

    // ---- the globe (as on the other model pages: the same driver, renderer and hand-off to and from the flat map) ----
    fun setGlobe(on: Boolean) {
        if (_state.value.globe == on) return
        stopPlaying()
        val cam = handoff.switching(on, view, map.viewport, globe.w, globe.h)
        update { it.copy(globe = on, cam = cam?.let(globe::fitted) ?: it.cam, crosshair = null, readout = null, tapLatLon = null, detail = null) }
        job?.cancel(); job = viewModelScope.launch { showFrame() }
    }

    /** Back to the flat map from the globe: the sector that holds what the globe shows, zoomed to it. */
    /** A region picked while on the globe: the camera zooms to the region's extent and the globe stays free to turn (it is not locked to the region). */
    fun zoomGlobeTo(sector: Sector) {
        if (globe.w == 0) return
        val cam = handoff.fit(doubleArrayOf(sector.west, sector.south, sector.east, sector.north), globe.w, globe.h).let(globe::fitted)
        update { it.copy(cam = cam, crosshair = null, readout = null, tapLatLon = null) }
        globe.request(false)
    }

    fun showMapHere() { handoff.leaving(_state.value.cam, globe.w, globe.h)?.let { s -> if (s.name == _state.value.sector.name) { update { it.copy(globe = false) }; job?.cancel(); job = viewModelScope.launch { showFrame() } } else pickSector(s) } }

    fun focusApplied() = update { it.copy(focus = null) }

    fun setGlobeInsets(top: Int, bottom: Int) = globe.setInsets(top, bottom)
    fun setGlobeSize(w: Int, h: Int) = globe.setSize(w, h, onFirst = { w, h -> update { it.copy(cam = (handoff.enter?.let { b -> handoff.fit(b, w, h) } ?: handoff.lambertDefault(it.sector, w, h)).let(globe::fitted)) } }, after = { handoff.enter = null }, ready = { _state.value.globe && shown != null })

    fun globeGesture(dx: Float, dy: Float, zoom: Float, px: Float, py: Float) = globe.gesture(dx, dy, zoom, px, py)

    private suspend fun renderGlobeNow(stride: Int) {
        val (product, values) = shown ?: return
        if (globe.w == 0 || values.size < product.grid.cells) return
        val st = _state.value
        val run = st.run ?: return
        val lead = st.lead ?: return
        val valid = run.valid(lead)
        outlook.want(valid, run.epoch)
        val settings = PageSettings.read(prefs)
        class Drawn(val bitmap: Bitmap, val field: GpuField?, val under: Bitmap?, val contours: List<GpuLayer>, val barbs: List<GpuLayer>, val uhFill: GpuField?)
        val uh = shownUh?.takeIf { product.id == HourlyCatalog.COMPOSITE_UH && it.values.size >= it.grid.cells }
        val uhContours = uhLines(run, lead, uh)
        val drawn = withContext(Dispatchers.Default) {
            // the GPU draws the field (and with it the contour lines and the barbs) when it can; the picture then holds what goes over them
            val plan = globeKit.plan(product.grid, values, product.style, product, st.cam, globe.w, globe.h, dark, settings.contours, settings.barbDensity, shownWind)
            val f = plan?.flags
            val alertGpu = if (plan != null) globeKit.alertLayers(globe.w, st.cam.radius) { outlookDrawsOn(outlook, valid, run.epoch, it) } else emptyList()
            val alerts = if (plan != null) emptyList() else outlookDrawsOn(outlook, valid, run.epoch) { lat, lon -> simplemodelview.globeForward(st.cam, globe.w, globe.h, lat, lon) }
            val bitmap = globeRenderer.render(
                product.grid, values, product.style, emptyList(), st.cam, globe.w, globe.h, stride, dark, product, settings.contours, settings.barbDensity, alerts = alerts, surfaceWind = shownWind, counties = settings.counties,
                fieldLines = uhContours, gpuField = f != null, gpuContours = f?.contours == true, gpuBarbs = f?.barbs == true, gpuSurfaceWind = f?.surfaceWind == true, gpuStates = globeKit.mode() >= 2, gpuBorders = globeKit.mode() >= 2,
            )
            Drawn(bitmap, plan?.field, if (plan != null) globeRenderer.splitUnder else null, (plan?.contours ?: emptyList()) + alertGpu, plan?.barbs ?: emptyList(),
                if (plan != null && uh != null) globeKit.field(uh.grid, UH_FILL_STYLE, uh.values.copyOfRange(0, uh.grid.cells)) else null)
        }
        if (!_state.value.globe) return      // (the view went back to the flat map while this was being drawn: its picture must not replace the map's)
        update { it.copy(map = drawn.bitmap, mapCam = st.cam, busy = false, status = null, globeField = drawn.field, globeUnder = drawn.under, globeContours = drawn.contours, globeBarbs = drawn.barbs, globeUhFill = drawn.uhFill) }
        // the tapped place keeps its read-out through a new time or product
        _state.value.tapLatLon?.let { (la, lo) -> simplemodelview.globeForward(_state.value.cam, globe.w, globe.h, la, lo)?.let { onGlobeTap(it[0].toFloat(), it[1].toFloat()) } }
    }

    fun onGlobeTap(px: Float, py: Float) {
        val (product, values) = shown ?: return
        val ll = simplemodelview.globeInverse(_state.value.cam, globe.w, globe.h, px.toDouble(), py.toDouble())
        if (ll == null) { clearTap(); return }
        val grid = product.grid
        val (c, r) = core.latLonToGrid(grid, ll[0], ll[1])
        val column = Math.round(c).toInt()
        val row = Math.round(r).toInt()
        val text = if (column !in 0 until grid.columns || row !in 0 until grid.rows)
            "${simplemodelview.placeLabel(ll[0], ll[1])}   outside the ${_state.value.model.title} area" else readout(core, product, values, emptyList(), column, row) + rotationAt(product, column, row)
        update { it.copy(readout = text, tapLatLon = ll[0] to ll[1]) }
    }

    private var playJob: Job? = null

    fun togglePlay() { if (_state.value.playing) stopPlaying() else startPlaying() }

    private fun stopPlaying() { playJob?.cancel(); playJob = null; if (_state.value.playing) update { it.copy(playing = false, status = null, prefetch = null) } }

    // ---- loop (the shared time controls: the span, a range on the time bar, the step menu) ----
    /** The hours of every run are hourly (the pressure files too), so the heights and winds have no coarser time step here. */
    fun upperAir(@Suppress("UNUSED_PARAMETER") st: HourlyState): Boolean = false

    /** The hours Play and a loop video show: within the range chosen on the time bar, else the span from the start or from the hour shown. */
    fun loopFramesFor(st: HourlyState): List<Int> = modelLoopFrames(st.frames, upperAir(st), st.loopTimes, st.loopSpanHours, st.index, false, AppContainer.loopFromShown.value)

    /** From the first to the last of [loopFramesFor], for the range bar. */
    fun loopWindowFor(st: HourlyState): IntRange = modelLoopWindow(loopFramesFor(st))

    fun setLoopSpan(hours: Int) {
        prefs.edit { putInt("hourly_loop_hours", hours) }
        val wasPlaying = _state.value.playing
        if (wasPlaying) stopPlaying()
        update { it.copy(loopSpanHours = hours, loopTimes = null) }
        if (wasPlaying) startPlaying()
    }

    /** The loop as a range of valid times chosen on the time bar (null: the usual span). It follows the times, so a new run does not shift it. */
    fun setLoopTimes(range: Pair<Long, Long>?) {
        val wasPlaying = _state.value.playing
        if (wasPlaying) stopPlaying()
        update { it.copy(loopTimes = range) }
        if (wasPlaying) startPlaying()
    }

    /** A running loop starts over. */
    fun restartLoop() { if (_state.value.playing) { stopPlaying(); startPlaying() } }

    /** Reads the hours of the loop first (kept on the disk, so each is fast the second time), then steps through them, round and round, until stopped. */
    private fun startPlaying() {
        val st = _state.value
        val run = st.run ?: return
        val window = loopFramesFor(st)
        if (window.size < 2) return
        job?.cancel()
        outlook.wantAllAs(window.map { run.valid(st.leads[it]) to run.epoch })
        update { it.copy(playing = true) }
        playJob = viewModelScope.launch {
            try {
                for ((n, i) in window.withIndex()) {
                    update { it.copy(status = "Loading hour ${n + 1} of ${window.size}…", prefetch = n / window.size.toFloat()) }
                    repo.loadProduct(run, st.leads[i], st.product)
                }
                update { it.copy(status = null, prefetch = null) }
                while (true) {
                    for (i in window) {
                        update { it.copy(index = i) }
                        showFrame()
                        kotlinx.coroutines.delay(if (i == window.last()) 1200L else 350L)
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(playing = false, busy = false, status = null, prefetch = null, error = e.message ?: "Something went wrong") }
            }
        }
    }

    // ---- sharing (the picture or a loop of the run's hours, as the other model pages: see Exporter) ----
    private val exporter = Exporter(renderer, { map.gpu }) { exportDir(getApplication()) }

    fun reportNotice(text: String) = update { it.copy(notice = text) }
    fun dismissNotice() = update { it.copy(notice = null) }

    private fun areaView(area: ShareArea, grid: Grid): View = exportWindow(core, area, grid, viewFor(_state.value.sector, grid), floatArrayOf(0f, 0f, 1f, 1f))

    /** What an export of the hours at [indices] of the run on show is: each hour's field read again (kept on the disk), over the area chosen.
     * In a compare the second picture is on it too, from one run for all the hours; an hour that run lacks is left out (its last picture under a later time would mislead).
     */
    private suspend fun exportJob(area: ShareArea, indices: List<Int>): ExportJob {
        val st = _state.value
        val run = st.run ?: throw IllegalStateException("no run")
        val product = st.product
        val asked = indices.map { st.leads[it] }
        val beside = if (st.compare) exportBeside(st, product, run, asked) else null
        val leads = if (beside == null) asked else asked.filter { beside.has(run.valid(it)) }
        val first = ExportPane((if (beside != null) "${st.model.title} \u00B7 " else "") + product.title) { i ->
            val lead = leads[i]
            val field = repo.loadProduct(run, lead, product)
            val shown = Product(product.id, product.title, product.group, product.style, hasMembers = false, timeDimension = null, grid = field.grid)
            val lines = linesOver(run, lead, product)
            outlook.ensure(run.valid(lead), run.epoch)
            val wind = barbsOver(run, lead, product, field.grid)
            PaneField(field.grid, field.values, shown, extras = { box -> RenderExtras(fieldLines = lines, alerts = outlookDraws(core, outlook, box, run.valid(lead), run.epoch), surfaceWind = wind) })
        }
        val panes = if (beside == null) listOf(first) else listOf(first, ExportPane(if (st.diff) "${st.model.title} minus ${beside.label} \u00B7 ${product.title}" else "${beside.label} \u00B7 ${beside.title}") { i ->
            val a = first.field(i)!!
            val b = beside.read(run.valid(leads[i]))
            if (!sameCells(b.product.grid, a.grid)) throw NoSecondPane("${beside.name} is on another grid than ${st.model.title}.")
            val pane = PaneField(a.grid, b.values, b.product.copy(grid = a.grid), members = b.members, extras = { box ->
                RenderExtras(fieldLines = if (st.diff) emptyList() else b.lines, alerts = outlookDraws(core, outlook, box, run.valid(leads[i]), run.epoch), surfaceWind = b.wind.takeIf { !st.diff })
            })
            if (st.diff) differencePane(a, pane) ?: throw NoSecondPane("The difference needs a plain field in the same units.") else pane
        })
        return ExportJob(
            leads.map { lead -> ExportFrame({ "${run.label}  +$lead h  valid ${simplemodelview.formatUtc(run.valid(lead))}" }) },
            panes, { grid -> areaView(area, grid) }, Drawing(false, 2, DEFAULT_BARB_DENSITY),
            { ext -> "${st.model.id}_${product.id}_${run.epoch}_f${leads.first()}.$ext" }, frameMillis = 250,
        )
    }

    /** The run beside this one for an export of the hours [leads]: the newest with the last of them, else with the first. Null, and said so, when there is none: the export is then of the one picture. */
    private suspend fun exportBeside(st: HourlyState, product: GfsProduct, run: HourlyRun, leads: List<Int>): BesideRun? {
        var why: String? = null
        for (lead in listOf(leads.last(), leads.first()).distinct()) try { return besideAt(st, product, run, run.valid(lead)) } catch (e: NoSecondPane) { why = e.message }
        reportNotice("Only ${st.model.title} is shared. $why")
        return null
    }

    suspend fun buildShareFile(area: ShareArea, size: VideoSize?): java.io.File? {
        val st = _state.value
        if (st.run == null || st.map == null) return null
        return exporter.picture(exportJob(area, listOf(st.index)), size)
    }

    suspend fun buildLoopFile(area: ShareArea, size: VideoSize, onProgress: (Int, Int) -> Unit): java.io.File? {
        val st = _state.value
        val window = loopFramesFor(st).ifEmpty { st.leads.indices.toList() }
        if (window.size < 2) return null
        val job = exportJob(area, window)
        val left = window.size - job.frames.size
        if (job.frames.size < 2) throw NoSecondPane("the other run has too few of these hours")
        if (left > 0) reportNotice("$left of ${window.size} hours are left out of the loop: the other run does not have them.")
        return exporter.loop(job, size, onProgress)
    }

    fun estimateLoopMegabytes(area: ShareArea, size: VideoSize): Double {
        val grid = shown?.first?.grid ?: return 0.0
        val window = areaView(area, grid)
        return VideoSize.estimateMegabytes(size, window.pixelWidth, window.pixelHeight * (if (_state.value.compare) 2 else 1) + window.pixelWidth / 6, loopFramesFor(_state.value).size.coerceAtLeast(1), frameMillis = 250)
    }

    private fun windColorOf(id: String): String? = simplemodelview.WindProducts.parse(id)?.second?.key

    private fun windProductOf(level: Int, colorKey: String): GfsProduct? {
        val color = simplemodelview.WindProducts.colors.firstOrNull { it.key == colorKey } ?: return null
        return _state.value.products.firstOrNull { it.id == simplemodelview.WindProducts.id(level, color) }
    }

    /** The heights and winds of the level and color last used (500 mb over the wind speed at first), as the GFS page's entry of that name. */
    fun pickHeightsAndWinds() {
        val winds = _state.value.products.filter { it.pressureFile }
        (windProductOf(prefs.getInt("hourly_level", 500), prefs.getString("hourly_color", "speed") ?: "speed") ?: winds.firstOrNull())?.let(::pickProduct)
    }

    /** Another pressure level for the heights and winds (the color stays). */
    fun pickLevel(level: Int) {
        val color = windColorOf(_state.value.product.id) ?: prefs.getString("hourly_color", "speed") ?: "speed"
        (windProductOf(level, color) ?: windProductOf(level, "speed"))?.let(::pickProduct)
    }

    /** Another color under the heights and winds (the level stays). */
    fun pickColor(key: String) {
        val level = simplemodelview.WindProducts.parse(_state.value.product.id)?.first ?: prefs.getInt("hourly_level", 500)
        windProductOf(level, key)?.let(::pickProduct)
    }

    fun pickProduct(product: GfsProduct) {
        stopPlaying()
        simplemodelview.WindProducts.parse(product.id)?.let { (level, color) -> prefs.edit { putInt("hourly_level", level).putString("hourly_color", color.key) } }
        prefs.edit { putString("hourly_product", product.id) }
        update { it.copy(product = product) }
        job?.cancel(); job = viewModelScope.launch { showFrame() }
    }

    fun stepProduct(delta: Int) {
        val all = _state.value.products
        all.getOrNull(all.indexOfFirst { it.id == _state.value.product.id } + delta)?.let(::pickProduct)
    }

    /** What the page shows, for the next model page ([PageLink]). */
    fun linkOut(): PageLink? = _state.value.let { st -> st.lead?.let { l -> st.run?.valid(l)?.let { PageLink(it, st.sector.name) } } }

    /** The time and area of another model page: the run that has the time (or the newest), the area when this page has it. */
    fun linkIn(link: PageLink) {
        Sector.all.firstOrNull { it.name == link.sector }?.takeIf { it.name != _state.value.sector.name }?.let(::pickSector)
        load(link.valid)
    }

    fun pickIndex(i: Int) {
        stopPlaying()
        val st = _state.value
        if (i !in st.leads.indices || i == st.index) return
        update { it.copy(index = i) }
        job?.cancel(); job = viewModelScope.launch { showFrame() }
    }

    private suspend fun showFrame() {
        val st = _state.value
        val run = st.run ?: return
        val lead = st.lead ?: return
        update { it.copy(busy = true, error = null) }
        try {
            val field = repo.loadProduct(run, lead, st.product) { s -> update { it.copy(status = s) } }
            val v = viewFor(st.sector, field.grid)
            val product = Product(st.product.id, st.product.title, st.product.group, st.product.style, hasMembers = false, timeDimension = null, grid = field.grid)
            shown = product to field.values
            view = v
            // the 10 m wind on the wind and the gust: barbs drawn by the GPU, or by the bitmap (the globe, Share, and the map when the GPU does not draw them)
            val uv = if (HourlyCatalog.hasBarbs(st.product.id)) repo.loadWind10(run, lead) else null
            shownWind = uv?.let { (u, w) -> SurfaceWind(field.grid, simplemodelview.Underlay.componentPlanes(u, w), trueFrame = false) }
            // the composite's updraft helicity (lines, fill and tap read-out), read before the globe or the flat map is drawn: both show it
            val uhField = if (st.product.id == HourlyCatalog.COMPOSITE_UH || (st.product.id == "refc_gfs" && st.model.mpas == null)) loadUh(run, lead) else null
            shownUh = uhField                                        // (for the tap readout: the value of the helicity where a storm is rotating)
            if (st.globe) { update { it.copy(style = product.style) }; if (globe.w > 0) renderGlobeNow(1) else update { it.copy(busy = false, status = null) }; return }
            // the composite with the updraft helicity over it: its lines of 50 (thin) and 100 (heavy), where a storm is rotating
            val lines = if (st.product.id == HourlyCatalog.COMPOSITE_UH) uhLines(run, lead, uhField) else emptyList()
            // the GPU draws the field, the borders and the contours when it can; the bitmap then holds only what goes over them (the updraft helicity lines, the names).
            // The contours and counties follow the settings every model page shares.
            val settings = PageSettings.read(prefs)
            map.contours = withContext(Dispatchers.Default) { map.traceContours(product, product.style, field.values, v, dark, settings.contours) }
            // a heights-and-winds product (four planes): its color plane is a GPU field, its height lines and barbs GPU layers, as on the GFS page
            val cells = field.grid.cells
            val windFields = if (WindProducts.planeLevel(product.id) != null && WindProducts.hasPlanes(field.values, cells) && map.contoursOwned() && !map.gpu.off && map.gpu.mode() == 4)
                map.gpu.field(product.style, field.values.copyOfRange(0, cells), v)?.let { listOf(it) } else null
            val gf = map.field(product, product.style, field.values, v, allows = true) ?: windFields?.firstOrNull()
            // the helicity over the composite as a faint fill above 25, 50, 75 and 100 (the lines of 50 and 100 stay on it): a second GPU field over the reflectivity
            val uhFill = if (st.product.id == HourlyCatalog.COMPOSITE_UH && uhField != null && gf != null && windFields == null && !st.compare && !map.gpu.off && map.gpu.mode() == 4 && map.contoursOwned() && uhField.values.size >= cells)
                map.gpu.field(UH_FILL_STYLE, uhField.values.copyOfRange(0, cells), v) else null
            // the barbs, drawn by the GPU: a wind product's (from its planes), or the 10 m wind's on the wind and the gust (the files' u and v, turned from the grid's axes to the compass)
            map.barbs = if (windFields != null) withContext(Dispatchers.Default) { map.gpu.windBarbs(product, field.values, v, dark, settings.barbDensity) }?.let { v to it }
                else if (uv != null && !map.gpu.off) withContext(Dispatchers.Default) { map.gpu.componentBarbs(field.grid, uv.first, uv.second, v, dark, settings.barbDensity) }?.let { v to it } else null
            baseBarbs = map.barbs?.second
            val bitmapWind = shownWind.takeIf { map.barbs == null }
            // the SPC outlook of the day the hour falls in, as on the other model pages (the GPU draws its outlines with the field)
            val valid = run.valid(lead)
            outlook.want(valid, run.epoch)
            val alerts = map.outlines(v, gf, outlookDraws(core, outlook, v, valid, run.epoch))
            // the helicity lines are GPU layers too when the GPU draws the field (the bitmap then keeps none of them)
            val linesOnGpu = gf != null && withContext(Dispatchers.Default) { map.gpuFieldLines(lines, v, dark) }
            val bitmap = withContext(Dispatchers.Default) {
                renderer.render(product, product.style, field.values, emptyList(), v, dark, extras = map.bitmapExtras(), surfaceWind = bitmapWind, alerts = alerts, fieldLines = if (linesOnGpu) emptyList() else lines, contours = settings.contours && !map.contoursOwned(), counties = settings.counties,
                    part = if (gf != null) RenderPart.Over else RenderPart.All, borders = !map.gpu.linesOwned(), barbDensity = settings.barbDensity, windBarbs = map.barbs == null)
            }
            shownLines = lines
            update { it.copy(map = bitmap, gpuField = gf, gpuFields = windFields ?: (if (uhFill != null && gf != null) listOf(gf, uhFill) else emptyList()), style = product.style, busy = false, status = null, readout = null, crosshair = null, detail = null, focus = handoff.takeFocus(v)) }
            computePaneB(st.product, product, field, v, run, lead, gf, windFields, bitmap)
            scheduleDetail()
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            update { it.copy(busy = false, status = null, error = e.message ?: "Something went wrong") }
        } catch (e: OutOfMemoryError) {
            update { it.copy(busy = false, status = null, error = "Not enough memory for this picture") }
        }
    }

    private var shownLines: List<FieldLines> = emptyList()
    private var shownUh: GridField? = null           // the helicity of the hour shown (reflectivity products), for the tap readout
    private var shownWind: SurfaceWind? = null       // the 10 m wind of the hour shown, for the bitmap's barbs
    /** The map: what is on screen, the finer redraw, and what the GPU draws (shared by every model page). */
    private val map = MapViewport(core, renderer, viewModelScope)
    private val globeKit = GlobeGpuKit(core, globeRenderer, { map.gpu })

    /** The state borders the GPU draws on the globe (empty where the picture holds them). */
    fun globeGpuLines(st: HourlyState): List<GpuLayer> = if (st.globe) globeKit.borders(globe.w, globe.h, st.cam.radius, dark, prefs.getInt("counties", 0).coerceIn(0, 2)) else emptyList()

    /** The map's lines for the GPU (borders, counties, contours, the place marks); null when the GPU does not draw them. */
    fun gpuLayers(): List<GpuLayer>? = if (_state.value.globe) null else map.layers(view, dark, prefs.getInt("counties", 0).coerceIn(0, 2))

    /** The contours' labels, drawn by the GPU. */
    fun gpuText(): List<GpuTextLayer> = map.text(view)

    /** The GPU could not draw: back to the whole bitmap for the rest of the run. */
    fun gpuFailed() {
        if (map.gpu.off) return
        map.fail()
        update { it.copy(gpuField = null, gpuFields = emptyList()) }
        if (shown != null) { job?.cancel(); job = viewModelScope.launch { showFrame() } }
    }

    /** The zoom changed: a finer picture that no longer covers the screen goes, and a new one is drawn when the zoom rests. */
    fun setViewport(left: Float, top: Float, right: Float, bottom: Float) {
        map.setViewport(left, top, right, bottom)
        if (_state.value.detail?.covers(map.viewport) == false) update { it.copy(detail = null) }
        scheduleDetail()
    }

    /** After the zoom has rested a moment, only the cells on screen are drawn again, finer, over the overview (as on the other pages). */
    private fun scheduleDetail() {
        map.detail.cancel()
        val st = _state.value
        val (product, values) = shown ?: return
        val base = view
        val windOver = st.gpuFields.isNotEmpty() && WindProducts.planeLevel(product.id) != null        // (a wind product: the GPU draws the color and the lines; only the barbs are laid out again for a zoom, below)
        if ((st.gpuField != null && !windOver) || st.globe) { if (st.detail != null) update { it.copy(detail = null) }; return }      // (the GPU draws the zoomed picture itself)
        if (windOver) {
            if (st.detail != null) update { it.copy(detail = null) }
            if (base == null) return
            // the GPU barbs of the whole view get finer levels at 2 and 4 times the zoom; from about 5 times they thin out, so once the zoom has rested the barbs are laid out
            // again for the part on screen (placed in the whole picture's fractions), and the whole view's come back when the zoom is back to a small one
            val zoom = 1f / (map.viewport[2] - map.viewport[0]).coerceAtLeast(0.01f)
            val window = if (st.playing || zoom < 5f) null else map.detailWindowOf(base)
            if (window == null) { restoreBaseBarbs(base); return }
            val settings = PageSettings.read(prefs)
            map.detail.schedule(250) {
                val laid = withContext(Dispatchers.Default) { map.gpu.windBarbs(product, values, window.view, dark, settings.barbDensity) } ?: return@schedule
                if (view === base && shown?.second === values && !_state.value.playing) {
                    map.barbs = base to barbsInPicture(laid, window, zoom)
                    update { it.copy(layersTick = it.layersTick + 1) }
                }
            }
            return
        }
        val window = if (base == null || st.playing) null else map.detailWindowOf(base)
        if (window == null) { if (st.detail != null) update { it.copy(detail = null) }; return }
        val lines = shownLines
        val settings = PageSettings.read(prefs)
        val run = st.run?.epoch
        val valid = st.lead?.let { st.run?.valid(it) }
        map.detail.schedule(250) {
            fun show(layer: DetailLayer) { if (view === base && shown?.second === values) update { it.copy(detail = layer) } }
            val field = withContext(Dispatchers.Default) {
                renderer.render(product, product.style, values, emptyList(), window.view, dark, symbolWiden = window.widen, contours = settings.contours && !map.contoursOwned(), part = RenderPart.Field)
            }
            val stages = DetailStages({ _state.value.detail }, ::show)
            stages.stage(detailParts(window, 3.0, dark, field))
            val over = withContext(Dispatchers.Default) {
                renderer.render(product, product.style, values, emptyList(), window.view, dark, symbolWiden = window.widen, extras = map.bitmapExtras(), alerts = outlookDraws(core, outlook, window.view, valid, run), fieldLines = lines, counties = settings.counties, part = RenderPart.Over, borders = !map.gpu.linesOwned())
            }
            show(detailParts(window, 3.0, dark, field, listOf(over)))
        }
    }

    // ---- compare: the other model's picture of the same product at the same time ----
    private var secondShown: SecondShown? = null
    private val SECOND: (SecondPane?, String?) -> Unit = { p, notice -> update { it.copy(paneBLoading = false, paneB = p?.bitmaps(), gpuB = p?.gpu, titleB = p?.title, styleB = p?.style, notice = notice ?: it.notice) } }

    /** [beside]'s picture under this one (null: one picture again); on the globe it moves on to the flat map of the region in view, which is what a compare is drawn on. */
    fun compareWith(beside: simplemodelview.HourlyBeside?) {
        val on = beside != null
        if (_state.value.compare == on && (beside == null || _state.value.beside == beside)) return
        stopPlaying()
        update { it.copy(compare = on, beside = beside ?: it.beside, paneB = null, gpuB = null, paneBLoading = on, titleB = null, styleB = null, diff = false, notice = null) }
        secondShown = null
        if (on && _state.value.globe) { showMapHere(); return }
        if (shown != null) { job?.cancel(); job = viewModelScope.launch { showFrame() } }
    }

    /** The lower pane as this model minus the other (a plain field on the shared grid), or as itself again. */
    fun setDifference(on: Boolean) {
        if (_state.value.diff == on) return
        update { it.copy(diff = on, paneB = null, gpuB = null, paneBLoading = true, titleB = null, styleB = null) }
        if (shown != null) { job?.cancel(); job = viewModelScope.launch { showFrame() } }
    }

    /** The newest run of [other] (started before [before]) that has the hour of [valid] and [product], with that hour's lead. */
    private suspend fun runWith(other: HourlyModel, valid: Long, product: GfsProduct, before: Long = Long.MAX_VALUE): Pair<HourlyRun, Int>? {
        val runs = repo.listRuns(other, System.currentTimeMillis() / 1000)
        for (r in runs.filter { it.epoch < before }.take(8)) {
            val lead = ((valid - r.epoch) / 3600).toInt()
            if (valid < r.epoch || lead !in r.viewLeads || (product.pressureFile && !r.hasPressureFiles)) continue
            if (before != Long.MAX_VALUE && HourlyCatalog.products(r).none { it.id == product.id }) continue          // (an RRFS run between the 3-hourly ones lacks some)
            if (lead in repo.leads(r) && repo.hasFile(r, lead, product.pressureFile)) return r to lead
        }
        return null
    }

    /** A compare's second field: what it is called, its run and hour for the title, and the field as the renderer takes it. */
    private class Beside(val name: String, val tag: String, val product: Product, val values: FloatArray, val members: List<String> = emptyList(),
        val lines: List<FieldLines> = emptyList(), val wind: SurfaceWind? = null)      // (its own helicity lines and 10 m barbs, never the first map's)

    /** The run a compare's second field comes from ([label]: "RRFS 28 12Z") and the field's [title], the times it [has] (asked for an export only), and how an hour of it is [read]: one for the picture on screen, the same one for every hour of a loop. */
    private class BesideRun(val name: String, val label: String, val title: String, val has: suspend (Long) -> Boolean, val read: suspend (Long) -> Beside)

    /** What the page compares [product] with, from the newest run that has [valid]. */
    private suspend fun besideAt(st: HourlyState, product: GfsProduct, run: HourlyRun, valid: Long): BesideRun =
        if (st.beside == simplemodelview.HourlyBeside.REFS) refsBeside(product, valid) else modelBeside(st, product, run, valid)

    /** [product] from the other model's newest run that has [valid], or from this model's run before [run]. */
    private suspend fun modelBeside(st: HourlyState, product: GfsProduct, run: HourlyRun, valid: Long): BesideRun {
        val earlier = st.beside == simplemodelview.HourlyBeside.EARLIER
        val other = if (earlier) st.model else st.model.beside
        val (runB, leadB) = runWith(other, valid, product, if (earlier) run.epoch else Long.MAX_VALUE)
            ?: throw NoSecondPane(if (earlier) "No earlier ${other.title} run reaches this hour." else "${other.title} has no run with this hour yet.")
        val productB = HourlyCatalog.products(runB).firstOrNull { it.id == product.id } ?: throw NoSecondPane("${other.title} has no ${product.title}.")
        var leads: Set<Int>? = null
        val at = runB.label.substringAfter(' ')
        val name = if (earlier) at.substringAfter(' ') else other.title
        fun leadOf(time: Long) = ((time - runB.epoch) / 3600).toInt()
        return BesideRun(name, "${other.title} $at", productB.title, { time ->
            val have = leads ?: (repo.leads(runB).filter { it in runB.viewLeads }.toSet() + leadB).also { leads = it }
            time >= runB.epoch && leadOf(time) in have
        }) { time ->
            val f = repo.loadProduct(runB, leadOf(time), productB)
            Beside(name, "${other.title} $at f${leadOf(time)}", Product(productB.id, productB.title, productB.group, productB.style, hasMembers = false, timeDimension = null, grid = f.grid), f.values,
                lines = linesOver(runB, leadOf(time), productB), wind = barbsOver(runB, leadOf(time), productB, f.grid))
        }
    }

    /** The updraft helicity lines that go over [product] at an hour of [run]; none for a product without them. */
    private suspend fun linesOver(run: HourlyRun, lead: Int, product: GfsProduct): List<FieldLines> =
        if (product.id == HourlyCatalog.COMPOSITE_UH) uhLines(run, lead, loadUh(run, lead)) else emptyList()

    /** The 10 m wind barbs that go over [product] (the wind and the gust) at an hour of [run]. */
    private suspend fun barbsOver(run: HourlyRun, lead: Int, product: GfsProduct, grid: Grid): SurfaceWind? =
        if (HourlyCatalog.hasBarbs(product.id)) repo.loadWind10(run, lead)?.let { (u, w) -> SurfaceWind(grid, simplemodelview.Underlay.componentPlanes(u, w), trueFrame = false) } else null

    /** Whether two grids have their cells at the same places: the REFS grid is the HRRR's, but known by its own number. */
    private fun sameCells(a: simplemodelview.Grid, b: simplemodelview.Grid): Boolean {
        if (a == b) return true
        if (a.columns != b.columns || a.rows != b.rows) return false
        return listOf(0.0 to 0.0, a.columns - 1.0 to 0.0, 0.0 to a.rows - 1.0, a.columns - 1.0 to a.rows - 1.0).all { (c, r) ->
            val p = core.gridToLatLon(a, c, r); val q = core.gridToLatLon(b, c, r)
            Math.abs(p[0] - q[0]) < 0.005 && Math.abs(p[1] - q[1]) < 0.005          // (about a sixth of a cell)
        }
    }

    private var refsStore: simplemodelview.CycleStore? = null

    /** The REFS field that goes with [product] from SPC's newest run that has [valid]. */
    private suspend fun refsBeside(product: GfsProduct, valid: Long): BesideRun {
        val id = simplemodelview.HourlyBeside.refsProduct(product.id) ?: throw NoSecondPane("REFS has nothing to set beside ${product.title}.")
        val refs = AppContainer.repo
        for (cycle in refs.findCycles(System.currentTimeMillis() / 1000)) {
            if (valid < cycle.epochSeconds) continue
            val s = refsStore?.takeIf { it.cycle == cycle } ?: refs.open(cycle)
            val p = s.products.firstOrNull { it.id == id } ?: continue
            val times = refs.validTimes(s, p)
            if (valid !in times) continue
            refsStore = s
            val label = "REFS ${cycle.hour.toString().padStart(2, '0')}Z"
            return BesideRun("REFS", label, p.title, { time -> time in times }) { time ->
                Beside("REFS", "$label f${(time - cycle.epochSeconds) / 3600}", p, refs.readFrame(s, p, times.indexOf(time), 0), refs.members(s))
            }
        }
        throw NoSecondPane("REFS has no run with this hour yet.")
    }

    /** The compare's second picture: [product] from the other model, at the hour of this one, as its own field with the lines and alerts over it once. */
    private suspend fun computePaneB(product: GfsProduct, shownProduct: Product, field: GridField, v: View, run: HourlyRun, lead: Int, gf: GpuField?, windFields: List<GpuField>?, overA: Bitmap) {
        val st = _state.value
        showSecondPane(st.compare && !st.playing, st.paneB != null, SECOND) {
            val valid = run.valid(lead)
            update { it.copy(paneBLoading = true) }
            val b = besideAt(st, product, run, valid).read(valid)
            if (!sameCells(b.product.grid, field.grid)) throw NoSecondPane("${b.name} is on another grid than ${st.model.title}.")
            val tag = b.tag + " \u00B7 "      // (first: the title is cut at the end)
            val syn0 = b.product.copy(grid = field.grid)
            val wind = simplemodelview.WindProducts.planeLevel(syn0.id) != null
            // a difference: this model minus the other, on the shared grid and in the same units
            val diffVals = if (!st.diff) null else (if (!wind && simplemodelview.ModelDifference.comparable(shownProduct.style, syn0.style))
                simplemodelview.ModelDifference.values(field.values, b.values, simplemodelview.ModelDifference.echoFloor(shownProduct.style)) else null)
                ?: throw NoSecondPane("The difference needs a plain field in the same units.")
            val syn = if (diffVals == null) syn0 else syn0.copy(id = "difference", title = "${st.model.title} minus ${b.name} \u00B7 ${product.title}", style = simplemodelview.ModelDifference.style(shownProduct.style, diffVals))
            val vals = diffVals ?: b.values
            val titleB = if (diffVals != null) syn.title else tag + syn0.title
            secondShown = SecondShown(syn, vals, b.members)
            val settings = st.settings
            withContext(Dispatchers.Default) {
                // the GPU draws this pane too when it draws the first: its field (a wind product's color plane, with its own height lines and barbs), the shared lines
                val cells = syn0.grid.cells
                val gfB = if (gf == null) null else if (wind) map.gpu.field(syn.style, vals.copyOfRange(0, cells), v) else map.field(syn, syn.style, vals, v, allows = true, members = b.members)
                if (gfB != null) {
                    val cB = if (diffVals != null) null else map.traceContours(syn, syn.style, vals, v, dark, settings.contours)
                    val barbsB = if (wind) map.gpu.windBarbs(syn, vals, v, dark, settings.barbDensity)?.let { v to it }
                        else b.wind?.takeIf { diffVals == null }?.let { map.gpu.surfaceWindBarbs(it, v, dark, settings.barbDensity) }?.let { v to it }
                    val linesB = if (diffVals == null) map.traceFieldLines(b.lines, v, dark) else null
                    val layersB = map.layers(v, dark, settings.counties, contoursOf = cB, barbsOf = barbsB, linesOf = linesB)
                    if (layersB != null) return@withContext SecondPane(overA, overA, titleB, syn.style, GpuPane(layersB, listOf(gfB), cB?.labels?.let { listOf(it) } ?: emptyList()))
                }
                // (the bitmap path: this pane's field alone, and over it the lines and the outlook once, with the borders the GPU would have drawn)
                SecondPane(
                    renderer.render(syn, syn.style, vals, b.members, v, dark, contours = settings.contours && diffVals == null, barbDensity = settings.barbDensity, part = RenderPart.Field),
                    renderer.render(shownProduct, shownProduct.style, field.values, emptyList(), v, dark, alerts = outlookDraws(core, outlook, v, valid, run.epoch), counties = settings.counties, part = RenderPart.Over),
                    titleB, syn.style,
                )
            }
        }
    }

    private var baseBarbs: List<GpuLayer>? = null       // the barbs of the whole view, laid out with the frame

    /** The whole view's barbs back (the zoom is small again, or a new frame was laid out). */
    private fun restoreBaseBarbs(base: View) {
        val whole = baseBarbs ?: return
        if (map.barbs?.second === whole) return
        map.barbs = base to whole
        update { it.copy(layersTick = it.layersTick + 1) }
    }

    /**
     * Barbs laid out for the window of a zoom ([laid]: in the fractions of that window's picture) placed in the fractions of the whole picture, whose x and y it covers
     * ([window] left to right and top to bottom). The finer levels show from the zoom the layout was made at ([zoom]) times 2 and 4, as the whole view's do from 2 and 4.
     */
    private fun barbsInPicture(laid: List<GpuLayer>, window: DetailWindow, zoom: Float): List<GpuLayer> = laid.map { layer ->
        val src = layer.segments
        val out = FloatArray(src.size)
        var i = 0
        while (i + 7 < src.size) {
            out[i] = window.left + src[i] * (window.right - window.left); out[i + 1] = window.top + src[i + 1] * (window.bottom - window.top)
            out[i + 2] = window.left + src[i + 2] * (window.right - window.left); out[i + 3] = window.top + src[i + 3] * (window.bottom - window.top)
            for (k in 4..7) out[i + k] = src[i + k]          // (the glyph's pixel offsets keep their size)
            i += 8
        }
        GpuLayer(out, layer.argb, layer.widthPx, if (layer.showFromScale <= 0f) 0f else zoom * layer.showFromScale, anchored = true)
    }

    /** The 2-5 km updraft helicity of an hour (the strongest of the last hour), or null when it cannot be read. */
    private suspend fun loadUh(run: HourlyRun, lead: Int): GridField? {
        val uhProduct = HourlyCatalog.products(run).firstOrNull { it.id == HourlyCatalog.UH25 } ?: return null
        return try { repo.loadProduct(run, lead, uhProduct) } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("HourlyUh", "the helicity of hour $lead could not be read: $e"); null }
    }

    /** The updraft helicity lines (50 thin, 100 heavy) of an hour, for the composite reflectivity; none when they cannot be read. */
    private fun uhLines(run: HourlyRun, lead: Int, uh: GridField?): List<FieldLines> {
        uh ?: return emptyList()
        val uhProduct = HourlyCatalog.products(run).firstOrNull { it.id == HourlyCatalog.UH25 } ?: return emptyList()
        return listOf(FieldLines(uh.values, uh.grid, uhProduct.style, HourlyCatalog.uhLines, "uh|${run.model.id}|${run.epoch}|$lead", labeled = false))
    }

    /** The sector's window of the model's grid, drawn at as many whole pixels per cell as keep the picture under about six million. */
    private fun viewFor(sector: Sector, grid: Grid): View {
        val base = sector.view(core, grid, 1)
        var scale = 3
        while (scale > 1 && base.cols.toLong() * scale * base.rows * scale > 6_000_000L) scale -= 1
        return base.copy(scale = scale)
    }

    fun onTap(fx: Float, fy: Float) {
        val (product, values) = shown ?: return
        val v = view ?: return
        val (column, row) = map.cellAt(v, fx, fy) ?: run { clearTap(); return }
        val at = core.gridToLatLon(product.grid, column.toDouble(), row.toDouble())
        val st = _state.value
        val valid = st.lead?.let { st.run?.valid(it) }
        val said = outlook.readoutAt(at[0], at[1], valid, st.run?.epoch)?.let { t -> "   \u00B7 $t" } ?: ""
        update { it.copy(readout = paneReadout(readout(core, product, values, emptyList(), column, row), core, secondShown.takeIf { st.compare }, at[0], at[1]) + rotationAt(product, column, row) + said, crosshair = fx to fy, tapLatLon = at[0] to at[1]) }
    }

    /** The updraft helicity at a cell, for the read-out of the reflectivity products; empty where there is none. */
    private fun rotationAt(product: Product, column: Int, row: Int): String =
        shownUh?.takeIf { it.grid.cells == product.grid.cells && it.values.size >= product.grid.cells }?.values?.getOrNull(row * product.grid.columns + column)
            ?.takeIf { !it.isNaN() && it >= 1f }?.let { "   \u00B7 UH ${it.toInt()} m\u00B2/s\u00B2" } ?: ""

    fun clearTap() = update { it.copy(readout = null, crosshair = null, tapLatLon = null) }

    /** While the page is on screen: every few minutes, whether a run that should be here by now is not. */
    fun watchLate(): kotlinx.coroutines.Job = viewModelScope.launch {
        while (true) { checkLate(); kotlinx.coroutines.delay(5 * 60 * 1000L) }
    }

    private suspend fun checkLate() {
        val model = _state.value.model
        if (model.mpas != null) return
        val now = System.currentTimeMillis() / 1000
        fun due(run: Long) = simplemodelview.Lateness.hourly(model, (run % 86400 / 3600).toInt())
        try {
            val runs = repo.listRuns(model, now, count = 12)
            val newest = runs.firstOrNull { it.hasHourlyFiles } ?: return
            if (_state.value.model == model) update { it.copy(nextRun = simplemodelview.Lateness.nextHourly(model, newest.epoch)) }
            val late = simplemodelview.Lateness.notBegun(now, 1, newest.epoch, ::due)
            if (_state.value.model == model) update { it.copy(late = late) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { /* a failed check says nothing */ }
    }

    /** Coming back to the page after a while: ask again for the newest run. */
    fun refreshIfStale() {
        val st = _state.value
        if (st.busy) return
        if (st.run == null || System.currentTimeMillis() - lastLoad > 10 * 60 * 1000) { lastLoad = System.currentTimeMillis(); load() }
    }
    private var lastLoad = 0L

    // the saved places are one list for every page: this page's copy follows it
    private val outlook = AppContainer.outlook

    init {
        update { it.copy(favorites = prefs.getStringSet("favorites", emptySet()).orEmpty()) }
        viewModelScope.launch { AppContainer.places.places.collect { p -> update { it.copy(places = p) } } }
        // a newly read (or changed) SPC outlook, or the highways turned on or off, is drawn at once
        viewModelScope.launch { overlayChanges(lightning = false).collect { if (shown != null && !_state.value.playing) { job?.cancel(); job = viewModelScope.launch { showFrame() } } } }
    }

    /** The contours on or off (the setting every model page shares), and the picture drawn again with it. */
    fun setContours(on: Boolean) = setSettings(_state.value.settings.copy(contours = on))

    /** The shared display settings changed (the settings dialog, a map layers switch): saved, and the picture drawn again when what it shows differs. */
    fun setSettings(settings: Settings) {
        PageSettings.save(prefs, settings)
        val redraw = settings.contours != _state.value.settings.contours || settings.displayDiffers(_state.value.settings)
        update { it.copy(settings = settings, contours = settings.contours) }
        if (redraw && shown != null) { job?.cancel(); job = viewModelScope.launch { showFrame() } }
    }

    /** The settings were changed elsewhere (another page, an import): read again. */
    fun reloadFromPrefs() = setSettings(PageSettings.read(prefs))

    /** What the field reads at a position, for the places list. */
    fun readAt(lat: Double, lon: Double): String {
        val (product, values) = shown ?: return "Nothing is shown yet"
        return readAtPlace(core, product, values, emptyList(), lat, lon)
    }

    /** Puts the crosshair on a saved place (opening CONUS when the sector shown does not contain it). [follow]: a live fix; it only moves the crosshair. */
    fun goToPlace(place: simplemodelview.Place, follow: Boolean = false) = viewModelScope.goToPlaceOnPage(
        core, place, follow, _state.value.globe, _state.value.sector, Sector.all[0],
        turnGlobeTo = { update { it.copy(cam = it.cam.copy(lat = place.lat, lon = place.lon), tapLatLon = place.lat to place.lon) }; globe.request(false) }, openSector = { pickSector(Sector.all[0]); job?.join() }, view = { view }, tap = ::onTap,
    )

    private fun update(change: (HourlyState) -> HourlyState) { _state.value = change(_state.value) }
}

/** The updraft helicity as a faint fill over the composite reflectivity: a gray shadow at 25 and 50, then pink to purple at 75 and up (hues the reflectivity palette does not use), the rest left quiet. */
internal val UH_FILL_STYLE = Style(simplemodelview.Kind.Banded, listOf(simplemodelview.Stop(25.0, 0x616161), simplemodelview.Stop(50.0, 0x212121), simplemodelview.Stop(75.0, 0xFF4081), simplemodelview.Stop(100.0, 0xF50057), simplemodelview.Stop(150.0, 0xAA00FF)),
    hideBelow = 25.0, units = "m2/s2", digits = 0, top = 250.0, opacity = 0.6)
