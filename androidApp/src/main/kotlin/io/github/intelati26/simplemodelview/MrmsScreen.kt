package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import simplemodelview.WinterRadar
import simplemodelview.Grid
import simplemodelview.Product
import simplemodelview.placeLabel
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontFamily
import simplemodelview.AlertShape
import simplemodelview.MrmsCatalog
import simplemodelview.MrmsProduct
import simplemodelview.fixed
import simplemodelview.styleIn
import simplemodelview.formatAge
import simplemodelview.formatClock
import simplemodelview.formatPlus

private const val MRMS_DISCLAIMER = "Data: NOAA/NSSL MRMS. Experimental viewer, not a warning or decision-support tool."
private const val ANALYSIS_NOTE = "Data: NOAA/NWS surface analysis and NOAA/NSSL MRMS. Experimental viewer, not a warning or decision-support tool."

/** The MRMS page: composite reflectivity, rotation tracks and 24 h rainfall (and variants) over the same map machinery as the REFS page. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun MrmsScreen(vm: MrmsViewModel, onOpen: (String) -> Unit) {
    LocationMarks.watch()
    val s by vm.state.exceptTurns { a, b -> a.copy(cam = b.cam) == b }       // (the globe below reads the camera itself)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf(false) }
    var overlayTree by remember { mutableStateOf(false) }
    var pickRain by remember { mutableStateOf(false) }
    var iemRain by remember { mutableStateOf(false) }
    var overlayPicker by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf(false) }
    var soundingStations by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var pickDates by remember { mutableStateOf(false) }
    var timePicker by remember { mutableStateOf(false) }
    var bigLoop by remember { mutableIntStateOf(0) }          // the frames of a history loop waiting for a yes
    var savingPlace by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val outlookState by AppContainer.outlook.state.collectAsStateWithLifecycle()
    val lightningState by AppContainer.lightning.state.collectAsStateWithLifecycle()
    var lightningLink by remember { mutableStateOf(false) }
    var probSevereLink by remember { mutableStateOf(false) }
    val probSevereState by AppContainer.probSevere.state.collectAsStateWithLifecycle()
    if (probSevereLink) ProbSevereLinkDialog(AppContainer.probSevere.url, onSave = { AppContainer.probSevere.setUrl(it) }, onDismiss = { probSevereLink = false })
    if (lightningLink) LightningLinkDialog(AppContainer.lightning.url, onSave = { AppContainer.lightning.setUrl(it) }, onDismiss = { lightningLink = false })
    var restartAsk by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { if (vm.importSettings(context.contentResolver, uri)) restartAsk = true }
    }
    val stormMotionState by AppContainer.stormMotion.state.collectAsStateWithLifecycle()
    val extrasState by AppContainer.extras.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) { vm.resume(); vm.promptForContact(); AppContainer.outlook.refreshIfStale(); AppContainer.lightning.refreshIfStale(); AppContainer.probSevere.refreshIfStale(); vm.setLive(true); onPauseOrDispose { vm.setLive(false) } }
    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) { vm.setDark(dark) }
    val colorsVersion by ColorChoices.version.collectAsStateWithLifecycle()
    val colorsAtStart = remember { colorsVersion }
    LaunchedEffect(colorsVersion) { if (colorsVersion != colorsAtStart) vm.colorsChanged() }
    val mapBackground = if (dark) Color(0xFF202428) else Color(0xFFEDEFF2)
    val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
    // the catalog as the picker's product type (it groups, searches and stars them like the SPC page does)
    val products = remember { MrmsCatalog.all.map { Product(it.id, it.title, it.group, it.style, false, null, Grid.REFS) } }

    // the heights of the strips floating over the map: the compare's two panes fit between them
    var topPx by remember { mutableIntStateOf(0) }
    var bottomPx by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(mapBackground)) {
        // landscape and tablets: the controls are a column on the left and the map fills the rest; otherwise the map fills the screen
        // and thin translucent strips float over the empty bands above and below it
        val wide = maxWidth >= 720.dp && maxWidth > maxHeight
        LaunchedEffect(wide) { if (wide) { topPx = 0; bottomPx = 0 } }
        Box(Modifier.fillMaxSize().padding(start = if (wide && !MinimalUi.on) 380.dp else 0.dp), contentAlignment = Alignment.Center) {
            val bitmap = s.map
            val card = s.readout?.let {
                TapCard(it, if (s.tapLatLon != null) ({ savingPlace = true }) else null, vm::clearTap, topPx, bottomPx,
                    time = s.file?.let { f -> LocalTimes.clock(f.validTime, System.currentTimeMillis() / 1000) }, source = vm.activeTitle(s),
                    alerts = s.alertHits, onReadAlert = vm::showAlertText,
                    station = s.nearStation?.let { m -> stationLine(m, s.units.celsius) }, onStation = { s.nearStation?.let(vm::openStation) }, reports = s.nearReports)
            }
            when {
                s.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(s.error!!, color = MaterialTheme.colorScheme.error)
                    Button(onClick = vm::load, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
                }
                s.product.analysisId != null && !s.busy && s.file?.validTime in s.missing && bitmap == null ->
                    Text("No analysis file for this time. Step to another one.", Modifier.padding(24.dp))
                s.globe -> Live(vm.state) { s -> GlobeSurface(s.map, s.cam, s.tapLatLon, "MRMS globe", card = card, onSize = vm::setGlobeSize, onGesture = vm::globeGesture, onTap = vm::onGlobeTap, onScrub = vm::onGlobeScrub, gpuLines = vm.globeGpuLines(s) + s.globeBarbs, gpuFields = s.globeFields, gpuText = s.globeText, blank = s.globeBlank, under = s.globeUnder, mapCam = s.mapCam, loading = vm.activeTitle(s).takeIf { s.busy }) }
                // (both panes from the tap on: the lower one fills when its picture is ready, so the tap is seen to have done something)
                bitmap != null && s.compare && s.other != null && !s.playing ->
                    ComparePanes(Modifier.padding(top = (if (MinimalUi.on) minimalCompareTop() else with(density) { topPx.toDp() }), bottom = (if (MinimalUi.on) minimalCompareBottom() else with(density) { bottomPx.toDp() })), bitmap, s.paneB, vm.activeTitle(s.copy(activePane = 0)), s.titleB ?: vm.specTitle(s.other!!), mapBackground, s.crosshair, s.detail, vm::setViewport, vm::onMapTap, vm::onScrub, s.focus, vm::focusApplied, s.activePane, vm::selectPane,
                        loadingA = vm.activeTitle(s.copy(activePane = 0)).takeIf { s.busy && !s.playing }, loadingB = (s.titleB ?: vm.specTitle(s.other!!)).takeIf { !s.playing && (s.busy || s.paneB == null && s.notice == null && s.error == null) },
                        gpuA = vm.gpuLayers()?.takeIf { s.gpuField != null }?.let { GpuPane(it + s.gpuAlerts + s.gpuMarks, s.gpuFields, s.gpuText) },
                        gpuB = vm.gpuLayers()?.takeIf { s.gpuB != null }?.let { GpuPane(it + s.gpuAlerts, listOfNotNull(s.gpuB), s.gpuText) }, onGpuFailed = vm::gpuFailed)
                bitmap != null -> ZoomableMap(bitmap, s.crosshair, "MRMS map", card = card, detail = s.detail, onViewport = vm::setViewport, onTap = vm::onMapTap, onScrub = vm::onScrub, focus = s.focus, onFocusApplied = vm::focusApplied, maxZoom = 24f, gpuLayers = vm.gpuLayers()?.let { it + s.gpuAlerts + s.gpuMarks }, gpuField = s.gpuField, gpuFields = s.gpuFields, gpuParticles = s.gpuParticles, gpuText = s.gpuText, onGpuFailed = vm::gpuFailed)
                else -> BusySpinner(big = true)
            }
            // the card over the map is only for a change of product, when what is under it is the last one's picture: on opening, a refresh or a new time the header's spinner is enough
            val title = vm.activeTitle(s)
            var loaded by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(s.busy, title) { if (!s.busy) loaded = title }
            if (bitmap != null && !(s.compare && s.other != null) && !s.globe) LoadingCover(title.takeIf { s.busy && !s.playing && s.error == null && loaded != null && loaded != title })
        }
        val head: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                // (with the frame spacing chip beside the time the line drops "Valid at" to make room)
                val spacing = s.history == null && s.rainSince == null && simplemodelview.canSpaceFrames(s.product)
                ModelHeader(
                    page = "mrms", onOpen = onOpen, bare = true, inline = true,
                    top = {
                        val (at, stepCount) = vm.stepPosition(s)
                        ProductStepButton(next = false, enabled = at > 0) { vm.stepProduct(-1) }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { picker = true }, modifier = Modifier.weight(1f).chipSize(), shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 4.dp),
                        ) { ShrinkText(simplemodelview.shortProductTitle(vm.activeTitle(s)), MaterialTheme.colorScheme.onSurface) }
                        if (!AppMode.simple) Hint("Flip to the previous product") {
                                                 TextButton(
                                onClick = vm::flipProduct, enabled = s.other != null,
                                modifier = Modifier.height(ButtonSize.height).widthIn(min = ButtonSize.width).semantics { contentDescription = "Flip to the previous product" }, contentPadding = PaddingValues(horizontal = 6.dp),
                            ) { Text("\u21C4", fontSize = 20.sp) }
                                             }
                        ProductStepButton(next = true, enabled = at in 0 until stepCount - 1) { vm.stepProduct(1) }
                    },
                    menu = { MrmsMenu(onShare = if (ButtonSize.compact || s.map == null) null else ({ sharing = true }), onPlaces = { places = true }, onSettings = { settings = true }, onAbout = { about = true }, onRain = { pickRain = true }, onIemRain = { iemRain = true }, compare = s.compare, canCompare = s.other != null, onGlobe = s.globe, onCompare = vm::setCompare, onSwap = vm::swapPanes, canSound = s.tapLatLon != null, onSounding = { soundingStations = true }) },
                    timeText = s.file?.let { "${if (spacing) "" else "Valid at "}${LocalTimes.clock(it.validTime, System.currentTimeMillis() / 1000)}${if (spacing) " " else "   frame "}${s.index + 1}/${s.files.size}" + (if (s.product.analysisId != null && it.validTime in s.missing) "   (no file)" else "") + if (s.live && s.history == null && s.index == s.files.size - 1) if (spacing) " \u25CF" else "   \u25CF live" else "" } ?: "",
                    // (large text or a past date: the words and the live dot go first, then the count, which the time bar shows too)
                    timeShort = s.file?.let { f -> LocalTimes.clock(f.validTime, System.currentTimeMillis() / 1000).let { t -> listOf("$t ${s.index + 1}/${s.files.size}", t) } }.orEmpty(),
                    onTimeClick = { timePicker = true },
                    busy = s.busy && s.map != null,
                    run = {
                        if (spacing) FrameSpacingChip(s.frames15, vm::setFrames15)
                        // the overlays panel: here, so nothing sits over the map for it
                        Hint("Overlays") {
                            TextButton(
                                onClick = { overlayTree = true },
                                modifier = Modifier.height(ButtonSize.height).widthIn(min = if (ButtonSize.compact) 26.dp else ButtonSize.width).semantics { contentDescription = "Overlays" }, contentPadding = PaddingValues(horizontal = 3.dp),
                            ) { LayersIcon() }
                        }
                        // compare in one tap: two panes, one over the other (the menu has it too, with the swap and the difference)
                        if (!AppMode.simple) Hint(if (s.compare) "One picture" else "Compare two products") {
                                                 TextButton(
                                onClick = { (vm::setCompare)(!s.compare) },
                                modifier = Modifier.height(ButtonSize.height).widthIn(min = ButtonSize.width).semantics { contentDescription = if (s.compare) "One picture" else "Compare two products" }, contentPadding = PaddingValues(horizontal = 3.dp),
                            ) { TwoPanes(filled = s.compare, faded = false) }
                                             }
                    },
                    sector = s.sector.name,
                    region = { SectorMenu(if (s.globe) "Globe" else s.sector.name, onGlobe = { vm.setGlobe(true) }, onPick = { if (s.globe) vm.zoomGlobeTo(it) else vm.pickSector(it) }, onMapHere = if (s.globe) vm::showMapHere else null) },
                    onSector = { if (s.globe) vm.zoomGlobeTo(it) else vm.pickSector(it) }, canShare = s.map != null, onShare = { sharing = true }, shareOnRow = ButtonSize.compact,
                    // to the newest frame (out of a history span or a rainfall total too), as on the model pages
                    reloadLabel = "Now", onReload = vm::goToNow,
                    notice = s.notice, onDismissNotice = vm::dismissNotice, status = null,
                    extra = {
                s.rainSince?.let { since ->
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Rainfall since ${formatClock(since, 0)}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                            s.rainInfo?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                        }
                        TextButton(onClick = vm::updateRain, enabled = !s.busy) { Text("Update") }
                        TextButton(onClick = { vm.setRainSince(null) }) { Text("Radar") }
                    }
                }
                // the surface lines in one tap (the same switches as under Overlays): with an analysis field on show, and over the radar while one is on
                if (vm.activeProduct(s).analysisId != null || s.underTLines || s.underDew || s.underRh) Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Lines", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // (each button carries its lines' color: they are the key)
                    val celsius = s.units.celsius
                    for ((label, on, set, color) in listOf(
                        LineButton("T", s.underTLines, vm::setUnderTLines, simplemodelview.Underlay.temperatureSpec(celsius).color),
                        LineButton("Td", s.underDew, vm::setUnderDew, simplemodelview.Underlay.dewpointSpec(celsius).color),
                        LineButton("RH", s.underRh, vm::setUnderRh, simplemodelview.Underlay.humiditySpec().color),
                    )) {
                        val tint = Color(0xFF000000.toInt() or color)
                        androidx.compose.material3.FilterChip(
                            selected = on, onClick = { set(!on) }, label = { Text(label) }, modifier = Modifier.height(30.dp),
                            leadingIcon = { Box(Modifier.size(10.dp).background(tint, androidx.compose.foundation.shape.CircleShape)) },
                            border = androidx.compose.material3.FilterChipDefaults.filterChipBorder(true, on, borderColor = tint.copy(alpha = 0.5f), selectedBorderColor = tint, borderWidth = 1.dp, selectedBorderWidth = 2.dp),
                        )
                    }
                }
                // what an analysis frame being loaded is doing, as the Analysis page said it
                s.loadStatus?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        // what an analysis frame being loaded is doing, as the Analysis page said it
                        s.loadStatus?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    },
                )
            }
        }
        val readoutBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            val alerts: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = { for (shape in s.alertHits.take(3)) AlertCard(shape, seenBefore = remember(shape) { vm.alertSeenBefore(shape) }, onShown = { vm.markAlertSeen(shape) }, onRead = { vm.showAlertText(shape) }) }
            val near: @Composable () -> Unit = {
                s.nearStation?.let { m -> NearStation(m, s.units.celsius) { vm.openStation(m) } }
                NearReports(s.nearReports)
            }
            // the file's times are in the Overlays panel; over the map's strips only what is wrong: a layer that could not be had, a radar whose newest scan has gone old
            s.overlayInfo?.takeIf(::saysMissing)?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium) }
            val unread = unreadLayers(s, outlookState, lightningState, probSevereState, stormMotionState, extrasState) { AppContainer.outlook.choiceFor(it)?.id }
            for (line in unread) Text(line, Modifier.fillMaxWidth().padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium)
            StaleScanLine(s.file?.validTime.takeIf { s.live && s.history == null && s.rainSince == null && s.product.analysisId == null && s.index == s.files.lastIndex }, simplemodelview.staleAfter(s.product))
            // (the bar is left for where there is no one point: a compare's panes, or no crosshair)
            if (if (s.globe) s.tapLatLon == null else s.compare || s.crosshair == null) ModelReadout(s.readout, if (s.tapLatLon != null) ({ savingPlace = true }) else null, vm::clearTap, before = alerts, after = { near() })
            else BackgroundWorkLine()      // (the card beside the point has the watches, warnings, station and reports)
        }
        val controlsBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            vm.activeProduct(s).let { ap -> if (ap.levels.isNotEmpty()) HeightRow(ap, vm::pickLevel) }
            val contoursAvailable = simplemodelview.Contours.specFor(s.product.directory, s.style?.units.orEmpty()) != null
            // "check velocity": the storms over the ProbTor limit at this frame, each with the closest radar scanning now (open its velocity in wX)
            val sitesVersion by AppContainer.radarSites.version.collectAsStateWithLifecycle()
            val frameAt = s.file?.validTime
            if (stormMotionState.checkAt > 0 && frameAt != null) {
                val flagged = remember(stormMotionState.version, stormMotionState.checkAt, frameAt) { AppContainer.stormMotion.flagged(frameAt) }
                val checks = remember(flagged, sitesVersion) { simplemodelview.velocityChecks(flagged, AppContainer.radarSites.sites, stormMotionState.checkAt, System.currentTimeMillis() / 1000) }
                // one row a radar (what to open is the radar): shut, a single line naming them; open, a row each, in a box that scrolls past a few rows, so an outbreak
                // with dozens of flagged storms never pushes the map off the screen
                val groups = remember(checks) { simplemodelview.radarGroups(checks) }
                var open by remember { mutableStateOf(false) }
                val cyan = SpanStyle(color = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF00E5FF) else Color(0xFF00838F), fontWeight = FontWeight.Bold)
                val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                Column(Modifier.fillMaxWidth().clickable(enabled = groups.isNotEmpty()) { open = !open }.padding(horizontal = 12.dp, vertical = if (ButtonSize.compact) 2.dp else 10.dp)) {
                    when {
                        flagged.isEmpty() -> Text(if (!AppContainer.stormMotion.read(frameAt)) (if (stormMotionState.failed) "Check velocity: the storms could not be read" else "Check velocity: reading the storms\u2026") else if (AppContainer.stormMotion.storms(frameAt).isEmpty()) "Check velocity: no ProbSevere storms for this time" else "Check velocity: no storm at ProbTor ${stormMotionState.checkAt}% or more", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        groups.isEmpty() -> Text("Check velocity: ${flagged.size} storm${if (flagged.size == 1) "" else "s"} at ProbTor ${stormMotionState.checkAt}%+, finding the working radars…", style = MaterialTheme.typography.labelSmall)
                        !open -> Text(
                            buildAnnotatedString {
                                append(if (groups.size > 1) "▸ " else "")
                                // the strongest first, in amber from 30 %: about 1 in 4 of those had a tornado, against 1 in 9 from 10 %
                                val highest = groups.maxOf { it.topProbTor }
                                withStyle(SpanStyle(color = if (highest >= 30) Color(0xFFE08A00) else quiet, fontWeight = FontWeight.Bold)) { append("max $highest%") }
                                append("  ")
                                groups.forEachIndexed { i, g ->
                                    if (i > 0) append(" · ")
                                    withStyle(cyan) { append((if (i == 0) "Open " else "") + g.site.id) }
                                    append(" ${g.topProbTor}%" + if (g.checks.size > 1) " (${g.checks.size})" else "")
                                }
                            },
                            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        else -> Column(Modifier.heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
                            for (g in groups) {
                                val top = g.checks.first()
                                val shear = top.storm.lowShear?.let { " · shear %.3f".format(it) }.orEmpty()
                                val beam = top.storm.beamKm?.let { " · beam %.1f km".format(it) }.orEmpty()
                                Text(
                                    buildAnnotatedString {
                                        withStyle(cyan) { append("Open ${g.site.id}") }
                                        append("  ProbTor " + g.checks.joinToString(", ") { "${it.storm.probTor}" } + "% · ${top.km.toInt()} km$shear$beam")
                                    },
                                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            // (of this picture, and not while a loop plays)
            val latest by vm.peak.collectAsStateWithLifecycle()
            val peaks = latest?.takeIf { !s.playing && it.key == vm.peakKey(s) }
            s.overlayStyles.lastOrNull()?.let { st -> if (s.overlays.isNotEmpty() || s.underTemp) {
                Legend(st, emptyList(), floor = true, marks = peaks?.fill?.takeIf { s.underTemp }.orEmpty())       // (the legend is of the top layer, at full strength; the surface fill's has the range on screen marked)
            } }
            TimingsLine(s.settings.showTimings)
            // rotation as the main picture: nothing below the minimum is drawn, so the scale starts there, and the minimum is chosen here
            if (s.product.group == simplemodelview.MrmsCatalog.ROTATION) s.style?.let { st ->
                var minMenu by remember { mutableStateOf(false) }
                val choices = simplemodelview.overlayThresholdChoices(s.product.styleIn(s.units))
                Box(Modifier.padding(horizontal = 12.dp)) {
                    TextButton(onClick = { minMenu = true }, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Show rotation of \u2265 ${fixed(s.rotationMin, 0)} (x10\u207B\u00B3 /s) \u25BE", fontSize = 13.sp) }
                    DropdownMenu(expanded = minMenu, onDismissRequest = { minMenu = false }) {
                        for (v in choices) DropdownMenuItem(text = { Text("\u2265 ${fixed(v, 0)}" + when { v <= 2.0 -> "  (everything above the noise)"; v >= 15.0 -> "  (strong)"; else -> "" }) }, onClick = { minMenu = false; vm.setRotationMin(v) })
                    }
                }
                Legend(st, emptyList(), floor = true)
            } else {
                // the radar's peak on screen (and a stronger one elsewhere, faint) on the bar
                val now = peaks?.radar
                s.style?.let {
                    if (it == WinterRadar.style) WinterLegend(s.iceNote, now)
                    else Legend(it, emptyList(), marks = listOfNotNull(now?.here, now?.elsewhere).takeIf { _ -> it.units == "dBZ" }.orEmpty(), faint = now?.elsewhere, note = now?.words("dBZ"))
                }
            }
            if (s.compare && s.paneB != null) s.styleB?.let { if (it != WinterRadar.style) Legend(it, emptyList()) else if (s.style != it) WinterLegend() }
            if (s.files.size > 1 || s.history != null) {          // (in history the Loop menu is the way back, even when the span turned up nothing)
                if (!AppMode.simple) LoopRangeBar(s.files.map { it.validTime }, { vm.loopWindowFor(s) }, s.index, s.loopTimes != null, vm::setLoopTimes) { vm.setLoopLength(0) }
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                    TimeBar(
                        s.index, s.files.size, s.playing,
                        // a long history loop is a big download: said before it starts
                        { if (!s.playing && s.history != null && vm.loopWindowFor(s).count() > BIG_LOOP_FRAMES) bigLoop = vm.loopWindowFor(s).count() else vm.togglePlay() },
                        vm::pickIndex, loopMenu = !AppMode.simple, length = s.loopLength, onLength = vm::setLoopLength,
                        more = { close -> HistoryMenuItems(s.history, onSpan = { close(); vm.setHistory(it) }, onDates = { close(); pickDates = true }, recent = if (s.product.analysisId != null) ({ close(); vm.setRecent(6) }) else null) },
                    )
                }
            }
            s.prefetch?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        }
        val spacingChip: (@Composable () -> Unit)? = if (s.history == null && s.rainSince == null && simplemodelview.canSpaceFrames(s.product)) ({ FrameSpacingChip(s.frames15, vm::setFrames15) }) else null
        ModelLayout(
            wide = wide, head = head, foot = { readoutBlock(); controlsBlock() }, onTopHeight = { topPx = it; vm.setGlobeInsets(topPx, bottomPx) }, onBottomHeight = { bottomPx = it; vm.setGlobeInsets(topPx, bottomPx) },
            minimal = {
                MinimalChrome(
            s.file?.let { "${if (spacingChip != null) "" else "Valid at "}${LocalTimes.clock(it.validTime, System.currentTimeMillis() / 1000)}  ${s.index + 1}/${s.files.size}" + if (s.live && s.history == null && s.index == s.files.size - 1) "  \u25CF" else "" } ?: "",
            s.busy && s.map != null, panel, readoutBlock, { head(); controlsBlock() }, page = "mrms", onOpenPage = onOpen, trailing = spacingChip,
            onStep = { d -> vm.pickIndex(s.index + d) }, canBack = s.index > 0, canForward = s.index < s.files.size - 1,
        )
            },
        )
    }

    if (s.contactPrompt) ContactDialog(
        onSave = { vm.setSettings(s.settings.copy(contactEmail = it)); vm.dismissContactPrompt() }, onNotNow = vm::dismissContactPrompt,
        provider = "NOAA", server = "NOAA's servers",
        onImport = { vm.dismissContactPrompt(); importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
    )
    if (pickDates) DateRangeDialog("Hourly frames from \u2026 to \u2026", first = if (s.product.analysisId != null) simplemodelview.AnalysisBuckets.FIRST_RTMA else MrmsCatalog.ARCHIVE_START, onPick = { pickDates = false; vm.setHistory(it) }, onDismiss = { pickDates = false })
    if (timePicker) {
        val analysis = s.product.analysisId != null
        TimePickerDialog(
            initial = s.file?.validTime ?: (System.currentTimeMillis() / 1000),
            cadenceMinutes = if (analysis) 15 else s.product.cadenceMinutes,
            minTime = if (analysis) simplemodelview.AnalysisBuckets.FIRST_RTMA else MrmsCatalog.ARCHIVE_START,
            hourlyBefore = if (analysis) simplemodelview.AnalysisBuckets.FIRST_RU else 0L,
            onShow = { timePicker = false; vm.goToTime(it) },
            onNow = { timePicker = false; vm.goToNow() },
            onDismiss = { timePicker = false },
        )
    }
    if (bigLoop > 0) AlertDialog(
        onDismissRequest = { bigLoop = 0 },
        title = { Text("Play $bigLoop frames?") },
        text = { Text("Playing this loop downloads about ${loopMegabytes(s, bigLoop)} MB (frames already viewed are kept for a day). A shorter loop is chosen in the Loop menu.") },
        confirmButton = { TextButton(onClick = { bigLoop = 0; vm.togglePlay() }) { Text("Play") } },
        dismissButton = { TextButton(onClick = { bigLoop = 0 }) { Text("Cancel") } },
    )
    var intoPane by remember(picker) { mutableIntStateOf(if (s.compare) s.activePane else 0) }          // the picker's 1 / 2: it opens on the selected pane
    val paneRow: (@Composable () -> Unit)? = if (AppMode.simple || s.globe) null else ({ PaneNumbers(intoPane) { intoPane = it } })
    if (picker) ProductPicker(
        products, products.firstOrNull { it.id == vm.activeProduct(s).id }, s.favorites, onToggle = vm::toggleFavorite,
        onPick = { picked -> picker = false; vm.usePane(intoPane); MrmsCatalog.byId(picked.id)?.let(vm::pickProduct) }, onDismiss = { picker = false },
        groups = MrmsCatalog.groups, simpleIds = simplemodelview.SimpleProducts.mrms, topItem = paneRow,
    )
    if (savingPlace) s.tapLatLon?.let { (lat, lon) ->
        var name by remember { mutableStateOf(placeLabel(lat, lon)) }
        AlertDialog(
            onDismissRequest = { savingPlace = false },
            title = { Text("Save place") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(onClick = { AppContainer.places.save(name.trim(), lat, lon); savingPlace = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { savingPlace = false }) { Text("Cancel") } },
        )
    }
    val live = rememberLiveControl { vm.goToPlace(it, follow = true) }
    if (soundingStations) s.tapLatLon?.let { (la, lo) -> SoundingStationsDialog(la, lo) { soundingStations = false } }
    if (places) PlacesDialog(s.places, onDismiss = { places = false }, onGo = { places = false; vm.goToPlace(it) }, onDelete = AppContainer.places::delete, live = live, onEdit = AppContainer.places::edit, read = vm::readAt, marked = s.tapLatLon)
    if (restartAsk) RestartDialog(onLater = { restartAsk = false })
    if (settings) AppSettingsDialog(onDismiss = { settings = false }, onChange = vm::setSettings, onUnits = vm::setUnits)
    if (sharing) ModelShareDialog(
        sector = s.sector.name, canLoop = s.files.size > 1 && s.rainSince == null, globe = s.globe, comparing = s.compare && s.other != null, mesoAreas = s.rainSince == null,
        estimate = vm::estimateLoopMegabytes, makePicture = vm::buildShareFile, makeLoop = vm::buildLoopFile, loopTitle = "MRMS loop · ${vm.activeTitle(s)}", onNotice = vm::reportNotice,
        disclaimer = if (s.product.analysisId != null || s.underAny) ANALYSIS_NOTE else MRMS_DISCLAIMER, onDismiss = { sharing = false },
    )
    s.station?.let { StationDialog(it, s.units.celsius, onDismiss = vm::closeStation) }
    if (iemRain) IemRainDialog(s.sector.name) { iemRain = false }
    if (pickRain) {
        val now = System.currentTimeMillis()
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = now / 86_400_000L * 86_400_000L,
            selectableDates = object : androidx.compose.material3.SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in (now - 400L * 86_400_000L)..now
            },
        )
        var hour by remember { mutableIntStateOf(((now / 3_600_000L) % 24).toInt().let { (it - 6 + 24) % 24 }) }
        var minute by remember { mutableIntStateOf(0) }
        var hourMenu by remember { mutableStateOf(false) }
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { pickRain = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = { val d = state.selectedDateMillis ?: return@TextButton; pickRain = false; vm.setRainSince(d / 1000L + hour * 3600L + minute * 60L) },
                ) { Text("Add up") }
            },
            dismissButton = { TextButton(onClick = { pickRain = false }) { Text("Cancel") } },
        ) {
            // (the dialog's content slot stacks its children on one another, so they go in one scrolling column)
            Column(Modifier.verticalScroll(rememberScrollState())) {
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Last", Modifier.align(Alignment.CenterVertically))
                for (h in listOf(1, 3, 6, 12, 24, 48, 72)) androidx.compose.material3.AssistChip(
                    onClick = { pickRain = false; vm.setRainSince(now / 1000L - h * 3600L) }, label = { Text("$h h") },
                )
            }
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.Center) {
                Text("Time (UTC)", Modifier.align(Alignment.CenterVertically).padding(end = 4.dp))
                Box {
                    androidx.compose.material3.AssistChip(onClick = { hourMenu = true }, label = { Text("%02d".format(hour) + " \u25BE") })
                    DropdownMenu(expanded = hourMenu, onDismissRequest = { hourMenu = false }) {
                        for (h in 0..23) DropdownMenuItem(text = { Text("%02d".format(h)) }, onClick = { hour = h; hourMenu = false })
                    }
                }
                Text(":", Modifier.align(Alignment.CenterVertically))
                for (m in listOf(0, 15, 30, 45)) androidx.compose.material3.FilterChip(selected = minute == m, onClick = { minute = m }, label = { Text("%02d".format(m)) }, modifier = Modifier.padding(end = 4.dp))
            }
            androidx.compose.material3.DatePicker(state, title = { Text("Rainfall from \u2026 to now (UTC)", Modifier.padding(start = 24.dp, top = 16.dp)) })
            }
        }
    }
    if (overlayTree) OverlayTreeDialog(
        layers = s.overlays, styles = s.overlayStyles,
        onRadarNone = { vm.pickOverlay(null) }, onRadarCombo = vm::pickOverlayCombo,
        rotationChoice = s.rotationChoice, hailChoice = s.hailChoice, onRotationChoice = vm::setRotationChoice, onHailChoice = vm::setHailChoice,
        onRadarProduct = { overlayPicker = true }, onThreshold = vm::setOverlayThreshold,
        alertKinds = s.alertKinds, alertsAsOf = s.alertsAsOf, alertNote = s.alertNote, newestOnly = !s.atNow, onAlertKinds = vm::setAlertKinds,
        outlook = outlookState, valid = s.file?.validTime, onOutlook = { AppContainer.outlook.setType(it) },
        lightning = lightningState, lightningAt = s.file?.validTime, onLightning = { on -> if (on && AppContainer.lightning.url == null) lightningLink = true else AppContainer.lightning.setEnabled(on) },
        onLightningLink = { lightningLink = true },
        probSevere = probSevereState, onProbSevere = { on -> if (on && AppContainer.probSevere.url == null) probSevereLink = true else AppContainer.probSevere.setEnabled(on) },
        onProbSevereLink = { probSevereLink = true },
        stormMotion = stormMotionState, onStormMotion = { AppContainer.stormMotion.setEnabled(it) }, onCheckAt = { AppContainer.stormMotion.setCheckAt(it) },
        contours = s.settings.contours, contoursAvailable = simplemodelview.Contours.specFor(s.product.directory, s.style?.units.orEmpty()) != null,
        onContours = { vm.setSettings(s.settings.copy(contours = it)) },
        underTemp = s.underTemp, onUnderTemp = vm::setUnderTemp, underFill = s.underFill, onUnderFill = vm::setUnderFill, underBarbs = s.underBarbs, onUnderBarbs = vm::setUnderBarbs, underDew = s.underDew, onUnderDew = vm::setUnderDew, underTLines = s.underTLines, onUnderTLines = vm::setUnderTLines, underRh = s.underRh, onUnderRh = vm::setUnderRh, underHeight = s.underHeight, onUnderHeight = vm::setUnderHeight, underHeight850 = s.underHeight850, onUnderHeight850 = vm::setUnderHeight850, onSynoptic = vm::setSynoptic, rotationEcho = s.rotationEcho, onRotationEcho = vm::setRotationEcho, rotationVil = s.rotationVil, onRotationVil = vm::setRotationVil, winter = s.winter, onWinter = vm::setWinter,
        refs = s.refsGuidance, onRefs = vm::setRefsGuidance,
        stations = s.stations, onStations = vm::setStations, stationDensity = s.stationDensity, onStationDensity = vm::setStationDensity,
        extras = extrasState, onReports = { AppContainer.extras.setReports(it) }, onRoads = { AppContainer.extras.setRoads(it) }, onCities = { AppContainer.extras.setCities(it) },
        onDismiss = { overlayTree = false }, onRadarSwitch = vm::switchOverlays,
        info = {
            FileInfo(
                null, s.file?.uploaded, s.file?.validTime, modifier = Modifier.padding(horizontal = 14.dp),
                more = listOfNotNull(s.frameSource?.let { "Analysis $it" }, (s.detail?.cellKilometers ?: s.cellKilometers)?.let { fixed(it, 1) + " km cells" }),
            )
            s.overlayInfo?.let { Text(it, Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall) }
        },
    )
    s.alertDetail?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = vm::dismissAlertText,
            confirmButton = { TextButton(onClick = vm::dismissAlertText) { Text("Close") } },
            dismissButton = s.alertRegion?.takeIf { it != s.sector }?.let { region -> { TextButton(onClick = { vm.pickSector(region); vm.dismissAlertText() }) { Text("Zoom to ${region.name}") } } },
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    s.alertImage?.let { image ->
                        androidx.compose.foundation.Image(image.asImageBitmap(), contentDescription = "Map of the discussion area", modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)
                    }
                    Text(text ?: "Loading\u2026", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    Text("Unofficial copy: the official product is on weather.gov.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall)
                }
            },
        )
    }
    if (overlayPicker) ProductPicker(
        products, products.firstOrNull { it.id == s.overlays.singleOrNull()?.product?.id }, s.favorites, onToggle = vm::toggleFavorite,
        onPick = { picked -> overlayPicker = false; MrmsCatalog.byId(picked.id)?.let(vm::pickOverlay) }, onDismiss = { overlayPicker = false },
        groups = MrmsCatalog.groups,
    )
    if (about) AboutDialog("About the MRMS page", { about = false },
        "MRMS (Multi-Radar / Multi-Sensor) products from NOAA's National Severe Storms Laboratory and the National Weather Service, read from " +
            "NOAA's open data on AWS (noaa-mrms-pds). Cells are 1 km (rotation tracks 500 m); a wide area is shown at a coarser step to fit the screen.\n\n" +
            "The surface analysis fields (the Surface analysis group, and under the radar) are NOAA's RTMA and URMA on a 2.5 km grid, from noaa-rtma-pds and noaa-urma-pds: " +
            "the rapid update every 15 minutes (about 15 minutes late; kept from 2017-12-13), the hourly URMA (the same analysis made again about six hours later, with the " +
            "observations that came in late) and the hourly RTMA before it is posted. A frame names which it was read from. Only the fields shown are downloaded, about 6 MB each " +
            "per frame. Radar goes back to 2020-10-14.\n\n" +
            "Not affiliated with or endorsed by NOAA, the NWS or NSSL. Experimental viewing only: do not use it for warnings or safety decisions; " +
            "follow official NWS products.",
    )
}

private data class LineButton(val label: String, val on: Boolean, val set: (Boolean) -> Unit, val color: Int)

/** The overlays button's picture: two sheets, one over the other. */
@Composable
private fun LayersIcon() {
    val color = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.Canvas(Modifier.size(width = 18.dp, height = 18.dp)) {
        val line = 1.6.dp.toPx(); val w = size.width; val h = size.height
        fun sheet(top: Float) = androidx.compose.ui.graphics.Path().apply { moveTo(w / 2, top); lineTo(w - line, top + h * 0.25f); lineTo(w / 2, top + h * 0.5f); lineTo(line, top + h * 0.25f); close() }
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(line)
        drawPath(sheet(line), color, style = stroke)
        drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(line, h * 0.6f); lineTo(w / 2, h * 0.85f); lineTo(w - line, h * 0.6f) }, color, style = stroke)
    }
}

