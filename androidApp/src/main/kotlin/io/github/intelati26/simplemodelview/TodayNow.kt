package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import simplemodelview.HourChance
import simplemodelview.NowLadder
import simplemodelview.MrmsCatalog
import simplemodelview.Place
import simplemodelview.lightningFrameFor
import simplemodelview.metarTemp
import simplemodelview.weatherWords
import simplemodelview.pointInRing
import kotlin.math.cos
import kotlin.math.roundToInt

/** One line of the card at the top of Today: what it says, and whether it is a warning to be shown in red. */
data class NowLine(val text: String, val alarm: Boolean = false)

/**
 * What is happening at the place now: warnings, lightning, thunder ahead and the nearest station's report, each with its time. A part that cannot be read says so;
 * nothing missing is ever shown as calm.
 */
data class NowData(val warnings: List<NowLine>? = null, val strikes: NowLine? = null, val cast: NowLine? = null, val thunder: NowLine? = null, val observed: NowLine? = null, val read: Long,
    // what the decision tree reads: each null until read, or when it could not be read or is too old
    val warningAlerts: List<NowLadder.Alert>? = null, val watchAlerts: List<NowLadder.Alert>? = null, val struck: Boolean? = null, val struckBefore: Boolean? = null,
    val hours: List<HourChance>? = null, val fullDay: Double? = null)

private const val NEAR_KM = 20.0
private const val STATION_KM = 60.0
private const val OLD_SECONDS = 20 * 60L
private const val KEEP_SECONDS = 5 * 60L

/** The months LightningCast is known to over-predict in: its chance is then read as the most it could be. */
private fun coolSeason(now: Long) = java.time.Instant.ofEpochSecond(now).atZone(java.time.ZoneOffset.UTC).monthValue.let { it >= 11 || it <= 2 }

