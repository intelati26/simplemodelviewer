package io.github.intelati26.simplemodelview

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import simplemodelview.AlertKind
import simplemodelview.AlertShape
import kotlinx.coroutines.flow.drop
import simplemodelview.AlertTypes
import simplemodelview.AlertsRepository
import simplemodelview.Danger
import simplemodelview.CpcHazards
import simplemodelview.Cycle
import simplemodelview.FireOutlook
import simplemodelview.formatUtc
import simplemodelview.DangerAlert
import simplemodelview.Grid
import simplemodelview.Kind
import simplemodelview.OutlookChoice
import simplemodelview.OutlookData
import simplemodelview.OutlookRepository
import simplemodelview.OutlookType
import simplemodelview.Product
import simplemodelview.Sector
import simplemodelview.outlookAt
import simplemodelview.regionFor
import simplemodelview.SpcPostFile
import simplemodelview.SpcPostMl
import simplemodelview.Stop
import simplemodelview.Style
import simplemodelview.View
import simplemodelview.AlertGroups
import simplemodelview.TodayText
import simplemodelview.convectiveDayStart
import simplemodelview.formatClock
import androidx.core.content.edit

/** One line of the overview's summary: the words, and how dangerous they are (0 plain, 1 notable, 2 dangerous, 3 emergency) for the color. */
data class OverviewLine(val text: String, val tier: Int = 0)

/** A list of alerts under a title; [more] are left out of the list (it shows the first ones). */
private const val STATEMENT_COLOR = 0xC8A000

data class OverviewGroup(val title: String, val alerts: List<DangerAlert>, val more: Int = 0)

/**
 * What the overview page shows for one tab: [tab] 0 is now (the active tornado, severe thunderstorm and flash flood warnings and watches, with emergency and threat flags), 1 to 3 are
 * Today, Tomorrow and Day 3 (SPC's outlook with its highest chances, the WPC's excessive rainfall outlook, and the NWS's forecast wind, winter and fire weather products with their gusts).
 */
data class OverviewState(
    val tab: Int = 0,
    val busy: Boolean = true,
    val note: String? = null,
    val map: Bitmap? = null,
    val lines: List<OverviewLine> = emptyList(),
    val groups: List<OverviewGroup> = emptyList(),
    val legend: List<Pair<String, Int>> = emptyList(),      // what the map's colors are (name, 0xRRGGBB): only what is drawn
    val detailed: Boolean = true,                  // false when the NWS alerts API could not be read: the counts come from the map service, with no emergency or threat flags
    val readAt: Long? = null,
    val sector: Sector = Sector.all[0],
    val areas: List<simplemodelview.OutlookShape> = emptyList(),    // the outlook risk areas on the map: a tap on one (or its name in the key) opens the region that fits it
    val hazardAreas: List<String> = emptyList(),   // the regions (sector names) that have a hazard area in them: the area chooser offers CONUS and these
    val checking: Boolean = false,                 // looking for the REFS run that has the time of the tab
    val items: List<simplemodelview.AlertGroups.Item> = emptyList(),   // the Alerts tab's list, grouped on the screen
    // ---- a day tab ----
    val mode: MapMode = MapMode.Both,              // Days 1 to 5: convective and rain together, or either alone
    val kind: OutlookType? = null,                 // the one outlook on the map; null: everything together
    val outlooks: Map<OutlookType, OutlookData> = emptyMap(),      // the day's outlooks that could be read
    val allMap: Bitmap? = null,                    // the picture and key of everything together (drawn when the All chip is first picked, not when the day is read: it is the slowest picture)
    val allDraw: AllDraw? = null,                  // what it is drawn from
    val allLegend: List<Pair<String, Int>> = emptyList(),
    val allAreas: List<simplemodelview.OutlookShape> = emptyList(),
    val times: String? = null,                     // when the outlook shown was issued, and what it is valid for
    val places: List<Pair<String, String>> = emptyList(),          // your places and the risk each is in
    val crosshair: Pair<Float, Float>? = null,
    val tapped: String? = null,
    val urgent: List<DangerAlert> = emptyList(),    // Day 1: emergency and tagged warnings in force, above everything else
    val discussions: List<DangerAlert> = emptyList(),               // Day 1: the mesoscale and precipitation discussions in force
    val text: simplemodelview.SpcDiscussion? = null,                // SPC's words for the day
    val textNote: String? = null,
    // ---- Days 4-8 ----
    val severe: Map<Int, OutlookData?> = emptyMap(),   // SPC's severe chance of each day; null: not read
    val rainDays: Map<Int, OutlookData?> = emptyMap(), // WPC's excessive rain, Days 4 and 5
    val day: Int = 4,                                  // the day on the large map
    val shading: Shading = Shading.Wind,              // what the day maps are shaded with under the outlines
    val under: GustField? = null,                      // that shading for the day shown (null: none, or it could not be read)
    val fireDays: Map<Int, OutlookData?> = emptyMap(), // SPC's fire weather outlook of each day 4 to 8; null: not read, or not issued yet
    val fireAlerts: List<AlertShape> = emptyList(),    // Days 1 to 3: the Red Flag Warnings and Fire Weather Watches of the day, outlined on the Fire map
    val week2: Map<CpcView, OutlookData?> = emptyMap(), // Days 8-14: CPC's outlooks of each view; null: not read
    val cpcView: CpcView = CpcView.Temperature,         // the one on the map
    val hazards37: List<CpcHazards.Hazard>? = null,     // Days 4-8: CPC's hazards outlook of days 3 to 7; null: not read
)

/** What the everything-together map of a day is drawn from. */
class AllDraw(val outlooks: List<OutlookData>, val alerts: List<AlertShape>, val under: GustField?, val rain: OutlookData?)

/** What the map of a day shows (CPC hazards: Days 4 to 8 only, the hazards of days 3 to 7 that cover the day): SPC's convective outlook with WPC's excessive rain over it (dotted blue), or either one alone (rain to Day 5), or on Days 1 to 3 WPC's winter storm severity alone, or SPC's fire weather outlook (Days 1 to 8). */
enum class MapMode(val label: String) { Both("All"), Convective("Convective"), Rain("Rainfall"), Winter("Winter"), Fire("Fire"), Hazards("CPC hazards") }

internal val OVERVIEW_TABS = listOf("Alerts", "Today", "Tomorrow", "Day 3", "Days 4-8", "Days 8-14")

private const val EXTENDED = 4
private const val WEEK2 = 5      // CPC's 8-14 day products: seven-day odds and hazards, not a day by day forecast

/** What the Days 8-14 tab shows: CPC's temperature odds, precipitation odds, or its hazards outlook. */
enum class CpcView(val label: String) { Temperature("Temperature"), Precipitation("Precipitation"), Hazards("Hazards") }

/**
 * What a day map is shaded with under the outlook outlines, one choice per hazard; the source follows the day. Wind: REFS's storm gusts on Days 1 to 3, else NBM's chance
 * of a 34 kt gust. Rain: NBM's chance of 1 in. Severe and thunder: SPC's GEFS chances. The line under the map names the source.
 */
enum class Shading(val label: String) { Wind("Wind"), Rain("Rain, 1 in"), Severe("Severe"), SevereSig("Significant severe"), Thunder("Thunder"), None("None") }

/** The shading under a day map: a product on the REFS grid, its values, the style it is drawn in, its key and the line that says what it is. */
class GustField(val product: Product, val values: FloatArray, val style: Style = GustUnderlay.styleOf(product), val legend: List<Pair<String, Int>> = GustUnderlay.legend,
    val line: String = "Under the outlines: the model's highest storm gusts of the day (SPC REFS ensemble maximum, shaded from about 40 mph).",
    /** A level of the shading drawn as a line too (the GEFS severe chance's 2%), or null. */ val outline: OutlookData? = null)

/**
 * The National Blend's chance of 1 in or more of rain in a day's 24 hours, or of a 34 kt gust in them, for the shading of the day maps: the newest run that has the 24 hours
 * ending at the end of the convective day (12Z), put onto the REFS grid the outlooks are drawn on.
 */
internal object NbmUnderlay {
    private val rainStops = listOf(10 to 0xB3E5FC, 30 to 0x4FC3F7, 50 to 0x0288D1, 70 to 0x01579B)
    private val windStops = listOf(10 to 0xE1BEE7, 30 to 0xBA68C8, 50 to 0x8E24AA, 70 to 0x4A148C)

