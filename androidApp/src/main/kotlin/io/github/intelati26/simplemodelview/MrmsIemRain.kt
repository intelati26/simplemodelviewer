package io.github.intelati26.simplemodelview

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * MRMS rainfall between two dates, drawn by Iowa State's IEM (Autoplot 84): nothing large is downloaded, a picture comes back. IEM adds up whole US Central days, and the dates
 * are picked on the device's own calendar, so [centralDays] says which Central days the picked local ones cover (a day's start and end are cut at the device's midnights).
 */
internal object IemRain {
    val CENTRAL: ZoneId = ZoneId.of("America/Chicago")
    val AREAS = listOf("conus") + listOf("AL", "AZ", "AR", "CA", "CO", "CT", "DE", "FL", "GA", "ID", "IL", "IN", "IA", "KS", "KY", "LA", "ME", "MD", "MA", "MI", "MN", "MS", "MO", "MT", "NE", "NV", "NH", "NJ", "NM", "NY", "NC", "ND", "OH", "OK", "OR", "PA", "RI", "SC", "SD", "TN", "TX", "UT", "VT", "VA", "WA", "WV", "WI", "WY")
    val MODES = listOf("Total" to ("acc" to "plasma"), "Departure from average" to ("dep" to "RdBu"), "Percent of average" to ("per" to "RdBu"))

    /** The Central days from the start of the device-local day [first] to the end of [last]. */
    fun centralDays(first: LocalDate, last: LocalDate, zone: ZoneId): Pair<LocalDate, LocalDate> {
        val start = first.atStartOfDay(zone).toInstant()
        val end = last.plusDays(1).atStartOfDay(zone).toInstant().minusSeconds(1)
        return start.atZone(CENTRAL).toLocalDate() to end.atZone(CENTRAL).toLocalDate()
    }

    fun url(area: String, opt: String, cmap: String, first: LocalDate, last: LocalDate): String {
        val where = if (area == "conus") "sector:conus" else "sector:$area"
        return "https://mesonet.agron.iastate.edu/plotting/auto/plot/84/$where::src:mrms::opt:$opt::ptype:g::sdate:$first::edate:$last::cmap:$cmap::_r:169::dpi:100.png"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IemRainDialog(sectorName: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zone) }
    val limit = remember { today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
    val picker = rememberDateRangePickerState(selectableDates = object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= limit && utcTimeMillis >= 978_307_200_000L      // (MRMS reaches back to 2001)
    })
    var area by remember { mutableStateOf(IemRain.AREAS.firstOrNull { it == sectorName } ?: "conus") }
    var mode by remember { mutableStateOf(0) }
    var areaMenu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var png by remember { mutableStateOf<ByteArray?>(null) }
    var title by remember { mutableStateOf("") }
    fun day(millis: Long?): LocalDate? = millis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }       // (the picker's dates are calendar days at UTC midnight)
    val first = day(picker.selectedStartDateMillis); val last = day(picker.selectedEndDateMillis) ?: first
    val central = if (first != null && last != null) IemRain.centralDays(first, last, zone) else null

    val shown = png
    if (shown != null) {
        val bitmap = remember(shown) { BitmapFactory.decodeByteArray(shown, 0, shown.size)?.asImageBitmap() }
        AlertDialog(
            onDismissRequest = { png = null },
            title = { Text(title, style = MaterialTheme.typography.titleSmall) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { if (bitmap != null) Image(bitmap, title, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) else Text("The picture could not be shown.") } },
            confirmButton = { TextButton(onClick = {
                val file = java.io.File(exportDir(context), "iem_mrms_rain_${title.hashCode().toUInt()}.png").also { it.writeBytes(shown) }
                shareFile(context, file, "image/png", "MRMS rainfall")
            }) { Text("Share") } },
            dismissButton = { TextButton(onClick = { png = null }) { Text("Back") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rainfall between dates (IEM)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box {
                        AssistChip(onClick = { areaMenu = true }, label = { Text("Area: ${if (area == "conus") "CONUS" else area} \u25BE") })
                        DropdownMenu(expanded = areaMenu, onDismissRequest = { areaMenu = false }) {
                            for (a in IemRain.AREAS) DropdownMenuItem(text = { Text(if (a == "conus") "CONUS" else a) }, onClick = { area = a; areaMenu = false })
                        }
                    }
                    for ((i, m) in IemRain.MODES.withIndex()) FilterChip(selected = mode == i, onClick = { mode = i }, label = { Text(m.first) })
                }
                Text(
                    central?.let { (a, b) -> "Your dates (${zone.id}) cover the Central days $a to $b: IEM adds up whole US Central days, so the first and last day can be a few hours off." } ?: "Pick the first and last day, by this phone's calendar.",
                    Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                DateRangePicker(picker, Modifier.height(480.dp), title = null, headline = null, showModeToggle = false)
            }
        },
        confirmButton = {
            TextButton(enabled = central != null && !busy, onClick = {
                val (a, b) = central ?: return@TextButton
                val (opt, cmap) = IemRain.MODES[mode].second
                busy = true; error = null
                scope.launch {
                    try {
                        val r = withContext(Dispatchers.IO) { AppContainer.http.get(IemRain.url(area, opt, cmap, a, b)) }
                        if (r.status == 200 && r.body.size > 8 && r.body[1] == 'P'.code.toByte()) { title = "${IemRain.MODES[mode].first}: ${if (area == "conus") "CONUS" else area}, $a to $b (Central days)"; png = r.body }
                        else error = "IEM could not draw it (HTTP ${r.status})."
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = "IEM could not be reached: ${e.message ?: e.javaClass.simpleName}" }
                    busy = false
                }
            }) { Text(if (busy) "Drawing\u2026" else "Draw") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
