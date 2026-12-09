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
    var productMenu by remember { mutableStateOf(false) }
    var runMenu by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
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
        ModelHeader(
            page = "hourly", onOpen = onOpen, modifier = Modifier.align(Alignment.TopStart),
            top = {
                for (m in HourlyModel.entries) FilterChip(s.model == m, { vm.pickModel(m) }, label = { Text(m.title) })
                Box(Modifier.weight(1f))
            },
            product = {
                Box(Modifier.fillMaxWidth()) {
                    AssistChip(onClick = { productMenu = true }, label = { Text(s.product.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.fillMaxWidth())
                    DropdownMenu(productMenu, { productMenu = false }) {
                        for (p in s.products) DropdownMenuItem(text = { Text(p.title) }, onClick = { productMenu = false; vm.pickProduct(p) })
                    }
                }
            },
            timeText = if (s.run != null && s.lead != null) "${formatUtc(s.run!!.valid(s.lead!!))}  (+${s.lead} h)   hour ${s.index + 1}/${s.leads.size}" else "",
            timeShort = if (s.run != null && s.lead != null) listOf("${formatUtc(s.run!!.valid(s.lead!!))} (+${s.lead} h)  ${s.index + 1}/${s.leads.size}", "F${s.lead.toString().padStart(3, '0')}: ${"%02d".format(simplemodelview.civilFromEpoch(s.run!!.valid(s.lead!!))[3])}Z") else emptyList(),
            busy = s.busy && s.map != null,
            run = {
                Box {
                    AssistChip(onClick = { runMenu = true }, label = { Text(s.run?.let { "Run " + it.label.substringAfter(' ') } ?: "Run") }, modifier = Modifier.height(32.dp))
                    DropdownMenu(runMenu, { runMenu = false }) {
                        for (r in s.runs) DropdownMenuItem(text = { Text(r.label + if (r.hasHourlyFiles) "" else "  (surface only)") }, onClick = { runMenu = false; vm.pickRun(r) })
                    }
                }
            },
            sector = s.sector.name, onSector = vm::pickSector,
            canShare = s.map != null, onShare = { sharing = true }, notice = s.notice, onDismissNotice = vm::dismissNotice,
            onReload = vm::load, status = s.status,
        )
        ModelFooter(
            readout = s.readout, onClearReadout = vm::clearTap, style = s.style, index = s.index, count = s.leads.size, playing = s.playing,
            onToggle = vm::togglePlay, onPick = vm::pickIndex, disclaimer = HOURLY_DISCLAIMER, modifier = Modifier.align(Alignment.BottomStart),
        )
    }
    if (sharing) ModelShareDialog(
        sector = s.sector.name, canLoop = s.leads.size > 1, estimate = vm::estimateLoopMegabytes, makePicture = vm::buildShareFile, makeLoop = vm::buildLoopFile,
        loopTitle = "${s.model.title} loop · ${s.product.title}", onNotice = vm::reportNotice, disclaimer = HOURLY_DISCLAIMER, onDismiss = { sharing = false },
    )
}
