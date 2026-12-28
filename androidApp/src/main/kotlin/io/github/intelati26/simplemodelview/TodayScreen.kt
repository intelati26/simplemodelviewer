package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import simplemodelview.MesoscaleDiscussion
import simplemodelview.OutlookData
import simplemodelview.OutlookRepository
import simplemodelview.OutlookType
import simplemodelview.Place
import simplemodelview.SpcDiscussion
import simplemodelview.SpcDiscussionText
import simplemodelview.SpcMesoscale
import simplemodelview.TodayText
import simplemodelview.formatClock
import simplemodelview.outlookAt
import androidx.core.content.edit

/** What SPC says about one place for one outlook day. */
data class PlaceOutlook(
    val level: Int,
    val categoryTitle: String?,
    val rain: String? = null,                              // the WPC's excessive rainfall risk at the place ("Moderate"), null when the map has no area there
    val rainRead: Boolean = false,                         // the WPC's map was read (so null means none, not unknown)
    val thunder: Boolean = false,                          // inside SPC's general-thunderstorm area (10% or more chance of thunder)
    val tornado: Int?, val wind: Int?, val hail: Int?,     // percent; null where the day has no such map
    val severeChance: Int?,                                // Day 3: the total severe chance
    val top: Pair<String, Int>?,
    val map: simplemodelview.OutlookData? = null,         // the categorical outlook's areas, for the small picture
    val panels: List<Pair<String, simplemodelview.OutlookData>> = emptyList(),   // the day's maps for the discussion card: categorical, then tornado / wind / hail (Day 3: severe)
    val note: String? = null,                              // Days 4-8: SPC's words where it draws no area
    val nearby: List<String> = emptyList(),                // areas more severe than what is at the place, within 25 miles of it: "Slight Risk 18 mi NW"
) {
    /** Nothing at all drawn over the place: no severe level, no thunder area, no hazard chance, no excessive-rain area. */
    val nothing: Boolean get() = level == 0 && !thunder && (tornado ?: 0) == 0 && (wind ?: 0) == 0 && (hail ?: 0) == 0 && (severeChance ?: 0) == 0 && rain == null
}

data class TodayState(
    val place: Place? = null,
    val places: List<Place> = emptyList(),
    val day: Int = 1,
    val busy: Boolean = true,
    val error: String? = null,
    val outlook: PlaceOutlook? = null,
    val discussion: SpcDiscussion? = null,
    val covering: List<MesoscaleDiscussion> = emptyList(),
    val nearby: List<MesoscaleDiscussion> = emptyList(),
    val mesoNote: String? = null,
    val thunder: ThunderData? = null,
    val thunderNote: String? = null,
    val thunderBusy: Boolean = false,
    val line: Int = 25,
    val wind: WindData? = null,
    val windNote: String? = null,
    val windBusy: Boolean = false,
    val gustLine: Int = 40,
    val point: PointForecast? = null,
    val pointNote: String? = null,
    val pointBusy: Boolean = false,
    val precip: PrecipData? = null,
    val precipNote: String? = null,
    val precipBusy: Boolean = false,
    val meteo: MeteogramData? = null,
    val meteoNote: String? = null,
    val meteoBusy: Boolean = false,
    val meteoHours: Int = 0,
    val dayRisks: List<String?> = emptyList(),          // the categorical outlook's area at the place for Days 1 to 3 (its title; null when there is none or it could not be read)
    val dayRisksRead: Boolean = false,
    val dayGefs: List<Double?> = emptyList(),           // Days 4 to 8: the GEFS machine-learning severe chance at the place (null: not read), under SPC's "<15%"
    val dayMaps: List<simplemodelview.OutlookData?> = emptyList(),   // the same days' maps (null where one could not be read)
    val meteoClassic: Boolean = false,
    val now: NowData? = null,
    val updated: Long? = null,
) {
    /** SPC's and WPC's outlooks speak for the place: outside the lower 48 an empty map is no answer. */
    val covered: Boolean get() = place == null || simplemodelview.Coverage.outlooks(place.lat, place.lon)

    /** The page for [other]: nothing that was read for the last place stays under the new one's name, only the reader's own choices. */
    fun at(other: Place?): TodayState =
        if (other == place) this else TodayState(place = other, places = places, day = day, line = line, gustLine = gustLine, meteoHours = meteoHours, meteoClassic = meteoClassic)

    /** Another outlook day: the last day's outlook and discussion go, the rest is not the day's. */
    fun on(other: Int): TodayState = if (other == day) this else copy(day = other, outlook = null, discussion = null)
}

/**
 * The Today screen's data for the active place (a saved place chosen here): the day's SPC outlook read at that point, the forecasters' discussion headline, and the
 * mesoscale discussions that are active now, those over the place first. Files are SPC's public GIS data and the Iowa Mesonet's copy of the text products.
 */
class TodayViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = AppContainer.prefs
    private val repo = OutlookRepository(AppContainer.http, AppContainer.core)
    private val _state = MutableStateFlow(TodayState(line = AppContainer.prefs.getInt("today_thunder_line", simplemodelview.ThunderTiming.DEFAULT_LINE), gustLine = AppContainer.prefs.getInt("today_gust_line", simplemodelview.WindTiming.DEFAULT_LINE)))
    val state: StateFlow<TodayState> = _state
    private inline fun update(f: (TodayState) -> TodayState) { _state.value = f(_state.value) }
    private var job: Job? = null
    private var thunderJob: Job? = null
    private val thunderReader = ThunderReader(AppContainer.core, AppContainer.repo)
    private val nwsThunderReader = NwsThunderReader(AppContainer.nws)
    private var windJob: Job? = null
    private var pointJob: Job? = null
    private val pointReader = PointForecastReader(AppContainer.nbmText, AppContainer.nws)
    private val nbmThunderReader = NbmThunderReader(AppContainer.nbmText, pointReader)
    private val nwsWindReader = NwsWindReader(AppContainer.nws)
    private val windReader = WindReader(AppContainer.core, AppContainer.repo)
    private var precipJob: Job? = null
    private var meteoJob: Job? = null
    private var nowJob: Job? = null
    private val nowReader = NowReader(thunderReader)
    private val meteoReader = MeteogramReader(AppContainer.nbmText, pointReader, AppContainer.nws)
    private val precipReader = PrecipReader(AppContainer.nbmText, pointReader, AppContainer.nws)

    init {
        viewModelScope.launch { AppContainer.places.places.collect { list -> update { s -> s.at(pick(list, s.place?.name ?: prefs.getString("today_place", null))).copy(places = list) }; load() } }
    }

    private fun pick(list: List<Place>, name: String?): Place? = list.firstOrNull { it.name == name } ?: list.firstOrNull()

    /** Opened from a forecast graph widget: its place, and the length of its graph on the card. */
    fun showFromWidget(placeName: String, hours: Int?) {
        AppContainer.places.places.value.firstOrNull { it.name == placeName }?.let { pickPlace(it) }
        if (hours != null && hours > 0) setMeteoHours(hours)
    }

    fun pickPlace(place: Place) { prefs.edit { putString("today_place", place.name) }; update { it.at(place) }; load() }
    fun pickDay(day: Int) { update { it.on(day) }; loadOutlook() }
    fun setLine(line: Int) { prefs.edit { putInt("today_thunder_line", line) }; update { it.copy(line = line) } }
    fun setGustLine(line: Int) { prefs.edit { putInt("today_gust_line", line) }; update { it.copy(gustLine = line) } }
    fun refresh() = load()
    /** For a screen left open: the Now card, and the whole page every half hour, or at once after a failed read. */
    fun refreshOpen() { if (_state.value.error != null || System.currentTimeMillis() / 1000 - (_state.value.updated ?: 0L) >= 1800) load() else loadNow(_state.value.place) }

    private fun loadPoint(place: Place?) {
        pointJob?.cancel()
        if (place == null) { update { it.copy(point = null, pointNote = null, pointBusy = false) }; return }
        pointJob = viewModelScope.launch {
            update { it.copy(pointBusy = true, pointNote = null) }
            try {
                val data = pointReader.read(place, System.currentTimeMillis() / 1000)
                update { it.copy(point = data, pointNote = if (data == null) "The National Blend forecast is not available for this place." else null, pointBusy = false) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(point = null, pointNote = e.message ?: "The forecast could not be read.", pointBusy = false) }
            }
        }
    }

    fun setMeteoClassic(on: Boolean) { prefs.edit { putBoolean("today_meteo_classic", on) }; update { it.copy(meteoClassic = on) } }

    fun setMeteoHours(hours: Int) { prefs.edit { putInt("today_meteo_hours", hours) }; update { it.copy(meteoHours = hours) } }

    private fun loadMeteo(place: Place?) {
        meteoJob?.cancel()
        if (place == null) { update { it.copy(meteo = null, meteoNote = null, meteoBusy = false) }; return }
        meteoJob = viewModelScope.launch {
            update { it.copy(meteoBusy = true, meteoNote = null, meteoHours = prefs.getInt("today_meteo_hours", 0), meteoClassic = prefs.getBoolean("today_meteo_classic", false)) }
            try {
                val data = meteoReader.read(place, System.currentTimeMillis() / 1000)
                update { it.copy(meteo = data, meteoNote = if (data == null) "The forecast graph is not available for this place." else null, meteoBusy = false) }
                // the second pass: the GFS's low, middle and high cloud at the place, laid over the graph as they come in (the total cover stays until there are enough)
                if (data != null) try {
                    readCloudLayers(place, data.meteogram.from, data.meteogram.until) { layers ->
                        update { s -> s.meteo?.takeIf { it.meteogram.from == data.meteogram.from }?.let { cur -> s.copy(meteo = MeteogramData(cur.meteogram.withClouds(layers), cur.zone, cur.source, cur.station)) } ?: s }
                    }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { /* the total cover stays */ }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(meteo = null, meteoNote = e.message ?: "The forecast graph could not be read.", meteoBusy = false) }
            }
        }
    }

    private var risksJob: Job? = null
    /** The risk at the place for each of the eight outlook days, for the day buttons and the Days 4–8 card. */
    private fun loadDayRisks(place: Place?) {
        risksJob?.cancel()
        if (place == null) { update { it.copy(dayRisks = emptyList(), dayRisksRead = false, dayMaps = emptyList(), dayGefs = emptyList()) }; return }
        risksJob = viewModelScope.launch {
            val maps = coroutineScope {
                (1..8).map { d -> async { try { repo.load(outlookChoiceOf(d, OutlookType.Categorical)) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } }.map { it.await() }
            }
            update { it.copy(dayRisks = maps.map { m -> m?.let { d -> atPoint(d, place)?.title } }, dayRisksRead = true, dayMaps = maps) }
            val gefs = repo.mlSevereAt(4..8, place.lat, place.lon)
            update { it.copy(dayGefs = gefs) }
        }
    }

    private fun loadPrecip(place: Place?) {
        precipJob?.cancel()
        if (place == null) { update { it.copy(precip = null, precipNote = null, precipBusy = false) }; return }
        precipJob = viewModelScope.launch {
            update { it.copy(precipBusy = true, precipNote = null) }
            try {
                val data = precipReader.read(place, System.currentTimeMillis() / 1000)
                update { it.copy(precip = data, precipNote = if (data == null) "The National Blend's hourly forecast is not available for this place." else null, precipBusy = false) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(precip = null, precipNote = e.message ?: "The precipitation forecast could not be read.", precipBusy = false) }
            }
        }
    }

    private fun loadWind(place: Place?) {
        windJob?.cancel()
        if (place == null) { update { it.copy(wind = null, windNote = null, windBusy = false) }; return }
        windJob = viewModelScope.launch {
            update { it.copy(windBusy = true, windNote = null) }
            try {
                val now = System.currentTimeMillis() / 1000
                // the NWS grid first (no model layer to download); the REFS model's ensemble-mean gust only when the NWS has none for the place
                val data = (try { nwsWindReader.read(place, now) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }) ?: windReader.read(place, now)
                update { it.copy(wind = data, windNote = if (data == null) "The model's gust forecast is not available yet." else null, windBusy = false) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(wind = null, windNote = e.message ?: "The gust forecast could not be read.", windBusy = false) }
            }
        }
    }

    private fun loadThunder(place: Place?) {
        thunderJob?.cancel()
        if (place == null) { update { it.copy(thunder = null, thunderNote = null, thunderBusy = false) }; return }
        thunderJob = viewModelScope.launch {
            update { it.copy(thunderBusy = true, thunderNote = null) }
            try {
                val now = System.currentTimeMillis() / 1000
                // the NWS grid first, then the NBM hourly bulletin (neither downloads a model layer); the REFS model only when both have no thunder chance for the place
                val data = (try { nwsThunderReader.read(place, now) } catch (e: CancellationException) { throw e } catch (_: Exception) { null })
                    ?: (try { nbmThunderReader.read(place, now) } catch (e: CancellationException) { throw e } catch (_: Exception) { null })
                    ?: thunderReader.read(place, now)
                update { it.copy(thunder = data, thunderNote = if (data == null) "The model's thunder chance is not available yet." else null, thunderBusy = false) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(thunder = null, thunderNote = e.message ?: "The thunder chance could not be read.", thunderBusy = false) }
            }
        }
    }

    private fun loadNow(place: Place?) {
        nowJob?.cancel()
        // another place's lines are never shown under this one's name
        val last = _state.value.now.takeIf { nowPlace == place }
        nowPlace = place
        update { it.copy(now = last) }
        if (place == null) return
        nowJob = viewModelScope.launch { nowReader.read(place, System.currentTimeMillis() / 1000, last) { data -> update { it.copy(now = data) } } }
    }
    private var nowPlace: Place? = null

    private fun load() {
        loadNow(_state.value.place)
        loadThunder(_state.value.place)
        loadWind(_state.value.place)
        loadPoint(_state.value.place)
        loadPrecip(_state.value.place)
        loadMeteo(_state.value.place)
        loadDayRisks(_state.value.place)
        loadOutlook()
    }

    /** The picked day's outlook and discussion, and the mesoscale discussions: each is shown even when another could not be read. */
    private fun loadOutlook() {
        job?.cancel()
        val st = _state.value
        val place = st.place
        job = viewModelScope.launch {
            update { it.copy(busy = true, error = null) }
            try {
                coroutineScope {
                    var failed: String? = null
                    val outlookJob = async { try { place?.let { readOutlook(it, st.day) } } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = e.message ?: "The SPC outlook could not be read (${e.javaClass.simpleName})."; null } }
                    val textJob = async { try { readDiscussion(st.day) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
                    val mcdJob = async { try { readMesoscale() } catch (e: CancellationException) { throw e } catch (e: Exception) { null to (e.message ?: "The mesoscale discussions could not be read.") } }
                    val outlook = outlookJob.await()
                    val (mcds, note) = mcdJob.await()
                    val now = System.currentTimeMillis() / 1000
                    val active = (mcds ?: emptyList()).filter { it.activeAt(now) }
                    val covering = if (place == null) emptyList() else active.filter { it.covers(place.lat, place.lon) }
                    update { it.copy(outlook = outlook, discussion = textJob.await(), covering = covering, nearby = active - covering.toSet(), mesoNote = note, busy = false, error = failed, updated = now) }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                update { it.copy(busy = false, error = e.message ?: "Today could not be read.") }
            }
        }
    }

    private fun atPoint(data: OutlookData, p: Place) = outlookAt(data.shapes, p.lat, p.lon)

    private suspend fun readOutlook(p: Place, day: Int): PlaceOutlook = coroutineScope {
        val cat = async { repo.load(outlookChoiceOf(day, OutlookType.Categorical)) }
        val rainMap = async { try { repo.load(outlookChoiceOf(day, OutlookType.Rainfall)) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
        val hazards = if (day <= 2) listOf(OutlookType.Tornado, OutlookType.Wind, OutlookType.Hail).map { t -> async { try { repo.load(outlookChoiceOf(day, t)) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } } else emptyList()
        val severe = if (day == 3) async { try { repo.load(outlookChoiceOf(3, OutlookType.Probability)) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } } else null
        val catData = cat.await()
        val categoryTitle = atPoint(catData, p)?.title
        // no area on a hazard map is 0 %, but a map that could not be read is unknown
        fun pct(d: OutlookData?): Int? = d?.let { TodayText.percent(atPoint(it, p)?.title) ?: 0 }
        val hazardData = hazards.map { it.await() }
        val severeData = severe?.await()
        val (t, w, h) = hazardData.map { d -> pct(d) }.let { if (it.size == 3) Triple(it[0], it[1], it[2]) else Triple(null, null, null) }
        val panels = listOf("Categorical" to catData) + (if (day <= 2) listOf("Tornado", "Wind", "Hail").zip(hazardData) else listOf("Severe" to severeData)).map { (n, d) -> n to d }
        val rainData = rainMap.await()
        // the 25-mile look around the place: the categorical map and each hazard map, only areas above what is at the place itself
        val nearby = buildList {
            fun near(d: OutlookData?, label: String? = null) { d?.let { simplemodelview.nearestWithin(it.shapes, p.lat, p.lon, aboveRank = outlookAt(it.shapes, p.lat, p.lon)?.rank ?: Int.MIN_VALUE) }?.let { add((label?.let { l -> "$l ${it.text()}" } ?: it.text())) } }
            near(catData)
            if (day <= 2) for (d in hazardData) near(d)
            near(severeData)
            near(rainData, "\uD83C\uDF27\uFE0F")
        }
        val rain = rainData?.let { atPoint(it, p)?.title?.substringBefore(" rainfall") }
        PlaceOutlook(if (day >= 4) TodayText.chanceLevel(categoryTitle) else TodayText.level(categoryTitle), categoryTitle, rain, rainData != null, TodayText.isGeneralThunder(categoryTitle), t, w, h, if (day >= 4) (TodayText.percent(categoryTitle) ?: 0) else severeData?.let { pct(it) }, TodayText.topThreat(t, w, h), catData, panels.mapNotNull { (n, d) -> d?.let { n to it } }, note = catData.note, nearby = nearby)
    }

    private suspend fun readDiscussion(day: Int): SpcDiscussion? {
        val r = AppContainer.http.get(SpcDiscussionText.url(day))
        return if (r.status == 200) SpcDiscussionText.parse(r.body.decodeToString()) else null
    }

    private suspend fun readMesoscale(): Pair<List<MesoscaleDiscussion>?, String?> {
        val r = AppContainer.http.get(SpcMesoscale.url(12))
        if (r.status != 200) return null to "The mesoscale discussions could not be read (HTTP ${r.status})."
        // (the archive always has the last dozen, however old: an answer with none in it is not a quiet day)
        if (!SpcMesoscale.readable(r.body.decodeToString())) return null to "The mesoscale discussions could not be read (the archive answered with something else)."
        return SpcMesoscale.parseAll(r.body.decodeToString(), System.currentTimeMillis() / 1000) to null
    }
}

private val warn = Color(0xFFB3261E)

/** The fill of a day button for the categorical outlook at the place: SPC's colors a shade lighter (the text on them is dark), the card's own color when there is no risk. */
private fun riskFill(title: String?, chance: Boolean = false): Color? = when (if (chance) TodayText.chanceLevel(title) else TodayText.level(title)) {
    // Days 4-8 have SPC's own two colors: 15% yellow, 30% tan
    2 -> if (chance) Color(0xFFFFEB7F) else Color(0xFFF5D547)
    3 -> if (chance) Color(0xFFE8C17D) else Color(0xFFF0A24C)
    1 -> Color(0xFF9FD18B); 4 -> Color(0xFFE66E6E); 5 -> Color(0xFFF08AF0)
    else -> if (TodayText.isGeneralThunder(title)) Color(0xFFD7EBD0) else null
}

/** A day of the outlook as a button colored by its risk at the place; the chosen day has a heavy outline. */
@Composable
private fun DayRiskButton(label: String, title: String?, read: Boolean, selected: Boolean, modifier: Modifier, chance: Boolean = false, missing: Boolean = false, covered: Boolean = true, onClick: () -> Unit) {
    val fill = riskFill(title, chance)
    val words = if (!read) "…" else if (missing) "–" else if (!covered && title == null) (if (chance) "–" else "not covered") else if (chance) (TodayText.percent(title)?.let { "$it%" } ?: "<15%") else when (TodayText.level(title)) { 0 -> if (TodayText.isGeneralThunder(title)) "thunder" else "no risk"; else -> TodayText.levelName(TodayText.level(title)) }
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(fill ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(if (selected) 2.dp else 0.5.dp, if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val ink = if (fill != null) Color(0xFF2A2400) else MaterialTheme.colorScheme.onSurface
        Text(label, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = ink)
        Text(words, fontSize = 11.sp, color = ink.copy(alpha = 0.8f))
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) { content() }
}

@Composable
private fun LaterDaysCard(s: TodayState, now: Long, onOpen: (String) -> Unit) {
    val zone = s.meteo?.zone ?: java.time.ZoneId.systemDefault()
    val names = (4..8).map { d -> java.time.format.DateTimeFormatter.ofPattern("EEE", java.util.Locale.US).format(java.time.Instant.ofEpochSecond(simplemodelview.convectiveDayStart(now) + (d - 1) * 86400L + 6 * 3600L).atZone(zone)) }
    ExpandCard(
        "days48", "\uD83D\uDCC5", "Days 4–8 · severe chance" + (s.dayMaps.drop(3).firstNotNullOfOrNull { it?.issued }?.let { " · SPC issued ${formatClock(it, now)}" } ?: ""),
        // closed: the maps of the days that have an area anywhere, whether or not it reaches the place
        closed = {
            val drawn = (4..8).mapNotNull { d -> s.dayMaps.getOrNull(d - 1)?.takeIf { m -> m.shapes.any { !it.hatched } }?.let { d to it } }
            if (drawn.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((d, map) in drawn) Column(Modifier.weight(1f)) {
                    OutlookThumb(map.shapes, s.place?.lat, s.place?.lon, Modifier.fillMaxWidth().aspectRatio(1.6f), filled = true)
                    val top = map.shapes.filter { !it.hatched }.maxByOrNull { it.rank }?.title?.let { TodayText.percent(it) }
                    Text(names[d - 4] + (top?.let { " · $it%" } ?: ""), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // one or two days stay small instead of filling the width
                if (drawn.size < 3) Box(Modifier.weight((3 - drawn.size).toFloat()))
            }
        },
        summary = {
            val text = when {
                s.place == null -> "Save a place to see the later days for it."
                !s.dayRisksRead -> "Reading…"
                !s.covered && s.dayRisks.drop(3).all { it == null } -> "SPC's outlooks do not cover this place"
                else -> TodayText.laterDays((4..8).map { d ->
                    val map = s.dayMaps.getOrNull(d - 1)
                    TodayText.LaterDay(names[d - 4], map != null, TodayText.percent(s.dayRisks.getOrNull(d - 1)), map?.shapes?.any { !it.hatched } == true, map?.note)
                }) + (TodayText.gefsTop((4..8).map { d -> Triple(names[d - 4], TodayText.percent(s.dayRisks.getOrNull(d - 1)), s.dayGefs.getOrNull(d - 4)) })?.let { " · $it" } ?: "")
            }
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (d in 4..8) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val map = s.dayMaps.getOrNull(d - 1)
                DayRiskButton(names[d - 4], s.dayRisks.getOrNull(d - 1), s.dayRisksRead, false, Modifier.fillMaxWidth(), chance = true, missing = s.dayRisksRead && map == null, covered = s.covered) { onOpen("outlook:$d") }
                // where SPC only says "under 15%", the model's own number: always named, since it is not a forecaster's
                if (s.covered && s.dayRisksRead && TodayText.percent(s.dayRisks.getOrNull(d - 1)) == null) TodayText.gefsChance(s.dayGefs.getOrNull(d - 4))?.let { Text(it, Modifier.fillMaxWidth(), fontSize = 10.sp, lineHeight = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                map?.let { OutlookThumb(it.shapes, s.place?.lat, s.place?.lon, Modifier.fillMaxWidth().aspectRatio(1.5f).clickable { onOpen("outlook:$d") }, filled = true) }
                map?.note?.let { Text(it, fontSize = 9.sp, lineHeight = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        Text("The number is the chance at your place; SPC draws an area only for 15% or more. Below that, GEFS is SPC's experimental machine-learning chance from that model, not a forecaster's. A day opens the Overview on it.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The Today screen: the outlook for your place in words, the mesoscale discussions over it, the forecasters' headline, and the way into everything else. */
@Composable
internal fun TodayScreen(vm: TodayViewModel, onOpen: (String) -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) { vm.refresh(); onPauseOrDispose { } }
    // a card about now is read again every 5 minutes while the page is in front
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { while (true) { kotlinx.coroutines.delay(300_000); vm.refreshOpen() } }
    }
    var placeMenu by remember { mutableStateOf(false) }
    var expandedMcd by remember { mutableStateOf<Int?>(null) }
    val mcdUri = androidx.compose.ui.platform.LocalUriHandler.current
    val now = System.currentTimeMillis() / 1000
    // Material's text styles carry a line height of about 1.5 times the size, which is most of the space between the lines here: 1.2 keeps the text as large (and following the system's font size) with less air
    androidx.compose.material3.ProvideTextStyle(androidx.compose.material3.LocalTextStyle.current.copy(lineHeight = 1.2.em, lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.None))) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Today", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Box {
                        Text((s.place?.name ?: "Choose a place") + " ▾", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, modifier = Modifier.clickable { placeMenu = true })
                        DropdownMenu(expanded = placeMenu, onDismissRequest = { placeMenu = false }) {
                            for (p in s.places) DropdownMenuItem(text = { Text(p.name) }, onClick = { placeMenu = false; vm.pickPlace(p) })
                            if (s.places.isEmpty()) DropdownMenuItem(text = { Text("Save a place on any map page first") }, onClick = { placeMenu = false })
                        }
                    }
                }
                if (s.busy) BusySpinner(Modifier.padding(end = 2.dp))
                TextButton(onClick = vm::refresh, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Reload") }
                PageMenu("today", onOpen)
                SettingsMenuButton()
            }
            if (AppMode.undecided) androidx.compose.material3.AlertDialog(
                onDismissRequest = { AppMode.set(true) },
                title = { Text("How would you like to use it?") },
                text = { Text("Simple shows Today, the radar, the outlook, the REFS models and the extended forecast. Advanced adds the other model pages, analysis and Compare. You can change this any time in Settings (Layout) or from the page menu.") },
                confirmButton = { TextButton(onClick = { AppMode.set(true) }) { Text("Simple") } },
                dismissButton = { TextButton(onClick = { AppMode.set(false) }) { Text("Advanced") } },
            )
            NowCard(s.now, s.place?.name, s.dayRisks.getOrNull(0) ?: if (!s.dayRisksRead) null else if (s.dayMaps.getOrNull(0) == null) "could not be read" else if (!s.covered) "does not cover this place" else "no area here", onOpen)
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((d, label) in listOf(1 to "Today", 2 to "Tomorrow", 3 to "Day 3")) DayRiskButton(label, s.dayRisks.getOrNull(d - 1), s.dayRisksRead, s.day == d, Modifier.weight(1f), missing = s.dayRisksRead && s.dayMaps.getOrNull(d - 1) == null, covered = s.covered) { vm.pickDay(d) }
            }
            Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }

                // ---- the outlook at the place
                run {
                    val o = s.outlook
                    // (outside the lower 48 with nothing drawn over or near it: zeros and "no risk" would say what nobody looked at)
                    val uncovered = !s.covered && o != null && o.nothing && o.nearby.isEmpty()
                    ExpandCard(
                        "outlook", "\u26A0\uFE0F", "SPC outlook for ${s.place?.name ?: "your place"}",
                        summary = {
                            if (s.place == null) Text("Save a place to see what the outlook says for it.", fontSize = 14.sp)
                            else if (o == null) Text(if (s.busy) "Reading the outlook…" else "No outlook could be read.", fontSize = 14.sp)
                            else if (uncovered) Text("SPC's and WPC's outlooks cover the lower 48 states only, not this place", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            else {
                                val flash = o.rain?.takeIf { o.rainRead }?.let { " \u00B7 $it flash-flood risk" }.orEmpty()      // (the WPC's excessive rainfall outlook, in the same line as SPC's)
                                val clear = o.nothing && o.nearby.isEmpty()
                                Text(if (o.note != null) "SPC: ${o.note.lowercase()} for this day" + flash else if (clear && o.rainRead) "No severe or flash-flood risk here or within ${simplemodelview.NEARBY_MILES.toInt()} miles" else TodayText.sentence(o.level, thunder = o.thunder) + (if (clear) " or within ${simplemodelview.NEARBY_MILES.toInt()} miles" else "") + flash, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = if (o.level >= 2 || o.rain == "Moderate" || o.rain == "High") warn else MaterialTheme.colorScheme.onSurface)
                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    val colors = listOf(Color(0xFF97C459), Color(0xFFEF9F27), Color(0xFFD85A30), Color(0xFFE24B4A), Color(0xFF993556))
                                    // the first block is the general-thunderstorm area (10% or more): lit when the place is in it with no severe level
                                    Box(Modifier.weight(1f).height(BAR_HEIGHT.dp).clip(RoundedCornerShape(2.dp)).background(if (o.thunder && o.level == 0) Color(0xFFB7D7B0) else Color(0xFFB7D7B0).copy(alpha = 0.25f)))
                                    for (i in 1..5) Box(Modifier.weight(1f).height(BAR_HEIGHT.dp).clip(RoundedCornerShape(2.dp)).background(if (i == o.level) colors[i - 1] else colors[i - 1].copy(alpha = 0.25f)))
                                }
                                if (o.nearby.isNotEmpty()) Text("Within ${simplemodelview.NEARBY_MILES.toInt()} mi: " + o.nearby.joinToString(" \u00B7 "), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                if (s.day <= 2) Text("\uD83C\uDF2A\uFE0F ${o.tornado ?: "–"}%   \uD83D\uDCA8 ${o.wind ?: "–"}%   \uD83E\uDDCA ${o.hail ?: "–"}%" , fontSize = 12.sp, color = if (o.rain == "Moderate" || o.rain == "High") warn else MaterialTheme.colorScheme.onSurfaceVariant)
                                else {
                                    o.severeChance?.takeIf { o.note == null }?.let { Text("Severe chance here: " + if (s.day >= 4 && it == 0) "under 15%" else "$it%", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                if (o.rainRead) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    // the WPC's excessive rainfall outlook (flash flooding): Marginal, Slight, Moderate, High, the level at the place lit
                                    val level = simplemodelview.EroColors.names.indexOf(o.rain) + 1
                                    Text("\uD83C\uDF27\uFE0F", fontSize = 12.sp)
                                    for (i in 1..4) Box(Modifier.weight(1f).height((BAR_HEIGHT * 0.6f).dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF000000 or simplemodelview.EroColors.color[i - 1].toLong()).copy(alpha = if (i == level) 1f else 0.25f)))
                                    Text(o.rain?.let { "$it rain risk" } ?: "no rain risk", fontSize = 12.sp, color = if (o.rain == "Moderate" || o.rain == "High") warn else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                                }
                            }
                        },
                    ) {
                        if (o != null && !uncovered) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { for (n in listOf("Thunder 10%", "Marginal", "Slight", "Enhanced", "Moderate", "High")) Text(n, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (o.rainRead) Text("Excessive rainfall (WPC, flash flooding): " + (o.rain?.let { "$it risk here" } ?: "no risk area here"), fontSize = 13.sp, color = if (o.rain == "Moderate" || o.rain == "High") warn else MaterialTheme.colorScheme.onSurfaceVariant)
                            if (s.day <= 2) {
                                Text("Tornado ${o.tornado ?: "–"}% · Wind ${o.wind ?: "–"}% · Hail ${o.hail ?: "–"}%", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TodayText.topThreatLine(o.top)?.let { Text(it, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                            }
                        }
                        TextButton(onClick = { onOpen("outlook:${s.day}") }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("See the national outlook") }
                    }
                }

                // ---- the combined graph: rain, clouds, wind and temperature along one time axis
                MeteogramCard(s.meteo, s.meteoNote, s.meteoBusy, s.place?.name, s.meteoHours, vm::setMeteoHours, s.meteoClassic, vm::setMeteoClassic, s.day) { onOpen("point") }

                // ---- the general forecast at the nearest station
                PointCard(s.point, s.pointNote, s.pointBusy, s.place?.name) { onOpen("point") }

                // ---- rain and snow: when, how likely, how much
                PrecipCard(s.precip, s.precipNote, s.precipBusy, s.place?.name, s.point) { onOpen("point") }

                // ---- thunder chance and timing
                ThunderCard(s.thunder, s.thunderNote, s.thunderBusy, s.place?.name, s.line, vm::setLine, next12 = s.day != 1, onOpen = onOpen)       // (the model part is always the next 12 hours, whichever day is picked)

                // ---- wind
                WindCard(s.wind, s.windNote, s.windBusy, s.place?.name, s.gustLine, vm::setGustLine, s.outlook, s.day, s.thunder)

                // ---- mesoscale discussions
                ExpandCard(
                    "meso", "\uD83D\uDCCD", "Mesoscale discussions", startOpen = s.covering.isNotEmpty(),
                    summary = {
                        val first = s.covering.firstOrNull()
                        when {
                            s.mesoNote != null && s.covering.isEmpty() && s.nearby.isEmpty() -> Text(s.mesoNote!!, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                            first != null -> {
                                Text("${s.covering.size} over your place · ${first.concerning}", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = warn)
                                if (s.nearby.isNotEmpty()) Text("${s.nearby.size} more active elsewhere", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            s.nearby.isNotEmpty() -> Text("${s.nearby.size} active, none over your place", fontSize = 15.sp)
                            else -> Text(if (s.busy) "Reading…" else "None active right now", fontSize = 15.sp)
                        }
                    },
                ) {
                    s.mesoNote?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
                    for (m in s.covering + s.nearby) {
                        val here = m in s.covering
                        Column(Modifier.fillMaxWidth().clickable { expandedMcd = if (expandedMcd == m.number) null else m.number }.padding(vertical = 4.dp)) {
                            Text("${if (here) "Covers your place · " else ""}MD ${m.number} · ${m.concerning}", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = if (here) warn else MaterialTheme.colorScheme.onSurface)
                            Text("${m.areas} · until ${formatClock(m.validTo, now)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (m.summary.isNotBlank()) Text(m.summary, fontSize = 13.sp, maxLines = if (expandedMcd == m.number) Int.MAX_VALUE else 2)
                            if (expandedMcd == m.number && m.discussion.isNotBlank()) Text(m.discussion, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        // SPC's own page of it: the graphic and the text as issued
                        TextButton(onClick = { mcdUri.openUri("https://www.spc.noaa.gov/products/md/md${m.number.toString().padStart(4, '0')}.html") }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Open MD ${m.number} on SPC") }
                    }
                    if (s.covering.isEmpty() && s.nearby.isEmpty() && s.mesoNote == null) Text("Nothing to read: no mesoscale discussion is active.", fontSize = 13.sp)
                    TextButton(onClick = { onOpen("alerts") }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("See them on the Overview map") }
                }

                // ---- the forecasters' words
                s.discussion?.let { d ->
                    ExpandCard(
                        "forecasters", "\uD83D\uDCAC", "What the forecasters say",
                        icon = s.outlook?.map?.let { m -> { OutlookThumb(m.shapes, s.place?.lat, s.place?.lon, Modifier.width(36.dp).height(24.dp)) } },
                        summary = { d.headline?.let { Text(it, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) } },
                    ) {
                        // the day's maps: categorical and the three hazards (Day 3: categorical and the severe chance), each with its name
                        val panels = s.outlook?.panels.orEmpty()
                        if (panels.isNotEmpty()) for (row in panels.chunked(2)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((name, data) in row) Column(Modifier.weight(1f).clickable { onOpen("outlook:${s.day}") }, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                OutlookThumb(data.shapes, s.place?.lat, s.place?.lon, Modifier.fillMaxWidth().aspectRatio(1.8f))
                                Text(name, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (row.size == 1) Box(Modifier.weight(1f))
                        }
                        d.sections.firstOrNull()?.paragraphs?.firstOrNull()?.let { Text(it, fontSize = 13.sp, maxLines = 8) }
                        TextButton(onClick = { onOpen("outlook:${s.day}") }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Read the full discussion") }
                    }
                }

                // ---- days 4 to 8 in one card, below everything nearer in time: the chance of severe weather within 25 miles of the place, closed to a line, opening to the day buttons and their maps
                LaterDaysCard(s, now, onOpen)

                // ---- the way into everything else
                Card {
                    Text("Look closer", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((id, name) in listOf("mrms" to "Radar", "overview" to "Overview", "spc" to "REFS models", "compare" to "Radar vs model", "nbm" to "NBM", "gfs" to "GFS").filter { AppMode.offers(it.first) }) FilterChip(selected = false, onClick = { onOpen(id) }, label = { Text(pageLabel(id, name)) })
                    }
                }
                s.updated?.let { Text("Read ${formatClock(it, now)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    }
}
