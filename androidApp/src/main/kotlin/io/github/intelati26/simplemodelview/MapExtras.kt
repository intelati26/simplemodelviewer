package io.github.intelati26.simplemodelview

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import simplemodelview.City
import simplemodelview.ReportKind
import simplemodelview.StormReport
import simplemodelview.reportDayStart
import androidx.core.content.edit

/** What else a map can carry: highways, city names and SPC's storm reports. [version] changes when there is something new to draw. */
/** As wX has it: highways only once the picture is this narrow (its zoom 0.45), in a plain gray under the other lines. */
internal const val ROADS_MAX_KM = 900.0
internal const val ROADS_COLOR = 0xFF878787.toInt()

data class MapExtrasState(val reports: Boolean = false, val roads: Boolean = false, val cities: Boolean = false, val version: Int = 0, val asOf: Long? = null, val note: String? = null)

/** What of it goes on one picture. */
class MapExtras(val roads: Boolean = false, val cities: List<City> = emptyList(), val reports: List<StormReport> = emptyList())

class MapExtrasModel(private val context: Context, private val repo: simplemodelview.StormReportRepository, private val prefs: SharedPreferences) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(MapExtrasState(prefs.getBoolean("storm_reports", false), prefs.getBoolean("map_roads", false), prefs.getBoolean("map_cities", false)))
    val state: StateFlow<MapExtrasState> = _state
    private val lock = Mutex()
    private class Day(val reports: List<StormReport>, val readAt: Long)
    private val days = java.util.concurrent.ConcurrentHashMap<Long, Day>()
    private var job: Job? = null
    fun cityList(): List<City> = cityList
    private val cityList: List<City> by lazy { context.assets.open("cities.txt").use { simplemodelview.parseCities(it.readBytes().decodeToString()) } }

    private fun now() = System.currentTimeMillis() / 1000

    fun setReports(on: Boolean) { prefs.edit { putBoolean("storm_reports", on) }; _state.value = _state.value.copy(reports = on, note = null, version = _state.value.version + 1) }
    fun setRoads(on: Boolean) { prefs.edit { putBoolean("map_roads", on) }; _state.value = _state.value.copy(roads = on) }
    fun setCities(on: Boolean) { prefs.edit { putBoolean("map_cities", on) }; _state.value = _state.value.copy(cities = on) }

    /** What goes on the picture of a frame of [at]: the reports of its day (12Z to 12Z) up to then. */
    fun of(at: Long): MapExtras {
        val st = _state.value
        return MapExtras(st.roads, if (st.cities) cityList else emptyList(), reportsAt(at))
    }

    fun reportsAt(at: Long): List<StormReport> = if (!_state.value.reports) emptyList() else days[reportDayStart(at)]?.reports?.filter { it.time <= at }.orEmpty()

    /** Reads what is missing for [at] without holding up the picture; a change of [state] says when to draw again. */
    fun want(at: Long) {
        if (!_state.value.reports) return
        job?.cancel()
        job = scope.launch { ensure(at) }
    }

    /** Reads the reports of [at]'s day when they are not here, or (while the day is going on) more than five minutes old. */
    suspend fun ensure(at: Long) {
        if (!_state.value.reports) return
        val day = reportDayStart(at)
        try {
            lock.withLock {
                val kept = days[day]
                val going = day >= reportDayStart(now() - 3 * 3600)      // (late reports still arrive for a while)
                if (kept != null && (!going || now() - kept.readAt < 300)) return
                val reports = repo.load(day, now())
                if (days.size >= 8) days.clear()
                days[day] = Day(reports, now())
                if (kept == null || kept.reports.size != reports.size) _state.value = _state.value.copy(asOf = now(), note = null, version = _state.value.version + 1)
                else if (_state.value.note != null) _state.value = _state.value.copy(note = null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = _state.value.copy(note = e.message ?: "Storm reports could not be read")
        }
    }
}

internal fun reportColor(kind: ReportKind) = when (kind) { ReportKind.Tornado -> 0xFFE02020.toInt(); ReportKind.Wind -> 0xFF1E5FE0.toInt(); ReportKind.Hail -> 0xFF14A03C.toInt() }

/**
 * City dots and names, thinned so that they stand apart, the largest first, and kept off the station plots and reports (observations are what the map is for).
 * [grow] as for the station plots.
 */
internal fun drawCities(canvas: Canvas, cities: List<City>, project: PlaceProjection, width: Int, height: Int, dark: Boolean, grow: Float, avoid: List<Pair<Float, Float>>) {
    if (cities.isEmpty()) return
    val size = stationTextSize(width) * grow
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; textAlign = Paint.Align.CENTER }
    val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    val ink = if (dark) 0xFFE8E8E8.toInt() else 0xFF202020.toInt()
    val halo = if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt()
    for ((city, x, y) in pickCities(cities, project, width, height, size, avoid)) {
        dot.color = halo; canvas.drawCircle(x, y, size * 0.28f, dot)
        dot.color = ink; canvas.drawCircle(x, y, size * 0.18f, dot)
        text.style = Paint.Style.STROKE; text.strokeWidth = size / 5f; text.color = halo; canvas.drawText(city.name, x, y - size * 0.45f, text)
        text.style = Paint.Style.FILL; text.color = ink; canvas.drawText(city.name, x, y - size * 0.45f, text)
    }
}

