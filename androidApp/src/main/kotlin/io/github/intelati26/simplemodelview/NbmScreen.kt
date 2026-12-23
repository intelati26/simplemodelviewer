package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import simplemodelview.Grid
import simplemodelview.NbmCatalog
import simplemodelview.NbmCycle
import simplemodelview.NbmFile
import simplemodelview.Product
import simplemodelview.formatAge
import simplemodelview.formatUtc
import simplemodelview.nbmCycleNote
import simplemodelview.nbmIsExtended
import simplemodelview.nbmLoopSpans
import simplemodelview.placeLabel

private const val NBM_DISCLAIMER = "Data: NOAA/NWS National Blend of Models. Experimental viewer, not a warning or decision-support tool."

/** The National Blend of Models page: forecasts to 11 days from NOAA's open data, over the same map machinery as the other pages. */
@Composable
internal fun NbmScreen(vm: NbmViewModel, onOpen: (String) -> Unit) {
    LocationMarks.watch()
    val s by vm.state.exceptTurns { a, b -> a.copy(cam = b.cam) == b }       // (the globe below reads the camera itself)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf(false) }
    var cyclePicker by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf(false) }
    var soundingStations by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var savingPlace by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var restartAsk by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { if (vm.importSettings(context.contentResolver, uri)) restartAsk = true }
    }
    LifecycleResumeEffect(Unit) { vm.refreshIfStale(); vm.promptForContact(); AppContainer.outlook.refreshIfStale(); onPauseOrDispose { } }
    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) { vm.setDark(dark) }
    val colorsVersion by ColorChoices.version.collectAsStateWithLifecycle()
    val colorsAtStart = remember { colorsVersion }
    LaunchedEffect(colorsVersion) { if (colorsVersion != colorsAtStart) vm.colorsChanged() }
    val mapBackground = if (dark) Color(0xFF202428) else Color(0xFFEDEFF2)
    val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
    // the catalog as the picker's product type (it groups, searches and stars them like the other pages do)
    // while a run comes from the GRIB files only some products are there: the others are marked, and show the last rendered run
    val fromGrib = s.cycle?.grib == true
    // one entry per product; its time windows, percentiles and thresholds are drop lists under the product chip
    val products = remember(fromGrib) {
        NbmCatalog.families.map { f ->
            Product(f.first.pickerId, f.title + (if (simplemodelview.NbmCoverage.limited(f.variants.map { it.id })) " \u2020" else "") + if (fromGrib && f.variants.none { simplemodelview.NbmGribFields.supports(it.id) }) "  (older run only)" else "", f.group, f.first.style, false, null, Grid.REFS)
        }
    }
    val activeProduct = vm.activeProduct(s)
    val family = NbmCatalog.familyOf(activeProduct)

    var topPx by remember { mutableIntStateOf(0) }       // the heights of the strips floating over the map: the compare's panes fit between them
    var bottomPx by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(mapBackground)) {
        // landscape and tablets: the controls are a column on the left and the map fills the rest
        val wide = maxWidth >= 720.dp && maxWidth > maxHeight
        LaunchedEffect(wide) { if (wide) { topPx = 0; bottomPx = 0 } }
        // the map fills the screen; thin translucent strips float over the empty bands above and below it
        Box(Modifier.fillMaxSize().padding(start = if (wide && !MinimalUi.on) 380.dp else 0.dp), contentAlignment = Alignment.Center) {
            val bitmap = s.map
            when {
                s.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text(s.error!!, color = MaterialTheme.colorScheme.error)
                    Button(onClick = vm::load, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
                }
                s.globe -> Live(vm.state) { s -> GlobeSurface(s.map, s.cam, s.tapLatLon, "National Blend of Models globe", onSize = vm::setGlobeSize, onGesture = vm::globeGesture, onTap = vm::onGlobeTap, gpuLines = vm.globeGpuLines(s) + s.globeContours + s.globeBarbs, gpuFields = listOfNotNull(s.globeField), under = s.globeUnder, mapCam = s.mapCam) }
                bitmap != null && s.compare && (s.paneB != null || s.paneBLoading) && s.other != null && !s.playing ->
                    ComparePanes(Modifier.padding(top = (if (MinimalUi.on) minimalCompareTop() else with(density) { topPx.toDp() }), bottom = (if (MinimalUi.on) minimalCompareBottom() else with(density) { bottomPx.toDp() })), bitmap, s.paneB, s.product.title + (if (s.otherCycle != null) s.cycle?.let { c -> " \u00B7 ${c.shortLabel} f${s.file?.leadHours}" }.orEmpty() else ""), s.titleB ?: s.other?.title.orEmpty(), mapBackground, s.crosshair, s.detail, vm::setViewport, vm::onTap, vm::onTap, s.focus, vm::focusApplied, s.activePane, vm::selectPane, loadingA = s.product.title.takeIf { s.busy }, loadingB = s.other?.title.orEmpty().takeIf { s.busy || (s.paneBLoading && s.error == null) },
                        gpuA = vm.gpuLayers()?.let { GpuPane(it, listOfNotNull(s.gpuField), vm.gpuText()) }, gpuB = s.gpuB, onGpuFailed = vm::gpuFailed)
                bitmap != null -> {
                    ZoomableMap(bitmap, s.crosshair, "National Blend of Models map", detail = s.detail, onViewport = vm::setViewport, onTap = vm::onTap, focus = s.focus, onFocusApplied = vm::focusApplied, gpuLayers = vm.gpuLayers(), gpuField = s.gpuField, gpuText = vm.gpuText(), onGpuFailed = vm::gpuFailed)
                    LoadingCover(s.product.title.takeIf { s.busy && !s.playing })
                }
                else -> BusySpinner(big = true)
            }
        }
        val head: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                ModelHeader(
                    page = "nbm", onOpen = onOpen, bare = true, inline = true,
                    top = {
                        val at = NbmCatalog.families.indexOfFirst { it.id == activeProduct.family }
                        ProductStepButton(next = false, enabled = at > 0) { vm.stepProduct(-1) }
                        AssistChip(onClick = { picker = true }, label = { Text(family.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.weight(1f))
                        ProductStepButton(next = true, enabled = at in 0 until NbmCatalog.families.size - 1) { vm.stepProduct(1) }
                    },
                    product = { NbmVariantRow(family, activeProduct, vm::pickProduct) },
                    menu = { MrmsMenu(onPlaces = { places = true }, onSettings = { settings = true }, onAbout = { about = true }, compare = s.compare, canCompare = s.other != null, onGlobe = s.globe, onCompare = vm::setCompare, onSwap = vm::swapPanes, canSound = s.tapLatLon != null, onSounding = { soundingStations = true }, diff = s.diff, onDiff = vm::setDifference) },
                    timeText = s.file?.let { LocalTimes.frame(it) + "   frame ${s.index + 1}/${s.frames.size}" } ?: "",
                    busy = s.busy && s.map != null,
                    run = {
                        AssistChip(
                            onClick = { cyclePicker = true },
                            label = { Text(if (s.compare && s.activePane == 1 && s.other != null && s.otherCycle != null) "Run " + s.otherCycle!!.shortLabel + " · lower" else s.cycle?.let { "Run " + it.shortLabel + (if (it.grib) " · GRIB" else "") + (if (s.following) "" else " · set") } ?: "Run") },
                            modifier = Modifier.chipSize(),
                        )
                    },
                    sector = s.sector.name,
                    region = { SectorMenu(if (s.globe) "Globe" else s.sector.name, onGlobe = { vm.setGlobe(true) }, onPick = { if (s.globe) vm.zoomGlobeTo(it) else vm.pickSector(it) }, onMapHere = if (s.globe) vm::showMapHere else null) },
                    timeShort = s.file?.let { f -> modelTimeShort(f.valid, f.leadHours, "${s.index + 1}/${s.frames.size}") }.orEmpty(),
                    onSector = { if (s.globe) vm.zoomGlobeTo(it) else vm.pickSector(it) }, canShare = s.map != null, onShare = { sharing = true },
                    notice = s.notice, onDismissNotice = vm::dismissNotice, status = s.loadStatus,
                    extra = { NbmTimesLine(s.cycle, s.file) },
                )
            }
        }
        val readoutBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            ModelReadout(s.readout, if (s.tapLatLon != null) ({ savingPlace = true }) else null, vm::clearTap)
        }
        val controlsBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            MapLayersRow(PageMapFeatures.NBM, s.file?.valid, s.settings.contours) { vm.setSettings(s.settings.copy(contours = it)) }
            TimingsLine(s.settings.showTimings)
            s.style?.let { Legend(it, emptyList()) }
            if (s.compare && s.paneB != null) s.styleB?.let { Legend(it, emptyList()) }
            // only when this field is out of the ordinary (only some runs have it): the usual case says nothing; an early end is said below with the time bar
            simplemodelview.NbmCoverage.brief(s.product.id, withLength = false)?.let { note ->
                Text(note, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.frames.size > 1) {
                // a product that stops before the run's full length (the 1 h thunderstorm chance ends at +36 h; the run reaches +260 h)
                LaunchedEffect(s.cycle?.epoch) { vm.loadLead(s.cycle) }
                val ends = s.frames.last().leadHours
                val runEnds = s.cycle?.let { s.leads[it.epoch] }
                val shortNote = if (runEnds != null && ends + 6 <= runEnds) "Ends at +$ends h; this run reaches +$runEnds h" else null
                shortNote?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary) }
                // a 1 h field stops early; the family's longer window (6 h, 12 h) goes further: one tap changes to it at the same time
                if (shortNote != null) simplemodelview.NbmCoverage.longer(NbmCatalog.familyOf(s.product), s.product)?.let { next ->
                    TextButton(onClick = { vm.pickProduct(next) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) { Text("Longer leads: switch to ${next.a}") }
                }
                ModelTimeControls(
                    s.frames, s.index, s.playing, s.loopSpanHours, s.loopTimes != null, false, vm::pickIndex, vm::togglePlay, vm::setLoopSpan, vm::setLoopTimes, { vm.loopWindowFor(s) }, vm::restartLoop, note = shortNote,
                )
            }
            s.prefetch?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        }
        ModelLayout(
            wide = wide, head = head, foot = { readoutBlock(); controlsBlock() }, onTopHeight = { topPx = it; vm.setGlobeInsets(topPx, bottomPx) }, onBottomHeight = { bottomPx = it; vm.setGlobeInsets(topPx, bottomPx) },
            minimal = {
                MinimalChrome(
            s.file?.let { LocalTimes.frame(it) + "  ${s.index + 1}/${s.frames.size}" } ?: "", s.busy && s.map != null, panel, readoutBlock, { head(); controlsBlock() }, page = "nbm", onOpenPage = onOpen,
            onStep = { d -> simplemodelview.stepNeighbor(TimeStep.frames(s.frames.map { it.valid }, false), s.index, d)?.let(vm::pickIndex) },
            canBack = simplemodelview.stepNeighbor(TimeStep.frames(s.frames.map { it.valid }, false), s.index, -1) != null, canForward = simplemodelview.stepNeighbor(TimeStep.frames(s.frames.map { it.valid }, false), s.index, 1) != null, step = { TimeStepMenu(false, s.frames.map { it.valid }, vm::restartLoop) },
        )
            },
        )
    }

    if (s.contactPrompt) ContactDialog(
        onSave = { vm.setSettings(s.settings.copy(contactEmail = it)); vm.dismissContactPrompt() }, onNotNow = vm::dismissContactPrompt,
        provider = "NOAA", server = "NOAA's servers",
        onImport = { vm.dismissContactPrompt(); importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
    )
    var intoPane by remember(picker) { mutableIntStateOf(if (s.compare) s.activePane else 0) }          // the picker's 1 / 2: it opens on the selected pane
    val paneRow: (@Composable () -> Unit)? = if (AppMode.simple || s.globe) null else ({ PaneNumbers(intoPane) { intoPane = it } })
    if (picker) ProductPicker(
        products, products.firstOrNull { it.id == family.first.pickerId }, s.favorites, onToggle = vm::toggleFavorite,
        onPick = { picked -> picker = false; vm.usePane(intoPane); NbmCatalog.byPickerId(picked.id)?.let(vm::pickProduct) }, onDismiss = { picker = false },
        groups = NbmCatalog.groups, topItem = paneRow,
    )
    if (cyclePicker) {
        LaunchedEffect(Unit) { vm.loadLeads() }
        CycleDialog(s.cycles, s.cycle, s.following, s.leads, s.product.id, onPick = { cyclePicker = false; vm.pickCycleActive(it) }, onDismiss = { cyclePicker = false })
    }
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
    if (settings) AppSettingsDialog(onDismiss = { settings = false }, onChange = vm::setSettings)
    if (sharing) ModelShareDialog(
        sector = s.sector.name, canLoop = s.frames.size > 1, globe = s.globe, comparing = s.compare && s.other != null, estimate = vm::estimateLoopMegabytes,
        makePicture = vm::buildShareFile, makeLoop = vm::buildLoopFile, loopTitle = "NBM loop · ${s.product.title}", onNotice = vm::reportNotice,
        disclaimer = NBM_DISCLAIMER, onDismiss = { sharing = false },
    )
    if (about) AboutDialog("About the Blend page", { about = false },
        "The National Blend of Models (NBM) from NOAA's National Weather Service: a calibrated blend of many models, with chances and percentiles, " +
            "out to 11 days. Read from NOAA's open data on AWS (noaa-nbm-pds), as GeoTIFF rasters on a 2.5 km grid, for the contiguous US.\n\n" +
            "A new run starts every hour. Runs that reach a week or more are marked extended in the run list. Frames come every hour for the first day and a " +
            "half, then every 3 hours, then every 6; Play shows each for as long as the hours it stands for, so a day of forecast takes the same time at any spacing.\n\n" +
            "Not affiliated with or endorsed by NOAA or the NWS. Experimental viewing only: do not use it for warnings or safety decisions; " +
            "follow official NWS products.",
    )
}