    suspend fun at(shading: Shading, dayEnd: Long, now: Long): GustField? {
        val (field, name, stops) = when (shading) {
            Shading.Rain -> Triple("probqpf24gt100", "1 in of rain", rainStops)
            Shading.Wind -> Triple("probwgust24maxgt34", "a 34 kt gust", windStops)
            else -> return null
        }
        val repo = AppContainer.nbm
        val cycles = try { repo.listCycles(now) } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        // the 24-hour chances are in the 00Z and 12Z runs only (checked on the bucket 2026-12-10): the newest of those whose 24 hours end at the day's end
        for (c in cycles.filter { it.hour % 12 == 0 }.take(4)) {
            val frames = try { repo.listFrames(field, c) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            // the rain chance has 24 hours ending at 12Z; the gust chance's 24 hours end at 06Z (checked on the bucket 2026-12-10): the nearest, up to 6 hours off
            val file = frames.minByOrNull { Math.abs(it.valid - dayEnd) }?.takeIf { Math.abs(it.valid - dayEnd) <= 6 * 3600L } ?: continue
            val loaded = try { repo.loadFrame(file) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val values = withContext(Dispatchers.Default) { AppContainer.core.reproject(loaded.values, loaded.grid, Grid.REFS) }
            val style = Style(Kind.Banded, stops.map { (p, rgb) -> Stop(p.toDouble(), rgb) }, hideBelow = 10.0, units = "%", digits = 0, opacity = 0.6)
            val legend = stops.mapIndexed { i, (p, rgb) -> (if (i == 0) "Chance of $name " else "") + (stops.getOrNull(i + 1)?.let { "$p-${it.first}%" } ?: "$p%+") to rgb }
            return GustField(Product("nbm_$field", name, "", style, false, null, Grid.REFS), values, style, legend,
                "Under the outlines: the National Blend's chance of $name in the 24 hours to %02dZ %s (its %02dZ run), shaded from 10%%.".format((file.valid % 86400 / 3600).toInt(),
                    java.time.Instant.ofEpochSecond(file.valid).atZone(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("EEE d")), c.hour))
        }
        return null
    }
}

/**
 * SPC's machine-learning chance of severe weather from GEFS ([SpcPostMl], on NOMADS) for the shading of the Days 4 to 8 maps: the newest run that has the 24 hours of the day
 * (12Z to 12Z), put onto the REFS grid the outlooks are drawn on. Experimental guidance: the legend says where it comes from.
 */
internal object MlUnderlay {
    suspend fun at(shading: Shading, dayEnd: Long, now: Long): GustField? {
        val product = when (shading) { Shading.SevereSig -> "severe_sig"; Shading.Thunder -> SpcPostMl.THUNDER; else -> "severe_std" }
        val name = when (shading) { Shading.SevereSig -> "significant severe weather"; Shading.Thunder -> "a thunderstorm"; else -> "severe weather" }
        val http = AppContainer.http
        val files = ArrayList<SpcPostFile>()
        for (back in 0..1) {
            val date = java.time.Instant.ofEpochSecond(now - back * 86400L).atZone(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"))
            val listing = try { http.get(SpcPostMl.directory(date, product)) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            if (listing.status == 200) files += SpcPostMl.parse(listing.body.decodeToString(), date, product)
        }
        val file = SpcPostMl.pick(files, dayEnd) ?: return null
        val got = try { http.get(file.url) } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        if (got.status != 200 || got.body.isEmpty()) return null
        val field = try { withContext(Dispatchers.Default) { AppContainer.core.decodeGrib(got.body) } } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        val values = withContext(Dispatchers.Default) { AppContainer.core.reproject(field.values, field.grid, Grid.REFS) }
        val stops = SpcPostMl.scaleOf(product)
        // the 2% line, the one worth seeing on a quiet day: traced on the file's own coarse grid
        val two = if (shading == Shading.Thunder) null else withContext(Dispatchers.Default) {
            val polygons = SpcPostMl.regionsAt(field.values, field.grid.columns, field.grid.rows, 2f) { x, y -> AppContainer.core.gridToLatLon(field.grid, x, y) }
            if (polygons.isEmpty()) null else OutlookData(listOf(simplemodelview.OutlookShape("2%", 2, SpcPostMl.lineColor(2, product), polygons)), file.run, file.end - 86400L, file.end)
        }
        val style = Style(Kind.Banded, stops.map { (p, rgb) -> Stop(p.toDouble(), rgb) }, hideBelow = stops.first().first.toDouble(), units = "%", digits = 0, opacity = 0.6)
        val label = if (shading == Shading.Thunder) "Chance of a thunderstorm " else "ML chance of $name "
        val legend = stops.mapIndexed { i, (p, rgb) -> (if (i == 0) label else "") + (stops.getOrNull(i + 1)?.let { "$p-${it.first}%" } ?: "$p%+") to rgb }
        val experimental = if (shading == Shading.Thunder) "SPC's chance of $name (GEFS)" else "SPC's experimental machine-learning chance of $name (GEFS)"
        return GustField(Product("spc_post_$product", name, "", style, false, null, Grid.REFS), values, style, legend,
            "Under the outlines: $experimental in the 24 hours to %02dZ %s (its %02dZ run), shaded from ${stops.first().first}%%${if (values.none { it >= stops.first().first.toFloat() }) ": nowhere reaches ${stops.first().first}%% that day" else ""}${if (two != null) "; the dashed line is 2%%" else ""}.".format((file.end % 86400 / 3600).toInt(),
                java.time.Instant.ofEpochSecond(file.end).atZone(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("EEE d")), (file.run % 86400 / 3600).toInt()), outline = two)
    }
}

/**
 * The model's gusts under SPC's outlook: SPC REFS's 24-hour maximum 10-m wind where there is radar echo (the ensemble maximum: storm winds, what SPC's wind outlook is about), one
 * small chunk for the 24 hours ending at the end of the day. Null when no recent run reaches that day (the model runs about 2.5 days ahead).
 */
internal object GustUnderlay {
    const val PRODUCT = "s10m_24h_max_overlap12h_max"

    suspend fun at(dayEnd: Long, now: Long): GustField? {
        val repo = AppContainer.repo
        val cycles = try { repo.findCycles(now, 4) } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        for (c in cycles.take(3)) {
            val store = try { repo.open(c) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val product = store.products.firstOrNull { it.id == PRODUCT } ?: continue
            val times = try { repo.validTimes(store, product) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val i = times.indices.minByOrNull { Math.abs(times[it] - dayEnd) } ?: continue
            if (Math.abs(times[i] - dayEnd) > 3 * 3600L) continue
            val frame = try { repo.readFrameTimed(store, product, i, 0) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            if (frame.fileTime == null) continue
            return GustField(product, frame.values)
        }
        return null
    }

    /** The gust scale of the underlay in mph (from, color): the same thresholds as the NWS wind products. */
    val scale = listOf(40 to 0xFFE066, 50 to 0xFFA500, 58 to 0xFF3B30, 70 to 0xD500F9)
    val legend: List<Pair<String, Int>> = listOf("Model gusts 40-50 mph" to 0xFFE066, "50-58 mph" to 0xFFA500, "58-70 mph" to 0xFF3B30, "70+ mph" to 0xD500F9)

    /** The style the underlay is drawn in: the scale above in the product's own units, nothing under 40 mph, a little see-through. */
    fun styleOf(product: Product): Style {
        val perMph = when (product.style.units.lowercase()) { "kt", "kts", "knots" -> 1 / 1.15078; "m/s" -> 1 / 2.23694; else -> 1.0 }        // product units per mph
        return product.style.copy(kind = Kind.Banded, stops = scale.map { (mph, rgb) -> Stop(mph * perMph, rgb) }, hideBelow = 40 * perMph, opacity = 0.6)
    }
}

/**
 * The shading under the Fire map: SPC REFS's chance of a dry, windy afternoon at 21Z (peak heating) of the day, relative humidity under 20% with a 10-m wind over 20 mph (the
 * same kind of pairing the Red Flag criteria and SPC's critical areas rest on, though it knows nothing of fuels). One frame; null when no recent run reaches that hour (REFS runs
 * out to 60 hours, so Day 3 is usually out of reach).
 */
internal object FireUnderlay {
    const val PRODUCT = "rh2m_s10m_prob_t<020_t>020"
    private val scale = listOf(10 to 0xFFE0B2, 30 to 0xFFB74D, 50 to 0xF57C00, 70 to 0xBF360C)

    suspend fun at(day: Int, now: Long): GustField? {
        val repo = AppContainer.repo
        val target = convectiveDayStart(now) + (day - 1) * 86400L + 9 * 3600L
        val cycles = try { repo.findCycles(now, 4) } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        for (c in cycles.take(3)) {
            val store = try { repo.open(c) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val product = store.products.firstOrNull { it.id == PRODUCT } ?: continue
            val times = try { repo.validTimes(store, product) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val i = times.indices.minByOrNull { Math.abs(times[it] - target) } ?: continue
            if (Math.abs(times[i] - target) > 3600L) continue
            val frame = try { repo.readFrameTimed(store, product, i, 0) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            if (frame.fileTime == null) continue
            val style = product.style.copy(kind = Kind.Banded, stops = scale.map { (pct, rgb) -> Stop(pct.toDouble(), rgb) }, hideBelow = 10.0, opacity = 0.6)
            val legend = listOf("REFS dry and windy 10-30%" to 0xFFE0B2, "30-50%" to 0xFFB74D, "50-70%" to 0xF57C00, "70%+" to 0xBF360C)
            return GustField(product, frame.values, style, legend, "Under the outlines: SPC REFS's chance of relative humidity under 20% with wind over 20 mph at 21Z (peak heating) of the day, shaded from 10%.")
        }
        return null
    }
}

/**
 * The country at a glance for severe and dangerous events, now and for the next three days: the NWS alerts API's active warnings and watches and its forecast products (wind, winter
 * storm, fire weather) with their emergency, damage-threat and gust figures, SPC's categorical, tornado, wind and hail outlooks, and the WPC's excessive rainfall outlook, drawn on one map.
 * The map service's polygons are the fallback for the warnings.
 */
class OverviewViewModel(app: Application) : AndroidViewModel(app) {
    private val core = AppContainer.core
    private val http = AppContainer.http
    private val renderer = MapRenderer(core, AppContainer.lines)
    private var view = View.CONUS.decimated(1)
    private fun viewOf(sector: Sector): View = if (sector.name == Sector.all[0].name) View.CONUS.decimated(1) else sector.view(core)
    private val _state = MutableStateFlow(OverviewState(sector = Sector.all.firstOrNull { it.name == AppContainer.prefs.getString("overview_sector", null) } ?: Sector.all[0]))
    val state: StateFlow<OverviewState> = _state
    private inline fun update(f: (OverviewState) -> OverviewState) { _state.value = f(_state.value) }
    private var dark = false
    private var job: Job? = null
    private val cache = HashMap<Int, OverviewState>()

    private var kind: OutlookType? = OutlookType.Categorical      // the convective outlook shown (null: everything together, the All chip)
    private var mode = MapMode.entries.firstOrNull { it.name == AppContainer.prefs.getString("overview_map", null) } ?: MapMode.Both

    private var shading = Shading.entries.firstOrNull { it.name == AppContainer.prefs.getString("overview_under", null) } ?: Shading.Wind
    private val unders = java.util.concurrent.ConcurrentHashMap<Pair<Shading, Int>, Pair<GustField?, Long>>()   // (shading, day) -> the field and when it was read

    /** The shading of [day]'s map (1 to 8) with the shading chosen, read once and kept for 15 minutes. */
    private suspend fun underlay(day: Int, now: Long): GustField? {
        val key = shading to day
        unders[key]?.takeIf { now - it.second < 900 }?.let { return it.first }
        val dayEnd = convectiveDayStart(now) + day * 86400L
        val field = tryRead { when (shading) { Shading.Wind -> (if (day <= 3) GustUnderlay.at(dayEnd, now) else null) ?: NbmUnderlay.at(shading, dayEnd, now); Shading.Severe, Shading.SevereSig, Shading.Thunder -> MlUnderlay.at(shading, dayEnd, now); else -> NbmUnderlay.at(shading, dayEnd, now) } }
        unders[key] = field to now
        return field
    }

    private val fireUnders = java.util.concurrent.ConcurrentHashMap<Int, Pair<GustField?, Long>>()

    /** The Fire map's shading of [day]: REFS's dry and windy chance, read once and kept for 15 minutes. */
    private suspend fun fireUnderlay(day: Int, now: Long): GustField? {
        fireUnders[day]?.takeIf { now - it.second < 900 }?.let { return it.first }
        val field = tryRead { FireUnderlay.at(day, now) }
        fireUnders[day] = field to now
        return field
    }

    /** The day maps' shading: REFS storm gusts, an NBM chance, or none. The maps are drawn again. */
    fun pickShading(choice: Shading) {
        if (choice == shading) return
        shading = choice; AppContainer.prefs.edit { putString("overview_under", choice.name) }
        cache.clear()
        refresh()
    }

    /** The line that says what the shading is, or why there is none. */
    private fun shadingLine(under: GustField?, day: Int): OverviewLine? = when {
        under != null -> OverviewLine(under.line, -1)
        shading == Shading.None -> null
        day <= 3 && (shading == Shading.Severe || shading == Shading.SevereSig) -> OverviewLine("The GEFS severe shading starts at Day 4: Days 1 to 3 are SPC's own outlook.", -1)
        else -> OverviewLine("The ${shading.label.lowercase()} shading is not available for Day $day.", -1)
    }

    private var prefetchJob: Job? = null

    /**
     * The tabs either side of [tab] read in the background (their outlooks and shading), so stepping to the day before or after is instant: kept as the tabs are, for three
     * minutes. On the Days 4-8 tab, the shading of the days either side of the large map's.
     */
    private fun prefetch(tab: Int) {
        prefetchJob?.cancel()
        val sector = _state.value.sector
        prefetchJob = viewModelScope.launch {
            val now = System.currentTimeMillis() / 1000
            for (t in listOf(tab + 1, tab - 1).filter { it in 1..WEEK2 }) {
                if (cache[t]?.readAt?.let { now - it < 180 } == true) continue
                val loaded = tryRead { (when (t) { EXTENDED -> loadExtended(now); WEEK2 -> loadWeek2(now); else -> loadForecast(t, now) }).copy(sector = sector) } ?: continue
                if (_state.value.sector.name == sector.name) cache[t] = loaded
            }
            if (tab == EXTENDED) { val d = _state.value.day; for (x in listOf(d + 1, d - 1).filter { it in 4..8 }) underlay(x, now) }
        }
    }

    /** Days 1 to 5: convective, rainfall or both on the map. */
    fun pickMode(m: MapMode) {
        mode = m; AppContainer.prefs.edit { putString("overview_map", m.name) }
        if (_state.value.tab == EXTENDED) pickDay(extendedDay ?: _state.value.day) else { kind = if (m == MapMode.Both) null else kind ?: OutlookType.Categorical; pickKind(kind) }
    }
    private var kindJob: Job? = null
    private var textJob: Job? = null
    private val texts = HashMap<Int, Pair<simplemodelview.SpcDiscussion, Long>>()
    private val pictures = java.util.concurrent.ConcurrentHashMap<String, AlertShape>()      // a discussion's title to its outline and graphic

    init { view = viewOf(_state.value.sector); refresh() }
    // the warning types chosen on the MRMS page apply here too: a change reads the page again
    init { viewModelScope.launch { AppContainer.hiddenWarnings.drop(1).collect { refresh() } } }

    private var extendedDay: Int? = null       // the day and kind last looked at on the Days 4-8 tab

    /** A link to the outlook of a day: Days 1 to 3 their own tabs, 4 to 8 a day of the Days 4-8 tab. */
    fun openOutlookDay(day: Int) {
        if (day !in 4..8) { pickTab(day.coerceIn(1, 3)); return }
        extendedDay = day
        if (_state.value.tab == EXTENDED) pickDay(day) else pickTab(EXTENDED)
    }

    /** The large map of the Days 4-8 tab: one day's severe chance, or on Days 4 and 5 the excessive rain. */
    fun pickDay(day: Int) {
        extendedDay = day
        kindJob?.cancel()
        val st = _state.value
        if (st.tab != EXTENDED) return
        kindJob = viewModelScope.launch {
            val shown = presentExtended(st)
            if (_state.value.tab == EXTENDED) _state.value = shown.copy(busy = _state.value.busy, text = _state.value.text, textNote = _state.value.textNote)
        }
    }

    private suspend fun presentExtended(st: OverviewState): OverviewState {
        // as last picked, else the first day that has an area
        val day = extendedDay ?: st.severe.entries.firstOrNull { it.value?.shapes?.isNotEmpty() == true }?.key ?: 4
        val kind = if (mode == MapMode.Hazards) OutlookType.CpcHazards else if (mode == MapMode.Fire) OutlookType.FireWeather else if (mode == MapMode.Rain && day <= 5) OutlookType.Rainfall else OutlookType.Probability
        val now = System.currentTimeMillis() / 1000
        val dayStart = extendedDayStart(st, day, now)
        val data = if (kind == OutlookType.CpcHazards) st.hazards37?.let { CpcHazards.data(it, dayStart) } else (when (kind) { OutlookType.Rainfall -> st.rainDays; OutlookType.FireWeather -> st.fireDays; else -> st.severe })[day]
        val times = data?.let { d -> listOfNotNull(d.issued?.let { "Issued ${formatClock(it, now)}" }, d.valid?.let { v -> "valid ${formatClock(v, now)}" + (d.expires?.let { " to ${formatClock(it, now)}" } ?: "") }).joinToString("  ·  ").ifEmpty { null } }
        // your places: only the days that put one in an area
        val places = AppContainer.places.places.value.mapNotNull { p ->
            val hits = if (kind == OutlookType.CpcHazards) listOfNotNull(data?.let { outlookAt(it.shapes, p.lat, p.lon) }?.let { "Day $day ${it.title}" })
            else if (kind == OutlookType.FireWeather) (4..8).mapNotNull { d -> st.fireDays[d]?.let { outlookAt(it.shapes, p.lat, p.lon) }?.let { "Day $d ${it.title}" } }
            else (4..8).mapNotNull { d -> st.severe[d]?.let { outlookAt(it.shapes, p.lat, p.lon) }?.let { "Day $d ${it.title.removeSuffix(" Risk")}" } } +
                (4..5).mapNotNull { d -> st.rainDays[d]?.let { outlookAt(it.shapes, p.lat, p.lon) }?.let { "Day $d ${it.title.removeSuffix(" rainfall risk")} rain" } }
            if (hits.isEmpty()) null else p.name to hits.joinToString(", ")
        }
        val note = when {
            st.severe.isEmpty() -> "Loading Day $day."          // (a day picked before the files are in: once they are, every day has an entry, read or not)
            kind == OutlookType.CpcHazards && st.hazards37 == null -> "CPC's hazards outlook could not be read."
            kind == OutlookType.CpcHazards && day >= 8 -> "CPC's 3-7 day hazards outlook does not reach Day $day: see the Days 8-14 tab."
            kind == OutlookType.CpcHazards && data?.shapes?.isEmpty() == true -> "CPC marks no hazard area for Day $day."
            data == null && kind == OutlookType.FireWeather -> "SPC's fire weather outlook for Day $day could not be read, or is not issued yet (Days 3 to 8 come out in the afternoon, about 2155Z)."
            data == null -> "Day $day could not be read."
            data.shapes.isNotEmpty() -> null
            kind == OutlookType.FireWeather -> "SPC's fire weather outlook draws no area for Day $day" + (data.note?.let { " ($it)" } ?: "") + "."
            data.note != null -> "SPC: ${data.note}."
            kind == OutlookType.Rainfall -> "No excessive rain area is forecast for Day $day."
            else -> "No area of 15% or more severe chance is forecast for Day $day (SPC draws one only at 15% or more)."
        }
        // the severe chance carries WPC's excessive rain of the day (Days 4 and 5) as dotted blue outlines
        val rainShown = if (kind == OutlookType.Probability && mode == MapMode.Both) st.rainDays[day]?.takeIf { it.shapes.any { s -> !s.hatched && s.rank >= 1 } } else null
        val under = if (kind == OutlookType.FireWeather || kind == OutlookType.CpcHazards) null else underlay(day, now)       // (the storm gusts under a fire map would mean nothing)
        val bitmap = data?.let { d -> withContext(Dispatchers.Default) { draw(listOf(d), emptyList(), under, extra = rainShown?.let { rainOutlines(core, it, view) }.orEmpty()) } }
        return st.copy(day = day, kind = kind, mode = mode, outlooks = data?.let { mapOf(kind to it) }.orEmpty(), map = bitmap, times = times, places = places,
            lines = listOfNotNull(note?.let { OverviewLine(it) }, if (kind == OutlookType.FireWeather || kind == OutlookType.CpcHazards) null else shadingLine(under, day)), crosshair = null, tapped = null, shading = shading, under = under,
            legend = under?.legend.orEmpty() + data?.shapes?.filter { !it.hatched && it.rank >= 1 }?.map { it.title.removeSuffix(" Risk") to (it.fill ?: it.color) }.orEmpty() + rainShown?.shapes?.filter { !it.hatched && it.rank >= 1 }?.map { it.title.removeSuffix(" risk").replace("rainfall", "rain (dotted blue)") to (it.fill ?: it.color) }.orEmpty(), areas = data?.let { areasOf(listOf(it)) }.orEmpty() + rainShown?.let { areasOf(listOf(it)) }.orEmpty())
    }

    // ---- Days 8-14 (CPC) ----

    private var cpcView = CpcView.entries.firstOrNull { it.name == AppContainer.prefs.getString("overview_cpc", null) } ?: CpcView.Temperature

    /** The view on the Days 8-14 map. */
    fun pickCpcView(v: CpcView) {
        cpcView = v; AppContainer.prefs.edit { putString("overview_cpc", v.name) }
        val st = _state.value
        if (st.tab != WEEK2) return
        kindJob?.cancel()
        kindJob = viewModelScope.launch {
            val shown = presentWeek2(st)
            if (_state.value.tab == WEEK2) _state.value = shown.copy(busy = _state.value.busy)
        }
    }

    /** CPC's hazards of the outlook that starts at [day] (3 or 8), every layer; null when none could be read, a layer that fails is left out. */
    private suspend fun readHazards(day: Int): List<CpcHazards.Hazard>? = coroutineScope {
        val layers = CpcHazards.layers(day).map { l -> async { tryRead { http.get(CpcHazards.url(l)).takeIf { it.status == 200 }?.let { r -> withContext(Dispatchers.Default) { CpcHazards.parse(r.body.decodeToString()) } } } } }.map { it.await() }
        if (layers.all { it == null }) null else layers.filterNotNull().flatten()
    }

    private suspend fun loadWeek2(now: Long): OverviewState {
        val repo = OutlookRepository(http)
        val data = coroutineScope {
            val temp = async { tryRead { repo.load(OutlookChoice(8, OutlookType.CpcTemp)) } }
            val precip = async { tryRead { repo.load(OutlookChoice(8, OutlookType.CpcPrecip)) } }
            // the hazards: three layers (temperature, precipitation, wildfire and drought)
            val hazards = async { readHazards(8)?.let { CpcHazards.data(it) } }
            mapOf(CpcView.Temperature to temp.await(), CpcView.Precipitation to precip.await(), CpcView.Hazards to hazards.await())
        }
        if (data.values.all { it == null }) throw IllegalStateException("Nothing could be read: is there a network?")
        return OverviewState(WEEK2, false, readAt = now, week2 = data)
    }

    private suspend fun presentWeek2(st: OverviewState): OverviewState {
        val view = cpcView
        val data = st.week2[view]
        val now = System.currentTimeMillis() / 1000
        val times = data?.let { d -> listOfNotNull(d.issued?.let { "Issued ${formatClock(it, now)}" }, d.valid?.let { v -> "valid ${formatClock(v, now)}" + (d.expires?.let { " to ${formatClock(it, now)}" } ?: "") }).joinToString("  ·  ").ifEmpty { null } }
        val places = data?.let { d -> AppContainer.places.places.value.map { p -> p.name to (outlookAt(d.shapes, p.lat, p.lon)?.title ?: if (view == CpcView.Hazards) "no hazard area" else "equal chances") } }.orEmpty()
        val note = when {
            data == null -> "CPC's 8-14 day ${view.label.lowercase()} outlook could not be read."
            data.shapes.isNotEmpty() -> null
            view == CpcView.Hazards -> "CPC marks no hazard area for days 8 to 14."
            else -> "CPC's 8-14 day ${view.label.lowercase()} odds lean nowhere: equal chances everywhere."
        }
        val bitmap = data?.let { d -> withContext(Dispatchers.Default) { draw(listOf(d), emptyList(), null) } }
        return st.copy(kind = null, cpcView = view, map = bitmap, times = times, places = places, lines = listOfNotNull(note?.let { OverviewLine(it) }),
            crosshair = null, tapped = null, legend = data?.let { legendOf(listOf(it), emptyList()) }.orEmpty(), areas = data?.let { areasOf(listOf(it)) }.orEmpty())
    }

    /**
     * SPC's fire weather outlook of the Overview's Day [day] (1 to 8). Days 1 and 2 their own layers; Days 3 to 8 the layers whose valid time is that day's, found among the day numbers
     * [FireOutlook.candidates] gives (until the afternoon issue the files are a day behind). Null when it could not be read, or SPC has not issued that day yet.
     */
    @Volatile private var fireAnchor: Pair<Long, Long>? = null     // the valid time of SPC's Day 1 fire outlook, and when it was read

    private suspend fun loadFire(day: Int, now: Long): OutlookData? {
        suspend fun read(layers: List<Int>, parse: (String, Int) -> OutlookData): OutlookData = FireOutlook.merge(layers.map { layer ->
            val r = http.get(FireOutlook.url(layer)); if (r.status != 200) throw IllegalStateException("fire weather HTTP ${r.status}")
            parse(r.body.decodeToString(), layer)
        })
        if (day <= 2) return tryRead { read(FireOutlook.layers(day), FireOutlook::parse) }
        // the day is counted from SPC's own Day 1 (its valid time moves on at about 06Z, not at 12Z)
        val anchor = fireAnchor?.takeIf { now - it.second < 900 }?.first ?: tryRead { read(FireOutlook.layers(1), FireOutlook::parse).valid }?.also { fireAnchor = it to now } ?: return null
        val wanted = anchor + (day - 1) * 86400L
        for (n in FireOutlook.candidates(day)) {
            val data = tryRead { read(FireOutlook.extendedLayers(n), FireOutlook::parseExtended) } ?: continue
            if (data.valid == wanted) return data
        }
        return null
    }

    private suspend fun loadExtended(now: Long): OverviewState {
        val repo = OutlookRepository(http)
        val (severe, rain, fire) = coroutineScope {
            val severe = (4..8).map { d -> d to async { tryRead { repo.load(outlookChoiceOf(d, OutlookType.Probability)) } } }
            val rain = (4..5).map { d -> d to async { tryRead { repo.load(outlookChoiceOf(d, OutlookType.Rainfall)) } } }
            val fire = (4..8).map { d -> d to async { loadFire(d, now) } }
            Triple(severe.associate { (d, a) -> d to a.await() }, rain.associate { (d, a) -> d to a.await() }, fire.associate { (d, a) -> d to a.await() })
        }
        val hazards = readHazards(3)
        if (severe.values.all { it == null } && rain.values.all { it == null }) throw IllegalStateException("Nothing could be read: is there a network?")
        val all = severe.values.filterNotNull() + rain.values.filterNotNull()
        return OverviewState(EXTENDED, false, readAt = now, severe = severe, rainDays = rain, fireDays = fire, hazards37 = hazards, hazardAreas = hazardRegions(all, emptyList(), null))
    }

    /** The outlook the day tabs' map shows (null: everything together). */
    fun pickKind(type: OutlookType?) {
        kind = type
        kindJob?.cancel()
        val st = _state.value
        if (st.tab == 0 || st.tab == EXTENDED || st.tab == WEEK2) return
        kindJob = viewModelScope.launch {
            val shown = present(st, type)
            if (_state.value.tab == st.tab) _state.value = shown.copy(busy = _state.value.busy, text = _state.value.text, textNote = _state.value.textNote, checking = _state.value.checking)
        }
    }

    /** A day tab with [type] on its map. An outlook that could not be read gives no picture (never an empty one). */
    private suspend fun present(st: OverviewState, type: OutlookType?): OverviewState {
        // null is the All chip; else the convective outlook of the chip (Categorical when this day lacks it), unless the mode is Rainfall alone
        val conv = type?.takeIf { it != OutlookType.Rainfall && it in outlookKindsFor(st.tab) } ?: OutlookType.Categorical
        val rainOnly = type != null && mode == MapMode.Rain && st.tab <= 5
        val winterOnly = type != null && mode == MapMode.Winter && st.tab <= 3 && st.outlooks[OutlookType.WinterStorm] != null
        val fireOnly = type != null && mode == MapMode.Fire && st.tab <= 3
        val wanted = if (type == null) null else if (fireOnly) OutlookType.FireWeather else if (winterOnly) OutlookType.WinterStorm else if (rainOnly) OutlookType.Rainfall else conv
        val data = st.outlooks[wanted ?: OutlookType.Categorical]
        val times = data?.let { d ->
            val now = System.currentTimeMillis() / 1000
            listOfNotNull(d.issued?.let { "Issued ${formatClock(it, now)}" }, d.valid?.let { v -> "valid ${formatClock(v, now)}" + (d.expires?.let { " to ${formatClock(it, now)}" } ?: "") }).joinToString("  ·  ").ifEmpty { null }
        }
        val rainData = if (wanted != null && !rainOnly && mode == MapMode.Both) st.outlooks[OutlookType.Rainfall] else null
        val places = data?.let { d -> AppContainer.places.places.value.map { p ->
            val inRain = rainData?.let { outlookAt(it.shapes, p.lat, p.lon) }?.title?.removeSuffix(" rainfall risk")
            p.name to ((outlookAt(d.shapes, p.lat, p.lon)?.title?.removeSuffix(" Risk") ?: "none") + (inRain?.let { " · $it rain" } ?: ""))
        } }.orEmpty()
        // (a Fire map with no outlook to draw says so first: SPC's Day 3 comes out in the afternoon, and a file may not be read)
        val fireNote = "SPC's fire weather outlook for this day could not be read, or is not issued yet (Days 3 to 8 come out in the afternoon, about 2155Z)."
        val shadeLine = shadingLine(st.under, st.tab)?.text
        // (the lines of the loaded day, less the note of an earlier pick, and on the fire map less the shading's, which it has not got)
        val lines = st.lines.filterNot { it.text == fireNote || (fireOnly && it.text == shadeLine) }
        val base = st.copy(kind = wanted, mode = mode, times = times, places = places, crosshair = null, tapped = null,
            lines = if (fireOnly && data == null) listOf(OverviewLine(fireNote)) + lines else lines)
        if (wanted == null) {
            val all = st.allMap ?: st.allDraw?.let { d -> withContext(Dispatchers.Default) { draw(d.outlooks, d.alerts, d.under, extra = d.rain?.let { rainOutlines(core, it, view) }.orEmpty()) } }
            return base.copy(map = all, allMap = all, legend = st.allLegend, areas = st.allAreas)
        }
        val rainShown = if (!rainOnly && mode == MapMode.Both) st.outlooks[OutlookType.Rainfall]?.takeIf { it.shapes.any { s -> !s.hatched && s.rank >= 1 } } else null
        val under = if (fireOnly) fireUnderlay(st.tab, System.currentTimeMillis() / 1000) else if (winterOnly) null else st.under         // (the storm gusts under the winter map would mean nothing; the fire map has its own shading)
        val fireAlerts = if (fireOnly) st.fireAlerts else emptyList()
        val bitmap = data?.let { d -> withContext(Dispatchers.Default) { draw(listOf(d), fireAlerts, under, extra = rainShown?.let { rainOutlines(core, it, view) }.orEmpty()) } }
        val legend = data?.let { legendOf(listOf(it), fireAlerts) }.orEmpty() + under?.legend.orEmpty() +
            rainShown?.shapes?.filter { !it.hatched && it.rank >= 1 }?.map { it.title.removeSuffix(" risk").replace("rainfall", "rain (dotted blue)") to (it.fill ?: it.color) }.orEmpty()
        val fireShade = if (fireOnly) listOf(OverviewLine(under?.line ?: "The REFS dry and windy chance does not reach Day ${st.tab} (its runs go out about 60 hours).", -1)) else emptyList()
        return base.copy(map = bitmap, lines = base.lines + fireShade, legend = legend, areas = data?.let { areasOf(listOf(it)) }.orEmpty() + rainShown?.let { areasOf(listOf(it)) }.orEmpty())
    }

    private val _rain = MutableStateFlow<Pair<List<simplemodelview.EroSection>?, String?>>(null to null)
    /** WPC's Excessive Rainfall Discussion, read when the Rain outlook is shown (sections or a note why not). */
    val rain: StateFlow<Pair<List<simplemodelview.EroSection>?, String?>> = _rain
    private var rainAt = 0L

    fun loadRain() {
        if (_rain.value.first != null && System.currentTimeMillis() - rainAt < 15 * 60_000L) return
        viewModelScope.launch {
            try { _rain.value = simplemodelview.EroText.fetch(http) to null; rainAt = System.currentTimeMillis() }
            catch (e: CancellationException) { throw e } catch (e: Exception) { _rain.value = null to (e.message ?: "WPC's rainfall discussion could not be read.") }
        }
    }

    private fun loadText(day: Int) {
        textJob?.cancel()
        if (day == 0 || day == WEEK2) return
        texts[day]?.takeIf { System.currentTimeMillis() - it.second < 15 * 60_000L }?.let { (d, _) -> update { it.copy(text = d, textNote = null) }; return }
        textJob = viewModelScope.launch {
            try {
                val parsed = simplemodelview.SpcDiscussionText.parse(simplemodelview.SpcDiscussionText.fetch(http, day)) ?: throw IllegalStateException("SPC has no discussion posted for this day yet.")
                texts[day] = parsed to System.currentTimeMillis()
                if (_state.value.tab == day) update { it.copy(text = parsed, textNote = null) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (_state.value.tab == day) update { it.copy(textNote = e.message ?: "The discussion could not be read.") }
            }
        }
    }

    /** SPC's or WPC's graphic of the discussion listed as [title], or null. */
    suspend fun pictureOf(title: String): Bitmap? {
        val shape = pictures[title] ?: return null
        val bytes = tryRead { AlertsRepository(http).image(shape) } ?: return null
        return withContext(Dispatchers.Default) { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
    }

    /** The regional view (the sectors of the model pages): the map is drawn zoomed to it, and the model button opens the same region. */
    fun pickSector(sector: Sector) {
        if (sector.name == _state.value.sector.name) return
        AppContainer.prefs.edit { putString("overview_sector", sector.name) }
        view = viewOf(sector)
        cache.clear()
        prefetchJob?.cancel()
        update { it.copy(sector = sector, map = null) }
        refresh()
    }

    fun pickTab(tab: Int) {
        if (tab == _state.value.tab) return
        val cached = cache[tab]?.takeIf { it.readAt != null && System.currentTimeMillis() / 1000 - it.readAt < 180 }
        if (cached != null) {
            job?.cancel(); textJob?.cancel()
            _state.value = cached.copy(busy = false)
            if (tab == EXTENDED) { pickDay(extendedDay ?: cached.day); loadText(tab) } else if (tab == WEEK2) pickCpcView(cpcView) else if (tab != 0) { pickKind(kind); loadText(tab) }
            prefetch(tab)
            return
        }
        prefetchJob?.cancel()
        update { OverviewState(tab = tab, sector = it.sector, hazardAreas = it.hazardAreas, shading = shading) }
        refresh()
    }

    /**
     * The time of a tab the model is looked at: now, or the evening of the convective day (00 UTC after it starts, when storms peak). Like the Extended page: the REFS run that has it, else GFS.
     */
    fun validOf(tab: Int, now: Long = System.currentTimeMillis() / 1000): Long =
        if (tab == 0) (now + 1800) / 3600 * 3600 else convectiveDayStart(now) + (tab - 1) * 86400L + 12 * 3600L

    fun openSynoptic(open: (Long, Cycle?, Sector) -> Unit) {
        if (_state.value.checking) return
        val valid = validOf(_state.value.tab)
        update { it.copy(checking = true) }
        viewModelScope.launch {
            val cycle = try { refsRunWith(valid) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            update { it.copy(checking = false) }
            open(valid, cycle, _state.value.sector)
        }
    }

    fun setDark(isDark: Boolean) { if (dark != isDark) { dark = isDark; cache.clear(); if (_state.value.map != null) refresh() } }

    fun refresh() {
        job?.cancel()
        loadText(_state.value.tab)
        val tab = _state.value.tab
        val sector = _state.value.sector
        job = viewModelScope.launch {
            update { it.copy(busy = true, note = null) }
            try {
                val now = System.currentTimeMillis() / 1000
                val loaded = (when (tab) { 0 -> loadNow(now); EXTENDED -> loadExtended(now); WEEK2 -> loadWeek2(now); else -> loadForecast(tab, now) }).copy(sector = sector)
                cache[tab] = loaded
                val result = when (tab) { 0 -> loaded; EXTENDED -> presentExtended(loaded); WEEK2 -> presentWeek2(loaded); else -> present(loaded, kind) }
                if (_state.value.tab == tab) _state.value = result.copy(text = _state.value.text, textNote = _state.value.textNote)
                prefetch(tab)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, note = e.message ?: "The overview could not be read.") }
            }
        }
    }

    private suspend fun <T> tryRead(block: suspend () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    // ---- now ----

    private suspend fun loadNow(now: Long): OverviewState {
        val outlinesMissing = java.util.concurrent.CopyOnWriteArrayList<String>()
        val discussionsMissing = java.util.concurrent.CopyOnWriteArrayList<String>()
        val repo = OutlookRepository(http)
        val loaded = coroutineScope {
            val nws = async { tryRead { http.get(Danger.url).takeIf { it.status == 200 }?.let { r -> withContext(Dispatchers.Default) { Danger.parse(r.body.decodeToString(), now) } } } }
            val service = async { tryRead { AlertsRepository(http).warningsAndWatches(now) { outlinesMissing += it } } }
            val spc = async { tryRead { repo.load(OutlookChoice(1, OutlookType.Categorical)) } }
            val ero = async { tryRead { repo.load(OutlookChoice(1, OutlookType.Rainfall)) } }
            val sws = async { tryRead { http.get(Danger.statementUrl).takeIf { it.status == 200 }?.let { r -> withContext(Dispatchers.Default) { Danger.parse(r.body.decodeToString(), now, listOf(Danger.STATEMENT)) } } } }
            // the SPC mesoscale and WPC precipitation discussions in force: outlined (dashed) on the map and listed below the warnings
            val disc = async { tryRead { AlertsRepository(http).discussions(now) { discussionsMissing += it } } }
            arrayOf(nws.await(), service.await(), spc.await(), ero.await(), sws.await(), disc.await())
        }
        @Suppress("UNCHECKED_CAST") val nws = loaded[0] as List<DangerAlert>?
        @Suppress("UNCHECKED_CAST") val service = loaded[1] as List<AlertShape>?
        val spc = loaded[2] as OutlookData?
        val ero = loaded[3] as OutlookData?
        @Suppress("UNCHECKED_CAST") val statementsRead = loaded[4] as List<DangerAlert>?
        @Suppress("UNCHECKED_CAST") val discussions = loaded[5] as List<AlertShape>?
        // the alerts API gives no outline for an alert by county or zone: the map service has one for most statements, found by the alert's id
        val statements = statementsRead?.let { withRings(it, service.orEmpty().filter { sh -> sh.title == Danger.STATEMENT }) }
        if (nws == null && service == null && spc == null && ero == null) throw IllegalStateException("Nothing could be read: is there a network?")
        for (d in discussions.orEmpty()) pictures[d.title] = d
        // the alerts: the API's (flags and text), or the map service's warnings and watches as plain ones
        val alerts = nws ?: service.orEmpty().filter { it.title != Danger.STATEMENT }.map { DangerAlert(it.title, "", it.issued, it.expires, 0, "", it.title, "", it.rings) }.distinctBy { listOf(it.event, it.issued, it.expires) }
        val hidden = AppContainer.hiddenWarnings.value
        val warnings = alerts.filter { it.isWarning && it.rings.isNotEmpty() && AlertTypes.shown(it.event, hidden) }.map {
            AlertShape(AlertKind.Warning, it.event, if (it.tier >= 3) 0xFF00FF else AlertTypes.colorOf(it.event), it.rings, it.issued, it.expires, it.note, tag = simplemodelview.SvrTag.of(it))
        }
        val watches = service.orEmpty().filter { it.kind == AlertKind.Watch }
        // special weather statements: outlined in their own color beside the warnings (listed below, not counted as warnings)
        val notices = statements.orEmpty().filter { it.rings.isNotEmpty() && AlertTypes.shown(it.event, hidden) }.map { AlertShape(AlertKind.Watch, it.event, STATEMENT_COLOR, it.rings, it.issued, it.expires, it.event) }
        val bitmap = withContext(Dispatchers.Default) { draw(listOfNotNull(spc), discussions.orEmpty() + notices + watches + warnings, extra = ero?.let { rainOutlines(core, it, view) }.orEmpty()) }
        val lines = ArrayList<OverviewLine>()
        notRead("SPC outlook" to spc, "WPC rain outlook" to ero, *discussionsRead(discussions, discussionsMissing))?.let { lines += it }
        spc?.let { lines += OverviewLine(categoryLine("SPC today (Day 1)", it)) }
        ero?.let { lines += OverviewLine(rainLine("WPC excessive rain today", it)) }
        val counts = Danger.counts(alerts).filter { it.total > 0 }.sortedByDescending { c -> alerts.filter { it.event == c.event }.maxOf { Danger.rank(it) } }
        if (nws == null && service == null) lines += OverviewLine("Warnings and watches could not be read.", 1)
        else if (counts.isEmpty()) lines += OverviewLine("No active tornado, severe thunderstorm or flash flood warnings or watches.")
        for (c in counts) lines += OverviewLine(
            Danger.plural(c.total, c.event) + listOfNotNull(c.emergencies.takeIf { it > 0 }?.let { "$it emergency" }, c.dangerous.takeIf { it > 0 }?.let { "$it dangerous" }).let { if (it.isEmpty()) "" else " (" + it.joinToString(", ") + ")" },
            if (c.emergencies > 0) 3 else if (c.dangerous > 0) 2 else 0,
        )
        if (outlinesMissing.isNotEmpty()) lines += OverviewLine("In force, but not on the map (the outlines could not be read): " + outlinesMissing.joinToString(", ") + ".", 1)
        if (nws == null && service != null) lines += OverviewLine("The NWS alerts API could not be read: warnings and watches come from the map service, without emergency or damage-threat flags.", -1)
        // watches come by county with no outline: the map service's, matched by the alert's id, give them a region and a radar button
        val items = withRings(alerts, service.orEmpty()).filter { AlertTypes.shown(it.event, hidden) }.map { simplemodelview.AlertGroups.Item(it) } +
            discussions.orEmpty().map { d -> simplemodelview.AlertGroups.Item(DangerAlert(d.title, "", d.issued, d.expires, 0, d.summary, d.title, d.text.orEmpty(), d.rings), simplemodelview.AlertGroups.Kind.Discussion) } +
            statements.orEmpty().filter { AlertTypes.shown(it.event, hidden) }.map { simplemodelview.AlertGroups.Item(it, simplemodelview.AlertGroups.Kind.Statement) }
        return OverviewState(0, false, null, bitmap, lines, emptyList(), legendOf(listOfNotNull(spc), watches + warnings + notices + discussions.orEmpty(), rain = ero), nws != null, now, hazardAreas = hazardRegions(listOfNotNull(spc, ero), watches + warnings + discussions.orEmpty(), spc), areas = areasOf(listOfNotNull(spc, ero)), items = items)
    }

    /** What [notRead] is told of the discussions: nothing when they were all read. */
    private fun discussionsRead(read: List<AlertShape>?, missing: List<String>): Array<Pair<String, Any?>> =
        (if (read == null) listOf("SPC", "WPC") else missing.toList()).map { "$it discussions" to null }.toTypedArray()

    /** A line for the outlooks that could not be read: their areas are missing from the map, which looks the same as a quiet day. */
    private fun notRead(vararg maps: Pair<String, Any?>): OverviewLine? =
        maps.filter { it.second == null }.takeIf { it.isNotEmpty() }?.let { m -> OverviewLine("Could not be read, and not on the map: " + m.joinToString(", ") { it.first } + ".", 1) }

    // ---- the days ahead ----

    private suspend fun loadForecast(day: Int, now: Long): OverviewState {
        val discussionsMissing = java.util.concurrent.CopyOnWriteArrayList<String>()
        val repo = OutlookRepository(http)
        val start = convectiveDayStart(now) + (day - 1) * 86400L
        val end = start + 86400L
        val loaded = coroutineScope {
            val cat = async { tryRead { repo.load(outlookChoiceOf(day, OutlookType.Categorical)) } }
            val hazards = if (day <= 2) listOf(OutlookType.Tornado, OutlookType.Wind, OutlookType.Hail) else listOf(OutlookType.Probability)
            val hazardMaps = hazards.map { t -> t to async { tryRead { repo.load(outlookChoiceOf(day, t)) } } }
            val ero = async { tryRead { repo.load(outlookChoiceOf(day, OutlookType.Rainfall)) } }
            val wssi = async { if (day > 3) null else tryRead { repo.load(OutlookChoice(day, OutlookType.WinterStorm)) } }
            val api = async { tryRead { http.get(Danger.forecastUrl).takeIf { it.status == 200 }?.let { r -> withContext(Dispatchers.Default) { Danger.parse(r.body.decodeToString(), now, Danger.forecastEvents) } } } }
            val polygons = async { tryRead { AlertsRepository(http).hazards(now) } }
            // SPC's fire weather outlook: Days 1 and 2 the categorical layer and the dry thunderstorm one, Day 3 the chances of its own layers
            val fire = async { loadFire(day, now) }
            val gust = async { underlay(day, now) }
            // Day 1 also has what is in force now and bears on it: the emergency and tagged warnings, and the discussions
            val warnings = async { if (day != 1) null else tryRead { http.get(Danger.url).takeIf { it.status == 200 }?.let { r -> withContext(Dispatchers.Default) { Danger.parse(r.body.decodeToString(), now) } } } }
            val disc = async { if (day != 1) null else tryRead { AlertsRepository(http).discussions(now) { discussionsMissing += it } } }
            arrayOf(cat.await(), hazardMaps.map { (t, d) -> t to d.await() }, ero.await(), api.await(), polygons.await(), fire.await(), gust.await(), warnings.await(), disc.await(), wssi.await())
        }
        val cat = loaded[0] as OutlookData?
        @Suppress("UNCHECKED_CAST") val hazardMaps = loaded[1] as List<Pair<OutlookType, OutlookData?>>
        val ero = loaded[2] as OutlookData?
        @Suppress("UNCHECKED_CAST") val api = loaded[3] as List<DangerAlert>?
        @Suppress("UNCHECKED_CAST") val polygons = loaded[4] as List<AlertShape>?
        val fire = loaded[5] as OutlookData?
        val gust = loaded[6] as GustField?
        @Suppress("UNCHECKED_CAST") val warnings = loaded[7] as List<DangerAlert>?
        @Suppress("UNCHECKED_CAST") val discussions = loaded[8] as List<AlertShape>?
        val wssi = loaded[9] as OutlookData?
        for (d in discussions.orEmpty()) pictures[d.title] = d
        val urgent = warnings.orEmpty().map { AlertGroups.Item(it) }.filter { AlertGroups.level(it) <= 1 }
            .sortedWith(compareBy<AlertGroups.Item> { AlertGroups.level(it) }.thenByDescending { Danger.rank(it.alert) }).map { it.alert }
        val listed = discussions.orEmpty().map { d -> DangerAlert(d.title, "", d.issued, d.expires, 0, d.summary, d.title, d.text.orEmpty(), d.rings) }
        if (cat == null && ero == null && api == null && polygons == null && hazardMaps.all { it.second == null }) throw IllegalStateException("Nothing could be read: is there a network?")
        val inDay = api.orEmpty().filter { Danger.overlaps(it, maxOf(start, if (day == 1) now else start), end) }
        // a shape of the map service is colored by the gust of its alert: 58 mph or more red, 50 mph or more orange
        val shapes = withContext(Dispatchers.Default) { polygons.orEmpty().filter { s -> (s.onset ?: s.issued ?: 0L) < end && (s.expires ?: Long.MAX_VALUE) > maxOf(start, if (day == 1) now else start) }.map { s ->
            val gust = inDay.firstOrNull { a -> a.id.isNotEmpty() && s.detailUrl?.endsWith(a.id) == true }?.gustMph
            if (s.title.contains("Wind") && gust != null && gust >= 50) AlertShape(s.kind, s.title, if (gust >= 58) 0xFF0000 else 0xFF8C00, s.rings, s.issued, s.expires, s.summary, s.detailUrl, onset = s.onset) else s
        } }
        // everything together: the winter storm severity shaded first, under the outlooks' outlines (drawn when the All chip is picked: with the winter shapes it takes the longest of any picture)
        val lines = ArrayList<OverviewLine>()
        notRead("SPC outlook" to cat, "WPC rain outlook" to ero, *(if (day == 1) discussionsRead(discussions, discussionsMissing) else emptyArray()))?.let { lines += it }
        cat?.let { lines += OverviewLine(categoryLine("SPC ${OVERVIEW_TABS[day].lowercase()} (Day $day)", it), if (it.shapes.any { s -> s.rank >= 4 }) 2 else 0) }
        val highest = hazardMaps.mapNotNull { (t, d) -> d?.let { m -> (if (t == OutlookType.Probability) "Severe" else t.label.replace("Damaging wind", "Wind")) to (m.shapes.filter { s -> !s.hatched }.mapNotNull { s -> TodayText.percent(s.title) }.maxOrNull() ?: 0) } }
        if (highest.isNotEmpty()) lines += OverviewLine("Highest chances anywhere: " + highest.joinToString(" · ") { (n, p) -> "$n $p%" }, if (highest.any { it.second >= 30 }) 2 else 0)
        ero?.let { lines += OverviewLine(rainLine("WPC excessive rain", it), if (it.shapes.any { s -> s.rank >= 3 }) 2 else 0) }
        wssi?.let { lines += OverviewLine(winterLine("WPC winter storm severity", it), if (it.shapes.any { s -> s.rank >= 4 }) 2 else if (it.shapes.any { s -> s.rank >= 3 }) 1 else 0) }
        fire?.let { f ->
            val names = f.shapes.sortedByDescending { s -> if (s.title.contains("dry")) s.rank - 5 else s.rank }.map { s -> s.title }
            lines += OverviewLine(if (names.isEmpty()) "SPC fire weather outlook: no area." + (f.note?.let { " ($it)" } ?: "") else "SPC fire weather outlook: " + names.joinToString(", "), if (f.shapes.any { s -> s.rank >= 8 && !s.title.contains("dry") }) 2 else 0)
        }
        shadingLine(gust, day)?.let { lines += it }
        val topGust = inDay.mapNotNull { it.gustMph }.maxOrNull()
        if (api != null) {
            if (topGust != null) lines += OverviewLine("Highest forecast gust in NWS products: $topGust mph", if (topGust >= 58) 2 else if (topGust >= 50) 1 else 0)
            val big = inDay.count { (it.gustMph ?: 0) >= 50 }
            if (big > 0) lines += OverviewLine("$big NWS alert${if (big == 1) "" else "s"} with gusts of 50 mph or more", if (inDay.any { (it.gustMph ?: 0) >= 58 }) 2 else 1)
            for (e in Danger.forecastEvents.sortedByDescending { e -> inDay.filter { it.event == e }.maxOfOrNull { Danger.rank(it) } ?: 0 }) { val n = inDay.count { it.event == e }; if (n > 0) lines += OverviewLine(Danger.plural(n, e)) }
            if (inDay.isEmpty()) lines += OverviewLine("No NWS wind, winter storm or fire weather products for this day.")
        } else lines += OverviewLine("The NWS alerts API could not be read: no forecast wind, winter or fire weather products.", -1)
        val wind = setOf("Extreme Wind Warning", "High Wind Warning", "High Wind Watch", "Wind Advisory")
        val groups = listOf(
            group("Gusts of 50 mph or more", inDay.filter { (it.gustMph ?: 0) >= 50 }.sortedByDescending { it.gustMph }),
            group("Other wind", inDay.filter { it.event in wind && (it.gustMph ?: 0) < 50 }.sortedByDescending { it.gustMph ?: 0 }),
            group("Winter weather", inDay.filter { it.event.contains("Winter") || it.event.contains("Blizzard") || it.event.contains("Ice") || it.event.contains("Lake Effect") }),
            group("Fire weather", inDay.filter { it.event.contains("Red Flag") || it.event.contains("Fire") }),
            group("Heat", inDay.filter { it.event.contains("Heat") }),
            group("Cold", inDay.filter { it.event.contains("Cold") || it.event.contains("Wind Chill") }),
            group("Flooding", inDay.filter { it.event.contains("Flood") }),
            group("Fog", inDay.filter { it.event.contains("Fog") }),
        ).filter { it.alerts.isNotEmpty() }.let(::ranked)
        val legend = legendOf(listOfNotNull(cat, fire, wssi), shapes, rain = ero) + gust?.legend.orEmpty()
        val areas = areasOf(listOfNotNull(cat, ero, fire, wssi))
        val outlooks = buildMap {
            cat?.let { put(OutlookType.Categorical, it) }
            ero?.let { put(OutlookType.Rainfall, it) }
            wssi?.let { put(OutlookType.WinterStorm, it) }
            fire?.let { put(OutlookType.FireWeather, it) }
            for ((t, d) in hazardMaps) d?.let { put(t, it) }
        }
        return OverviewState(day, false, null, null, lines, groups, legend, api != null, now, hazardAreas = hazardRegions(listOfNotNull(cat, ero, fire, wssi) + hazardMaps.mapNotNull { it.second }, shapes, cat), areas = areas,
            outlooks = outlooks, allMap = null, allDraw = AllDraw(listOfNotNull(wssi, cat, fire), shapes, gust, ero), allLegend = legend, allAreas = areas, urgent = urgent, discussions = listed, shading = shading, under = gust,
            fireAlerts = shapes.filter { it.title.contains("Red Flag") || it.title.contains("Fire Weather") })
    }

    private fun withRings(list: List<DangerAlert>, shapes: List<AlertShape>) = list.map { a ->
        if (a.rings.isNotEmpty() || a.id.isEmpty()) a
        else shapes.firstOrNull { it.detailUrl?.endsWith(a.id) == true }?.let { sh -> DangerAlert(a.event, a.area, a.issued, a.expires, a.tier, a.note, a.headline, a.description, sh.rings, a.onset, a.gustMph, a.id) } ?: a
    }

    private fun areasOf(outlooks: List<OutlookData>) = outlooks.flatMap { o -> o.shapes.filter { !it.hatched && it.rank >= 1 } }

    /** The region that fits the areas of the key's [name] (an outlook level), opened as the view of the page. */
    /** The names an area goes by in the key: SPC's level, or WPC's rain level (alone, or dotted over the convective map). */
    fun legendNames(s: simplemodelview.OutlookShape) = listOf(s.title.removeSuffix(" Risk"), s.title.removeSuffix(" risk").replace("rainfall", "rain (dotted blue)"))

    fun openRegionOf(name: String) {
        val rings = _state.value.areas.filter { name in legendNames(it) }.flatMap { it.polygons.flatten() }
        regionFor(rings, Sector.all)?.let { pickSector(it) }
    }

    /** The region where an alert or a discussion is (the one that holds it, else the one holding most of it when it lies across a border), opened as the view of the page. */
    fun zoomToRings(rings: List<DoubleArray>) { regionFor(rings, Sector.all)?.let { pickSector(it) } }

    /** A tap on the map, as fractions of the picture: the outlook area under it opens the region that fits it. */
    fun onTap(fx: Float, fy: Float) {
        if (fx !in 0f..1f || fy !in 0f..1f) return
        // (a region's picture starts at its own corner of the grid)
        val column = (view.col0 + fx * view.cols - 0.5f).toDouble()
        val row = (view.row0 + view.rows - 0.5f - fy * view.rows).toDouble()
        val ll = core.gridToLatLon(Grid.REFS, column, row)
        val st = _state.value
        if (st.tab != 0) {          // a day tab reads the point; the names under the map open regions
            val data = (if (st.tab == WEEK2) st.week2[st.cpcView] else st.outlooks[st.kind ?: OutlookType.Categorical]) ?: return
            val covered = if (st.tab == WEEK2) simplemodelview.Coverage.climate(ll[0], ll[1]) else simplemodelview.Coverage.of(st.kind ?: OutlookType.Categorical, ll[0], ll[1])
            val none = if (!covered) "not covered by this outlook" else if (st.kind == OutlookType.CpcHazards) "no hazard area here" else if (st.tab != WEEK2) "no risk area here" else if (st.cpcView == CpcView.Hazards) "no hazard area here" else "equal chances here"
            val rainData = if (st.kind == OutlookType.Rainfall || st.tab == WEEK2) null else if (st.tab == EXTENDED) st.rainDays[st.day]?.takeIf { st.mode == MapMode.Both }
                else st.outlooks[OutlookType.Rainfall]?.takeIf { st.kind == null || st.mode == MapMode.Both }
            val rain = rainData?.let { outlookAt(it.shapes, ll[0], ll[1])?.title }
            update { it.copy(crosshair = fx to fy, tapped = "${simplemodelview.placeLabel(ll[0], ll[1])}: " + listOfNotNull(outlookAt(data.shapes, ll[0], ll[1])?.title ?: none, rain, shadeAt(st, column, row, ll[0], ll[1])).joinToString(" · ")) }
            return
        }
        val shape = outlookAt(st.areas, ll[0], ll[1]) ?: return
        regionFor(shape.polygons.flatten(), Sector.all)?.let { pickSector(it) }
    }

    /**
     * What the shading under the map (and its dashed line, when it has one) says at the tapped point: "Thunder chance 70%", "Severe chance under 2%", with ", inside the 2% line" where the
     * line goes around it. Null when the map has no shading or the point is off its grid.
     */
    private fun shadeAt(st: OverviewState, column: Double, row: Double, lat: Double, lon: Double): String? {
        val under = st.under ?: return null
        val grid = under.product.grid
        val c = Math.round(column).toInt(); val r = Math.round(row).toInt()
        if (c !in 0 until grid.columns || r !in 0 until grid.rows) return null
        val raw = under.values.getOrNull(r * grid.columns + c)?.takeIf { !it.isNaN() } ?: return null
        val style = under.style
        val name = if (st.kind == OutlookType.FireWeather) under.product.title else when (shading) {
            Shading.Thunder -> "Thunder chance"
            Shading.Severe -> "Severe chance"
            Shading.SevereSig -> "Significant severe chance"
            Shading.Rain -> "Chance of 1 in of rain"
            Shading.Wind -> if (st.tab <= 3) "Storm gust" else "Chance of a 34 kt gust"
            Shading.None -> return null
        }
        val value = raw * style.factor + style.offset
        val shown = if (style.digits <= 0) Math.round(value).toString() else "%.${style.digits}f".format(value)
        val text = if (raw < style.hideBelow) "under ${if (style.digits <= 0) Math.round(style.hideBelow * style.factor + style.offset).toString() else "%.${style.digits}f".format(style.hideBelow * style.factor + style.offset)}${style.units}" else "$shown${style.units}"
        val line = under.outline?.let { outlookAt(it.shapes, lat, lon) }?.let { ", inside the ${it.title} line" }.orEmpty()
        return "$name $text$line"
    }

    /** The regions with a hazard in them: an outlook risk area (Slight or higher for the categories, any area of the others), a fire weather area, or an alert's outline touching the region's box. */
    private fun hazardRegions(outlooks: List<OutlookData>, alerts: List<AlertShape>, cat: OutlookData?): List<String> {
        val rings = ArrayList<DoubleArray>()
        for (o in outlooks) for (s in o.shapes) if (!s.hatched && (o !== cat || s.rank >= 2)) for (p in s.polygons) rings += p
        for (a in alerts) rings += a.rings
        val boxes = rings.mapNotNull { r ->
            if (r.size < 2) return@mapNotNull null
            var s = 90.0; var n = -90.0; var w = 180.0; var e = -180.0
            for (i in 0 until r.size / 2) { s = minOf(s, r[2 * i]); n = maxOf(n, r[2 * i]); w = minOf(w, r[2 * i + 1]); e = maxOf(e, r[2 * i + 1]) }
            doubleArrayOf(s, n, w, e)
        }
        return Sector.all.drop(1).filter { sec -> boxes.any { b -> b[0] <= sec.north && b[1] >= sec.south && b[2] <= sec.east && b[3] >= sec.west } }.map { it.name }
    }

    /** The legend of a map: the outlook levels and the alert kinds that are drawn, each once; a gust-colored wind product is named by its gust. */
    /** The key of a map: [rain] is WPC's excessive rain where it lies over other outlooks, named as it is drawn there (dotted blue). */
    private fun legendOf(outlooks: List<OutlookData>, alerts: List<AlertShape>, rain: OutlookData? = null): List<Pair<String, Int>> =
        outlooks.flatMap { o -> o.shapes.filter { !it.hatched && it.rank >= 1 }.map { it.title.removeSuffix(" Risk") to it.color } } +
            rain?.shapes?.filter { !it.hatched && it.rank >= 1 }?.map { legendNames(it)[1] to it.color }.orEmpty() +
            alerts.map { a -> (if (a.kind == AlertKind.Discussion) (if (a.color == AlertTypes.SPC_DISCUSSION) "SPC mesoscale discussion" else "WPC precipitation discussion") else if (a.title.contains("Wind") && a.color == 0xFF0000) "Wind gusts 58+ mph" else if (a.title.contains("Wind") && a.color == 0xFF8C00) "Wind gusts 50+ mph" else a.title) to a.color } +
            alerts.mapNotNull { a -> a.tag?.let { t -> simplemodelview.SvrTag.colors[t]?.let { t to it } } }

    private fun group(title: String, list: List<DangerAlert>): OverviewGroup { val ranked = list.sortedByDescending { Danger.rank(it) }; return OverviewGroup(title, ranked.take(15), (ranked.size - 15).coerceAtLeast(0)) }

    /** The groups, the most dangerous first (a group stands where its worst alert does; groups of equal rank keep their order). */
    private fun ranked(groups: List<OverviewGroup>) = groups.sortedByDescending { g -> g.alerts.maxOfOrNull { Danger.rank(it) } ?: 0 }

    private fun categoryLine(label: String, data: OutlookData): String {
        val names = data.shapes.filter { !it.hatched && it.rank >= 2 }.sortedByDescending { it.rank }.map { it.title.removeSuffix(" Risk") }.distinct()
        return if (names.isEmpty()) "$label: no Slight or higher risk area." else "$label: " + names.joinToString(", ")
    }

    private fun winterLine(label: String, data: OutlookData): String {
        val names = data.shapes.filter { it.rank >= 2 }.sortedByDescending { it.rank }.map { it.title.removeSuffix(" impacts") }.distinct()
        return if (names.isEmpty()) "$label: no minor or higher impact area." else "$label: " + names.joinToString(", ") + " impacts"
    }

    private fun rainLine(label: String, data: OutlookData): String {
        val names = data.shapes.sortedByDescending { it.rank }.map { it.title.removeSuffix(" rainfall risk") }.distinct()
        return if (names.isEmpty()) "$label: none expected." else "$label: " + names.joinToString(", ")
    }

    /** The country with the outlook areas of [outlooks], and [alerts]' outlines (watches and advisories shaded, warnings outlined). */
    private fun draw(outlooks: List<OutlookData>, alerts: List<AlertShape>, gust: GustField? = null, extra: List<AlertDraw> = emptyList()): Bitmap {
        val grid = Grid.REFS
        val empty = Product("overview_base", "Overview", "", Style(Kind.Banded, listOf(Stop(0.0, 0xFFFFFF), Stop(1.0, 0x000000)), units = ""), false, null, grid)
        val pixels = view.scale.toFloat() / view.step
        val project: PlaceProjection = { lat, lon ->
            val g = core.latLonToGrid(grid, lat, lon)
            doubleArrayOf((g[0] + 0.5 - view.col0) * pixels, (view.row0 + view.rows - 0.5 - g[1]) * pixels)
        }
        // (under SPC's own outlines, and dashed: the model's line, not a forecaster's area)
        val modelLine = gust?.outline?.let { line -> outlookDrawsOfData(core, line, view).map { AlertDraw(it.rings, it.color, dashed = true, fill = false, weight = 1.4f) } }.orEmpty()
        val draws = modelLine + outlooks.flatMap { outlookDrawsOfData(core, it, view) } + extra + alertDrawsWith(alerts, project)    // warnings go on top
        // the model's gusts are the picture itself (the outlines go over it); without them the picture is the empty map
        return if (gust != null) renderer.render(gust.product, gust.style, gust.values, emptyList(), view, dark, alerts = draws, counties = 2, gpu = true)
        else renderer.render(empty, empty.style, FloatArray(grid.cells) { Float.NaN }, emptyList(), view, dark, alerts = draws, counties = 2, gpu = true)
    }
}

private fun tierColor(tier: Int): Color = when (tier) { 3 -> Color(0xFFD500F9); 2 -> Color(0xFFE53935); 1 -> Color(0xFFEF9F27); else -> Color(0xFF8A8F98) }

private fun keyOf(a: DangerAlert) = "${a.event}|${a.area}|${a.issued}|${a.expires}"

/** One alert, discussion or statement of the list: a tap opens its text. */
@Composable
private fun AlertRow(a: DangerAlert, readAt: Long?, open: Boolean, toggle: () -> Unit, onRadar: (Sector) -> Unit, picture: (suspend (String) -> Bitmap?)? = null) {
                    Column(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(horizontal = 12.dp, vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.align(Alignment.Top).padding(top = 6.dp).size(10.dp).background(tierColor(a.tier)))
                            Text("  " + a.event + if (a.note.isNotEmpty()) " · ${a.note}" else "", fontWeight = if (a.tier >= 2) FontWeight.Bold else FontWeight.Medium, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            // one tap to the radar behind it, without opening the row first
                            if (a.rings.isNotEmpty()) androidx.compose.material3.FilledTonalButton(
                                onClick = { regionFor(a.rings, Sector.all)?.let(onRadar) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) { Text("Radar \u203A", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                        }
                        Text(
                            listOfNotNull(
                                a.area.takeIf { it.isNotEmpty() }?.let { if (it.length > 90) it.take(90) + "…" else it },
                                a.onset?.takeIf { it > (readAt ?: 0L) }?.let { "from ${formatClock(it, readAt ?: it)}" },
                                a.expires?.let { "until ${formatClock(it, readAt ?: it)}" },
                            ).joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // a discussion's own graphic, over its words
                        if (open && picture != null) {
                            val bitmap by androidx.compose.runtime.produceState<Bitmap?>(null, a.event) { value = picture(a.event) }
                            bitmap?.let { androidx.compose.foundation.Image(it.asImageBitmap(), "Graphic of ${a.event}", Modifier.fillMaxWidth().padding(top = 4.dp), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth) }
                        }
                        if (open && a.description.isNotEmpty()) Text(a.description.trim().replace(Regex("(?<!\n)\n(?!\n)"), " ").take(1500), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        // the radar behind it: the MRMS page on the region it lies in, with the warning outlines on
                        if (open && a.rings.isNotEmpty()) androidx.compose.material3.FilledTonalButton(onClick = { regionFor(a.rings, Sector.all)?.let(onRadar) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Radar for this area (MRMS)", fontWeight = FontWeight.SemiBold) }
                    }
}

/** The overview page: a tab for the alerts and for each of the next three days, the map, the summary, and the alerts (a tap shows an alert's text). */
@Composable
internal fun OverviewScreen(vm: OverviewViewModel, onOpen: (String) -> Unit, onRadar: (Sector) -> Unit, onSynoptic: (Long, Cycle?, Sector) -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) { vm.setDark(dark) }
    LaunchedEffect(Unit) { while (true) { delay(3 * 60_000L); vm.refresh() } }        // warnings come and go: read again every few minutes while the page is open
    var open by remember { mutableStateOf<String?>(null) }      // (by what it is, not by the object: a reload makes new ones)
    var fullText by remember(s.tab) { mutableStateOf(false) }
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Overview", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
                if (s.busy) BusySpinner(Modifier.padding(end = 2.dp))
                SectorMenu(s.sector.name, onGlobe = null, onPick = vm::pickSector, sectors = Sector.all.filter { it.name == Sector.all[0].name || it.name in s.hazardAreas || it.name == s.sector.name })
                TextButton(onClick = vm::refresh, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Reload") }
                PageMenu("overview", onOpen)
                SettingsMenuButton()
            }
            UpdateBanner()
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((i, name) in OVERVIEW_TABS.withIndex()) FilterChip(selected = s.tab == i, onClick = { vm.pickTab(i) }, label = { Text(name) })
            }
            if (s.tab == EXTENDED) {
                ExtendedDays(s) { vm.pickDay(it) }
                Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MapModeMenu(s.mode, winter = false, rain = s.day <= 5, hazards = true, onPick = vm::pickMode)
                    if (s.mode != MapMode.Fire && s.mode != MapMode.Hazards) ShadingMenu(s.shading, vm::pickShading)
                }
            }
            if (s.tab == WEEK2) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (v in CpcView.entries) FilterChip(selected = s.cpcView == v, onClick = { vm.pickCpcView(v) }, label = { Text(v.label) })
            }
            if (s.tab != 0 && s.tab != EXTENDED && s.tab != WEEK2) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MapModeMenu(s.mode, winter = s.tab <= 3, rain = true, hazards = false, onPick = vm::pickMode)
                if (s.mode != MapMode.Fire) ShadingMenu(s.shading, vm::pickShading)
                if ((s.mode != MapMode.Rain && s.kind != OutlookType.WinterStorm && s.kind != OutlookType.FireWeather) || s.kind == null) for (t in outlookKindsFor(s.tab).filter { it != OutlookType.Rainfall }) FilterChip(selected = s.kind == t, onClick = { vm.pickKind(t) }, label = { Text(when (t) { OutlookType.Categorical -> "Categorical"; OutlookType.Wind -> "Wind"; OutlookType.Probability -> "Severe chance"; OutlookType.Rainfall -> "Rain"; else -> t.label }) })
            }
            if (s.tab != 0) s.times?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) }
            s.note?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) }
            Box(Modifier.fillMaxWidth().then(s.map?.let { Modifier.aspectRatio(it.width.toFloat() / it.height).heightIn(max = 480.dp) } ?: Modifier.height(300.dp)).background(if (dark) Color(0xFF202428) else Color(0xFFEDEFF2))) {
                s.map?.let { ZoomableMap(it, s.crosshair, "Overview map", onViewport = { _, _, _, _ -> }, onTap = vm::onTap, panLock = false) }
                if (s.map == null && !s.busy && s.kind != null) Text("This outlook could not be read.", Modifier.align(Alignment.Center), fontSize = 13.sp)
            }
            s.tapped?.let { Text(it, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
            // like the Extended page: the time of the tab, and the model's heights and winds of it (REFS, else GFS)
            val valid = vm.validOf(s.tab)
            if (s.tab != EXTENDED && s.tab != WEEK2) Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(formatUtc(valid), fontWeight = FontWeight.Bold)
                    Text(java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochSecond(valid), java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("EEE h a")), style = MaterialTheme.typography.bodySmall)
                }
                if (!AppMode.simple) Button(onClick = { vm.openSynoptic(onSynoptic) }, enabled = !s.checking) { Text(if (s.checking) "Looking for a REFS run…" else "Heights & winds (REFS, else GFS)") }
            }
            if (s.areas.isNotEmpty()) Text(if (s.tab == 0) "Tap a risk area on the map or its name below to open the region that fits it." else "Tap the map to read a point; tap a name below it to open its region.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
            if (s.legend.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((name, color) in s.legend.distinctBy { it.first }) Row(
                    Modifier.then(if (s.areas.any { name in vm.legendNames(it) }) Modifier.clickable { vm.openRegionOf(name) } else Modifier), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).background(Color(0xFF000000.toInt() or color)))
                    Text(" $name", fontSize = 11.sp)
                }
            }
            if (s.tab != 0 && (s.places.isNotEmpty() || s.tab == EXTENDED && s.severe.isNotEmpty())) Text("Your places: " + if (s.places.isEmpty()) "no day from 4 to 8 puts one in an area" else s.places.joinToString("  ·  ") { (n, r) -> "$n – $r" }, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (l in s.lines) Text(
                    l.text, fontSize = if (l.tier < 0) 12.sp else 14.sp,
                    color = when { l.tier < 0 -> MaterialTheme.colorScheme.onSurfaceVariant; l.tier >= 2 -> tierColor(l.tier); else -> MaterialTheme.colorScheme.onSurface },
                    fontWeight = if (l.tier >= 2) FontWeight.Bold else FontWeight.Normal,
                )
            }
            HorizontalDivider()
            if (s.urgent.isNotEmpty()) Text("Emergency and tagged warnings now", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            for (a in s.urgent) AlertRow(a, s.readAt, open == keyOf(a), { open = if (open == keyOf(a)) null else keyOf(a); if (open == keyOf(a)) vm.zoomToRings(a.rings) }, onRadar)
            if (s.discussions.isNotEmpty()) Text("Discussions in force", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            for (a in s.discussions) AlertRow(a, s.readAt, open == keyOf(a), { open = if (open == keyOf(a)) null else keyOf(a); if (open == keyOf(a)) vm.zoomToRings(a.rings) }, onRadar, vm::pictureOf)
            for (g in s.groups) {
                Text(g.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                for (a in g.alerts) AlertRow(a, s.readAt, open == keyOf(a), { open = if (open == keyOf(a)) null else keyOf(a); if (open == keyOf(a)) vm.zoomToRings(a.rings) }, onRadar)
                if (g.more > 0) Text("and ${g.more} more", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp))
            }
            if (s.tab == 0 && s.items.isNotEmpty()) {
                val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("simplemodelview", android.content.Context.MODE_PRIVATE)
                var by by remember { mutableStateOf(if (prefs.getString("overview_group", null) == "Region") AlertGroups.By.Region else AlertGroups.By.Hazard) }
                val toggled = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (choice in AlertGroups.By.entries) FilterChip(selected = by == choice, onClick = { by = choice; prefs.edit { putString("overview_group", choice.name) } }, label = { Text(choice.name) })
                }
                val groups = remember(s.items, by) { AlertGroups.group(s.items, by) { a -> regionFor(a.rings, Sector.all)?.name } }
                for (g in groups) {
                    val key = "${by.name}:${g.title}"
                    val shown = toggled[key] ?: g.open
                    Row(Modifier.fillMaxWidth().clickable { toggled[key] = !shown }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(tierColor(g.items.first().alert.tier)))
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(g.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(g.counts, fontSize = 12.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(if (shown) "▴" else "▾", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (shown) for (i in g.items) { val a = i.alert; AlertRow(a, s.readAt, open == keyOf(a), { open = if (open == keyOf(a)) null else keyOf(a); if (open == keyOf(a)) vm.zoomToRings(a.rings) }, onRadar, vm::pictureOf.takeIf { i.kind == AlertGroups.Kind.Discussion }) }
                }
            }
            if (s.tab != 0) {          // the forecasters' words for the day, at the foot
                if (s.tab != EXTENDED) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                if (s.tab == WEEK2) CpcExplainer(s.cpcView)
                else if (s.kind == OutlookType.CpcHazards) CpcExplainer(CpcView.Hazards, week = false)
                else if (s.kind == OutlookType.FireWeather) FireExplainer(s.tab == EXTENDED || s.tab == 3)
                else if (s.kind != OutlookType.Rainfall && s.kind != OutlookType.WinterStorm) OutlookTextBlock(s.text, s.textNote, fullText) { fullText = !fullText }
                if (s.kind == OutlookType.Rainfall || s.kind != null && s.mode == MapMode.Both && (if (s.tab == EXTENDED) s.day else s.tab) <= 5) {
                    LaunchedEffect(Unit) { vm.loadRain() }
                    val (sections, rainNote) = vm.rain.collectAsStateWithLifecycle().value
                    val part = sections?.let { simplemodelview.EroText.forDay(it, if (s.tab == EXTENDED) s.day else s.tab) }
                    if (part == null) { RainfallExplainer(); if (sections != null) Text("WPC's discussion has no section for this day.", fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp)) else Text(rainNote ?: "Reading WPC's discussion…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp)) }
                    else Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("WPC's excessive rainfall discussion", fontWeight = FontWeight.SemiBold)
                        part.valid?.let { Text("Valid $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        part.headline?.let { Text(it, fontWeight = FontWeight.Medium, fontSize = 14.sp) }
                        for (p in part.paragraphs) Text(p, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
            }
            Text("Unofficial copy of public NWS, SPC and WPC data, read every few minutes: it can be late or incomplete. Use weather.gov for warnings.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
        }
    }
}

/** The valid time (12Z) of SPC's Day 1, from any outlook of Days 4 to 8 that was read (SPC's Day 1 moves on at about 06Z; the count from [fallback] moves at 12Z). */
private fun extendedBase(s: OverviewState, fallback: Long): Long =
    (4..8).firstNotNullOfOrNull { x -> (s.severe[x] ?: s.fireDays[x] ?: s.rainDays[x])?.valid?.minus((x - 1) * 86400L) } ?: fallback

/** The 00Z of the date of Day [day] (4 to 8): the time CPC's hazards are dated by. */
private fun extendedDayStart(s: OverviewState, day: Int, now: Long): Long = (extendedBase(s, convectiveDayStart(now)) + (day - 1) * 86400L).floorDiv(86400L) * 86400L

/** Days 4 to 8 side by side as small severe-chance maps with their dates: a tap puts the day on the large map. */
@Composable
private fun ExtendedDays(s: OverviewState, onPick: (Int) -> Unit) {
    val start = convectiveDayStart(System.currentTimeMillis() / 1000)
    val format = java.time.format.DateTimeFormatter.ofPattern("EEE d")
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (d in 4..8) {
            val fire = s.mode == MapMode.Fire
            val hazards = s.mode == MapMode.Hazards
            val data = if (hazards) s.hazards37?.let { CpcHazards.data(it, extendedDayStart(s, d, System.currentTimeMillis() / 1000)) } else (if (fire) s.fireDays else s.severe)[d]
            val valid = extendedBase(s, start) + (d - 1) * 86400L
            val date = java.time.Instant.ofEpochSecond(valid).atZone(java.time.ZoneOffset.UTC).format(format)
            Column(Modifier.weight(1f).clickable { onPick(d) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(date, fontSize = 12.sp, fontWeight = if (s.day == d) FontWeight.Bold else FontWeight.Normal)
                val frame = Modifier.fillMaxWidth().aspectRatio(1.5f)
                if (data != null) OutlookThumb(data.shapes, null, null, frame, filled = true, rain = if (s.mode == MapMode.Both && d <= 5 && s.kind != OutlookType.Rainfall) s.rainDays[d]?.shapes.orEmpty() else emptyList()) else Box(frame)
                // (said in words too: an empty small map is not the same as one that could not be read)
                val rain = if (fire || hazards) null else s.rainDays[d]?.shapes?.filter { !it.hatched && it.rank >= 1 }?.maxByOrNull { it.rank }?.title?.substringBefore(' ')
                Text((if (!hazards && (if (fire) s.fireDays else s.severe).isEmpty()) " " else if (data == null) "not read" else data.shapes.filter { !it.hatched }.maxByOrNull { it.rank }?.title?.substringBefore(' ') ?: "none") + (rain?.let { " · rain $it" } ?: ""), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Box(Modifier.fillMaxWidth().height(2.dp).background(if (s.day == d) MaterialTheme.colorScheme.primary else Color.Transparent))
            }
        }
    }
}

/** The map choice: convective and rainfall together (the default), or either one (rainfall to Day 5); Winter (Days 1 to 3 only); Fire (every day). */
@Composable
private fun MapModeMenu(mode: MapMode, winter: Boolean, rain: Boolean, hazards: Boolean, onPick: (MapMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // (a choice this tab has not got shows as Convective: Winter past Day 3, Rainfall past Day 5, CPC hazards on the day tabs)
    val shown = if (mode == MapMode.Winter && !winter || mode == MapMode.Rain && !rain || mode == MapMode.Hazards && !hazards) MapMode.Convective else mode
    Box {
        androidx.compose.material3.OutlinedButton(onClick = { open = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) { Text("Map: ${shown.label} ▾", fontSize = 13.sp) }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (m in MapMode.entries.filter { (winter || it != MapMode.Winter) && (rain || it != MapMode.Rain) && (hazards || it != MapMode.Hazards) }) androidx.compose.material3.DropdownMenuItem(text = { Text(m.label) }, onClick = { open = false; onPick(m) })
        }
    }
}

/** What the Days 8-14 maps are: CPC's odds for the whole week, or its hazards. */
@Composable
private fun CpcExplainer(view: CpcView, week: Boolean = true) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (week) "CPC's 8-14 day outlook" else "CPC's hazards outlook, days 3 to 7", fontWeight = FontWeight.SemiBold)
        Text(
            when (view) {
                CpcView.Temperature -> "Which way the odds lean, above or below normal temperature, for the whole week of days 8 to 14 (an average, not a forecast of any one day). Where nothing leans, the chances are equal and no area is drawn."
                CpcView.Precipitation -> "Which way the odds lean, wetter or drier than normal, for the whole week of days 8 to 14 (a total, not a forecast of any one day). Where nothing leans, the chances are equal and no area is drawn."
                CpcView.Hazards -> if (!week) "The hazards the Climate Prediction Center expects on the day shown (heavy rain or snow, flooding, high winds, heat or cold, frost, drought); a hazard that lasts several days is on each of them, and its days are in its name. Severe weather is left out: SPC's own outlook is the map of the severe chance." else "Areas where the Climate Prediction Center expects a hazard (heavy precipitation, high winds, heat or cold, wildfire and drought) on some of days 8 to 14; the dates are in each name. Severe weather is left out: SPC's outlooks, on the Days 4-8 tab, are the source for it."
            },
            fontSize = 13.sp, lineHeight = 18.sp,
        )
    }
}

/** What the Fire map is: SPC's fire weather outlook, and where the NWS has a Red Flag Warning or Fire Weather Watch. */
@Composable
private fun FireExplainer(chances: Boolean) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("SPC's fire weather outlook", fontWeight = FontWeight.SemiBold)
        Text(
            if (chances) "Days 3 to 8 give the chance of critical conditions (strong winds with low humidity: 40%, and 70% where it is Critical) and of dry thunderstorms (10% and 40%). SPC issues them in the afternoon, about 2155Z; fuel dryness is part of its call."
            else "Days 1 and 2 draw Elevated, Critical and Extremely critical areas (strong winds, low humidity and dry fuels), and isolated or scattered dry thunderstorms. Red Flag Warnings and Fire Weather Watches of the NWS are outlined on the map.",
            fontSize = 13.sp, lineHeight = 18.sp,
        )
    }
}

/** What the day maps are shaded with under the outlines: REFS storm gusts (the default, Days 1 to 3), the National Blend's chance of 1 in of rain or of 34 kt gusts, or nothing. */
@Composable
private fun ShadingMenu(shading: Shading, onPick: (Shading) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        androidx.compose.material3.OutlinedButton(onClick = { open = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) { Text("Shading: ${shading.label}") }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (m in Shading.entries) androidx.compose.material3.DropdownMenuItem(text = { Text(m.label) }, onClick = { open = false; onPick(m) })
        }
    }
}