/** The compare button's picture: two panes, one over the other (filled while they are on show). */
@Composable
private fun TwoPanes(filled: Boolean, faded: Boolean) {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = if (faded) 0.38f else 1f)
    androidx.compose.foundation.Canvas(Modifier.size(width = 16.dp, height = 18.dp)) {
        val line = 1.6.dp.toPx(); val pane = androidx.compose.ui.geometry.Size(size.width - line, size.height / 2f - 1.5f * line)
        val style = if (filled) androidx.compose.ui.graphics.drawscope.Fill else androidx.compose.ui.graphics.drawscope.Stroke(line)
        drawRect(color, topLeft = androidx.compose.ui.geometry.Offset(line / 2, line / 2), size = pane, style = style)
        drawRect(color, topLeft = androidx.compose.ui.geometry.Offset(line / 2, size.height / 2 + line / 2), size = pane, style = style)
    }
}

@Composable
internal fun MrmsMenu(onPlaces: () -> Unit, onSettings: () -> Unit, onAbout: () -> Unit, onRain: (() -> Unit)? = null, onIemRain: (() -> Unit)? = null, compare: Boolean = false, canCompare: Boolean = false, onGlobe: Boolean = false, onCompare: ((Boolean) -> Unit)? = null, onSwap: (() -> Unit)? = null, canSound: Boolean = false, onSounding: (() -> Unit)? = null, diff: Boolean = false, onDiff: ((Boolean) -> Unit)? = null, onShare: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.height(ButtonSize.height).widthIn(min = ButtonSize.width), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("⋮", fontSize = 22.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onShare != null) DropdownMenuItem(text = { Text("Share") }, onClick = { open = false; onShare() })
            if (onRain != null) DropdownMenuItem(text = { Text("Rainfall since a date and time\u2026") }, onClick = { open = false; onRain() })
            if (onIemRain != null) DropdownMenuItem(text = { Text("Rainfall between two dates (IEM)\u2026") }, onClick = { open = false; onIemRain() })
            if (onCompare != null && !AppMode.simple) DropdownMenuItem(text = { Text(if (compare) "One picture" else if (onGlobe) "Compare (on the nearest region)" else "Compare two products") }, enabled = compare || canCompare, onClick = { open = false; onCompare(!compare) })
            if (compare && onSwap != null && !AppMode.simple) DropdownMenuItem(text = { Text("Swap the two panes") }, onClick = { open = false; onSwap() })
            if (compare && onDiff != null && !AppMode.simple) DropdownMenuItem(text = { Text(if (diff) "Show the lower pane itself" else "Show 1 minus 2 in the lower pane") }, onClick = { open = false; onDiff(!diff) })
            if (onSounding != null && !AppMode.simple) DropdownMenuItem(text = { Text(if (canSound) "Sounding stations near the crosshair" else "Sounding stations (tap the map first)") }, enabled = canSound, onClick = { open = false; onSounding() })
            DropdownMenuItem(text = { Text("Places") }, onClick = { open = false; onPlaces() })
            DropdownMenuItem(text = { Text("Settings") }, onClick = { open = false; onSettings() })
            DropdownMenuItem(text = { Text("About") }, onClick = { open = false; onAbout() })
        }
    }
}

