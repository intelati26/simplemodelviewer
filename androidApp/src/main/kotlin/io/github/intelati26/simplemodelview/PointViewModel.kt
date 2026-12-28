package io.github.intelati26.simplemodelview

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import simplemodelview.GfsMessage
import simplemodelview.NbmTextTable
import simplemodelview.Cycle
import simplemodelview.NwsGridData
import simplemodelview.Place
import simplemodelview.PointTable
import simplemodelview.WindProducts
import simplemodelview.buildPointTable
import simplemodelview.epochSeconds
import simplemodelview.formatUtc
import simplemodelview.nwsGapTable
import androidx.core.content.edit

data class PointState(
    val places: List<Place> = emptyList(),
    val placeIndex: Int = 0,
    val busy: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val station: String? = null,
    val stationName: String? = null,
    val zone: String? = null,                 // the place's time zone ("America/Chicago"), from api.weather.gov
    val table: PointTable? = null,
    val sources: String = "",                 // which files the columns came from, for the line under the header
    val selected: Int? = null,                // the column picked (an index into the table's columns)
    val upper: Map<Long, UpperAir> = emptyMap(),   // GFS at the place by valid time: pressure, 500 mb height, 850 mb temperature (filled in after the table shows)
    val checking: Boolean = false,            // looking for a REFS run that has the time picked
) {
    /** Only the list of places and the one picked: nothing read for the last one. */
    fun forNewPlace() = PointState(places = places, placeIndex = placeIndex)
}

/** The GFS's upper-air and pressure values at the place: sea-level pressure (hPa), 500 mb height (dam), 850 mb temperature (C). */
data class UpperAir(val mslp: Float?, val height500: Float?, val temp850: Float?)

/**
 * The extended point view: the NBM's forecast for the nearest bulletin station of a saved place, hours 0 to 264 in one table. The hours before the
 * short-range bulletin come from the NWS gridded forecast; the bulletins are read one station at a time from the bucket (see NbmTextRepository).
 * A place's station and grid link are asked of api.weather.gov once and kept, so its coordinates are sent there once.
 */
class PointViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = AppContainer.prefs
    private val bulletins = AppContainer.nbmText
    private val nws = AppContainer.nws
    private val refs = AppContainer.repo
    private val gfs = AppContainer.gfs
    private var upperJob: Job? = null
    private var job: Job? = null
    private var lastLoad = 0L
    private var loadedFor: Place? = null

    private val _state = MutableStateFlow(PointState())
    val state: StateFlow<PointState> = _state
    private inline fun update(f: (PointState) -> PointState) { _state.value = f(_state.value) }

    init { reloadFromPrefs() }

    /** The places may have been changed on another page; the place used last stays picked. */
    fun reloadFromPrefs() {
        val places = AppContainer.places.places.value
        val remembered = prefs.getString("point_place", null)
        val index = places.indexOfFirst { "${it.lat},${it.lon}" == remembered }.takeIf { it >= 0 } ?: 0
        update { it.copy(places = places, placeIndex = index.coerceIn(0, maxOf(0, places.size - 1))) }
        val place = places.getOrNull(_state.value.placeIndex)
        if (place == null) update { it.copy(table = null, station = null, error = null, status = null, busy = false) }
        else if (place != loadedFor || _state.value.table == null) load()
    }

    fun pickPlace(index: Int) {
        val place = _state.value.places.getOrNull(index) ?: return
        prefs.edit { putString("point_place", "${place.lat},${place.lon}") }
        update { it.copy(placeIndex = index, selected = null) }
        load()
    }

    /**
     * Opens the synoptic set up for [valid] (epoch seconds): the REFS run that has the time, the newest of those, or else (null) the GFS page at the nearest frame.
     * [open] is called with the REFS run to use, or null for GFS. The runs are asked, not guessed: a run still being written may not have reached the time.
     */
    fun openSynoptic(valid: Long, open: (Cycle?) -> Unit) {
        if (_state.value.checking) return
        update { it.copy(checking = true) }
        viewModelScope.launch {
            val cycle = try { refsRunWith(valid) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            update { it.copy(checking = false) }
            open(cycle)
        }
    }

    fun select(column: Int?) = update { it.copy(selected = if (it.selected == column) null else column) }

    /** Reads the table again when it is more than half an hour old (the page was left and came back to). */
    fun refreshIfStale() {
        if (System.currentTimeMillis() - lastLoad > 30 * 60 * 1000 && !_state.value.busy && _state.value.places.isNotEmpty()) load()
    }

    fun load() {
        val place = _state.value.places.getOrNull(_state.value.placeIndex) ?: return
        job?.cancel()
        // another place's table is never shown under this one's name, not while it is read and not when that fails
        if (place != loadedFor) { upperJob?.cancel(); loadedFor = null; update { it.forNewPlace() } }
        job = viewModelScope.launch {
            update { it.copy(busy = true, error = null, status = "Finding the newest bulletins") }
            try {
                val now = System.currentTimeMillis() / 1000
                val files = coroutineScope {
                    listOf("NBS", "NBE", "NBX").map { kind -> async { kind to bulletins.newest(kind, now) } }.map { it.await() }.toMap()
                }
                if (files.values.all { it == null }) throw IllegalStateException("No NBM bulletins were found on the server.")
                val key = "point_station_${place.lat}_${place.lon}"
                var saved = prefs.getString(key, null)?.split("|")?.takeIf { it.size == 4 }       // id | name | grid link | time zone
                if (saved == null) {
                    // (a place saved by an earlier version has no time zone: the point is asked once more, and the station kept)
                    val old = prefs.getString(key, null)?.split("|")?.takeIf { it.size == 3 }
                    update { it.copy(status = "Finding the bulletin station for ${place.name}") }
                    val point = nws.point(place.lat, place.lon) ?: throw IllegalStateException("The NWS does not have a forecast point for ${place.name} (is it in the US?).")
                    val probe = files["NBX"] ?: files["NBE"] ?: files["NBS"]!!
                    val station = if (old != null) null else nws.station(point) { id -> bulletins.station(probe, id) != null }
                        ?: throw IllegalStateException("No bulletin station was found near ${place.name}.")
                    saved = listOf(old?.get(0) ?: station!!.id, old?.get(1) ?: station!!.name.replace('|', '/'), old?.get(2) ?: point.gridUrl, point.timeZone)
                    prefs.edit { putString(key, saved.joinToString("|")) }
                }
                val (id, name, gridUrl, zone) = saved
                update { it.copy(station = id, stationName = name, zone = zone.takeIf { z -> z.isNotBlank() }, status = "Reading the bulletins for $id") }
                val tables: Map<String, NbmTextTable?> = coroutineScope {
                    files.map { (kind, file) -> async { kind to file?.let { f -> try { bulletins.station(f, id) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } } }
                        .map { it.await() }.toMap()
                }
                val grid: NwsGridData? = try { nws.grid(gridUrl) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                val nbs = tables["NBS"]
                val gap = if (grid != null && nbs != null) nwsGapTable(grid, now - 3 * 3600L, nbs.validTimes.first(), id) else null
                val table = buildPointTable(id, gap, nbs, tables["NBE"], tables["NBX"], fromEpoch = now - 3 * 3600L)
                if (table.columns.isEmpty()) throw IllegalStateException("The bulletins have no forecast for $id.")
                val sources = listOfNotNull(
                    gap?.let { "NWS grid to ${formatUtc(it.validTimes.last())}" },
                    nbs?.let { "NBS ${formatUtc(it.cycleEpoch).takeLast(3)}" }, tables["NBE"]?.let { "NBE ${formatUtc(it.cycleEpoch).takeLast(3)}" }, tables["NBX"]?.let { "NBX ${formatUtc(it.cycleEpoch).takeLast(3)}" },
                ).joinToString(" · ")
                lastLoad = System.currentTimeMillis()
                loadedFor = place
                update { it.copy(busy = false, status = null, table = table, sources = sources, selected = null, upper = emptyMap()) }
                loadUpper(place, table)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update { it.copy(busy = false, status = null, error = e.message ?: e.toString()) }
            }
        }
    }

    /** The GFS's sea-level pressure, 500 mb height and 850 mb temperature at the place for each column, from the newest run: the columns fill in as frames arrive. */
    private fun loadUpper(place: Place, table: PointTable) {
        upperJob?.cancel()
        upperJob = viewModelScope.launch {
            try {
                val now = System.currentTimeMillis() / 1000
                // the newest run may still be writing its first files: the newest one with its frames up to the far hours is used (else the fullest of the two newest)
                val runs = gfs.listCycles(now).take(2).map { it to gfs.listFrames(it, "gfs") }
                val frames = (runs.firstOrNull { it.second.size >= 100 } ?: runs.maxByOrNull { it.second.size })?.second.orEmpty()
                if (frames.isEmpty()) return@launch
                val wanted = listOf(GfsMessage("PRMSL", "mean sea level"), GfsMessage("HGT", "500 mb"), GfsMessage("TMP", "850 mb"))
                val done = java.util.concurrent.ConcurrentHashMap<Long, UpperAir>()
                coroutineScope {
                    for (column in table.columns) {
                        val frame = frames.minByOrNull { kotlin.math.abs(it.valid - column.valid) }?.takeIf { kotlin.math.abs(it.valid - column.valid) <= 5400 } ?: continue
                        launch {
                            val v = try { gfs.pointValues(frame, wanted, place.lat, place.lon) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
                            done[column.valid] = UpperAir(v["PRMSL:mean sea level"]?.let { it / 100f }, v["HGT:500 mb"]?.let { it / 10f }, v["TMP:850 mb"]?.let { it - 273.15f })
                            update { it.copy(upper = done.toMap()) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { /* the rows are simply not shown */ }
        }
    }
}

/** How far a REFS run reaches, in hours after its start. */
internal const val REFS_HOURS = 60

/** The newest REFS run that has [valid] (epoch seconds) among its frames, or null: the Extended and the Overview pages open the synoptic set up of a time with it. */
internal suspend fun refsRunWith(valid: Long, pastHours: Int = 1): Cycle? {
    val now = System.currentTimeMillis() / 1000
    if (valid < now - pastHours * 3600L || valid > now + (REFS_HOURS + 6) * 3600L) return null           // nothing of REFS is that far ahead (or behind): no need to ask
    for (cycle in AppContainer.repo.findCycles(now)) {
        val start = cycle.epochSeconds
        if (valid < start || valid > start + REFS_HOURS * 3600L) continue
        val store = try { AppContainer.repo.open(cycle) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
        val product = store.products.firstOrNull { it.id == WindProducts.id(500) } ?: store.products.firstOrNull() ?: continue
        val times = try { AppContainer.repo.validTimes(store, product) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
        if (times.any { kotlin.math.abs(it - valid) < 1800 }) return cycle
    }
    return null
}
