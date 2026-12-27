package io.github.intelati26.simplemodelview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import simplemodelview.Meteogram
import simplemodelview.NbmTextRepository
import simplemodelview.NwsPointClient
import simplemodelview.Place
import simplemodelview.buildPointTable
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The combined forecast graph's data for a place, with its time zone and where it came from. */
data class MeteogramData(val meteogram: Meteogram, val zone: ZoneId, val source: String, val station: String)

/** The lengths of the graph, in hours. Where the data ends first (10 days needs the extended bulletins) the graph is as long as the data. */
internal val METEOGRAM_LENGTHS = listOf(24 to "24 h", 48 to "2 d", 72 to "3 d", 120 to "5 d", 168 to "7 d", 240 to "10 d")

/**
 * Reads the series for a place: the NWS grid hour by hour (the National Blend's near term), then the National Blend's extended bulletins past where the grid ends, with the
 * station's observed temperatures of the last day under the first 24 hours of the temperature change. Every part but the grid is optional.
 */
class MeteogramReader(private val bulletins: NbmTextRepository, private val points: PointForecastReader, private val nws: NwsPointClient) {
    suspend fun read(place: Place, now: Long): MeteogramData? {
        val (url, zoneId) = NwsPlaceGrid.of(nws, place) ?: return null
        val grid = nws.grid(url) ?: return null
        val zone = try { ZoneId.of(zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        val files = try { coroutineScope { listOf("NBE", "NBX").map { kind -> async { kind to (try { bulletins.newest(kind, now) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }) } }.map { it.await() }.toMap() } } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyMap() }
        val probe = files["NBE"] ?: files["NBX"]
        // the station found before is kept: the observations do not wait for the bulletins (a background run whose bulletin files did not come still has the day so far)
        val kept = AppContainer.prefs.getString("point_station_${place.lat}_${place.lon}", null)?.split("|")?.takeIf { it.size == 4 }
        val saved = kept ?: try { probe?.let { points.stationOf(place, it) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        var table: simplemodelview.PointTable? = null
        var observed: List<Pair<Long, Float>> = emptyList()
        if (saved != null) {
            val id = saved[0]
            val tables = coroutineScope {
                files.map { (kind, file) -> async { kind to file?.let { f -> try { bulletins.station(f, id) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } } }.map { it.await() }.toMap()
            }
            table = try { buildPointTable(id, null, null, tables["NBE"], tables["NBX"], fromEpoch = now) } catch (_: Exception) { null }
            suspend fun observations() = AppContainer.metars.history(id, 48, now).mapNotNull { m -> m.tempC?.let { m.time to (it * 9 / 5 + 32).toFloat() } }
            // one more try: a first request that fails (a radio just waking in a background run) must not leave the day so far empty
            observed = try { observations() } catch (e: CancellationException) { throw e } catch (_: Exception) {
                try { kotlinx.coroutines.delay(1500); observations() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            }
        }
        val dayStart = java.time.Instant.ofEpochSecond(now).atZone(zone).toLocalDate().atStartOfDay(zone).toEpochSecond()
        val m = Meteogram.build(grid, table, observed, now, dayStart) ?: return null
        return MeteogramData(m, zone, if (table != null && table.columns.isNotEmpty()) "NWS grid, then NBM bulletins" else "NWS grid", saved?.get(0).orEmpty())
    }
}

/**
 * The second pass of the graph: the GFS's low, middle and high cloud cover at the place, a point per time (every 3 hours for two days, 6 hours to five, 12 hours to ten), asked
 * of NOMADS a few at a time once the graph is up. Null when the GFS cannot be reached; the first pass (the total cover) stays.
 */
internal suspend fun readCloudLayers(place: Place, from: Long, until: Long, report: (List<simplemodelview.CloudLayers>) -> Unit) {
    val gfs = AppContainer.gfs
    val now = System.currentTimeMillis() / 1000
    val runs = gfs.listCycles(now).take(2).map { it to gfs.listFrames(it, "gfs") }
    val frames = (runs.firstOrNull { it.second.size >= 100 } ?: runs.maxByOrNull { it.second.size })?.second.orEmpty()
    if (frames.isEmpty()) return
    val wanted = listOf(simplemodelview.GfsMessage("LCDC", "low cloud layer"), simplemodelview.GfsMessage("MCDC", "middle cloud layer"), simplemodelview.GfsMessage("HCDC", "high cloud layer"))
    val times = ArrayList<Long>()
    var t = (from / 10800 + 1) * 10800
    while (t < until) { times += t; t += if (t - from < 48 * 3600L) 3 * 3600L else if (t - from < 120 * 3600L) 6 * 3600L else 12 * 3600L }
    val done = java.util.concurrent.ConcurrentHashMap<Long, simplemodelview.CloudLayers>()
    coroutineScope {
        for (time in times) {
            val frame = frames.minByOrNull { kotlin.math.abs(it.valid - time) }?.takeIf { kotlin.math.abs(it.valid - time) <= 5400 } ?: continue
            launch {
                val v = try { gfs.pointValues(frame, wanted, place.lat, place.lon) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
                done[time] = simplemodelview.CloudLayers(time, v["LCDC:low cloud layer"]?.coerceIn(0f, 100f), v["MCDC:middle cloud layer"]?.coerceIn(0f, 100f), v["HCDC:high cloud layer"]?.coerceIn(0f, 100f))
                report(done.values.toList())
            }
        }
    }
}


/** The window of one outlook day (Day 1 is the convective day that holds [now], 12Z to 12Z) when the graph is zoomed to a day ([hours] is 0); null for a length, or when the data does not reach into the day. */
internal fun meteogramWindow(m: Meteogram, day: Int, hours: Int, now: Long): Pair<Long, Long>? {
    if (hours > 0) return null
    val start = simplemodelview.convectiveDayStart(now) + (day - 1) * 86400L
    val a = max(m.from, start); val b = min(m.until, start + 86400L)
    return if (b - a >= 3 * 3600L) a to b else null
}

private fun thunderShade(p: Float): Color = when {
    p < 5 -> Color(0x00000000); p < 15 -> Color(0xFFC0DD97); p < 30 -> Color(0xFFFAC775); p < 50 -> Color(0xFFEF9F27); p < 70 -> Color(0xFFE24B4A); else -> Color(0xFF993556)
}
private fun gustShade(mph: Float): Color = when {
    mph < 20 -> Color(0x00000000); mph < 30 -> Color(0xFFC0DD97); mph < 40 -> Color(0xFFFAC775); mph < 50 -> Color(0xFFEF9F27); mph < 60 -> Color(0xFFE24B4A); else -> Color(0xFF993556)
}

/** The bar width, in hours, that suits a graph [hours] long: hourly bars for a day or two, then 3, 6 and 12 hours (the extended bulletins give 12). */
internal fun meteogramBar(hours: Int) = when { hours <= 48 -> 1; hours <= 96 -> 3; hours <= 168 -> 6; else -> 12 }

private fun clockText(zone: ZoneId, t: Long, pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.US).format(ZonedDateTime.ofInstant(Instant.ofEpochSecond(t), zone))

/**
 * The combined graph, rain bars, cloud cover, wind and gusts in the top panel and the temperature with its change from a day earlier in the bottom one, under day labels
 * ("Mon 11/30"); a red line is now and a tap reads the time under the finger.
 */
@Composable
internal fun MeteogramGraph(data: MeteogramData, hours: Int, modifier: Modifier = Modifier, classic: Boolean = false, window: Pair<Long, Long>? = null, strips: Boolean = false, palette: MeteogramColors = MeteogramColors.STANDARD) {
    val measurer = rememberTextMeasurer()
    val custom = MeteogramLook.background?.takeIf { !classic }       // a background picked in Settings (the classic look has its own panels)
    val ink = if (custom != null) MeteogramLook.inkOn(custom) else MaterialTheme.colorScheme.onSurface
    var picked by rememberSaveable { mutableStateOf<Long?>(null) }
    val t0 = window?.first ?: data.meteogram.start
    val t1 = window?.second ?: min(data.meteogram.until, data.meteogram.from + hours * 3600L)
    Canvas(
        modifier.fillMaxWidth().height((if (strips) 282.dp else 232.dp) + METEOGRAM_HILO_BAND).then(if (custom != null) Modifier.background(Color(custom)) else Modifier).pointerInput(t0, t1, strips) {
            detectTapGestures { p -> val t = t0 + ((p.x / size.width) * (t1 - t0)).toLong(); picked = if (picked != null) null else t }
        },
    ) { drawMeteogram(data, hours, measurer, ink, picked, classic = classic, window = window, strips = strips, palette = palette) }
}

/** The graph on any canvas (the card's, or the widget's bitmap): the whole size is used, the day labels in a band along the bottom. [title] replaces the "clouds" label. */
/** The height of the band of daily highs and lows over the graph (a one-row strip has none: it marks each day's high and low on the curve). */
internal val METEOGRAM_HILO_BAND = 16.dp

/**
 * When a bulletin high or low is taken to have happened: the bulletin gives the value, not the hour (a maximum is the highest of its 18 hours, 06Z to 00Z, a minimum the lowest,
 * 18Z to 12Z), so the hour is a typical one, 3 pm and half past 6 in the morning at the place, kept inside the period. The Extended page and the forecast graph both use it.
 */
internal fun bulletinExtremeTime(end: Long, high: Boolean, zone: ZoneId): Long {
    val target = if (high) 15 * 60 else 6 * 60 + 30                       // minutes into the local day
    var best = end; var bestGap = Int.MAX_VALUE
    var t = end - 18 * 3600L
    while (t <= end) {
        val local = java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochSecond(t), zone)
        val gap = kotlin.math.abs(local.hour * 60 + local.minute - target)
        if (gap < bestGap) { bestGap = gap; best = t }
        t += 900L
    }
    return best
}

/**
 * Each local day's high and low in [t0, t1], from the graph's own temperature points (a day with fewer than two points is left out), each with the time its number is
 * drawn at: a quarter and three quarters of the way through the day, the earlier extreme first.
 */
internal fun dailyHighLows(points: List<simplemodelview.MeteoPoint>, zone: ZoneId, t0: Long, t1: Long, bulletin: List<simplemodelview.MeteoExtreme> = emptyList()): List<Triple<Long, Int, Boolean>> {
    val byDay = points.filter { it.t in t0..t1 && it.tempF != null }.groupBy { Instant.ofEpochSecond(it.t).atZone(zone).toLocalDate() }
    val out = ArrayList<Triple<Long, Int, Boolean>>()
    for ((date, day) in byDay.toSortedMap()) {
        if (day.size < 2) continue
        val hi = day.maxByOrNull { it.tempF!! }!!; val lo = day.minByOrNull { it.tempF!! }!!
        // the two numbers sit at a quarter and three quarters of the day (the part of it the graph shows), whichever falls first on the left
        val a = maxOf(t0, date.atStartOfDay(zone).toEpochSecond()); val b = minOf(t1, date.plusDays(1).atStartOfDay(zone).toEpochSecond())
        if (b - a < 3 * 3600L) continue
        // the bulletin's own high and low of the day (the Extended page's Hi / Lo) win over the curve's, where it gives them
        fun bulletinOf(high: Boolean) = bulletin.firstOrNull { it.high == high && Instant.ofEpochSecond(bulletinExtremeTime(it.valid, high, zone)).atZone(zone).toLocalDate() == date }
        val bh = bulletinOf(true); val bl = bulletinOf(false)
        val hiT = bh?.let { bulletinExtremeTime(it.valid, true, zone) } ?: hi.t; val hiV = bh?.value ?: hi.tempF!!.roundToInt()
        val loT = bl?.let { bulletinExtremeTime(it.valid, false, zone) } ?: lo.t; val loV = bl?.value ?: lo.tempF!!.roundToInt()
        val lowFirst = loT <= hiT
        out += Triple(a + (b - a) / 4, if (lowFirst) loV else hiV, !lowFirst)
        out += Triple(a + (b - a) * 3 / 4, if (lowFirst) hiV else loV, lowFirst)
    }
    return out
}

/**
 * The temperature curve pulled through the bulletin's highs and lows: past the hourly grid the curve is 12-hourly samples (6 pm, 6 am), which never reach a day's afternoon
 * high or morning low, so a point with the bulletin's number is put at its typical hour (3 pm, 6:30 am) and the smoothed points within 2.5 hours of it are dropped.
 */
internal fun withBulletinExtremes(points: List<simplemodelview.MeteoPoint>, extremes: List<simplemodelview.MeteoExtreme>, zone: ZoneId): List<simplemodelview.MeteoPoint> {
    if (extremes.isEmpty() || points.size < 2) return points
    var out = points
    for (e in extremes) {
        val t = bulletinExtremeTime(e.valid, e.high, zone)
        if (t <= out.first().t || t >= out.last().t) continue
        val before = out.lastOrNull { it.t <= t }; val after = out.firstOrNull { it.t >= t }
        if (before == null || after == null) continue
        // the hourly grid has its own highs and lows; but past it the curve is smoothed hour by hour from 12-hourly samples (also close together), and its peaks fall short of the bulletin's:
        // so a curve that already reaches the bulletin's number there (within 1.5 degrees) is left alone, any other is pulled through it
        val curve = if (after.t == before.t) before.tempF!! else before.tempF!! + (after.tempF!! - before.tempF!!) * (t - before.t) / (after.t - before.t).toFloat()
        if (after.t - before.t <= 2 * 3600L && kotlin.math.abs(curve - e.value) <= 1.5f) continue
        out = (out.filter { kotlin.math.abs(it.t - t) > 9000L } + simplemodelview.MeteoPoint(t, e.value.toFloat(), null, null, null, null)).sortedBy { it.t }
    }
    return out
}

/**
 * Each local day's highest and lowest point on the curve in [t0, t1] (true: the high), for the one-row strip's marks: a day the graph shows for under three hours,
 * or whose high and low are within 3 °F, has none, and an extreme within 90 minutes of the day's edge is left out.
 */
internal fun dailyExtremes(points: List<simplemodelview.MeteoPoint>, zone: ZoneId, t0: Long, t1: Long, bulletin: List<simplemodelview.MeteoExtreme> = emptyList()): List<Triple<Long, Float, Boolean>> {
    // the bulletin's own highs and lows (the Extended page's Hi / Lo row) are marked where it gives them, at a typical hour; the curve's own extremes only where it gives none near
    val given = bulletin.map { Triple(bulletinExtremeTime(it.valid, it.high, zone), it.value.toFloat(), it.high) }.filter { it.first in t0..t1 }
    val byDay = points.filter { it.t in t0..t1 && it.tempF != null }.groupBy { Instant.ofEpochSecond(it.t).atZone(zone).toLocalDate() }
    val out = ArrayList<Triple<Long, Float, Boolean>>(given)
    fun covered(t: Long, high: Boolean) = given.any { it.third == high && kotlin.math.abs(it.first - t) < 12 * 3600L }
    for ((date, day) in byDay.toSortedMap()) {
        val a = maxOf(t0, date.atStartOfDay(zone).toEpochSecond()); val b = minOf(t1, date.plusDays(1).atStartOfDay(zone).toEpochSecond())
        if (day.size < 2 || b - a < 3 * 3600L) continue
        val hi = day.maxByOrNull { it.tempF!! }!!; val lo = day.minByOrNull { it.tempF!! }!!
        if (hi.tempF!! - lo.tempF!! < 3f) continue
        // an extreme at the day's edge is the curve still rising or falling across midnight (the real one is in the next day): not marked
        val edge = 90 * 60L
        if (hi.t - a >= edge && b - hi.t >= edge && !covered(hi.t, true)) out += Triple(hi.t, hi.tempF!!, true)
        if (lo.t - a >= edge && b - lo.t >= edge && !covered(lo.t, false)) out += Triple(lo.t, lo.tempF!!, false)
    }
    return out.sortedBy { it.first }
}

internal fun DrawScope.drawMeteogram(data: MeteogramData, hours: Int, measurer: androidx.compose.ui.text.TextMeasurer, ink: Color, picked: Long?, title: String? = null, legend: Boolean = true, classic: Boolean = false, window: Pair<Long, Long>? = null, strips: Boolean = false, palette: MeteogramColors = MeteogramColors.STANDARD, marksOnLine: Boolean = false) {
    // [marksOnLine]: each day's high and low are marked on the temperature curve itself (a dot and the number), not in a row over the graph
    val band = if (!marksOnLine && size.height >= 120.dp.toPx()) METEOGRAM_HILO_BAND.toPx() else 0f
    if (band == 0f) { drawMeteogramBody(data, hours, measurer, ink, picked, title, legend, classic, window, strips, palette, marksOnLine); return }
    // the daily highs (warm) and lows (cool) in a row over the graph, evenly spaced within each day
    val t0 = window?.first ?: data.meteogram.start
    val t1 = window?.second ?: min(data.meteogram.until, data.meteogram.from + hours * 3600L)
    val span = (t1 - t0).toFloat().coerceAtLeast(1f)
    val onLight = ink.luminance() < 0.5f
    val hiColor = if (onLight) Color(0xFFD84315) else Color(0xFFFF9E64); val loColor = if (onLight) Color(0xFF1565C0) else Color(0xFF8AB4FF)
    var lastRight = -1f
    for ((t, v, high) in dailyHighLows(data.meteogram.points, data.zone, t0, t1, data.meteogram.extremes)) {
        val tl = measurer.measure("$v", TextStyle(fontSize = 11.sp, color = if (high) hiColor else loColor, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
        val left = ((t - t0) / span * size.width - tl.size.width / 2f).within(0f, size.width - tl.size.width)
        if (left < lastRight + 2.dp.toPx()) continue
        drawText(tl, topLeft = Offset(left, (band - tl.size.height) / 2f))
        lastRight = left + tl.size.width
    }
    inset(0f, band, 0f, 0f) { drawMeteogramBody(data, hours, measurer, ink, picked, title, legend, classic, window, strips, palette, marksOnLine) }
}

private fun DrawScope.drawMeteogramBody(data: MeteogramData, hours: Int, measurer: androidx.compose.ui.text.TextMeasurer, ink: Color, picked: Long?, title: String? = null, legend: Boolean = true, classic: Boolean = false, window: Pair<Long, Long>? = null, strips: Boolean = false, palette: MeteogramColors = MeteogramColors.STANDARD, marksOnLine: Boolean = false) {
    val m = data.meteogram
    val zone = data.zone
    // the classic look's two panels, and the grid, as picked in Settings
    val skyPanel = Color(MeteogramLook.skyPanel ?: MeteogramLook.SKY_DEFAULT); val lowPanel = Color(MeteogramLook.lowPanel ?: MeteogramLook.LOW_DEFAULT)
    val gridColor = MeteogramLook.gridColor?.let { Color(it) }; val gridAlpha = MeteogramLook.gridPercent?.let { it / 100f }
    val faint = (gridColor ?: ink).copy(alpha = gridAlpha ?: 0.16f)
    // over a light background the fills and lines are stronger (a pale tint disappears there), over a dark one softer
    val onLight = ink.luminance() < 0.5f
    val pal = palette.pick(onLight)       // (the classic look keeps its own colors)
    val warmColor = if (classic) Color(0xFF7A3000) else pal.warm; val coldColor = if (classic) Color(0xFF004786) else pal.cold
    val fillAlpha = if (classic) 1f else if (onLight) 0.85f else 0.6f
    val compact = size.height < 120.dp.toPx()
    val muted = ink.copy(alpha = 0.65f)
    // "classic": an amber sky panel over a charcoal temperature panel, with its own colors (a brown warm fill, a blue cold fill, a light blue temperature line)
    val topInk = if (classic) MeteogramLook.inkOn(skyPanel.toArgb()) else ink
    val lowInk = if (classic) MeteogramLook.inkOn(lowPanel.toArgb()) else ink
    val mutedTop = topInk.copy(alpha = 0.7f); val mutedLow = lowInk.copy(alpha = 0.7f)
    val faintTop = if (classic) (gridColor ?: topInk).copy(alpha = gridAlpha ?: 0.18f) else faint; val faintLow = if (classic) (gridColor ?: lowInk).copy(alpha = gridAlpha ?: 0.18f) else faint
    val t0 = window?.first ?: m.start
    val t1 = window?.second ?: min(m.until, m.from + hours * 3600L)
    val span = (t1 - t0).toFloat().coerceAtLeast(1f)
    val offset = zone.rules.getOffset(Instant.ofEpochSecond(t0)).totalSeconds
    val barHours = if (window != null) 1 else meteogramBar(hours)
    // a long graph draws the rain at the data's own resolution (6 hours from the NWS grid, 12 from the bulletins; the bar's height is the rate, its area the amount)
    val native = window == null && barHours > 1
    val bars = if (native) m.nativeBars(t0, t1) else m.bars(t0, t1, barHours, offset)
    fun amount(b: simplemodelview.MeteoRain) = if (native) b.inches * 3600f / (b.end - b.start) else b.inches
    val shown = m.points.filter { it.t in t0..t1 }
    val nowT = System.currentTimeMillis() / 1000
    run {
        val w = size.width
        // a long graph has too little room for "Mon 11/30" on a line: the date goes small under the name (the band is taller then)
        val perDay = w / ((t1 - t0).toFloat().coerceAtLeast(1f) / 86400f)
        val stacked = !compact && (t1 - t0) > 36 * 3600L && perDay >= 30.dp.toPx() && perDay < 58.dp.toPx()
        val axisBand = (if (compact) 18 else if (stacked) 36 else 26).dp.toPx(); val stripsH = if (strips) 50.dp.toPx() else 0f; val avail = size.height - axisBand - stripsH
        // a one-row strip is one panel: the temperature (with its change from a day earlier) is drawn in the same space as the clouds, rain and wind
        val topH = if (compact) avail else avail * 0.585f; val gap = if (compact) 0f else 4.dp.toPx(); val lowH = if (compact) topH else avail - topH - gap; val axisY = if (compact) topH else topH + gap + lowH
        fun x(t: Long) = (t - t0) / span * w
        if (classic) { drawRect(skyPanel, Offset(0f, 0f), Size(w, topH)); drawRect(lowPanel, Offset(0f, topH), Size(w, size.height - topH)) }
        fun label(text: String, at: Offset, color: Color = muted, size: Float = 9f) = drawText(measurer, text, at, TextStyle(fontSize = size.sp, color = color))

        // the day lines and labels
        val widthPerDay = w / (span / 86400f)
        val shortSpan = span <= 36 * 3600f
        var day = (Math.floorDiv(t0 + offset, 86400L) + 1) * 86400L - offset
        while (!shortSpan && day < t1) { if (classic) { drawLine(faintTop, Offset(x(day), 0f), Offset(x(day), topH), 1f); drawLine(faintLow, Offset(x(day), topH), Offset(x(day), axisY), 1f) } else drawLine(faint, Offset(x(day), 0f), Offset(x(day), axisY), 1f); day += 86400L }
        var noon = (Math.floorDiv(t0 + offset, 86400L)) * 86400L - offset + 43200L
        var lastRight = -1f
        while (!shortSpan && noon < t1 + 43200L) {
            if (noon > t0 - 43200L) {
                val text = when { widthPerDay >= 58.dp.toPx() -> clockText(zone, noon, "EEE M/d"); widthPerDay >= 30.dp.toPx() -> clockText(zone, noon, "EEE"); else -> clockText(zone, noon, "E").take(1) }
                val width = measurer.measure(text, TextStyle(fontSize = (if (compact) 9 else 11).sp)).size.width
                // the label is centered on the part of its day the graph shows, and left out when that part is too narrow for it (a squashed first or last day) or it would touch the one before
                val shownFrom = maxOf(noon - 43200L, t0); val shownTo = minOf(noon + 43200L, t1)
                val centerX = x((shownFrom + shownTo) / 2)
                if (x(shownTo) - x(shownFrom) >= width + 2.dp.toPx() && centerX - width / 2f >= lastRight + 2.dp.toPx()) {
                    val cx = centerX.within(width / 2f + 1f, w - width / 2f - 1f)
                    label(text, Offset(cx - width / 2f, axisY + (if (compact) 2 else 4).dp.toPx()), if (classic) lowInk else ink, if (compact) 9f else 11f)
                    lastRight = cx + width / 2f
                    if (stacked) {
                        val date = clockText(zone, noon, "M/d"); val dw = measurer.measure(date, TextStyle(fontSize = 8.sp)).size.width
                        label(date, Offset((centerX.within(dw / 2f + 1f, w - dw / 2f - 1f)) - dw / 2f, axisY + 18.dp.toPx()), (if (classic) lowInk else ink).copy(alpha = 0.7f), 8f)
                    }
                }
            }
            noon += 86400L
        }

        if (shortSpan) {
            // a day or less: the hours, every three, with a line at each
            var t = (Math.floorDiv(t0 + offset, 10800L) + 1) * 10800L - offset
            while (t < t1) {
                if (classic) { drawLine(faintTop, Offset(x(t), 0f), Offset(x(t), topH), 1f); drawLine(faintLow, Offset(x(t), topH), Offset(x(t), axisY), 1f) } else drawLine(faint, Offset(x(t), 0f), Offset(x(t), axisY), 1f)
                val text = clockText(zone, t, "h a").replace(" AM", "a").replace(" PM", "p")
                val width = measurer.measure(text, TextStyle(fontSize = 11.sp)).size.width
                label(text, Offset((x(t) - width / 2f).within(1f, w - width - 1f), axisY + 4.dp.toPx()), if (classic) lowInk else ink, 11f)
                t += 10800L
            }
        }

        // behind a label over the sky, and behind a temperature (light words on the classic look, so a dark edge)
        val skyHalo = if (classic) skyPanel else if (onLight) Color.White else Color(0xFF202428)
        val tempHalo = if (classic) lowPanel else skyHalo
        /** Words with a thin edge of [halo] around the letters: readable over anything, and covering only the letters. */
        fun outlined(text: androidx.compose.ui.text.TextLayoutResult, at: Offset, halo: Color) {
            drawText(text, color = halo, topLeft = at, drawStyle = Stroke(width = 2.5f.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
            // (the fill is asked for by name: a text layout keeps the style it was last drawn with, so it would be drawn as an outline again)
            drawText(text, color = text.layoutInput.style.color, topLeft = at, drawStyle = androidx.compose.ui.graphics.drawscope.Fill)
        }
        // where labels already are, so the next one keeps clear (without boxes behind them, two on one spot are unreadable)
        val taken = ArrayList<Rect>()
        val last = ArrayList<() -> Unit>()          // labels that can be moved, placed after the ones that cannot (the high and low sit on their dots)
        fun rect(text: androidx.compose.ui.text.TextLayoutResult, at: Offset) = Rect(at.x, at.y, at.x + text.size.width, at.y + text.size.height)
        fun free(r: Rect) = taken.none { it.overlaps(r) }
        // ---- top panel: clouds (a gray band), rain bars, wind and gusts
        val layered = m.clouds.size >= 2
        if (layered) {
            // the GFS's three layers, each its own stripe (high above, middle, low below), as thick as the cover: the second pass's more exact reading of the cloud
            val rowH = topH * 0.13f; val top0 = 1.dp.toPx() + (if (title != null) 9.dp.toPx() else 0f)
            val inks = if (classic) listOf(Color(0xFF9AA0AA), Color(0xFF7C828C), Color(0xFF5A5F69)) else if (onLight) listOf(Color(0xFF9FB7D6), Color(0xFF8A94A3), Color(0xFF59606B)) else listOf(Color(0xFFB8CCE8), Color(0xFF9AA3B2), Color(0xFF6C7380))
            for (row in 0..2) {
                val mid = top0 + rowH * (row + 0.5f)
                val pick: (simplemodelview.CloudLayers) -> Float? = when (row) { 0 -> { c -> c.high }; 1 -> { c -> c.mid }; else -> { c -> c.low } }
                val pts = ArrayList<Pair<Float, Float>>()
                var tt = t0
                while (tt <= t1) { m.cloudsAt(tt)?.let(pick)?.let { v -> pts += x(tt) to (v / 100f) * rowH * 0.5f }; tt += 3600L * max(1L, ((t1 - t0) / 3600L) / 60L) }
                if (pts.size >= 2) {
                    val band = Path()
                    pts.forEachIndexed { i, (px, h) -> if (i == 0) band.moveTo(px, mid - h) else band.lineTo(px, mid - h) }
                    pts.asReversed().forEach { (px, h) -> band.lineTo(px, mid + h) }
                    band.close()
                    drawPath(band, inks[row].copy(alpha = 0.8f))
                }
            }
        }
        val skyPts = shown.filter { it.sky != null }
        if (!layered && skyPts.size >= 2) {
            val mid = topH * 0.28f
            val up = Path(); val down = Path()
            skyPts.forEachIndexed { i, p -> val h = (p.sky!! / 100f) * topH * 0.26f; if (i == 0) { up.moveTo(x(p.t), mid - h) } else up.lineTo(x(p.t), mid - h) }
            skyPts.asReversed().forEach { p -> up.lineTo(x(p.t), mid + (p.sky!! / 100f) * topH * 0.26f) }
            up.close()
            drawPath(up, if (classic) Color(0xFF8E8E8E) else if (onLight) Color(0xFF5F6670).copy(alpha = 0.4f) else Color(0xFF8A8F98).copy(alpha = 0.55f))
        }
        val barMax = if (native) max(0.1f, bars.maxOfOrNull { amount(it) } ?: 0f) else max(0.25f, bars.maxOfOrNull { it.inches } ?: 0f)
        for (b in bars) {
            val left = x(max(b.start, t0)); val right = x(min(b.end, t1))
            val h = (amount(b) / barMax) * topH * 0.58f
            drawRect((if (classic) Color(0xFF00539A) else pal.rain).copy(alpha = 0.9f), Offset(left + 0.5f, topH - h), Size(max(1f, right - left - 1f), h))
        }
        val windMax = max(20f, (shown.mapNotNull { it.gustMph ?: it.windMph }.maxOrNull() ?: 20f).let { (kotlin.math.ceil(it / 10f) * 10f) })
        fun yw(v: Float) = topH - (v / windMax) * (topH - 6.dp.toPx())
        fun line(values: List<Pair<Long, Float>>, color: Color, dashed: Boolean, panelY: (Float) -> Float) {
            // rounded: each point is a control point between the midpoints of its two sides, so the line bends smoothly instead of kinking at every hour
            val path = Path(); var started = false
            val pts = values.map { (t, v) -> Offset(x(t), panelY(v)) }
            if (pts.isNotEmpty()) {
                started = true
                path.moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size - 1) path.quadraticTo(pts[i].x, pts[i].y, (pts[i].x + pts[i + 1].x) / 2f, (pts[i].y + pts[i + 1].y) / 2f)
                if (pts.size > 1) path.lineTo(pts.last().x, pts.last().y)
            }
            if (started) drawPath(path, color, style = Stroke(width = 2.2f.dp.toPx() / 2f, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) else null))
        }
        val windInk = if (classic) Color(0xFF1A781F) else pal.wind
        line(shown.mapNotNull { p -> p.windMph?.let { p.t to it } }, windInk, false, ::yw)
        line(shown.mapNotNull { p -> p.gustMph?.let { p.t to it } }, windInk.copy(alpha = 0.8f), true, ::yw)
        for (v in listOf(windMax / 2f, windMax)) { drawLine(faintTop, Offset(0f, yw(v)), Offset(w, yw(v)), 1f); if (!compact && topH >= 45.dp.toPx()) label("${v.roundToInt()}", Offset(w - 18.dp.toPx(), yw(v) + 1f), mutedTop) }
        if (legend) label("rain bars: ${"%.2f".format(barMax)} in per ${if (barHours == 1 || native) "hour" else "$barHours h"} at full height", Offset(w - 170.dp.toPx(), 2.dp.toPx()), if (classic) Color(0xFF00396B) else pal.rain)
        // a one-row strip has no axis for the rain and the wind: the wettest bar and the strongest gust are tagged with their values, outlined like the temperature's
        if (compact) {
            // above or below its point (as asked), else the other side, else beside it: the first place clear of the other labels
            fun tag(text: String, cx: Float, cy: Float, above: Boolean, color: Color) {
                val tl = measurer.measure(text, TextStyle(fontSize = 9.sp, color = color))
                val pad = 2.dp.toPx(); val wide = tl.size.width.toFloat(); val tall = tl.size.height.toFloat()
                last += {
                    fun at(x0: Float, y0: Float) = Offset(x0.within(1f, w - wide - 1f), y0.within(0f, topH - tall))
                    val over = cy - tall - pad; val under = cy + pad; val centered = cx - wide / 2f; val right = cx + 4 * pad; val left = cx - wide - 4 * pad
                    val first = if (above) over else under; val other = if (above) under else over
                    val places = listOf(at(centered, first), at(centered, other), at(right, first), at(left, first), at(right, other), at(left, other))
                    val spot = places.firstOrNull { free(rect(tl, it)) } ?: places[0]
                    taken += rect(tl, spot)
                    outlined(tl, spot, skyHalo)
                }
            }
            bars.maxByOrNull { it.inches }?.takeIf { it.inches >= 0.05f }?.let { b ->
                val top = topH - (amount(b) / barMax) * topH * 0.58f
                tag("%.2f in".format(b.inches), (x(max(b.start, t0)) + x(min(b.end, t1))) / 2f, top, true, if (classic) Color(0xFF00396B) else pal.rain)
            }
            shown.filter { (it.gustMph ?: it.windMph) != null }.maxByOrNull { it.gustMph ?: it.windMph!! }?.let { pk ->
                val v = pk.gustMph ?: pk.windMph!!
                if (v >= 15f) tag("${v.roundToInt()} mph", x(pk.t), yw(v), false, if (classic) Color(0xFF1A781F) else pal.wind)
            }
        }
        // the temperature again over the top panel, on a scale of its own: only the pattern, to read against the rain, cloud and wind
        if (!compact) shown.filter { it.tempF != null }.let { tp ->
            if (tp.size >= 2) {
                val tlo = tp.minOf { it.tempF!! }; val thi = max(tlo + 10f, tp.maxOf { it.tempF!! })
                line(tp.map { it.t to it.tempF!! }, if (classic) Color(0xFF7A3000).copy(alpha = 0.9f) else pal.temp, false) { v -> topH - 4.dp.toPx() - (v - tlo) / (thi - tlo) * (topH - 12.dp.toPx()) }
            }
        }
        var titleEnd = Offset.Zero          // the corner the title reaches: the high's own label stays clear of it
        title?.let { t ->
            // the title outlined in the background's color, so it reads over the lines and the clouds still show around it
            val layout = measurer.measure(t, TextStyle(fontSize = 9.sp, color = if (classic) topInk else ink))
            outlined(layout, Offset(3.dp.toPx(), 2.dp.toPx()), skyHalo)
            titleEnd = Offset(3.dp.toPx() + layout.size.width, 2.dp.toPx() + layout.size.height)
            taken += rect(layout, Offset(3.dp.toPx(), 2.dp.toPx()))
        } ?: label("clouds", Offset(3.dp.toPx(), 2.dp.toPx()), mutedTop)
        if (legend) label("wind / gusts (mph)", Offset(w - 170.dp.toPx(), 13.dp.toPx()), if (classic) Color(0xFF0F4F13) else pal.wind)

        // ---- bottom panel: temperature and dewpoint, the change from a day earlier as a fill between the line and that day's value
        val top2 = if (compact) 0f else topH + gap
        val temps = shown.mapNotNull { it.tempF }; val bases = shown.mapNotNull { p -> m.tempDayBefore(p.t) }; val dews = shown.mapNotNull { it.dewF }
        val marked = if (shown.isEmpty()) emptyList() else m.extremes.filter { it.valid in shown.first().t..shown.last().t + 86400L }.map { it.value.toFloat() }          // (the bulletin's own highs and lows are marked too: the scale holds them)
        val all = temps + bases + marked + (if (compact) emptyList() else dews)          // (a one-row strip has no dewpoint: its scale is the temperature's)
        if (all.isNotEmpty()) {
            val lo = (kotlin.math.floor((all.min() - 2f) / 10f) * 10f); val hi = max(lo + 20f, kotlin.math.ceil((all.max() + 2f) / 10f) * 10f)
            fun yt(v: Float) = top2 + lowH - 3.dp.toPx() - (v - lo) / (hi - lo) * (lowH - 12.dp.toPx())
            var lv = lo
            val labelStep = if (lowH < 70.dp.toPx()) 20f else 10f
            while (!compact && lv <= hi) { drawLine(faintLow, Offset(0f, yt(lv)), Offset(w, yt(lv)), 1f); if (lowH >= 45.dp.toPx() && (lv - lo) % labelStep == 0f) label("${lv.roundToInt()}", Offset(w - 20.dp.toPx(), yt(lv) - 12.dp.toPx()), mutedLow); lv += 10f }
            if (32f in lo..hi) drawLine(if (classic) Color(0xFF8888FF) else pal.freeze, Offset(0f, yt(32f)), Offset(w, yt(32f)), 1.5f.dp.toPx() / 1.5f)
            val warm = withBulletinExtremes(shown.filter { it.tempF != null }, m.extremes, data.zone)
            for (i in 0 until warm.size - 1) {
                val a = warm[i]; val b = warm[i + 1]
                val ba = m.tempDayBefore(a.t) ?: continue; val bb = m.tempDayBefore(b.t) ?: continue
                val up = (a.tempF!! - ba + b.tempF!! - bb) >= 0f
                val q = Path().apply { moveTo(x(a.t), yt(a.tempF)); lineTo(x(b.t), yt(b.tempF)); lineTo(x(b.t), yt(bb)); lineTo(x(a.t), yt(ba)); close() }
                drawPath(q, (if (up) warmColor else coldColor).copy(alpha = fillAlpha))
            }
            if (!compact) line(shown.mapNotNull { p -> p.dewF?.let { p.t to it } }, if (classic) Color(0xFF8888FF) else pal.dew, true, ::yt)
            line(warm.map { it.t to it.tempF!! }, if (classic) Color(0xFFA5C8FF) else ink, false, ::yt)
            if (!compact) label("temperature", Offset(3.dp.toPx(), top2 + 2.dp.toPx()), mutedLow)
            // a one-row strip has no band of daily highs and lows over it: each day's high and low are marked on the curve itself (a dot and the value, warm over a high,
            // cool under a low), so you can see when in the day they come; a label that would cover another is left out (the dot stays)
            if ((compact || marksOnLine) && warm.size >= 2) {
                val onLight = (if (classic) lowInk else ink).luminance() < 0.5f
                val hiInk = if (onLight) Color(0xFFD84315) else Color(0xFFFF9E64); val loInk = if (onLight) Color(0xFF1565C0) else Color(0xFF8AB4FF)
                val labels = ArrayList<Rect>()
                for ((markT, markF, above) in dailyExtremes(warm, data.zone, t0, t1, data.meteogram.extremes)) {
                    val cx = x(markT); val cy = yt(markF)          // (the curve passes through it: see withBulletinExtremes)
                    drawCircle(if (classic) lowPanel else Color.Black.copy(alpha = 0.6f), 3.5f.dp.toPx(), Offset(cx, cy))
                    drawCircle(Color.White, 2.dp.toPx(), Offset(cx, cy))
                    val tl = measurer.measure("${markF.roundToInt()}°", TextStyle(fontSize = 9.sp, color = if (above) hiInk else loInk, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                    val tx = (cx - tl.size.width / 2f).within(1f, w - tl.size.width - 1f)
                    var ty = (if (above) cy - tl.size.height - 3.dp.toPx() else cy + 3.dp.toPx()).within(0f, size.height - axisBand - tl.size.height)
                    if (tx < titleEnd.x && ty < titleEnd.y) ty = (cy + 3.dp.toPx()).coerceAtLeast(titleEnd.y).coerceAtMost(size.height - axisBand - tl.size.height)      // (under the dot, not over the title)
                    val box = rect(tl, Offset(tx, ty))
                    taken += Rect(Offset(cx, cy), 3.5f.dp.toPx())
                    if (labels.any { it.overlaps(box) }) continue
                    outlined(tl, Offset(tx, ty), tempHalo)
                    labels += box; taken += box
                }
            }
            // the temperature's range at any size: the highest, the middle and the lowest value on the curve, on small pills at the right edge (a short strip has no axis numbers of its own)
            if (temps.isNotEmpty() && (compact || lowH < 45.dp.toPx())) {
                val tHi = temps.max(); val tLo = temps.min()
                val spread = tHi - tLo
                val rows = if (spread >= 6f) listOf(tHi, (tHi + tLo) / 2f, tLo) else listOf((tHi + tLo) / 2f)       // (a flat stretch: one number)
                var lastY = -1000f
                val usedY = ArrayList<Pair<Float, Float>>()
                for (v in rows) {
                    val text = "${v.roundToInt()}°"
                    val layout = measurer.measure(text, TextStyle(fontSize = 9.sp, color = if (classic) lowInk else ink))
                    val py = (yt(v) - layout.size.height / 2f).within(0f, size.height - layout.size.height - axisBand)
                    if (py - lastY < layout.size.height + 1f) continue          // (never two on top of each other)
                    lastY = py
                    usedY += py to layout.size.height.toFloat()
                    val pad = 2.dp.toPx()
                    val px = w - layout.size.width - 2 * pad - 2.dp.toPx()
                    val spot = Offset(px + pad, py)
                    if (!free(rect(layout, spot))) continue          // (the high or low is right there already)
                    taken += rect(layout, spot)
                    outlined(layout, spot, tempHalo)
                }
                // the scale's own ends (the strip's bottom and top are not always the coolest and warmest values: the scale is rounded out to tens): where the curve stops short of the edge, the edge is marked
                if (compact) for ((v, data) in listOf(hi to tHi, lo to tLo)) {
                    if (kotlin.math.abs(v - data) < 4f) continue
                    val layout = measurer.measure("${v.roundToInt()}\u00B0", TextStyle(fontSize = 8.sp, color = (if (classic) lowInk else ink).copy(alpha = 0.7f)))
                    val py = (yt(v) - layout.size.height / 2f).within(0f, size.height - layout.size.height - axisBand)
                    if (usedY.any { (y0, h0) -> kotlin.math.abs(y0 - py) < h0 + 1f }) continue
                    val pad = 2.dp.toPx(); val px = w - layout.size.width - 2 * pad - 2.dp.toPx()
                    if (!free(rect(layout, Offset(px + pad, py)))) continue
                    taken += rect(layout, Offset(px + pad, py))
                    drawLine((if (classic) lowInk else ink).copy(alpha = 0.3f), Offset(0f, yt(v)), Offset(px, yt(v)), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
                    outlined(layout, Offset(px + pad, py), tempHalo)
                }
            }
        }
        for (place in last) place()
        drawLine(faint, Offset(0f, topH), Offset(w, topH), 1f); drawLine(faint, Offset(0f, axisY), Offset(w, axisY), 1f)
        if (nowT in t0..t1) drawLine(Color(0xFFE53935), Offset(x(nowT), 0f), Offset(x(nowT), axisY), 2.dp.toPx())

        if (strips) {
            // the timing strips, one cell an hour: thunder chance, gusts (or the wind where no gust is given), rain (the shade is the chance, a red edge marks 0.1 inch or more in the hour)
            val rowH = 13.dp.toPx(); val gapY = 3.dp.toPx(); val top0 = axisY + axisBand + 2.dp.toPx()
            val names = listOf("Thunder", "Gusts", "Rain")
            val stripInk = if (classic) lowInk else ink
            val barsByHour = bars.associateBy { it.start }
            names.forEachIndexed { r, name ->
                val y = top0 + r * (rowH + gapY)
                drawRect(stripInk.copy(alpha = 0.14f), Offset(0f, y), Size(w, rowH))
                for (p in shown) {
                    val left = x(p.t); val right = x(min(p.t + 3600L, t1))
                    if (right <= left) continue
                    val color = when (r) {
                        0 -> p.thunder?.let { thunderShade(it) }
                        1 -> (p.gustMph ?: p.windMph)?.let { gustShade(it) }
                        else -> p.pop?.let { pal.rain.copy(alpha = (it / 100f).coerceIn(0f, 1f) * 0.9f) }
                    } ?: continue
                    drawRect(color, Offset(left, y), Size(max(1f, right - left - 0.5f), rowH))
                    if (r == 2 && (barsByHour[p.t]?.inches ?: 0f) >= 0.1f) drawRect(Color(0xFFD32F2F), Offset(left, y + rowH - 2.dp.toPx()), Size(max(1f, right - left - 0.5f), 2.dp.toPx()))
                }
                label(name, Offset(3.dp.toPx(), y + 1.dp.toPx()), stripInk.copy(alpha = 0.85f))
            }
        }

        picked?.takeIf { it in t0..t1 }?.let { t ->
            drawLine(ink, Offset(x(t), 0f), Offset(x(t), if (strips) size.height else axisY), 1.5f)
            val p = shown.minByOrNull { kotlin.math.abs(it.t - t) }
            val rain = bars.firstOrNull { t >= it.start && t < it.end }?.inches
            val text = listOfNotNull(
                clockText(zone, t, "EEE h a").lowercase(Locale.US).replaceFirstChar { it.uppercase() },
                p?.tempF?.let { "${it.roundToInt()}°" }?.let { "T $it" }, p?.dewF?.let { "Td ${it.roundToInt()}°" },
                p?.windMph?.let { "wind ${it.roundToInt()}" + (p.gustMph?.let { g -> " g${g.roundToInt()}" } ?: "") + " mph" }, p?.sky?.let { "cloud ${it.roundToInt()}%" },
                rain?.let { "rain %.2f in".format(it) }, p?.thunder?.takeIf { it >= 5f }?.let { "thunder ${it.roundToInt()}%" },
            ).joinToString("  ")
            val layout = measurer.measure(text, TextStyle(fontSize = 11.sp, color = ink))
            val bx = (x(t) - layout.size.width / 2f).within(2f, w - layout.size.width - 2f)
            drawRect(Color.Black.copy(alpha = 0.0f), Offset(bx, 0f), Size(0f, 0f))
            drawRect(Color(0xE6FFFFFF).copy(alpha = if (ink.red > 0.5f) 0.15f else 0.85f), Offset(bx - 3f, topH - layout.size.height - 18.dp.toPx() - 3f), Size(layout.size.width + 6f, layout.size.height + 6f))
            drawText(layout, topLeft = Offset(bx, topH - layout.size.height - 18.dp.toPx()))
        }
    }
}

/** The card: a line in words (the highs and lows of the next day and the rain through the graph), the graph, and the length choice. Starts open. */
@Composable
internal fun MeteogramCard(data: MeteogramData?, note: String?, busy: Boolean, placeName: String?, hours: Int, onHours: (Int) -> Unit, classic: Boolean, onClassic: (Boolean) -> Unit, day: Int, onMore: () -> Unit) {
    val palette = MeteogramLook.palette
    val nowSec = System.currentTimeMillis() / 1000
    ExpandCard(
        "meteogram", "📈", "Forecast graph for ${placeName ?: "your place"}", startOpen = true,
        summary = {
            if (data == null) Text(note ?: if (busy) "Reading the forecast…" else "No forecast graph could be read.", fontSize = 14.sp)
            else {
                val m = data.meteogram
                val win = meteogramWindow(m, day, hours, nowSec)
                val start = win?.first ?: m.from
                val end = win?.second ?: min(m.until, m.from + (if (hours == 0) 72 else hours) * 3600L)
                val (hi, lo, rain) = m.summary(start, min(end, start + 86400L))
                val total = m.summary(start, end).third
                Text(
                    listOfNotNull(hi?.let { (if (win != null) "high $it°" else "next 24 h: high $it°") }, lo?.let { "low $it°" }).joinToString(", ").ifEmpty { "Forecast" } +
                        if (total >= 0.05f) (if (win != null) " · rain about %.2f in".format(total) else " · rain about %.2f in by the end of the graph".format(total)) else " · little or no rain",
                    fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                )
            }
        },
    ) {
        if (data == null) return@ExpandCard
        val available = ((data.meteogram.until - data.meteogram.from) / 3600L).toInt()
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((h, name) in listOf(0 to "Day") + METEOGRAM_LENGTHS) if (h == 0 || h <= available + 24 || h == METEOGRAM_LENGTHS.first().first) {
                FilterChip(selected = hours == h, onClick = { onHours(h) }, label = { Text(name, fontSize = 12.sp) })
            }
            FilterChip(selected = classic, onClick = { onClassic(!classic) }, label = { Text("Classic colors", fontSize = 12.sp) })
        }
        val window = meteogramWindow(data.meteogram, day, hours, nowSec)
        MeteogramGraph(data, hours, classic = classic, window = window, strips = window != null && day <= 3, palette = palette)       // (the hourly strips need the hourly grid: days 4 and later are the bulletins' 12-hourly columns)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val ink = palette.pick(MaterialTheme.colorScheme.onSurface.luminance() < 0.5f)
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    fun word(text: String, c: Color) { pushStyle(androidx.compose.ui.text.SpanStyle(color = if (classic) Color.Unspecified else c.copy(alpha = 1f), fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)); append(text); pop() }
                    word("bars", ink.rain); append(" rain · gray cloud · "); word("wind", ink.wind); append(", dashed gusts · "); word("line", ink.temp); append(" the temperature again (its own scale)")
                },
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        run {
            val ink = palette.pick(MaterialTheme.colorScheme.onSurface.luminance() < 0.5f)
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    fun word(text: String, c: Color) { pushStyle(androidx.compose.ui.text.SpanStyle(color = if (classic) Color.Unspecified else c, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)); append(text); pop() }
                    append("Temperature: "); word("warmer", ink.warm); append(" than the same hour a day before, "); word("cooler", ink.cold); append("; the dashed "); word("dewpoint", ink.dew); append(" line, the "); word("freezing", ink.freeze); append(" line.")
                },
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text("Source: ${data.source}. Tap the graph to read a time. Cloud is the total cover at first (the National Blend has no layers); once the GFS answers it becomes three stripes: high, middle and low cloud.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onMore, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("The full table (Extended)") }
    }
}

/** [coerceIn] for a position: a label wider than the graph has no room to slide in (the range is empty), so it sits at the low end instead of crashing. */
private fun Float.within(low: Float, high: Float): Float = coerceIn(low, maxOf(low, high))
