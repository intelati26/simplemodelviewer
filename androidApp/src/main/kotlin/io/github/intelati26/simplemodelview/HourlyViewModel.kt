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
import simplemodelview.ContourSpec
import simplemodelview.GfsProduct
import simplemodelview.Grid
import simplemodelview.HourlyCatalog
import simplemodelview.HourlyModel
import simplemodelview.HourlyRun
import simplemodelview.Product
import simplemodelview.Sector
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.readout
import kotlin.math.floor

/** What the hourly models page shows: HRRR or RRFS, a run, a forecast hour (1 to 18) and one of the GFS page's surface products. */
data class HourlyState(
    val model: HourlyModel = HourlyModel.HRRR,
    val runs: List<HourlyRun> = emptyList(),
    val run: HourlyRun? = null,
    val leads: List<Int> = emptyList(),          // the forecast hours the run has so far, within the 1 to 18 the page shows
    val index: Int = 0,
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
) {
    val lead: Int? get() = leads.getOrNull(index)
}

class HourlyViewModel(app: Application) : AndroidViewModel(app) {
    private val core = AppContainer.core
    private val repo = HourlyRepository()
    private val renderer = MapRenderer(core, AppContainer.lines)
    private val prefs = AppContainer.prefs
    private val _state = MutableStateFlow(initial())
    val state: StateFlow<HourlyState> = _state
    private var dark = systemDark(app)
    private var shown: Pair<Product, FloatArray>? = null
    private var view: View? = null
    private var job: Job? = null

    private fun HourlyRepository() = simplemodelview.HourlyRepository(AppContainer.http, core, AppContainer.gribStore)

    private fun initial(): HourlyState {
        val model = HourlyModel.of(prefs.getString("hourly_model", null)) ?: HourlyModel.HRRR
        val products = HourlyCatalog.products(model)
        val product = products.firstOrNull { it.id == prefs.getString("hourly_product", null) } ?: products.first()
        val sector = Sector.all.firstOrNull { it.name == prefs.getString("hourly_sector", null) } ?: Sector.all[0]
        return HourlyState(model = model, products = products, product = product, sector = sector)
    }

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
        val leads = repo.leads(run).filter { it in run.viewLeads }
        if (leads.isEmpty()) throw IllegalStateException("${run.label} has no forecast hours yet.")
        val at = keepValid?.let { leads.indexOf(((it - run.epoch) / 3600).toInt()) }?.takeIf { it >= 0 } ?: 0
        val products = HourlyCatalog.products(run)
        update { st -> st.copy(run = run, leads = leads, index = at, products = products, product = products.firstOrNull { it.id == st.product.id } ?: products.first()) }
        showFrame()
    }

    fun pickModel(model: HourlyModel) {
        if (model == _state.value.model) return
        prefs.edit().putString("hourly_model", model.id).apply()
        val products = HourlyCatalog.products(model)
        val product = products.firstOrNull { it.id == _state.value.product.id } ?: products.first()
        val valid = _state.value.let { st -> st.lead?.let { st.run?.valid(it) } }       // the time on show goes with the switch
        update { it.copy(model = model, products = products, product = product, runs = emptyList(), run = null, leads = emptyList(), map = null, readout = null) }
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
        prefs.edit().putString("hourly_sector", sector.name).apply()
        stopPlaying()
        update { it.copy(sector = sector) }
        job?.cancel(); job = viewModelScope.launch { showFrame() }
    }

    private var playJob: Job? = null

    fun togglePlay() { if (_state.value.playing) stopPlaying() else startPlaying() }

    private fun stopPlaying() { playJob?.cancel(); playJob = null; if (_state.value.playing) update { it.copy(playing = false, status = null) } }

    /** Reads every hour of the run first (kept on the disk, so each is fast the second time), then steps through them, round and round, until stopped. */
    private fun startPlaying() {
        val st = _state.value
        val run = st.run ?: return
        if (st.leads.size < 2) return
        job?.cancel()
        update { it.copy(playing = true) }
        playJob = viewModelScope.launch {
            try {
                for ((n, lead) in st.leads.withIndex()) {
                    update { it.copy(status = "Loading hour ${n + 1} of ${st.leads.size}…") }
                    repo.loadProduct(run, lead, st.product)
                }
                update { it.copy(status = null) }
                var i = _state.value.index
                while (true) {
                    i = (i + 1) % st.leads.size
                    update { it.copy(index = i) }
                    showFrame()
                    kotlinx.coroutines.delay(if (i == st.leads.size - 1) 1200L else 350L)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(playing = false, busy = false, status = null, error = e.message ?: "Something went wrong") }
            }
        }
    }

    /** The picture on screen as a PNG to share. */
    suspend fun buildShareFile(): java.io.File? {
        val bitmap = _state.value.map ?: return null
        val st = _state.value
        val name = "${st.model.id}_${st.product.id}_${st.run?.epoch ?: 0}_f${st.lead ?: 0}.png"
        return withContext(Dispatchers.IO) {
            val file = java.io.File(exportDir(getApplication()), name)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            file
        }
    }

    fun pickProduct(product: GfsProduct) {
        stopPlaying()
        prefs.edit().putString("hourly_product", product.id).apply()
        update { it.copy(product = product) }
        job?.cancel(); job = viewModelScope.launch { showFrame() }
    }

    fun stepProduct(delta: Int) {
        val all = _state.value.products
        all.getOrNull(all.indexOfFirst { it.id == _state.value.product.id } + delta)?.let(::pickProduct)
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
            // the composite with the updraft helicity over it: its lines of 50 (thin) and 100 (heavy), where a storm is rotating
            val lines = if (st.product.id == HourlyCatalog.COMPOSITE_UH) {
                val uhProduct = HourlyCatalog.products(run).firstOrNull { it.id == HourlyCatalog.UH25 }
                val uh = try { uhProduct?.let { repo.loadProduct(run, lead, it) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (uh != null) listOf(FieldLines(uh.values, uh.grid, uhProduct!!.style, ContourSpec(50.0, boldEvery = 100.0, color = 0xD500F9, smoothing = 2), "uh|${run.epoch}|$lead")) else emptyList()
            } else emptyList()
            val bitmap = withContext(Dispatchers.Default) { renderer.render(product, product.style, field.values, emptyList(), v, dark, fieldLines = lines) }
            update { it.copy(map = bitmap, style = product.style, busy = false, status = null, readout = null, crosshair = null) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            update { it.copy(busy = false, status = null, error = e.message ?: "Something went wrong") }
        } catch (e: OutOfMemoryError) {
            update { it.copy(busy = false, status = null, error = "Not enough memory for this picture") }
        }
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
        if (fx !in 0f..1f || fy !in 0f..1f) { update { it.copy(readout = null, crosshair = null) }; return }
        val column = v.col0 + floor(fx * v.cols).toInt().coerceIn(0, v.cols - 1)
        val row = v.row0 + v.rows - 1 - floor(fy * v.rows).toInt().coerceIn(0, v.rows - 1)
        update { it.copy(readout = readout(core, product, values, emptyList(), column, row), crosshair = fx to fy) }
    }

    fun clearTap() = update { it.copy(readout = null, crosshair = null) }

    /** Coming back to the page after a while: ask again for the newest run. */
    fun refreshIfStale() {
        val st = _state.value
        if (st.busy) return
        if (st.run == null || System.currentTimeMillis() - lastLoad > 10 * 60 * 1000) { lastLoad = System.currentTimeMillis(); load() }
    }
    private var lastLoad = 0L

    private fun update(change: (HourlyState) -> HourlyState) { _state.value = change(_state.value) }
}