private suspend fun <T> tried(read: suspend () -> T): T? = try { read() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

class NowReader(private val thunderReader: ThunderReader) {
    /** Reads every source at once and hands over the lines as each arrives: a slow source never holds back a warning. [last] keeps the lines on screen while they are read again. */
    suspend fun read(place: Place, now: Long, last: NowData?, show: (NowData) -> Unit): Unit = coroutineScope {
        // old answers are not carried under a new time: only a recent reading stays on screen while it is read again
        var data = last?.takeIf { now - it.read < KEEP_SECONDS }?.copy(read = now) ?: NowData(read = now)
        fun set(change: NowData.() -> NowData) { data = data.change(); show(data) }      // (all on the caller's one thread)
        launch { val v = warnings(place, now); set { copy(warnings = v.lines, warningAlerts = v.warnings, watchAlerts = v.watches) } }
        launch {
            if (outsideMrms(place)) { set { copy(strikes = NowLine("The lightning network does not cover this place"), struck = null, struckBefore = null) }; return@launch }
            val recent = async { strikes(place, now, 15) }
            val before = async { strikes(place, now, 30) }
            val a = recent.await(); val b = before.await()
            set { copy(strikes = strikeLine(a, now), struck = a?.fresh(now), struckBefore = b?.fresh(now)) }
        }
        launch { val v = cast(place, now); set { copy(cast = v) } }
        launch { val v = thunder(place, now); set { copy(thunder = v.first, hours = v.second?.hours, fullDay = v.second?.rest?.percent) } }
        launch { val v = observed(place, now); set { copy(observed = v) } }
    }

    /** Outside the box of the MRMS products (20 to 55 N, 130 to 60 W). */
    private fun outsideMrms(p: Place) = p.lat !in 20.2..54.8 || p.lon !in -129.8..-60.2

    private class Warnings(val lines: List<NowLine>, val warnings: List<NowLadder.Alert>?, val watches: List<NowLadder.Alert>?)

    private suspend fun warnings(p: Place, now: Long): Warnings = coroutineScope {
        // (nobody of the NWS warns there: "none" would read as safe)
        if (!simplemodelview.Coverage.warnings(p.lat, p.lon)) return@coroutineScope Warnings(listOf(NowLine("The National Weather Service does not warn for this place")), null, null)
        val api = async { tried { AppContainer.http.get(Danger.url).takeIf { it.status == 200 }?.let { r -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Danger.parse(r.body.decodeToString(), now) } } } }
        val bare = java.util.concurrent.CopyOnWriteArrayList<String>()
        val map = async { tried { AlertsRepository(AppContainer.http).warningsAndWatches(now) { bare += it } } }
        fun covers(rings: List<DoubleArray>) = rings.any { pointInRing(p.lat, p.lon, it) }
        fun until(t: Long?) = t?.let { " until ${LocalTimes.clock(it, now)}" }.orEmpty()
        val warned = ArrayList<NowLadder.Alert>(); val watched = ArrayList<NowLadder.Alert>()
        val a = api.await(); val m = map.await()
        // (a watch in force whose outline could not be read: whether it covers this place is not known)
        val unplaced = bare.filter { it.endsWith("Watch") }
        val found = ArrayList<NowLine>()
        a?.filter { it.isWarning && covers(it.rings) }?.sortedByDescending { Danger.rank(it) }?.forEach { w ->
            warned += NowLadder.Alert(w.event, w.expires?.let { LocalTimes.clock(it, now) })
            found += NowLine(w.event + until(w.expires) + if (w.note.isNotEmpty()) " · ${w.note}" else "", alarm = true)
        }
        // watches are by county in the alerts list, so their outlines come from the map service (which also stands in for the warnings when the list cannot be read)
        m?.filter { covers(it.rings) && (a == null || !it.title.endsWith("Warning")) }?.distinctBy { it.title }?.forEach { s ->
            (if (s.title.endsWith("Warning")) warned else watched) += NowLadder.Alert(s.title, s.expires?.let { LocalTimes.clock(it, now) })
            found += NowLine(s.title + until(s.expires), alarm = true)
        }
        if (a == null && m == null) found += NowLine("Warnings could not be read")
        else if (found.isEmpty()) found += NowLine("No tornado, severe thunderstorm or flash flood warning or watch here" + if (unplaced.isNotEmpty()) " (a ${unplaced.first()} is in force somewhere; its area could not be read)" else if (a == null || m == null) " (one of the two sources could not be read)" else "")
        // "none" is only known when the source that would have it answered: warnings from either, watches from the map service
        Warnings(found, warned.takeIf { it.isNotEmpty() || (a != null && m != null) }, watched.takeIf { m != null && (it.isNotEmpty() || unplaced.isEmpty()) })
    }

    private class Strikes(val struck: Boolean, val valid: Long) {
        /** The answer, or null when the file is too old to speak for now. */
        fun fresh(now: Long): Boolean? = struck.takeIf { now - valid <= OLD_SECONDS }
    }

    private fun strikeLine(s: Strikes?, now: Long): NowLine {
        if (s == null) return NowLine("Lightning could not be read")
        val span = "15 minutes to ${LocalTimes.clock(s.valid, now)}" + if (now - s.valid > OLD_SECONDS) " (old data)" else ""
        return NowLine(if (s.struck) "Cloud-to-ground lightning within ${NEAR_KM.toInt()} km, $span" else "No cloud-to-ground lightning detected within ${NEAR_KM.toInt()} km, $span", alarm = s.struck)
    }

    /** Cloud-to-ground lightning of the last [minutes] within 20 km (MRMS' density of the NLDN strikes). */
    private suspend fun strikes(p: Place, now: Long, minutes: Int): Strikes? {
        val product = MrmsCatalog.byId("NLDN_CG_${minutes.toString().padStart(3, '0')}min_AvgDensity_00.00") ?: return null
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
            Strikes(struck, file.validTime)
        }
    }

    /** LightningCast's chance for the next hour, only when the user has set up its link. */
    private suspend fun cast(p: Place, now: Long): NowLine? {
        if (AppContainer.prefs.getString("lightningcast_url", null).isNullOrBlank()) return null
        val frames = tried { simplemodelview.LightningCastRepository(AppContainer.http) { AppContainer.prefs.getString("lightningcast_url", null) }.load() }
        val frame = frames?.let { lightningFrameFor(it, now) } ?: return NowLine("LightningCast could not be read")
        if (now - frame.start > OLD_SECONDS) return NowLine("LightningCast is old (${LocalTimes.clock(frame.start, now)})")
        val percent = frame.contours.filter { pointInRing(p.lat, p.lon, it.points) }.maxOfOrNull { it.percent }
        return NowLine("LightningCast, next hour: " + (percent?.let { "$it% or more" } ?: if (simplemodelview.Coverage.outlooks(p.lat, p.lon)) "under 10%" else "no area here (it may not cover this place)") + " (${LocalTimes.clock(frame.start, now)})" + if (coolSeason(now)) " · reads high in winter" else "")
    }

    private suspend fun thunder(p: Place, now: Long): Pair<NowLine, ThunderData?> {
        val data = tried { thunderReader.read(p, now) } ?: return NowLine("REFS thunder chance could not be read") to null
        fun words(c: Chance) = c.percent?.let { "${it.roundToInt()}%" } ?: "–"
        // the first hour with at least half an hour still to come (one ending in a few minutes says little)
        val hour = data.hours.firstOrNull { it.valid >= now + 1800 } ?: data.hours.first()
        val possible = listOfNotNull(hour.percent, data.next4.percent).any { it >= 10.0 }
        val line = NowLine((if (possible) "Thunder possible" else "Thunder chance low, not ruled out") +
            ": ${hour.percent.roundToInt()}% in the hour to ${LocalTimes.clock(hour.valid, now)} · ${words(data.next4)} in 4 hours · REFS ${data.run}")
        return line to data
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
        return NowLine(listOfNotNull("${m.id} ($miles mi) ${LocalTimes.clock(m.time, now)}", metarTemp(m.tempC, celsius)?.let { "$it°" + if (celsius) "C" else "F" }, wind, weatherWords(m.weather)?.lowercase()).joinToString(" · "))
    }
}

