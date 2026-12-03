package io.github.intelati26.simplemodelview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import simplemodelview.AlertsRepository
import simplemodelview.Bufkit
import simplemodelview.Danger
import simplemodelview.MrmsCatalog
import simplemodelview.Place
import simplemodelview.formatClock
import simplemodelview.lightningFrameFor
import simplemodelview.metarTemp
import simplemodelview.pointInRing
import kotlin.math.cos
import kotlin.math.roundToInt

/** One line of the card at the top of Today: what it says, and whether it is a warning to be shown in red. */
data class NowLine(val text: String, val alarm: Boolean = false)

/**
 * What is happening at the place now: warnings, lightning, thunder ahead and the nearest station's report, each with its time. A part that cannot be read says so;
 * nothing missing is ever shown as calm.
 */
data class NowData(val warnings: List<NowLine>? = null, val strikes: NowLine? = null, val cast: NowLine? = null, val thunder: NowLine? = null, val observed: NowLine? = null, val read: Long)

private const val NEAR_KM = 20.0
private const val STATION_KM = 60.0
private const val OLD_SECONDS = 20 * 60L

private suspend fun <T> tried(read: suspend () -> T): T? = try { read() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

class NowReader(private val thunderReader: ThunderReader) {
    /** Reads every source at once and hands over the lines as each arrives: a slow source never holds back a warning. [last] keeps the lines on screen while they are read again. */
    suspend fun read(place: Place, now: Long, last: NowData?, show: (NowData) -> Unit): Unit = coroutineScope {
        var data = last?.copy(read = now) ?: NowData(read = now)
        fun set(change: NowData.() -> NowData) { data = data.change(); show(data) }      // (all on the caller's one thread)
        launch { val v = warnings(place, now); set { copy(warnings = v) } }
        launch { val v = strikes(place, now); set { copy(strikes = v) } }
        launch { val v = cast(place, now); set { copy(cast = v) } }
        launch { val v = thunder(place, now); set { copy(thunder = v) } }
        launch { val v = observed(place, now); set { copy(observed = v) } }
    }

    private suspend fun warnings(p: Place, now: Long): List<NowLine> = coroutineScope {
        val api = async { tried { AppContainer.http.get(Danger.url).takeIf { it.status == 200 }?.let { Danger.parse(it.body.decodeToString(), now) } } }
        val map = async { tried { AlertsRepository(AppContainer.http).warningsAndWatches(now) } }
        fun covers(rings: List<DoubleArray>) = rings.any { pointInRing(p.lat, p.lon, it) }
        fun until(t: Long?) = t?.let { " until ${formatClock(it, now)}" }.orEmpty()
        val a = api.await(); val m = map.await()
        val found = ArrayList<NowLine>()
        a?.filter { it.isWarning && covers(it.rings) }?.sortedByDescending { Danger.rank(it) }?.forEach { w ->
            found += NowLine(w.event + until(w.expires) + if (w.note.isNotEmpty()) " · ${w.note}" else "", alarm = true)
        }
        // watches are by county in the alerts list, so their outlines come from the map service (which also stands in for the warnings when the list cannot be read)
        m?.filter { covers(it.rings) && (a == null || !it.title.endsWith("Warning")) }?.distinctBy { it.title }?.forEach { s ->
            found += NowLine(s.title + until(s.expires), alarm = true)
        }
        if (a == null && m == null) found += NowLine("Warnings could not be read")
        else if (found.isEmpty()) found += NowLine("No tornado, severe thunderstorm or flash flood warning or watch here" + if (a == null || m == null) " (one of the two sources could not be read)" else "")
        found
    }

    /** Cloud-to-ground lightning of the last 15 minutes within 20 km (MRMS' density of the NLDN strikes). */
    private suspend fun strikes(p: Place, now: Long): NowLine {
        val product = MrmsCatalog.byId("NLDN_CG_015min_AvgDensity_00.00") ?: return NowLine("Lightning could not be read")
        return tried {
            val file = AppContainer.mrms.listFiles(product, now).lastOrNull() ?: return@tried null
            val dLat = NEAR_KM / 111.0
            val dLon = dLat / cos(Math.toRadians(p.lat))
            val frame = AppContainer.mrms.loadFrame(product, file, p.lon - dLon - 0.02, p.lat - dLat - 0.02, p.lon + dLon + 0.02, p.lat + dLat + 0.02, 1)
            val window = frame.window
            val struck = withContext(Dispatchers.Default) {
                var any = false
                var lat = p.lat - dLat
                while (lat <= p.lat + dLat && !any) {
                    var lon = p.lon - dLon
                    while (lon <= p.lon + dLon && !any) {
                        if (Bufkit.distanceKm(p.lat, p.lon, lat, lon) <= NEAR_KM) {
                            val g = AppContainer.core.latLonToGrid(window.grid, lat, lon)
                            val col = g[0].roundToInt(); val row = g[1].roundToInt()
                            if (col in 0 until window.grid.columns && row in 0 until window.grid.rows) any = window.values[row * window.grid.columns + col] > 0f
                        }
                        lon += 0.01
                    }
                    lat += 0.01
                }
                any
            }
            val old = if (now - file.validTime > OLD_SECONDS) " (old data)" else ""
            val span = "15 minutes to ${formatClock(file.validTime, now)}$old"
            NowLine(if (struck) "Cloud-to-ground lightning within ${NEAR_KM.toInt()} km, $span" else "No cloud-to-ground lightning detected within ${NEAR_KM.toInt()} km, $span", alarm = struck)
        } ?: NowLine("Lightning could not be read")
    }

    /** LightningCast's chance for the next hour, only when the user has set up its link. */
    private suspend fun cast(p: Place, now: Long): NowLine? {
        if (AppContainer.prefs.getString("lightningcast_url", null).isNullOrBlank()) return null
        val frames = tried { simplemodelview.LightningCastRepository(AppContainer.http) { AppContainer.prefs.getString("lightningcast_url", null) }.load() }
        val frame = frames?.let { lightningFrameFor(it, now) } ?: return NowLine("LightningCast could not be read")
        if (now - frame.start > OLD_SECONDS) return NowLine("LightningCast is old (${formatClock(frame.start, now)})")
        val percent = frame.contours.filter { pointInRing(p.lat, p.lon, it.points) }.maxOfOrNull { it.percent }
        return NowLine("LightningCast, next hour: " + (percent?.let { "$it% or more" } ?: "under 10%") + " (${formatClock(frame.start, now)})")
    }

    private suspend fun thunder(p: Place, now: Long): NowLine {
        val data = tried { thunderReader.read(p, now) } ?: return NowLine("REFS thunder chance could not be read")
        fun words(c: Chance) = c.percent?.let { "${it.roundToInt()}%" } ?: "–"
        // the first hour with at least half an hour still to come (one ending in a few minutes says little)
        val hour = data.hours.firstOrNull { it.valid >= now + 1800 } ?: data.hours.first()
        val possible = listOfNotNull(hour.percent, data.next4.percent).any { it >= 10.0 }
        return NowLine((if (possible) "Thunder possible" else "Thunder chance low, not ruled out") +
            ": ${hour.percent.roundToInt()}% in the hour to ${formatClock(hour.valid, now)} · ${words(data.next4)} in 4 hours · REFS ${data.run}")
    }

    private suspend fun observed(p: Place, now: Long): NowLine {
        if (tried { AppContainer.metars.refresh(now) } != true) return NowLine("Station reports could not be read")
        val d = STATION_KM / 111.0 * 1.6
        val near = AppContainer.metars.at(now, p.lon - d, p.lat - d, p.lon + d, p.lat + d)
            .map { it to Bufkit.distanceKm(p.lat, p.lon, it.lat, it.lon) }.filter { it.second <= STATION_KM }.minByOrNull { it.second }
            ?: return NowLine("No recent station report within ${STATION_KM.toInt()} km")
        val (m, km) = near
        val miles = (km / 1.609344).roundToInt()
        val celsius = PageSettings.readUnits(AppContainer.prefs).celsius
        val wind = m.windKt?.let { kt ->
            if (kt == 0) "calm" else "wind ${(kt * 1.15078).roundToInt()} mph" + (m.gustKt?.let { " gusting ${(it * 1.15078).roundToInt()}" } ?: "")
        }
        return NowLine(listOfNotNull("${m.id} ($miles mi) ${formatClock(m.time, now)}", metarTemp(m.tempC, celsius)?.let { "$it°" }, wind, m.weather?.takeIf { it.isNotBlank() }).joinToString(" · "))
    }
}

/** The card on top of Today: warnings first, then what is observed, then the guidance, and SPC's outlook last as context. */
@Composable
internal fun NowCard(data: NowData?, placeName: String?, outlook: String?) {
    if (placeName == null) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text("Now at $placeName" + (data?.let { " · ${formatClock(it.read, System.currentTimeMillis() / 1000)}" } ?: ""), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (data?.warnings == null) Text("Reading warnings…", fontSize = 13.sp)
        for (w in data?.warnings.orEmpty()) Text(w.text, fontSize = if (w.alarm) 17.sp else 13.sp, fontWeight = if (w.alarm) FontWeight.Bold else FontWeight.Normal, color = if (w.alarm) Color(0xFFB3261E) else MaterialTheme.colorScheme.onSurface)
        if (data?.strikes == null) Text("Reading lightning…", fontSize = 13.sp)
        for (l in listOfNotNull(data?.strikes, data?.cast)) Text(l.text, fontSize = 13.sp, fontWeight = if (l.alarm) FontWeight.Bold else FontWeight.Normal, color = if (l.alarm) Color(0xFFB3261E) else MaterialTheme.colorScheme.onSurface)
        Text(data?.thunder?.text ?: "Reading the REFS thunder chance…", fontSize = 13.sp)
        Text(data?.observed?.text ?: "Reading the nearest station…", fontSize = 13.sp)
        outlook?.let { Text("SPC today: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