/** A city that gets a name, and where it lies on the picture. */
internal data class PickedCity(val city: City, val x: Float, val y: Float)

/** The [cities] (in population order) that get a name on a picture [width] x [height] with text [size] tall: not too near a bigger one, nor on anything in [avoid]. */
internal fun pickCities(cities: List<City>, project: PlaceProjection, width: Int, height: Int, size: Float, avoid: List<Pair<Float, Float>>): List<PickedCity> {
    val taken = ArrayList<Pair<Float, Float>>()
    val out = ArrayList<PickedCity>()
    for (city in cities) {
        val p = project(city.lat, city.lon) ?: continue
        val x = p[0].toFloat(); val y = p[1].toFloat()
        if (x < size || y < size || x > width - size || y > height - size) continue
        if (taken.any { kotlin.math.abs(it.first - x) < size * 9f && kotlin.math.abs(it.second - y) < size * 4f }) continue
        taken += x to y      // (a place that loses its name to a plot still holds its ground: a smaller neighbor does not take its place)
        if (avoid.any { kotlin.math.abs(it.first - x) < size * 4f && kotlin.math.abs(it.second - (y - size * 0.7f)) < size * 2f }) continue
        out += PickedCity(city, x, y)
        if (taken.size >= 60) break
    }
    return out
}

/** The reports as marks by kind: a red inverted triangle (tornado), a blue square (wind), a green circle (hail); [labels] adds the magnitude beside each. */
internal fun drawReports(canvas: Canvas, reports: List<StormReport>, project: PlaceProjection, width: Int, height: Int, dark: Boolean, grow: Float, labels: Boolean) {
    if (reports.isEmpty()) return
    val size = stationTextSize(width) * grow
    val r = size * 0.55f
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = maxOf(1.5f, size / 8f); color = 0xFFFFFFFF.toInt(); strokeJoin = Paint.Join.ROUND }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; isFakeBoldText = true }
    val halo = if (dark) 0xCC000000.toInt() else 0xE6FFFFFF.toInt()
    val ink = if (dark) 0xFFF2F2F2.toInt() else 0xFF111111.toInt()
    val shape = Path()
    for (report in reports.sortedBy { it.kind != ReportKind.Hail }.sortedBy { it.kind == ReportKind.Tornado }) {      // tornadoes on top
        val p = project(report.lat, report.lon) ?: continue
        val x = p[0].toFloat(); val y = p[1].toFloat()
        if (x < -r || y < -r || x > width + r || y > height + r) continue
        shape.reset()
        when (report.kind) {
            ReportKind.Tornado -> { shape.moveTo(x - r * 1.2f, y - r * 0.8f); shape.lineTo(x + r * 1.2f, y - r * 0.8f); shape.lineTo(x, y + r * 1.2f); shape.close() }
            ReportKind.Wind -> shape.addRect(x - r * 0.8f, y - r * 0.8f, x + r * 0.8f, y + r * 0.8f, Path.Direction.CW)
            ReportKind.Hail -> shape.addCircle(x, y, r * 0.9f, Path.Direction.CW)
        }
        fill.color = reportColor(report.kind)
        canvas.drawPath(shape, fill); canvas.drawPath(shape, edge)
        if (labels && report.magnitude.isNotEmpty()) {
            val label = report.magnitude.removeSuffix(" mph").removeSuffix(" in").let { if (report.kind == ReportKind.Hail) "$it″" else it }
            text.style = Paint.Style.STROKE; text.strokeWidth = size / 5f; text.color = halo; canvas.drawText(label, x + r * 1.3f, y + size * 0.35f, text)
            text.style = Paint.Style.FILL; text.color = ink; canvas.drawText(label, x + r * 1.3f, y + size * 0.35f, text)
        }
    }
}