/** The runs to choose from, newest first, each with how far it reaches; the extended ones (a week or more) are marked. "Newest run" follows the newest complete one. */
@Composable
private fun CycleDialog(
    cycles: List<NbmCycle>, current: NbmCycle?, following: Boolean, leads: Map<Long, Int?>, fieldId: String, onPick: (NbmCycle?) -> Unit, onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Model run") },
        text = {
            LazyColumn(Modifier.height(420.dp)) {
                item {
                    Column(Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 10.dp)) {
                        Text("Newest complete run", fontWeight = if (following) FontWeight.Bold else FontWeight.Normal, fontSize = 16.sp)
                        Text("Follows new runs as they arrive", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
                items(cycles, key = { it.epoch }) { cycle ->
                    val known = cycle.epoch in leads
                    val lead = leads[cycle.epoch]
                    val selected = !following && cycle == current
                    // a run of the wrong hour does not have this field at all (the percentile sets are on the 00/06/12/18Z runs): said, not left to be found by picking it
                    val has = simplemodelview.NbmCoverage.onRun(fieldId, ((cycle.epoch / 3600) % 24).toInt())
                    Column(Modifier.fillMaxWidth().alpha(if (has) 1f else 0.45f).clickable { onPick(cycle) }.padding(vertical = 8.dp)) {
                        Text(formatUtc(cycle.epoch), fontWeight = if (selected || (following && cycle == current)) FontWeight.Bold else FontWeight.Normal, fontSize = 16.sp)
                        Text(
                            if (!has) "Does not have this product" else (if (nbmIsExtended(lead)) "★ " else "") + nbmCycleNote(lead, known),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (nbmIsExtended(lead)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (nbmIsExtended(lead)) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                    HorizontalDivider()
                }
            }
        },
    )
}

/** "Loop: all" / "Loop: 3 days": how much of the run, from its start, Play (and a loop video) covers. */
@Composable
internal fun NbmLoopMenu(spanHours: Int, frames: List<NbmFile>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val total = if (frames.size < 2) 0 else ((frames.last().valid - frames.first().valid) / 3600).toInt()
    val spans = nbmLoopSpans(total)
    val fromShown by AppContainer.loopFromShown.collectAsStateWithLifecycle()
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text("Loop" + (if (spanHours < 0) " ${-spanHours} steps" else spans.firstOrNull { it.hours == spanHours && spanHours > 0 }?.label?.let { " $it" } ?: "") + " \u25BE", fontSize = 13.sp, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (n in simplemodelview.NBM_LOOP_STEPS) DropdownMenuItem(text = { Text(if (fromShown) "$n steps from the frame shown" else "First $n steps") }, onClick = { open = false; onPick(-n) })
            for (span in spans) DropdownMenuItem(
                text = { Text(if (span.hours == 0) (if (fromShown) "All from the frame shown" else "All of the run") else if (fromShown) "${span.label} from the frame shown" else "First ${span.label}") },
                onClick = { open = false; onPick(span.hours) },
            )
            HorizontalDivider()
            LoopStartItem { open = false }
            LoopBarItem { open = false }
        }
    }
}

/** "Now 17:43Z" and "Run 2026-10-30 00Z · file uploaded 00:41Z (17 h 02 min ago)". */
@Composable
private fun NbmTimesLine(cycle: NbmCycle?, file: NbmFile?) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis() / 1000; kotlinx.coroutines.delay(10_000) } }
    val style = MaterialTheme.typography.labelSmall
    Text(
        buildString {
            append("Now ").append(LocalTimes.clock(now))
            if (cycle != null) append(" · Run ").append(cycle.label)
            val uploaded = file?.uploaded
            if (uploaded != null) append(" · file uploaded ").append(LocalTimes.clock(uploaded, now)).append(" (").append(formatAge(now - uploaded)).append(" ago)")
        },
        Modifier.fillMaxWidth().tapLocalTimes().padding(start = 12.dp, end = 8.dp, bottom = 2.dp), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}


/** The drop lists of a product that has several fields: the first (time window, hour or 24 h maximum) and the second (percentile, threshold), when there are choices. */
@Composable
private fun NbmVariantRow(family: simplemodelview.NbmFamily, current: simplemodelview.NbmProduct, onPick: (simplemodelview.NbmProduct) -> Unit) {
    if (family.variants.size < 2) return
    val firsts = family.firstChoices.filter { it.isNotEmpty() }
    val seconds = family.secondChoices(current.a).filter { it.isNotEmpty() }
    if (firsts.size < 2 && seconds.size < 2) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (firsts.size > 1) NbmChoiceMenu(current.a, firsts, { simplemodelview.NbmCoverage.brief(family.variant(it, current.b).id) }) { onPick(family.variant(it, current.b)) }
        if (seconds.size > 1) NbmChoiceMenu(current.b, seconds, { simplemodelview.NbmCoverage.brief(family.variant(current.a, it).id) }) { onPick(family.variant(current.a, it)) }
    }
}

@Composable
private fun NbmChoiceMenu(selected: String, choices: List<String>, noteOf: (String) -> String?, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(onClick = { open = true }, label = { Text(selected + " \u25BE", maxLines = 1) }, modifier = Modifier.chipSize())
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (choice in choices) DropdownMenuItem(text = {
                Column {
                    Text(choice, fontWeight = if (choice == selected) FontWeight.Bold else FontWeight.Normal)
                    // which runs have it and when its frames are (so a choice that is only on some runs, or stops early, says so before it is picked)
                    noteOf(choice)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }, onClick = { open = false; onPick(choice) })
        }
    }
}
