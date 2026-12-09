package io.github.intelati26.simplemodelview

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import simplemodelview.HourlyModel
import simplemodelview.Sector
import simplemodelview.formatUtc

private const val HOURLY_DISCLAIMER = "Data: NOAA HRRR and RRFS (hourly runs). Experimental viewer, not a warning or decision-support tool."

/** The hourly models page: HRRR or RRFS, the newest runs, hours 1 to 18, and the GFS page's surface products, over the same map as the other pages. */
@Composable
internal fun HourlyScreen(vm: HourlyViewModel, onOpen: (String) -> Unit) {
    LocationMarks.watch()
    val s by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) { vm.refreshIfStale(); onPauseOrDispose { } }
    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) { vm.setDark(dark) }
    val mapBackground = if (dark) Color(0xFF202428) else Color(0xFFEDEFF2)
    val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
    var productMenu by remember { mutableStateOf(false) }
    var runMenu by remember { mutableStateOf(false) }
    var regionPicker by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(Modifier.fillMaxSize().background(mapBackground), contentAlignment = Alignment.Center) {
        val bitmap = s.map
        when {
            s.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Text(s.error!!, color = MaterialTheme.colorScheme.error)
                Button(onClick = vm::load, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
            }
            bitmap != null -> {
                ZoomableMap(bitmap, s.crosshair, "HRRR and RRFS map", onViewport = { _, _, _, _ -> }, onTap = vm::onTap)
                LoadingCover(s.product.title.takeIf { s.busy })
            }
            else -> BusySpinner(big = true)
        }
        Column(Modifier.align(Alignment.TopStart).fillMaxWidth().background(panel).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (m in HourlyModel.entries) FilterChip(s.model == m, { vm.pickModel(m) }, label = { Text(m.title) })
                Box(Modifier.weight(1f)) {
                    AssistChip(onClick = { productMenu = true }, label = { Text(s.product.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.fillMaxWidth())
                    DropdownMenu(productMenu, { productMenu = false }) {
                        for (p in s.products) DropdownMenuItem(text = { Text(p.title) }, onClick = { productMenu = false; vm.pickProduct(p) })
                    }
                }
                PanLockButton()
                PageMenu("hourly", onOpen)
            }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val run = s.run
                val lead = s.lead
                Text(
                    if (run != null && lead != null) "${formatUtc(run.valid(lead))}  (+$lead h)   hour ${s.index + 1}/${s.leads.size}" else "",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (s.busy && s.map != null) BusySpinner(Modifier.padding(end = 2.dp))
                Box {
                    AssistChip(onClick = { runMenu = true }, label = { Text(run?.let { "Run " + it.label.substringAfter(' ') } ?: "Run") }, modifier = Modifier.height(32.dp))
                    DropdownMenu(runMenu, { runMenu = false }) {
                        for (r in s.runs) DropdownMenuItem(text = { Text(r.label + if (r.hasHourlyFiles) "" else "  (surface only)") }, onClick = { runMenu = false; vm.pickRun(r) })
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { regionPicker = true }, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 8.dp)) { Text(s.sector.name + " ▾", maxLines = 1) }
                TextButton(onClick = { scope.launch { vm.buildShareFile()?.let { shareFile(context, it, "image/png", "Share map") } } }, enabled = s.map != null, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Share") }
                TextButton(onClick = vm::load, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Now") }
            }
            if (regionPicker) SectorPicker(s.sector.name, Sector.all, onGlobe = null, onMapHere = null, onPick = { regionPicker = false; vm.pickSector(it) }, onDismiss = { regionPicker = false })
            s.status?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(panel).navigationBarsPadding()) {
            s.readout?.let {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = vm::clearTap, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Clear") }
                }
            }
            s.style?.let { Legend(it, emptyList()) }
            if (s.leads.size > 1) {
                CompactSlider(
                    value = s.index.toFloat(), onValueChange = { vm.pickIndex(it.toInt()) },
                    valueRange = 0f..(s.leads.size - 1).toFloat(), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
                TimeStepRow(s.index, s.leads.size, s.playing, vm::togglePlay, vm::pickIndex)
            }
            Text(HOURLY_DISCLAIMER, Modifier.padding(horizontal = 12.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