/** The outlines under the tapped point: a color key, the title and times, and a button for the full text. */
@Composable
private fun AlertCard(shape: AlertShape, seenBefore: Boolean, onShown: () -> Unit, onRead: () -> Unit) {
    // one the read-out has shown before is a single line (its title) that opens on a tap; the first time it is whole
    var open by remember(shape) { mutableStateOf(!seenBefore) }
    LaunchedEffect(shape) { onShown() }
    if (!open) {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clickable { open = true }.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(Color(0xFF000000.toInt() or simplemodelview.WarningLook.line(shape))))
            Text(simplemodelview.WarningLook.words(shape), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("\u25B8")
        }
        return
    }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(Color(0xFF000000.toInt() or simplemodelview.WarningLook.line(shape))))
        Column(Modifier.weight(1f).padding(start = 8.dp, top = 2.dp, bottom = 2.dp)) {
            Text(simplemodelview.WarningLook.words(shape), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (shape.summary.isNotEmpty()) Text(LocalTimes.alertSummary(shape), style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onRead, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Read") }
    }
}

/** "Reports (3): W(0) H(3) T(0) ▸": the SPC storm reports near the point, counted by kind; a tap lists them. */
@Composable
private fun NearReports(reports: List<simplemodelview.StormReport>) {
    if (reports.isEmpty()) return
    var open by remember(reports) { mutableStateOf(false) }
    fun count(kind: simplemodelview.ReportKind) = reports.count { it.kind == kind }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clickable { open = !open }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Reports (${reports.size}): W(${count(simplemodelview.ReportKind.Wind)}) H(${count(simplemodelview.ReportKind.Hail)}) T(${count(simplemodelview.ReportKind.Tornado)})", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(if (open) "\u25B4" else "\u25B8")
    }
    if (open) Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 12.dp, end = 12.dp, bottom = 6.dp)) {
        for (r in reports.take(12)) {
            Text(r.headline, style = MaterialTheme.typography.labelMedium)
            if (r.comment.isNotEmpty()) Text(r.comment, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall)
        }
        if (reports.size > 12) Text("+ ${reports.size - 12} more", style = MaterialTheme.typography.labelSmall)
    }
}

