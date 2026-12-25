package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import simplemodelview.Cycle
import simplemodelview.NbmTextElements
import simplemodelview.PointColumn
import simplemodelview.PointTable
import simplemodelview.dayHeading
import simplemodelview.formatUtc
import simplemodelview.pointDays
import simplemodelview.pointHourLabel
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The place's own time zone (from api.weather.gov): the "Local" row and the pick bar show a column's time there beside the bulletins' UTC. The device's zone when it is not known. */
private fun placeZone(id: String?): ZoneId = try { if (id.isNullOrBlank()) ZoneId.systemDefault() else ZoneId.of(id) } catch (_: Exception) { ZoneId.systemDefault() }

/** "7p", "12a": the hour in the place's zone, short enough for a column. */
private fun localHour(zone: ZoneId, valid: Long): String {
    val t = ZonedDateTime.ofInstant(Instant.ofEpochSecond(valid), zone)
    val h = t.hour % 12
    return (if (h == 0) 12 else h).toString() + (if (t.hour < 12) "a" else "p")
}

/** "Thu 7:00 PM CST" for the pick bar. */
private fun localFull(zone: ZoneId, valid: Long): String =
    DateTimeFormatter.ofPattern("EEE h:mm a zzz", Locale.US).format(ZonedDateTime.ofInstant(Instant.ofEpochSecond(valid), zone))

/** The zone's short name now ("CST"): the label of the Local row. */
private fun localName(zone: ZoneId): String = DateTimeFormatter.ofPattern("zzz", Locale.US).format(ZonedDateTime.now(zone))

private val COLUMN_WIDTH = 46.dp
private val LABEL_WIDTH = 62.dp
private val ROW_HEIGHT = 22.dp
private const val POINT_DISCLAIMER = "Data: NOAA / NWS National Blend of Models bulletins (and the NWS gridded forecast for the first hours). Experimental viewer, not a warning or decision-support tool."

/**
 * The fifth page: a saved place's forecast for the next 11 days as graphs and a table of the NBM bulletins' columns, with one column picked to open the
 * synoptic set up (heights and winds) for its time on the REFS page, or on the GFS page beyond REFS's range.
 */
