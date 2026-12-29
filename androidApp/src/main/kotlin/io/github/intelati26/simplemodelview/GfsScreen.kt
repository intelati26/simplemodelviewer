package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import simplemodelview.Sector
import simplemodelview.formatUtc
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import simplemodelview.GfsCatalog
import simplemodelview.Grid
import simplemodelview.Product
import simplemodelview.Style
import simplemodelview.WindProducts
import simplemodelview.nbmLoopSpans


/** The GFS page: the Global Forecast System to 16 days, the upper air first. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun GfsScreen(vm: GfsViewModel, onOpen: (String) -> Unit, onRefs: (Long, String, Boolean, String) -> Unit) {
    LocationMarks.watch()
    val s by vm.state.exceptTurns { a, b -> a.copy(cam = b.cam) == b }       // (the globe below reads the camera itself)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var pickSince by remember { mutableStateOf(false) }
    var intoPane by remember { mutableIntStateOf(0) }          // the product menu's 1 / 2 (set when it opens)
    var places by remember { mutableStateOf(false) }
    var rendersOpen by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val renderJobs by AppContainer.renders.jobs.collectAsStateWithLifecycle()
    var soundingStations by remember { mutableStateOf(false) }
    var savingPlace by remember { mutableStateOf(false) }
    var pickDates by remember { mutableStateOf(false) }
    var restartAsk by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { if (vm.importSettings(context.contentResolver, uri)) restartAsk = true }
    }
    LifecycleResumeEffect(Unit) { vm.refreshIfStale(); val watch = vm.watchLate(); vm.promptForContact(); AppContainer.outlook.refreshIfStale(); onPauseOrDispose { watch.cancel() } }
    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) { vm.setDark(dark) }
    val colorsVersion by ColorChoices.version.collectAsStateWithLifecycle()
    val colorsAtStart = remember { colorsVersion }
    LaunchedEffect(colorsVersion) { if (colorsVersion != colorsAtStart) vm.colorsChanged() }
    val mapBackground = if (dark) Color(0xFF202428) else Color(0xFFEDEFF2)
    val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
    // the level and color chips look at the wind products of every level and color
    val windProducts = remember {
        (GfsCatalog.levels + WindProducts.STACK).flatMap { l -> WindProducts.colors.mapNotNull { c -> GfsCatalog.windId(l, c.key) } }.map { Product(it, "", "", Style(), false, null, Grid.REFS) }
    }

    var topPx by remember { mutableIntStateOf(0) }       // the heights of the strips floating over the map: the compare's panes fit between them
    var bottomPx by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    // the other model's picture stays covered until the new one is drawn, not only made (a slow GPU takes a while; without one, half a second is enough)
    val coverSwitch by androidx.compose.runtime.produceState(false, s.switching) {
        if (s.switching) { value = true; return@produceState }
        if (!value) return@produceState
        val made = android.os.SystemClock.elapsedRealtime()
        kotlinx.coroutines.withTimeoutOrNull(20_000) {
            while (true) {
                kotlinx.coroutines.delay(50)
                val drawn = Timings.drawnSince(100) ?: continue
                if (drawn >= made || android.os.SystemClock.elapsedRealtime() - made > 500) break
            }
        }
        value = false
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(mapBackground)) {
        // landscape and tablets: the controls are a column on the left and the map fills the rest
        val wide = maxWidth >= 720.dp && maxWidth > maxHeight
        LaunchedEffect(wide) { if (wide) { topPx = 0; bottomPx = 0 } }
        Box(Modifier.fillMaxSize().padding(start = if (wide && !MinimalUi.on) 380.dp else 0.dp), contentAlignment = Alignment.Center) {
            val bitmap = s.map
            when {
                s.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(s.error!!, color = MaterialTheme.colorScheme.error)
                    Button(onClick = vm::load, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
                }
                s.globe -> Live(vm.state) { s -> GlobeSurface(s.map, s.cam, s.tapLatLon, "GFS globe", onSize = vm::setGlobeSize, onGesture = vm::globeGesture, onTap = vm::onGlobeTap, polar = s.polar, onPolarGesture = vm::polarGesture, particles = s.gpuParticles, gpuLines = vm.globeGpuLines(s) + s.globeContours + s.globeBarbs, gpuFields = listOfNotNull(s.globeField), under = s.globeUnder, mapCam = s.mapCam, mapPolar = s.mapPolar, loading = gfsName(s.product).takeIf { s.busy }) }
                bitmap != null && s.compare && (s.paneB != null || s.paneBLoading) && s.other != null && !s.playing ->
                    ComparePanes(Modifier.padding(top = (if (MinimalUi.on) minimalCompareTop() else with(density) { topPx.toDp() }), bottom = (if (MinimalUi.on) minimalCompareBottom() else with(density) { bottomPx.toDp() })), bitmap, s.paneB, s.title + (if (s.otherCycle != null && !s.history) s.cycle?.let { c -> " \u00B7 ${c.shortLabel} f${s.file?.leadHours}" }.orEmpty() else ""), s.titleB ?: gfsName(s.other?.product.orEmpty()), mapBackground, s.crosshair, s.detail, vm::setViewport, vm::onTap, vm::onTap, s.focus, vm::focusApplied, s.activePane, vm::selectPane, loadingA = gfsName(s.product).takeIf { s.busy }, loadingB = gfsName(s.other?.product.orEmpty()).takeIf { s.busy || (s.paneBLoading && s.error == null) },
                        gpuA = vm.gpuLayers()?.let { GpuPane(it, listOfNotNull(s.gpuField), vm.gpuText()) }, gpuB = s.gpuB, onGpuFailed = vm::gpuFailed)
                bitmap != null -> {
                    ZoomableMap(bitmap, s.crosshair, "GFS map", detail = s.detail, onViewport = vm::setViewport, onTap = vm::onTap, focus = s.focus, onFocusApplied = vm::focusApplied, gpuLayers = vm.gpuLayers(), gpuField = s.gpuField, gpuFields = s.gpuFields, gpuParticles = s.gpuParticles, gpuText = vm.gpuText(), onGpuFailed = vm::gpuFailed)
                    LoadingCover(gfsName(s.product).takeIf { s.busy && !s.playing && !s.switching })
                }
                else -> BusySpinner(big = true)
            }
            // over the globe too: until the new picture is there, the old one is the other model's
            if (s.error == null) LoadingCover((if (s.aifs) "AIFS" else "GFS").takeIf { coverSwitch && s.map != null })
        }
        val head: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                ModelHeader(
                    page = "gfs", onOpen = onOpen, bare = true, inline = true,
                    top = {
                    var productMenu by remember { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        AssistChip(onClick = { intoPane = if (s.compare) s.activePane else 0; productMenu = true }, label = { Text((if (s.compare && s.activePane == 1) s.titleB.orEmpty().ifEmpty { s.title } else s.title).ifEmpty { "Product" }, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                        if (productMenu) ModelProductPicker(
                            if (s.aifs) simplemodelview.AifsCatalog.products else GfsCatalog.surface, extra = listOf("hw" to "Heights and winds (250 to 850 mb)"), current = if (vm.activePick(s).product == "hw") "hw" else vm.activePick(s).product,
                            favorites = s.favorites, onToggle = vm::toggleFavorite, onDismiss = { productMenu = false },
                            onPick = { id -> productMenu = false; vm.usePane(intoPane); if (id == "hw") vm.pickHeightsAndWinds() else vm.pickSurface(id) },
                            topItem = {
                                if (!AppMode.simple && !s.globe) PaneNumbers(intoPane) { intoPane = it }
                                if (!s.aifs) TextButton(onClick = { productMenu = false; pickSince = true }) { Text("Precipitation since a date and time\u2026") }
                            },
                        )
                    }
                    },
                    product = {
                        Column(Modifier.fillMaxWidth()) {
                            androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                                androidx.compose.material3.FilterChip(!s.aifs, { vm.setAifs(false) }, label = { Text("GFS") }, modifier = Modifier.height(32.dp))
                                androidx.compose.material3.FilterChip(s.aifs, { vm.setAifs(true) }, label = { Text("AIFS") }, modifier = Modifier.height(32.dp))
                            }
                vm.activePick(s).let { ap -> if (ap.product == "hw") WindChooser(if (!s.aifs) windProducts else windProducts.filter { p -> simplemodelview.WindProducts.parse(p.id)?.let { (l, c) -> simplemodelview.AifsOpenData.has(l, c.key) } ?: true }, ap.level, ap.color, vm::pickLevel, vm::pickColor, vorticity = !s.aifs && s.vorticity, onVorticity = if (s.aifs) null else vm::setVorticity,
                otherLabel = "REFS, same time", onOther = s.file?.valid?.let { valid -> { onRefs(valid, ap.color, s.vorticity || ap.color == "absv", s.sector.name) } }) }
                        }
                    },
                    menu = {
                    var more by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { more = true }, modifier = Modifier.height(ButtonSize.height).widthIn(min = ButtonSize.width), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("⋮", fontSize = 22.sp) }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            if (s.compare) DropdownMenuItem(text = { Text("Swap the two panes") }, onClick = { more = false; vm.swapPanes() })
                            if (s.compare && !AppMode.simple) DropdownMenuItem(text = { Text(if (s.diff) "Show the lower pane itself" else "Show 1 minus 2 in the lower pane") }, onClick = { more = false; vm.setDifference(!s.diff) })
                            if (!s.aifs) DropdownMenuItem(text = { Text(if (s.compare) "One picture" else if (s.globe) "Compare (on the nearest region)" else "Compare two products") }, enabled = s.compare || s.other != null, onClick = { more = false; vm.setCompare(!s.compare) })
                            if (s.frames.size > 1) DropdownMenuItem(text = { Text(if (s.history) "Save the history loop (video)" else "Save the loop (video)") }, onClick = {
                                more = false
                                // made in the background from what is shown now (the page can be used meanwhile): the share sheet opens when it is done
                                AppContainer.renders.enqueueLoop("GFS loop · ${s.title}", vm::reportNotice) { progress -> vm.buildLoopFile(ShareArea.Whole, AppContainer.videoSize, progress) }
                            })
                            if (renderJobs.isNotEmpty()) DropdownMenuItem(text = { Text("Renders (${renderJobs.size})") }, onClick = { more = false; rendersOpen = true })
                            if (!AppMode.simple) DropdownMenuItem(text = { Text(if (s.tapLatLon != null) "Sounding stations near the crosshair" else "Sounding stations (tap the map first)") }, enabled = s.tapLatLon != null, onClick = { more = false; soundingStations = true })
                            DropdownMenuItem(text = { Text("Places") }, onClick = { more = false; places = true })
                            DropdownMenuItem(text = { Text("Settings") }, onClick = { more = false; settings = true })
                            DropdownMenuItem(text = { Text("About") }, onClick = { more = false; about = true })
                        }
                    }
                    },
                    timeText = s.file?.let { LocalTimes.frame(it) + "   frame ${s.index + 1}/${s.frames.size}" + (s.source?.let { src -> "   \u00B7 " + src } ?: "") } ?: "",
                    busy = s.busy && s.map != null,
                    run = {
                    var runMenu by remember { mutableStateOf(false) }
                    Box {
                        AssistChip(onClick = { runMenu = true }, label = { Text(if (s.history) (s.historyRange?.let { r -> formatUtc(r.first).take(10) + "…" } ?: "History ${s.historyDays} d") else if (s.compare && s.activePane == 1 && s.other != null && s.otherCycle != null) "Run " + s.otherCycle!!.shortLabel + " · lower" else s.cycle?.let { "Run " + it.shortLabel + if (s.following) "" else " · set" } ?: "Run") }, modifier = Modifier.chipSize())
                        DropdownMenu(expanded = runMenu, onDismissRequest = { runMenu = false }) {
                            DropdownMenuItem(text = { Text("Newest run") }, onClick = { runMenu = false; vm.pickCycleActive(null) })
                            for (c in s.cycles) DropdownMenuItem(text = { Text(c.label) }, onClick = { runMenu = false; vm.pickCycleActive(c) })
                            if (!s.aifs) {
                            androidx.compose.material3.HorizontalDivider()
                            for (d in listOf(2, 5, 10, 30, 90, 365)) DropdownMenuItem(text = { Text("History: the past " + (if (d == 365) "year" else "$d days") + if (d > 80) " (daily)" else "") }, onClick = { runMenu = false; vm.setHistory(d) })
                            DropdownMenuItem(text = { Text("History: pick dates (back to 2021-03-23)") }, onClick = { runMenu = false; pickDates = true })
                            }
                        }
                    }
                    },
                    sector = s.sector.name,
                    region = {
                    var sectorMenu by remember { mutableStateOf(false) }
                    var sectorPage by remember { mutableIntStateOf(0) }
                    var regionPicker by remember { mutableStateOf(false) }
                    // the regions are the same on every page (the shared area chooser with its map)
                    if (regionPicker) SectorPicker(
                        if (s.globe) "Globe" else s.sector.name, Sector.all, onGlobe = null, onMapHere = null,
                        onPick = { regionPicker = false; if (s.globe) vm.zoomGlobeTo(it) else vm.pickSector(it) }, onDismiss = { regionPicker = false },
                    )
                    Box {
                        TextButton(onClick = { sectorMenu = true }, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 8.dp)) { Text((if (s.polar != null) (if (s.polar?.north == true) "N polar" else "S polar") else if (s.globe) "Globe" else s.sector.name) + " ▾", maxLines = 1) }
                        DropdownMenu(expanded = sectorMenu, onDismissRequest = { sectorMenu = false; sectorPage = 0 }) {
                            val wide = GFS_SECTORS.take(4)
                            when (sectorPage) {
                                1 -> {
                                    DropdownMenuItem(text = { Text("‹ Views") }, onClick = { sectorPage = 0 })
                                    DropdownMenuItem(text = { Text("Globe over the north pole") }, onClick = { sectorMenu = false; sectorPage = 0; vm.setGlobePole(true) })
                                    DropdownMenuItem(text = { Text("Globe over the south pole") }, onClick = { sectorMenu = false; sectorPage = 0; vm.setGlobePole(false) })
                                    DropdownMenuItem(text = { Text("North polar map") }, onClick = { sectorMenu = false; sectorPage = 0; vm.setPolar(true) })
                                    DropdownMenuItem(text = { Text("South polar map") }, onClick = { sectorMenu = false; sectorPage = 0; vm.setPolar(false) })
                                }
                                else -> {
                                    if (s.globe && s.polar == null) DropdownMenuItem(text = { Text("Map of this view") }, onClick = { sectorMenu = false; vm.showMapHere() })
                                    DropdownMenuItem(text = { Text("Globe") }, onClick = { sectorMenu = false; vm.setGlobe(true) })
                                    if (s.globe && s.polar == null && !s.aifs) {
                                        if (!s.worldwide) DropdownMenuItem(text = { Text("Worldwide view (1°, 3-hourly)") }, onClick = { sectorMenu = false; vm.setWorldwide(true) })
                                        else DropdownMenuItem(text = { Text("Back to the cropped view (0.25°)") }, onClick = { sectorMenu = false; vm.setWorldwide(false) })
                                    }
                                    if (!s.aifs) DropdownMenuItem(text = { Text("Poles ›") }, onClick = { sectorPage = 1 })
                                    // the country opens the shared area chooser (CONUS and its regions); the wide views are picked here
                                    for (sector in wide) {
                                        if (sector.name == "CONUS") DropdownMenuItem(text = { Text("CONUS ›") }, onClick = { sectorMenu = false; regionPicker = true })
                                        else DropdownMenuItem(text = { Text(sector.name) }, onClick = { sectorMenu = false; if (s.globe) vm.zoomGlobeTo(sector) else vm.pickSector(sector) })
                                    }
                                }
                            }
}
                    }
                    },
                    timeShort = s.file?.let { f -> modelTimeShort(f.valid, f.leadHours, "${s.index + 1}/${s.frames.size}") }.orEmpty(),
                    onSector = { if (s.globe) vm.zoomGlobeTo(it) else vm.pickSector(it) }, canShare = s.map != null, onShare = { sharing = true },
                    notice = s.notice, onDismissNotice = vm::dismissNotice, status = s.loadStatus, extra = { s.late?.takeIf { !s.aifs }?.let { LateLine(it) } },
                )
            }
        }
        val readoutBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            ModelReadout(s.readout, if (s.tapLatLon != null) ({ savingPlace = true }) else null, vm::clearTap)
        }
        val controlsBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            MapLayersRow(PageMapFeatures.GFS, s.file?.valid, s.settings.contours, info = { FileInfo(s.cycle?.label, s.file?.uploaded, s.cycle?.epoch) }) { vm.setSettings(s.settings.copy(contours = it)) }
            TimingsLine(s.settings.showTimings)
            s.style?.let { Legend(it, emptyList()) }
            if (s.compare && s.paneB != null) s.styleB?.let { Legend(it, emptyList()) }
            if (s.frames.size > 1) {
                ModelTimeControls(
                    s.frames, s.index, s.playing, s.loopSpanHours, s.loopTimes != null, vm.upperAir(s), vm::pickIndex, vm::togglePlay, vm::setLoopSpan, vm::setLoopTimes, { vm.loopWindowFor(s) }, vm::restartLoop,
                )
            }
            s.prefetch?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                }
        val foot: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = { readoutBlock(); controlsBlock() }
        ModelLayout(
            wide = wide, head = head, foot = foot, onTopHeight = { topPx = it }, onBottomHeight = { bottomPx = it },
            minimal = {
                MinimalChrome(
            s.file?.let { LocalTimes.frame(it) + "  ${s.index + 1}/${s.frames.size}" } ?: "", s.busy && s.map != null, panel, readoutBlock, { head(); controlsBlock() }, page = "gfs", onOpenPage = onOpen,
            onStep = { d -> simplemodelview.stepNeighbor(TimeStep.frames(s.frames.map { it.valid }, vm.upperAir(s)), s.index, d)?.let(vm::pickIndex) },
            canBack = simplemodelview.stepNeighbor(TimeStep.frames(s.frames.map { it.valid }, vm.upperAir(s)), s.index, -1) != null, canForward = simplemodelview.stepNeighbor(TimeStep.frames(s.frames.map { it.valid }, vm.upperAir(s)), s.index, 1) != null, step = { TimeStepMenu(vm.upperAir(s), s.frames.map { it.valid }, vm::restartLoop) },
        )
            },
        )
    }

    if (sharing) ModelShareDialog(
        sector = s.sector.name, canLoop = s.frames.size > 1, globe = s.globe, comparing = s.compare && s.other != null, mesoAreas = false, estimate = vm::estimateLoopMegabytes,
        makePicture = vm::buildShareFile, makeLoop = vm::buildLoopFile, loopTitle = "GFS loop · ${s.title}", onNotice = vm::reportNotice,
        disclaimer = (if (s.aifs) "Data: " + simplemodelview.AifsCatalog.CREDIT else "Data: NOAA GFS") + ". Experimental viewer, not a warning or decision-support tool.", onDismiss = { sharing = false },
    )
    if (savingPlace) s.tapLatLon?.let { (lat, lon) ->
        var name by remember { mutableStateOf(simplemodelview.placeLabel(lat, lon)) }
        AlertDialog(
            onDismissRequest = { savingPlace = false },
            title = { Text("Save place") },
            text = { androidx.compose.material3.OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(onClick = { AppContainer.places.save(name.trim(), lat, lon); savingPlace = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { savingPlace = false }) { Text("Cancel") } },
        )
    }
    val live = rememberLiveControl { vm.goToPlace(it, follow = true) }
    if (soundingStations) s.tapLatLon?.let { (la, lo) -> SoundingStationsDialog(la, lo) { soundingStations = false } }
    if (places) PlacesDialog(s.places, onDismiss = { places = false }, onGo = { places = false; vm.goToPlace(it) }, onDelete = AppContainer.places::delete, live = live, onEdit = AppContainer.places::edit, read = vm::readAt, marked = s.tapLatLon)

    if (pickSince) {
        val now = System.currentTimeMillis()
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = (now - 86_400_000L) / 86_400_000L * 86_400_000L,
            selectableDates = object : androidx.compose.material3.SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in (simplemodelview.GfsHistory.FIRST_RUN * 1000L - 86_400_000L)..now
            },
        )
        var hour by remember { mutableIntStateOf(0) }
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { pickSince = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = { val d = state.selectedDateMillis ?: return@TextButton; pickSince = false; vm.usePane(intoPane); vm.pickPrecipSince(d / 1000L + hour * 3600L) },
                ) { Text("Show") }
            },
            dismissButton = { TextButton(onClick = { pickSince = false }) { Text("Cancel") } },
        ) {
            androidx.compose.material3.DatePicker(state, modifier = Modifier.weight(1f, fill = false), title = { Text("Precipitation from … to the time shown", Modifier.padding(start = 24.dp, top = 16.dp)) })
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Run time (UTC)", Modifier.padding(end = 8.dp))
                for (h in listOf(0, 6, 12, 18)) androidx.compose.material3.FilterChip(selected = hour == h, onClick = { hour = h }, label = { Text("%02dZ".format(h)) }, modifier = Modifier.padding(end = 6.dp))
            }
        }
    }

    if (pickDates) DateRangeDialog(
        "Analyses from … to …", first = simplemodelview.GfsHistory.FIRST_RUN - 86_400L, lastHour = 18,      // the end day's runs are included
        onPick = { pickDates = false; vm.setHistoryRange(it.first, it.second) }, onDismiss = { pickDates = false },
    )

    if (rendersOpen) RendersDialog { rendersOpen = false }
    if (s.contactPrompt) ContactDialog(
        onSave = { vm.setSettings(s.settings.copy(contactEmail = it)); vm.dismissContactPrompt() }, onNotNow = vm::dismissContactPrompt,
        provider = "NOAA", server = "NOAA's servers",
        onImport = { vm.dismissContactPrompt(); importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
    )
    if (restartAsk) RestartDialog(onLater = { restartAsk = false })
    if (settings) AppSettingsDialog(onDismiss = { settings = false }, onChange = vm::setSettings)
    if (about) AboutDialog("About the GFS page", { about = false },
        "The Global Forecast System (0.25 degrees, a run every six hours to 16 days) from NOAA's open data on AWS (noaa-gfs-bdp-pds). Only the fields shown are downloaded " +
            "(about 0.5 to 0.8 MB each), and kept on the device.\n\nHeights and winds: height contours and wind barbs at the level you choose over the color you choose.\n\n" +
            "Not affiliated with or endorsed by NOAA or the NWS. Experimental viewing only: do not use it for safety decisions; follow official NWS products.",
    )
}

/** The name of a pick's product for the loading label: the surface product's title, else the heights and winds. */
private fun gfsName(product: String): String = simplemodelview.GfsCatalog.surfaceById(product)?.title ?: if (product == simplemodelview.GfsHistory.SINCE_ID) "precipitation" else "heights and winds"
