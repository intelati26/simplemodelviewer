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
import androidx.compose.runtime.mutableIntStateOf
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

private const val HOURLY_DISCLAIMER = "Data: NOAA HRRR and RRFS (hourly runs). Experimental viewer, not a warning or decision-support tool."
private const val MPAS_DISCLAIMER = "Data: NOAA NSSL, experimental MPAS. Experimental viewer, not a warning or decision-support tool."
private fun disclaimer(model: HourlyModel) = if (model.mpas != null) MPAS_DISCLAIMER else HOURLY_DISCLAIMER

/** The hourly models page: HRRR or RRFS, the newest runs, hours 1 to 18, and the GFS page's surface products, over the same map as the other pages. */
@Composable
internal fun HourlyScreen(vm: HourlyViewModel, onOpen: (String) -> Unit, onRefs: (valid: Long, color: String, sector: String) -> Unit) {
    LocationMarks.watch()
    val s by vm.state.exceptTurns { a, b -> a.copy(cam = b.cam) == b }       // (the globe below reads the camera itself)
    LifecycleResumeEffect(Unit) { vm.refreshIfStale(); val watch = vm.watchLate(); onPauseOrDispose { watch.cancel() } }
    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) { vm.setDark(dark) }
    val colorsVersion by ColorChoices.version.collectAsStateWithLifecycle()
    val colorsAtStart = remember { colorsVersion }
    LaunchedEffect(colorsVersion) { if (colorsVersion != colorsAtStart) vm.colorsChanged() }
    val mapBackground = if (dark) Color(0xFF202428) else Color(0xFFEDEFF2)
    val density = androidx.compose.ui.platform.LocalDensity.current
    var topPx by remember { mutableIntStateOf(0) }; var bottomPx by remember { mutableIntStateOf(0) }       // the controls over the map: the globe centers its data between them, a compare fits its panes
    var productMenu by remember { mutableStateOf(false) }
    var runMenu by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var savingPlace by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(mapBackground)) {
        val wide = maxWidth >= 720.dp && maxWidth > maxHeight
        Box(Modifier.fillMaxSize().padding(start = if (wide && !MinimalUi.on) 380.dp else 0.dp), contentAlignment = Alignment.Center) {
        val bitmap = s.map
        when {
            s.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Text(s.error!!, color = MaterialTheme.colorScheme.error)
                Button(onClick = vm::load, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
            }
            s.globe -> Live(vm.state) { s -> GlobeSurface(s.map, s.cam, s.tapLatLon, "HRRR and RRFS globe", onSize = vm::setGlobeSize, onGesture = vm::globeGesture, onTap = vm::onGlobeTap, gpuLines = vm.globeGpuLines(s) + s.globeContours + s.globeBarbs, gpuFields = listOfNotNull(s.globeField, s.globeUhFill), under = s.globeUnder, mapCam = s.mapCam, loading = s.product.title.takeIf { s.busy }) }
            bitmap != null && s.compare && (s.paneB != null || s.paneBLoading) && !s.playing ->
                ComparePanes(
                    Modifier.padding(top = (if (MinimalUi.on) minimalCompareTop() else with(density) { topPx.toDp() }), bottom = (if (MinimalUi.on) minimalCompareBottom() else with(density) { bottomPx.toDp() })),
                    bitmap, s.paneB, "${s.model.title} \u00B7 ${s.product.title}", s.titleB ?: s.beside.title(s.model), mapBackground, s.crosshair, s.detail, vm::setViewport, vm::onTap, vm::onTap, s.focus, vm::focusApplied,
                    loadingA = s.product.title.takeIf { s.busy }, loadingB = s.beside.title(s.model).takeIf { s.busy || (s.paneBLoading && s.error == null) },
                    gpuA = vm.gpuLayers()?.let { layers -> GpuPane(layers, if (s.gpuFields.isNotEmpty()) s.gpuFields else listOfNotNull(s.gpuField), vm.gpuText()) }, gpuB = s.gpuB, onGpuFailed = vm::gpuFailed,
                )
            bitmap != null -> {
                ZoomableMap(bitmap, s.crosshair, "HRRR and RRFS map", detail = s.detail, onViewport = vm::setViewport, onTap = vm::onTap, focus = s.focus, onFocusApplied = vm::focusApplied, gpuLayers = vm.gpuLayers(), gpuField = s.gpuField, gpuFields = s.gpuFields, gpuText = vm.gpuText(), onGpuFailed = vm::gpuFailed)
                LoadingCover(s.product.title.takeIf { s.busy })
            }
            else -> BusySpinner(big = true)
        }
        }
        val head: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            ModelHeader(
                page = "hourly", onOpen = onOpen, bare = true, inline = true,
                top = {
                    // two models are two buttons; with NSSL's MPAS runs on there are four, one button with a menu
                    if (!mpasOn()) for (m in HourlyModel.noaa) FilterChip(s.model == m, { vm.pickModel(m) }, label = { Text(m.title) })
                    else Box {
                        var open by remember { mutableStateOf(false) }
                        AssistChip(onClick = { open = true }, label = { Text(s.model.title + " \u25BE", maxLines = 1) }, modifier = Modifier.chipSize())
                        DropdownMenu(open, { open = false }) {
                            for (m in HourlyModel.entries) DropdownMenuItem(text = { Text(m.title + if (m.mpas != null) "  (NSSL, experimental; storms only)" else "") }, onClick = { open = false; vm.pickModel(m) })
                        }
                    }
                    Box(Modifier.weight(1f))
                },
                product = {
                    // the same picker as the GFS page: the heights and winds are one entry ("hw") and its level and color choices are the shared WindChooser's
                    val windProducts = s.products.filter { it.pressureFile }
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth()) {
                            AssistChip(onClick = { productMenu = true }, label = { Text(s.product.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.fillMaxWidth())
                            if (productMenu) ModelProductPicker(
                                s.products.filter { !it.pressureFile }, extra = if (windProducts.isEmpty()) emptyList() else listOf("hw" to "Heights and winds (pressure levels)"),
                                current = if (s.product.pressureFile) "hw" else s.product.id, favorites = s.favorites, onToggle = vm::toggleFavorite, onDismiss = { productMenu = false },
                                onPick = { id -> productMenu = false; if (id == "hw") vm.pickHeightsAndWinds() else s.products.firstOrNull { it.id == id }?.let(vm::pickProduct) },
                            )
                        }
                        if (s.product.pressureFile) WindChooser(
                            windProducts.map { simplemodelview.Product(it.id, it.title, it.group, it.style, false, null, simplemodelview.Grid.REFS) }, simplemodelview.WindProducts.parse(s.product.id)?.first ?: 500, simplemodelview.WindProducts.parse(s.product.id)?.second?.key ?: "speed", vm::pickLevel, vm::pickColor,
                            otherLabel = "REFS, same time", onOther = s.lead?.let { s.run?.valid(it) }?.let { valid -> { onRefs(valid, simplemodelview.WindProducts.parse(s.product.id)?.second?.key ?: "speed", s.sector.name) } },
                        )
                    }
                },
                timeText = if (s.run != null && s.lead != null) "${LocalTimes.day(s.run!!.valid(s.lead!!))}  (+${s.lead} h)   hour ${s.index + 1}/${s.leads.size}" else "",
                timeShort = if (s.run != null && s.lead != null) modelTimeShort(s.run!!.valid(s.lead!!), s.lead!!, "${s.index + 1}/${s.leads.size}") else emptyList(),
                busy = s.busy && s.map != null,
                run = {
                    Box {
                        AssistChip(onClick = { runMenu = true }, label = { Text(s.run?.let { "Run " + (if (it.model.mpas != null) "${it.day.substring(4, 6)}/${it.day.substring(6)} " else "") + it.label.substringAfterLast(' ') } ?: "Run") }, modifier = Modifier.chipSize())
                        DropdownMenu(runMenu, { runMenu = false }) {
                            val now = System.currentTimeMillis() / 1000
                            s.nextRun?.text(now) { LocalTimes.clock(it, now) }?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            for (r in s.runs) DropdownMenuItem(text = { Text(r.label + if (r.hasHourlyFiles) "" else "  (surface only)") }, onClick = { runMenu = false; vm.pickRun(r) })
                        }
                    }
                },
                sector = if (s.globe) "Globe" else s.sector.name, onSector = { if (s.globe) vm.zoomGlobeTo(it) else vm.pickSector(it) },
                region = { SectorMenu(if (s.globe) "Globe" else s.sector.name, onGlobe = { vm.setGlobe(true) }, onPick = { if (s.globe) vm.zoomGlobeTo(it) else vm.pickSector(it) }, onMapHere = if (s.globe) vm::showMapHere else null) },
                canShare = s.map != null, onShare = { sharing = true }, shareOnRow = false, notice = s.notice, onDismissNotice = vm::dismissNotice,
                onReload = vm::load, status = s.status, extra = { s.late?.let { LateLine(it) } },
                menu = {
                    SettingsMenuButton(onChange = vm::setSettings) { close ->
                        val refs = simplemodelview.HourlyBeside.refsProduct(s.product.id)
                        if (s.compare) {
                            DropdownMenuItem(text = { Text("One picture") }, onClick = { close(); vm.compareWith(null) })
                            // (members' storms are not a field to subtract)
                            if (s.beside != simplemodelview.HourlyBeside.REFS || refs?.contains("_pb_") == false)
                                DropdownMenuItem(text = { Text(if (s.diff) "Show ${s.beside.title(s.model)} itself" else "Show ${s.model.title} minus ${s.beside.title(s.model)}") }, onClick = { close(); vm.setDifference(!s.diff) })
                        }
                        for (b in simplemodelview.HourlyBeside.entries) if (!(s.compare && s.beside == b) && (b != simplemodelview.HourlyBeside.REFS || refs != null))
                            DropdownMenuItem(text = { Text("Compare with ${b.title(s.model)}") }, onClick = { close(); vm.compareWith(b) })
                        // (not on the row: large text and the date on an MPAS run's button need its room)
                        DropdownMenuItem(text = { Text("Share") }, enabled = s.map != null, onClick = { close(); sharing = true })
                        DropdownMenuItem(text = { Text("Places") }, onClick = { close(); places = true })
                        DropdownMenuItem(text = { Text("About") }, onClick = { close(); about = true })
                    }
                },
            )
        }
        val readoutBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            ModelReadout(s.readout, if (s.tapLatLon != null) ({ savingPlace = true }) else null, vm::clearTap)
        }
        val controlsBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            MapLayersRow(PageMapFeatures.HOURLY, s.lead?.let { s.run?.valid(it) }, s.contours, info = { FileInfo(s.run?.label, s.uploads[s.lead], s.run?.epoch, s.nextRun) }, onContours = vm::setContours)
            TimingsLine(s.settings.showTimings)
            Column {
                s.style?.let { Legend(it, emptyList()) }
                // the same time controls as the GFS page: the time list and slider, the loop span and range, Play and the steps
                if (s.leads.size > 1) ModelTimeControls(
                    s.frames, s.index, s.playing, s.loopSpanHours, s.loopTimes != null, vm.upperAir(s), vm::pickIndex, vm::togglePlay, vm::setLoopSpan, vm::setLoopTimes, { vm.loopWindowFor(s) }, vm::restartLoop,
                )
                s.prefetch?.let { androidx.compose.material3.LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            }
        }
        val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
        ModelLayout(
            wide = wide, head = head, foot = { readoutBlock(); controlsBlock() }, onTopHeight = { topPx = it; vm.setGlobeInsets(topPx, bottomPx) }, onBottomHeight = { bottomPx = it; vm.setGlobeInsets(topPx, bottomPx) },
            minimal = {
                MinimalChrome(
                    if (s.run != null && s.lead != null) "${LocalTimes.day(s.run!!.valid(s.lead!!))}  ${s.index + 1}/${s.leads.size}" else "", s.busy && s.map != null, panel, readoutBlock, { head(); controlsBlock() },
                    page = "hourly", onOpenPage = onOpen,
                    onStep = { d -> vm.pickIndex(s.index + d) }, canBack = s.index > 0, canForward = s.index < s.leads.size - 1,
                )
            },
        )
    }
    if (savingPlace) s.tapLatLon?.let { (lat, lon) ->
        var name by remember { mutableStateOf(simplemodelview.placeLabel(lat, lon)) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { savingPlace = false },
            title = { Text("Save place") },
            text = { androidx.compose.material3.OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(onClick = { AppContainer.places.save(name.trim(), lat, lon); savingPlace = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { savingPlace = false }) { Text("Cancel") } },
        )
    }
    val live = rememberLiveControl { vm.goToPlace(it, follow = true) }
    if (places) PlacesDialog(s.places, onDismiss = { places = false }, onGo = { places = false; vm.goToPlace(it) }, onDelete = AppContainer.places::delete, live = live, onEdit = AppContainer.places::edit, read = vm::readAt, marked = s.tapLatLon)
    if (about) AboutDialog("About the hourly models page", { about = false },
        "HRRR (the High-Resolution Rapid Refresh) and RRFS (the Rapid Refresh Forecast System) from NOAA, read from NOAA's open data on AWS (noaa-hrrr-bdp-pds, noaa-rrfs-ops-pds). " +
            "With the MPAS switch in Settings on: MPAS-RN and MPAS-HT2, experimental runs of NOAA's National Severe Storms Laboratory at 00Z and 12Z, posted 8 to 15 hours after they start. " +
            "A new run starts every hour; hours 1 to 18 (more on some runs) are shown, over the contiguous US.\n\n" +
            "Not affiliated with or endorsed by NOAA or the NWS. Experimental viewing only: do not use it for warnings or safety decisions; follow official NWS products.",
    )
    if (sharing) ModelShareDialog(
        sector = s.sector.name, canLoop = s.leads.size > 1, comparing = s.compare, estimate = vm::estimateLoopMegabytes, makePicture = vm::buildShareFile, makeLoop = vm::buildLoopFile,
        loopTitle = "${s.model.title} loop · ${s.product.title}", onNotice = vm::reportNotice, disclaimer = disclaimer(s.model), onDismiss = { sharing = false },
    )
}