/** The height of a 3D mosaic field: - / + buttons and a slider over its levels (loading starts when the slider is let go) with the height in km and kft. */
@Composable
private fun HeightRow(product: MrmsProduct, onPick: (Int) -> Unit) {
    val last = product.levels.size - 1
    var dragging by remember(product.id, product.level) { mutableStateOf<Float?>(null) }
    val shown = dragging?.toInt() ?: product.level
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onPick(product.level - 1) }, enabled = product.level > 0, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("\u2212") }
        CompactSlider(
            value = (dragging ?: product.level.toFloat()), onValueChange = { dragging = it }, onValueChangeFinished = { dragging?.let { onPick(it.toInt()) } },
            valueRange = 0f..last.toFloat(), steps = maxOf(0, last - 1), modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onPick(product.level + 1) }, enabled = product.level < last, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+") }
        Text(product.copy(level = shown).levelLabel, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

private fun stationLine(m: simplemodelview.Metar, celsius: Boolean): String {
    val temps = listOf(m.tempC, m.dewC).joinToString("/") { c -> simplemodelview.metarTemp(c, celsius)?.let { "$it\u00B0" } ?: "--" }
    return listOfNotNull(m.id, temps, simplemodelview.weatherWords(m.weather)).joinToString("  ")
}

/** The station plot under the tap, with its temperature, dewpoint and weather; the button opens its reports. */
@Composable
private fun NearStation(m: simplemodelview.Metar, celsius: Boolean, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 8.dp)) {
        // (long weather is cut before the "obs" that says the line opens)
        Text(stationLine(m, celsius), Modifier.weight(1f, fill = false), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("  \u00B7 obs \u203A", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** "Newest scan is 14 min old", when the radar's newest has gone old; nothing while it is current. */
@Composable
private fun StaleScanLine(validTime: Long?, limit: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis() / 1000; kotlinx.coroutines.delay(10_000) } }
    if (validTime != null && now - validTime > limit) Text(
        "Newest scan is ${(now - validTime) / 60} min old", Modifier.fillMaxWidth().background(Color(0xFF5C4008)).padding(horizontal = 12.dp, vertical = 2.dp),
        color = Color(0xFFFFCD64), style = MaterialTheme.typography.labelMedium,
    )
}

/** Whether the note of the layers under and over the radar says that one is missing ("no dewpoint", "(1 without data)"). */
internal fun saysMissing(info: String): Boolean = "without data" in info || info.split("  \u00B7  ").any { it.startsWith("no ", ignoreCase = true) }

/** What was asked for over the radar and could not be read, as lines for the page: the map without it looks like a quiet day. [outlookAt] names the outlook file of a time. */
internal fun unreadLayers(
    s: MrmsState, outlook: OutlookState, lightning: LightningState, probSevere: ProbSevereState, storms: StormMotionState, extras: MapExtrasState, outlookAt: (Long?) -> String?,
): List<String> = buildList {
    val past = !s.atNow
    if (!past && s.alertKinds.isNotEmpty()) s.alertNote?.let { add("$it.") }
    if (past && !s.playing) s.alertsUnread.filter { it in s.alertKinds }.takeIf { it.isNotEmpty() }
        ?.let { kinds -> add(kinds.sorted().joinToString(" and ") { it.label.lowercase() }.replaceFirstChar { it.uppercase() } + " of this time could not be read.") }
    val names = listOfNotNull(
        "outlook".takeIf { outlook.type != null && outlookAt(s.file?.validTime)?.let { it in outlook.notes && it !in outlook.loaded } == true },
        "LightningCast".takeIf { lightning.enabled && lightning.note != null },
        "ProbSevere".takeIf { probSevere.enabled && probSevere.failed },
        "storm motion".takeIf { storms.reading && storms.failed },
        "storm reports".takeIf { extras.reports && extras.note != null },
    )
    if (names.isNotEmpty()) add("Could not be read: ${names.joinToString(", ")}.")
    s.file?.let { lightning.missingAt(it.validTime, System.currentTimeMillis() / 1000) }?.let { add(it) }
}

/** A history loop longer than this asks first (its download). */
private const val BIG_LOOP_FRAMES = 48

/**
 * About what [frames] of the page download, for hourly history frames: a radar scan about 1 MB for the picture and each overlay; an analysis message about
 * 6 MB (a field of the analysis as the picture, and under the radar the temperature, the dewpoint, another fill and the barbs' direction and speed).
 */
private fun loopMegabytes(s: MrmsState, frames: Int): Int {
    fun analysisMessages(id: String) = simplemodelview.AnalysisCatalog.byId(id)?.needs?.size ?: 1
    var each = (s.product.analysisId?.let { 6 * analysisMessages(it) } ?: 1) + s.overlays.sumOf { l -> l.product.analysisId?.let { 6 * analysisMessages(it) } ?: 1 }
    if (s.underAny) each += 6                                                        // the surface temperature is read whenever anything under the radar is on
    if (s.underDew || s.underRh) each += 6
    if (s.underTemp && s.underFill != "t2m_anl") each += 6 * analysisMessages(s.underFill)
    if (s.underBarbs != "off") each += 12
    return each * frames
}

/** The history rows of the radar page's Loop menu: hourly frames of a span of the past, or back to the newest scans. */
@Composable
private fun HistoryMenuItems(history: Pair<Long, Long>?, onSpan: (Pair<Long, Long>?) -> Unit, onDates: () -> Unit, recent: (() -> Unit)? = null) {
    androidx.compose.material3.HorizontalDivider()
    DropdownMenuItem(text = { Text("History (hourly frames)", style = MaterialTheme.typography.labelSmall) }, onClick = {}, enabled = false)
    DropdownMenuItem(text = { Text("Newest scans", fontWeight = if (history == null) FontWeight.Bold else FontWeight.Normal) }, onClick = { onSpan(null) })
    if (recent != null) DropdownMenuItem(text = { Text("Last 6 hours, every 15 minutes") }, onClick = recent)
    for ((label, hours) in listOf("Last 24 hours" to 24, "Last 3 days" to 72, "Last 7 days" to 168, "Last 30 days" to 720)) DropdownMenuItem(
        text = { Text(label) }, onClick = { val now = System.currentTimeMillis() / 1000; onSpan(now - hours * 3600L to now) },
    )
    DropdownMenuItem(text = { Text("Pick dates\u2026") }, onClick = onDates)
}

/** The color keys of winter mode: one bar per precipitation type, each named. */
@Composable
private fun WinterLegend(ice: String? = null, peak: simplemodelview.FieldPeak? = null) {
    val larger = androidx.compose.ui.platform.LocalDensity.current.fontScale       // (the numbers' places are worked out for normal text)
    // three thin bars over one scale: rain, snow and hail share their steps, so the numbers are written once
    val style = MaterialTheme.typography.labelSmall
    // the names' column grows with the system's text size, or "Snow" is cut
    val names = 48.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                for ((family, key) in WinterRadar.keys) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(family.label.replaceFirstChar { it.uppercase() }, Modifier.width(names).padding(start = 12.dp), style = style, maxLines = 1)
                    Box(Modifier.weight(1f)) { Legend(key, emptyList(), bare = true) }
                    androidx.compose.foundation.layout.Spacer(Modifier.width(30.dp))
                }
            }
            // what the hatching is, in the free room beside the bars
            if (ice == ICE_HATCHED) Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) { InfoTip(ice, "What the hatching is", Modifier.fillMaxHeight().width(42.dp)) }
        }
        Row(Modifier.padding(start = names + 12.dp)) {
val marks = listOfNotNull(peak?.here, peak?.elsewhere)
            if (marks.isEmpty()) for ((i, stop) in WinterRadar.keys.first().second.stops.withIndex()) Text(if (i % 2 == 0) fixed(stop.value, 0) else "", Modifier.weight(1f), style = style, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible)
            else androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
                // the peak wins its place among the numbers, as on the plain bar
                val scale = WinterRadar.keys.first().second
                for (n in markedLabels(scale.stops, scale.stops.map { fixed(it.value, 0) }, scale.top, marks, 2, maxWidth.value / larger)) Text(
                    n.text, Modifier.offset(x = (n.x * larger).dp), style = style, fontWeight = if (n.mark) FontWeight.ExtraBold else null, maxLines = 1, softWrap = false,
                    color = if (n.mark && n.value == peak?.elsewhere?.toDouble()) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f) else Color.Unspecified,
                )
            }
            Text("dBZ", Modifier.width(42.dp).padding(start = 8.dp), style = style, maxLines = 1)
        }
        if (ice != null && ice != ICE_HATCHED) Text(ice, Modifier.padding(horizontal = 12.dp), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What a radar loop's frames follow: every scan (about an hour of them) or the analysis times (a quarter hour apart over 6 hours). */
@Composable
private fun FrameSpacingChip(frames15: Boolean, onPick: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(if (frames15) "15 min \u25BE" else "2 min \u25BE", fontSize = 13.sp, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((value, label) in listOf(false to "Radar scans (2 min)", true to "Analysis times (15 min, ${simplemodelview.SPACED_HOURS} h)")) DropdownMenuItem(
                text = { Text(label, fontWeight = if (value == frames15) FontWeight.Bold else FontWeight.Normal) }, onClick = { open = false; onPick(value) },
            )
        }
    }
}
