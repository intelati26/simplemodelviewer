package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import simplemodelview.HourPrecip
import simplemodelview.NbmTextRepository
import simplemodelview.Place
import simplemodelview.PointDay
import simplemodelview.PrecipTiming
import simplemodelview.formatUtc
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The hourly precipitation forecast at the bulletin station nearest a place, with the station's name and time zone and the run it came from. */
data class PrecipData(val station: String, val stationName: String, val zone: ZoneId, val run: String, val hours: List<HourPrecip>, val source: String = "NBM")

/**
 * Reads the National Blend's hourly bulletin (NBH: 25 hours, a chance, an amount and a type for each) at the station the forecast card uses for the place (the saved station
 * is shared, so the nearest station is asked of api.weather.gov once).
 */
class PrecipReader(private val bulletins: NbmTextRepository, private val points: PointForecastReader, private val nws: simplemodelview.NwsPointClient) {
    /** The NWS grid first (one small request, no bulletin file to find); the National Blend's hourly bulletin when the grid has no precipitation chance for the place. */
    suspend fun read(place: Place, now: Long): PrecipData? = (try { fromGrid(place, now) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }) ?: fromBulletin(place, now)

    private suspend fun fromGrid(place: Place, now: Long): PrecipData? {
        val (url, zoneId) = NwsPlaceGrid.of(nws, place) ?: return null
        val grid = nws.grid(url) ?: return null
        val hours = simplemodelview.NwsPrecip.hours(grid, now, 24)
        if (hours.isEmpty()) return null
        val zone = try { ZoneId.of(zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        return PrecipData("", place.name, zone, "updated " + java.text.SimpleDateFormat("h:mm a", Locale.getDefault()).format(java.util.Date(grid.updated * 1000)).lowercase(Locale.getDefault()), hours, source = "NWS")
    }

    private suspend fun fromBulletin(place: Place, now: Long): PrecipData? {
        val files = coroutineScope { listOf("NBH", "NBE", "NBS").map { kind -> async { kind to bulletins.newest(kind, now) } }.map { it.await() }.toMap() }
        val hourly = files["NBH"] ?: return null
        val saved = points.stationOf(place, files["NBE"] ?: files["NBS"] ?: hourly) ?: return null
        val table = try { bulletins.station(hourly, saved[0]) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return null
        val hours = PrecipTiming.hours(table)
        if (hours.isEmpty()) return null
        val zone = try { ZoneId.of(saved[3]) } catch (_: Exception) { ZoneId.systemDefault() }
        return PrecipData(saved[0], saved[1], zone, formatUtc(table.cycleEpoch).takeLast(3), hours)
    }
}

private val rainColor = Color(0xFF378ADD)
private val snowColor = Color(0xFF7FD0E8)
private val mixColor = Color(0xFF8E5BC6)

private fun hourColor(h: HourPrecip): Color {
    val base = when { h.snow >= 50 && h.snow >= h.mix -> snowColor; h.mix >= 40 || h.snow + h.mix >= 50 -> mixColor; else -> rainColor }
    return base.copy(alpha = (h.chance / 100f).coerceIn(0.1f, 1f))
}

private fun dayLabel(zone: ZoneId, t: Long, today: Boolean) = if (today) "Today" else DateTimeFormatter.ofPattern("EEE", Locale.US).format(ZonedDateTime.ofInstant(Instant.ofEpochSecond(t), zone))

/**
 * The precipitation card: folded, the first stretch of rain (or snow) in words with its chance, hours and amount, and the next 24 hours as a strip (the shade is the
 * chance, a red edge marks an hour of 0.1 inch or more); opened, every stretch, the total, and the next days from the daily forecast.
 */
@Composable
internal fun PrecipCard(data: PrecipData?, note: String?, busy: Boolean, placeName: String?, days: PointForecast?, onMore: () -> Unit) {
    val now = System.currentTimeMillis() / 1000
    val zone = data?.zone ?: ZoneId.systemDefault()
    val todayDate = ZonedDateTime.now(zone).toLocalDate()
    // an hour in the place's own time ("3 pm"); a later day gets its name ("Sat 3 am")
    fun clock(t: Long): String {
        val z = ZonedDateTime.ofInstant(Instant.ofEpochSecond(t), zone)
        val same = z.toLocalDate() == todayDate
        val text = DateTimeFormatter.ofPattern(if (same) "h a" else "EEE h a", Locale.US).format(z).lowercase(Locale.US)
        return if (same) text else text.replaceFirstChar { it.uppercase() }
    }
    val up = data?.let { PrecipTiming.upcoming(it.hours, now) }.orEmpty()
    val windows = PrecipTiming.windows(up)
    ExpandCard(
        "precip", "🌧️", "Rain and snow at ${placeName ?: "your place"}",
        summary = {
            if (data == null || up.isEmpty()) Text(note ?: if (busy) "Reading the forecast…" else "No precipitation forecast could be read.", fontSize = 14.sp)
            else {
                val w = windows.firstOrNull()
                Text(PrecipTiming.headline(up, windows, now, ::clock), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (w != null && w.peak >= PrecipTiming.LIKELY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                if (!PrecipTiming.dry(up)) MiniStrip(onSharedAxis(up.map { hourColor(it) to (it.hundredths >= 10) }))
                if (!PrecipTiming.dry(up)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(clock(up.first().valid), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val total = PrecipTiming.totalInches(up)
                    Text(if (total >= 0.05) "${up.size} h total about ${PrecipTiming.amount(total)}" else "little or no rain", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(clock(up.last().valid), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    ) {
        if (data == null) return@ExpandCard
        if (windows.isEmpty() && up.isNotEmpty()) Text("No hour reaches a ${PrecipTiming.LINE}% chance.", fontSize = 13.sp)
        for (w in windows) {
            Text(
                "${PrecipTiming.word(w.kind)}: ${clock(w.start)} to ${clock(w.end)}  ·  peak chance ${w.peak}%  ·  " +
                    if (w.kind == "snow" && w.snowInches >= 0.1) "about ${simplemodelview.fixed(w.snowInches, 1)} in of snow" else PrecipTiming.amount(w.inches),
                fontSize = 13.sp,
            )
        }
        val daily = days?.days.orEmpty().filter { (it.pop ?: 0) >= 10 || (it.rainHundredths ?: 0) >= 1 || (it.snowTenths ?: 0) >= 1 }
        if (days != null && daily.isNotEmpty()) {
            Text("The days ahead", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            val today = ZonedDateTime.now(days.zone).toLocalDate().toEpochDay().toInt()
            for (d in daily) DayRain(days.zone, d, d.day == today)
        } else if (days != null) Text("The next ${days.days.size} days look dry too.", fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        Text(
            if (data.source == "NWS") "NWS gridded forecast (api.weather.gov, ${data.run}). The chance is that of the forecast period (a block of hours later on) and the amount is spread over it, so it is coarser than the hourly National Blend bulletin, which is used when the grid has none."
            else "Model guidance (the National Blend of Models hourly bulletin, ${data.run} run, ${data.stationName}). The chance is that of 0.01 inch or more in the hour; the amount is what the blend expects, so a storm can drop more.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onMore, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("The full table (Extended)") }
    }
}

@Composable
private fun DayRain(zone: ZoneId, d: PointDay, today: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(dayLabel(zone, d.firstValid, today), fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(52.dp))
        val parts = listOfNotNull(
            d.pop?.let { "$it% chance" },
            d.rainHundredths?.takeIf { it >= 1 }?.let { "about ${PrecipTiming.amount(it / 100.0)}" },
            d.snowTenths?.takeIf { it >= 1 }?.let { "snow ${simplemodelview.fixed(it / 10.0, 1)} in" },
            d.thunder?.takeIf { it >= 20 }?.let { "thunder $it%" },
        )
        Text(parts.joinToString("  ·  "), fontSize = 13.sp)
    }
}