/**
 * The card on top of Today. Closed, it is the decision tree's one-line answer; opened (a tap), the tree's steps and the lines they were read from. The closed card
 * carries no percentages.
 */
@Composable
internal fun NowCard(data: NowData?, placeName: String?, outlook: String?, onOpen: (String) -> Unit = {}) {
    if (placeName == null) return
    var open by rememberSaveable { mutableStateOf(false) }
    val now = System.currentTimeMillis() / 1000
    val result = data?.let { d -> NowLadder.decide(NowLadder.Inputs(d.warningAlerts, d.watchAlerts, d.struck, d.struckBefore, d.hours, d.fullDay), now) { LocalTimes.clock(it, now) } }
    // while something is still on its way, "not enough data" would be premature
    val reading = data == null || data.warnings == null || (result?.state == NowLadder.State.UNKNOWN && (data.strikes == null || data.thunder == null))
    val alarm = result?.state == NowLadder.State.WARNING || result?.state == NowLadder.State.ACTIVE
    val red = Color(0xFFB3261E)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)).clickable { open = !open }.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Now at $placeName" + (data?.let { " · ${LocalTimes.clock(it.read, now)}" } ?: "") + if (open) "  ▴" else "  ▾", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            // the way to the radar (warnings, lightning), one tap from the card that says what is happening now
            Text("Radar ›", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { onOpen("mrms") }.padding(start = 12.dp, top = 2.dp, bottom = 2.dp))
        }
        // a warning is said as soon as it is known; anything lower waits for the warnings
        Text(if (reading && !alarm) "Reading…" else result?.summary.orEmpty(), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if (alarm) red else MaterialTheme.colorScheme.onSurface)
        if (!open || data == null || result == null) return@Column
        for (step in result.steps) Text(
            (when (step.holds) { true -> "● "; false -> "○ "; null -> "– " }) + step.question + ": " + when (step.holds) { true -> "yes"; false -> "no"; null -> "not known" },
            fontSize = 12.sp, fontWeight = if (step.holds == true) FontWeight.Bold else FontWeight.Normal,
        )
        if (result.state == NowLadder.State.PASSING) Text("The wind-after-lightning rule has not been verified yet.", fontSize = 12.sp)
        Text("Read from", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (l in data.warnings.orEmpty() + listOfNotNull(data.strikes, data.cast, data.thunder, data.observed)) Text(l.text, fontSize = 12.sp, color = if (l.alarm) red else MaterialTheme.colorScheme.onSurface)
        outlook?.let { Text("SPC today: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