@Composable
internal fun PointScreen(vm: PointViewModel, onOpen: (String) -> Unit, onSynoptic: (valid: Long, refs: Cycle?) -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    var about by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { vm.reloadFromPrefs(); vm.refreshIfStale(); onPauseOrDispose { } }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            var placeMenu by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)) {
                AssistChip(onClick = { placeMenu = true }, label = { Text((s.places.getOrNull(s.placeIndex)?.name ?: "No saved places") + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                DropdownMenu(expanded = placeMenu, onDismissRequest = { placeMenu = false }) {
                    for ((i, p) in s.places.withIndex()) DropdownMenuItem(text = { Text(if (i == s.placeIndex) p.name + "  ✓" else p.name) }, onClick = { placeMenu = false; vm.pickPlace(i) })
                    if (s.places.isEmpty()) DropdownMenuItem(text = { Text("Save a place on the REFS, MRMS, NBM or GFS page: tap the map, then Save") }, onClick = { placeMenu = false })
                }
            }
            PageMenu("point", onOpen)
            var more by remember { mutableStateOf(false) }
            Box {
                TextButton(onClick = { more = true }, modifier = Modifier.height(ButtonSize.height).widthIn(min = ButtonSize.width), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("⋮", fontSize = 22.sp) }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text("Refresh") }, onClick = { more = false; vm.load() })
                    DropdownMenuItem(text = { Text("Settings") }, onClick = { more = false; settings = true })
                    DropdownMenuItem(text = { Text("About") }, onClick = { more = false; about = true })
                }
            }
        }
        val line = listOfNotNull(s.station?.let { id -> id + (s.stationName?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") }, s.sources.takeIf { it.isNotEmpty() }).joinToString("   ")
        if (line.isNotEmpty() || s.busy) Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.status ?: line, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (s.busy) BusySpinner(Modifier.padding(start = 2.dp))
        }
        val table = s.table
        when {
            s.places.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Save a place on any page (tap the map, then Save) and pick it here for its forecast out to 11 days.", textAlign = TextAlign.Center)
            }
            s.error != null && table == null -> Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(s.error!!, color = MaterialTheme.colorScheme.error)
                Button(onClick = vm::load, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
            }
            table == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { BusySpinner(big = true) }
            else -> {
                s.error?.let { Text(it, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                PointBody(table, s.upper, placeZone(s.zone), s.selected, vm::select, Modifier.weight(1f))
                s.selected?.let { i -> table.columns.getOrNull(i)?.let { column -> SynopticBar(column, placeZone(s.zone), s.checking) { vm.openSynoptic(column.valid) { cycle -> onSynoptic(column.valid, cycle) } } } }
            }
        }
    }
    if (settings) AppSettingsDialog(onDismiss = { settings = false })
    if (about) AboutDialog("About the extended view", { about = false },
        "The NBM's text bulletins (NBS to 72 h every 3 hours, NBE to 192 h and NBX to 264 h every 12 hours) for the nearest station of the place, in front of them the NWS's " +
            "gridded forecast for the first hours. Each time has a temperature spread: it grows with the lead time and shows how far to trust the later days. The first time you " +
            "pick a place, its coordinates are sent to api.weather.gov to find the station and the grid; the answer is kept on this device.\n\nTap a time to pick it, then open " +
            "the heights and winds for that time on the REFS page when a REFS run has that time (up to about 2 days ahead), otherwise the GFS page at the nearest frame.\n\nThe triangles on the temperature graph are the bulletin's highest and lowest value of its 18-hour period; the bulletin does not say at what hour, so the curve is drawn through them at a typical one (3 pm and half past 6 in the morning, local).\n\n$POINT_DISCLAIMER",
    )
}

@Composable
private fun PointBody(table: PointTable, upper: Map<Long, UpperAir>, zone: ZoneId, selected: Int?, onSelect: (Int) -> Unit, modifier: Modifier) {
    val vertical = rememberScrollState()
    val horizontal = rememberScrollState()
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val apiColor = MaterialTheme.colorScheme.tertiary
    val days = remember(table) { pointDays(table) }
    val dayStarts = remember(days) { days.map { it.first }.toSet() }
    val dayStyle = LocalTextStyle.current.merge(TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold))
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // the rows, their names and (where the numbers would no longer fit) the columns grow with the system's text size
    val larger = density.fontScale.coerceAtLeast(1f)
    val rowHeight = ROW_HEIGHT * larger
    val labelWidth = LABEL_WIDTH * larger
    val columnWidth = maxOf(COLUMN_WIDTH, 36.dp * larger)
    // each day's heading by its first column, shortened to the room its own columns give it (3 dp before it and 3 after)
    val headings = remember(days, dayStyle, density) {
        days.mapIndexed { d, (first, label) ->
            val columns = (days.getOrNull(d + 1)?.first ?: table.columns.size) - first
            val room = with(density) { (columnWidth * columns - 6.dp).toPx() }
            first to dayHeading(label) { measurer.measure(it, dayStyle, maxLines = 1, softWrap = false).size.width <= room }
        }.toMap()
    }
    fun cell(i: Int, content: @Composable () -> Unit, height: Dp, background: Color = Color.Transparent): @Composable () -> Unit = {
        Box(Modifier.width(columnWidth).height(height).background(if (i == selected) highlight else background).clickable { onSelect(i) }, contentAlignment = Alignment.Center) { content() }
    }
    @Composable fun valueRow(height: Dp = rowHeight, text: (PointColumn) -> String?, color: (PointColumn) -> Color = { Color.Unspecified }) {
        Row { table.columns.forEachIndexed { i, c -> cell(i, { Text(text(c).orEmpty(), fontSize = 12.sp, color = color(c), maxLines = 1) }, height)() } }
    }
    fun inches(hundredths: Int?) = hundredths?.takeIf { it > 0 }?.let { "${it / 100}.${(it % 100).toString().padStart(2, '0')}" }
    fun tenths(v: Int?) = v?.takeIf { it > 0 }?.let { (it / 10.0).toString() }

    // (label, height) of each row, top to bottom: both columns of the table are built from the same list so the rows line up
    class RowDef(val label: String, val height: Dp, val content: @Composable () -> Unit)
    val rows = ArrayList<RowDef>()
    rows += RowDef("", rowHeight) {
        Row { table.columns.indices.forEach { i -> Box(Modifier.width(columnWidth).height(rowHeight)) { headings[i]?.let { Text(it, Modifier.wrapContentWidth(unbounded = true, align = Alignment.Start).padding(start = 3.dp), style = dayStyle, maxLines = 1, softWrap = false) } } } }
    }
    rows += RowDef("UTC", rowHeight) { valueRow(text = { pointHourLabel(it) }, color = { if (it.source == "API") apiColor else Color.Unspecified }) }
    rows += RowDef(localName(zone), rowHeight) { valueRow(text = { localHour(zone, it.valid) }, color = { Color.Gray }) }
    rows += RowDef("°F", 140.dp) { TemperatureChart(table, columnWidth, 140.dp, selected, zone, onSelect) }
    rows += RowDef("Temp", rowHeight) { valueRow(text = { it.value(NbmTextElements.TEMP)?.toString() }, color = { Color(0xFFD84315) }) }
    rows += RowDef("± spread", rowHeight) { valueRow(text = { it.value(NbmTextElements.TEMP_SPREAD)?.let { v -> "±$v" } }) }
    rows += RowDef("Dewpt", rowHeight) { valueRow(text = { it.value(NbmTextElements.DEW)?.toString() }, color = { Color(0xFF2E7D32) }) }
    if (table.hasAny(NbmTextElements.MAX_MIN)) rows += RowDef("Hi / Lo", rowHeight) { valueRow(text = { c -> c.value(NbmTextElements.MAX_MIN)?.let { v -> (if (pointHourLabel(c) == "00Z") "H " else if (pointHourLabel(c) == "12Z") "L " else "") + v } }) }
    rows += RowDef("Sky %", rowHeight) {
        Row { table.columns.forEachIndexed { i, c -> val v = c.value(NbmTextElements.SKY); cell(i, { Text(v?.toString().orEmpty(), fontSize = 12.sp) }, rowHeight, Color.Gray.copy(alpha = (v ?: 0) / 100f * 0.45f))() } }
    }
    rows += RowDef("Wind kt", 120.dp) { WindChart(table, columnWidth, 120.dp, selected, onSelect) }
    rows += RowDef("Speed", rowHeight) { valueRow(text = { it.value(NbmTextElements.WIND)?.toString() }) }
    rows += RowDef("Gust", rowHeight) { valueRow(text = { it.value(NbmTextElements.GUST)?.toString() }) }
    rows += RowDef("Precip %", 90.dp) { PrecipChart(table, columnWidth, 90.dp, selected, onSelect) }
    rows += RowDef("Chance", rowHeight) { valueRow(text = { c -> (c.value(NbmTextElements.POP12) ?: c.value("P06"))?.toString() }) }
    rows += RowDef("Rain in", rowHeight) { valueRow(text = { c -> inches(c.value(NbmTextElements.QPF12) ?: c.value("Q06")) }, color = { Color(0xFF2E7D32) }) }
    if (table.hasAny(NbmTextElements.SNOW12)) rows += RowDef("Snow in", rowHeight) { valueRow(text = { c -> tenths(c.value(NbmTextElements.SNOW12)) }, color = { Color(0xFF1E88E5) }) }
    if (table.hasAny(NbmTextElements.ICE12)) rows += RowDef("Ice in", rowHeight) { valueRow(text = { c -> inches(c.value(NbmTextElements.ICE12)) }, color = { Color(0xFF6A1B9A) }) }
    if (table.hasAny(NbmTextElements.THUNDER12) || table.hasAny("T06")) rows += RowDef("T-storm %", rowHeight) { valueRow(text = { c -> (c.value(NbmTextElements.THUNDER12) ?: c.value("T06"))?.takeIf { it > 0 }?.toString() }) }
    if (table.hasAny(NbmTextElements.SNOW_LEVEL)) rows += RowDef("Snow kft", rowHeight) { valueRow(text = { c -> c.value(NbmTextElements.SNOW_LEVEL)?.let { (it / 10.0).toString() } }) }       // (hundreds of feet in the bulletin)

    if (upper.isNotEmpty()) {
        // (GFS at the place; NBM columns at hours the GFS has no frame for stay empty)
        rows += RowDef("MSLP hPa", rowHeight) { valueRow(text = { upper[it.valid]?.mslp?.let { v -> v.roundToInt().toString() } }, color = { Color(0xFF5E35B1) }) }
        rows += RowDef("500 dam", rowHeight) { valueRow(text = { upper[it.valid]?.height500?.let { v -> v.roundToInt().toString() } }, color = { Color(0xFF00838F) }) }
        rows += RowDef("850 °C", rowHeight) { valueRow(text = { upper[it.valid]?.temp850?.let { v -> v.roundToInt().toString() } }, color = { Color(0xFFD84315) }) }
    }

    // alternating rows, as in a spreadsheet table: every other row of values is tinted (the graphs are left plain)
    val tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    // (counted over the rows of values only, so the tint alternates evenly past a graph)
    val striped = run { var n = 0; rows.map { r -> r.height == rowHeight && n++ % 2 == 1 } }
    fun band(index: Int): Color = if (striped[index]) tint else Color.Transparent
    Row(modifier.fillMaxWidth().verticalScroll(vertical)) {
        Column(Modifier.width(labelWidth).background(MaterialTheme.colorScheme.background)) {
            for ((ri, r) in rows.withIndex()) {
                Box(Modifier.height(r.height).fillMaxWidth().background(band(ri)).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) { Text(r.label, fontSize = 11.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)) }
                HorizontalDivider(Modifier.fillMaxWidth(), color = Color.Transparent)       // (the same height as the divider under the row of values)
            }
        }
        Column(Modifier.horizontalScroll(horizontal)) {
            for ((ri, r) in rows.withIndex()) { Box(Modifier.background(band(ri))) { r.content() }; HorizontalDivider(Modifier.width(columnWidth * table.columns.size), color = faint) }
        }
    }
}

/** The column picked: its time, and the button that opens the heights and winds for it: on a REFS run that has the time, else on GFS (the page asks the runs when it is pressed). */
@Composable
private fun SynopticBar(column: PointColumn, zone: ZoneId, checking: Boolean, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(formatUtc(column.valid), fontWeight = FontWeight.Bold)
            Text(localFull(zone, column.valid), style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = onOpen, enabled = !checking) { Text(if (checking) "Looking for a REFS run…" else "Heights & winds (REFS, else GFS)") }
    }
}
