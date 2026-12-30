package io.github.intelati26.simplemodelview

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.runtime.collectAsState
import simplemodelview.ColorScales
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Switch
import androidx.compose.material3.FilterChip
import simplemodelview.Place
import simplemodelview.fixed
import simplemodelview.VideoSize
import simplemodelview.formatAge
import simplemodelview.epochSeconds
import simplemodelview.formatClock
import simplemodelview.formatPlus
import simplemodelview.formatUtc
import simplemodelview.isValidEmail
import simplemodelview.placeLabel
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import simplemodelview.Cycle
import simplemodelview.Groups
import simplemodelview.Kind
import simplemodelview.Palettes
import simplemodelview.Product
import simplemodelview.Sector
import simplemodelview.Style
import androidx.core.net.toUri
import androidx.core.content.edit

class MainActivity : ComponentActivity() {
    private val viewModel: RefsViewModel by viewModels()
    private val mrmsViewModel: MrmsViewModel by viewModels()
    private val nbmViewModel: NbmViewModel by viewModels()
    private val gfsViewModel: GfsViewModel by viewModels()
    private val hourlyViewModel: HourlyViewModel by viewModels()
    private val pointViewModel: PointViewModel by viewModels()
    private val compareViewModel: CompareViewModel by viewModels()
    private val overviewViewModel: OverviewViewModel by viewModels()
    private val todayViewModel: TodayViewModel by viewModels()

    private val notifyPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onStart() { super.onStart(); AppContainer.renders.appVisible = true }
    override fun onStop() { AppContainer.renders.appVisible = false; super.onStop() }

    /** The tap on a "ready to share" notification: offer that render. */
    /** An intent from a widget that opens a view of a page (the Jet + dew widget: the REFS stack over the dewpoint), until the content has acted on it. */
    private val widgetIntent = androidx.compose.runtime.mutableStateOf<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        widgetIntent.value = intent
        intent.getLongExtra(RenderService.EXTRA_RENDER, -1L).takeIf { it >= 0 }?.let { AppContainer.renders.offer.value = it }
    }

    override fun onResume() {
        super.onResume()
        // the radar widget is refreshed from here when its picture is more than ten minutes old: a phone may keep its background job off the network, the app in front never is
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            try { WidgetUpdater.reschedule(applicationContext) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
            try { SynopticWidgetRefresh.refresh(applicationContext, maxAgeSeconds = 600) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppContainer.lines.warm(roads = AppContainer.extras.state.value.roads)        // (the state and county lines: read while the first page is set up, instead of when it asks for them)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Updater.checkIfDue(applicationContext)      // (at most once a day)
        androidx.work.WorkManager.getInstance(applicationContext).cancelUniqueWork("update_check")      // (builds before this one looked for updates in the background: that job is dropped)
        if (savedInstanceState == null) widgetIntent.value = intent          // (not again after a rotation)
        intent?.getLongExtra(RenderService.EXTRA_RENDER, -1L)?.takeIf { it >= 0 }?.let { AppContainer.renders.offer.value = it }
        // which page opens: an intent extra (`--es page mrms`, used by the emulator scripts), else Today
        val asked = intent?.stateConfig()
        val start = asked?.page?.id ?: "today"
        setContent {
            val dark = isSystemInDarkTheme()
            var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(listOf("today", "spc", "mrms", "nbm", "gfs", "hourly", "point", "compare", "overview").firstOrNull { it == start && (AppMode.offers(it) || asked != null) } ?: "today") }
            fun open(p: String) { AppContainer.prefs.edit { putString("page", p) }; page = p }
            // the radar page holds large grids: let go of them while another page is up, however that page was reached (only once it has been opened: the page's
            // model is made, and reads its data, when first used)
            val radarSeen = remember { booleanArrayOf(false) }
            androidx.compose.runtime.LaunchedEffect(page) {
                if (page == "mrms") { radarSeen[0] = true; mrmsViewModel.wake() } else if (radarSeen[0]) mrmsViewModel.sleep()
            }
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                // the last run ended in a crash: offer to report it (a GitHub issue the user sends)
                val crashContext = LocalContext.current
                var crash by remember { mutableStateOf(CrashReport.pending(crashContext)) }
                crash?.let { report ->
                    AlertDialog(
                        onDismissRequest = { crash = null },
                        title = { Text("The app closed unexpectedly") },
                        text = { Text("Send a report? It opens a GitHub issue with the error, the app version and your phone model, for you to read and send. It has no places or location.") },
                        confirmButton = { TextButton(onClick = { CrashReport.send(crashContext, report); crash = null }) { Text("Open the issue") } },
                        dismissButton = { TextButton(onClick = { crash = null }) { Text("Not now") } },
                    )
                }
                // a render that finished (or whose notification was tapped): the system share sheet for it
                val offered by AppContainer.renders.offer.collectAsStateWithLifecycle()
                val renderContext = LocalContext.current
                LaunchedEffect(offered) {
                    val id = offered ?: return@LaunchedEffect
                    AppContainer.renders.offer.value = null
                    AppContainer.renders.get(id)?.let { j -> j.file?.takeIf { it.exists() }?.let { shareFile(renderContext, it, j.mime, "Share") } }
                }
                // notifications for the progress of a render: asked for once, when the first one is queued
                val renderJobs by AppContainer.renders.jobs.collectAsStateWithLifecycle()
                LaunchedEffect(renderJobs.isNotEmpty()) {
                    if (renderJobs.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= 33 && !AppContainer.prefs.getBoolean("asked_notifications", false) &&
                        androidx.core.content.ContextCompat.checkSelfPermission(renderContext, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        AppContainer.prefs.edit { putBoolean("asked_notifications", true) }
                        notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                // in landscape the navigation bar and the camera cutout sit at the sides: keep the pages clear of them (top and bottom are padded by each page)
                Surface(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), color = MaterialTheme.colorScheme.background) {
                    // each page's view model is created only when the page is first opened
                    // the page menu opens any page; the page being opened reads the favorites, places and settings the others may have changed
                    val go: (String) -> Unit = { name ->
                        val p = pageNamed(name.substringBefore(':')) ?: name
                        // between the model pages the time and the area go along (the page menu; the chips that open a page on a set view do their own)
                        val link = if (page in PageLink.pages && p in PageLink.pages && p != page && name == p) when (page) {
                            "spc" -> viewModel.linkOut(); "gfs" -> gfsViewModel.linkOut(); "nbm" -> nbmViewModel.linkOut(); else -> hourlyViewModel.linkOut()
                        } else null
                        if (name == "alerts") overviewViewModel.pickTab(0)
                        if (name.substringBefore(':') == "outlook") overviewViewModel.openOutlookDay(name.substringAfter(':', "1").toIntOrNull()?.coerceIn(1, 8) ?: 1)       // a link to the outlook opens the Overview on the tab of its day (Days 4 to 8: a day of the last tab)
                        open(p)
                        if (link != null) when (p) { "spc" -> viewModel.linkIn(link); "gfs" -> gfsViewModel.linkIn(link); "nbm" -> nbmViewModel.linkIn(link); else -> hourlyViewModel.linkIn(link) }
                        when (p) { "spc" -> viewModel.reloadFromPrefs(); "mrms" -> mrmsViewModel.reloadFromPrefs(); "nbm" -> nbmViewModel.reloadFromPrefs(); "gfs" -> gfsViewModel.reloadFromPrefs(); "hourly" -> hourlyViewModel.reloadFromPrefs() }
                    }
                    // the extended point view opens the synoptic set up of a time on the REFS page, or on the GFS page beyond its range
                    val toSynoptic: (Long, Cycle?) -> Unit = { valid, run ->
                        if (run != null) { viewModel.showValid(valid, run); go("spc") } else { gfsViewModel.showValid(valid); go("gfs") }
                    }
                    LaunchedEffect(widgetIntent.value) {
                        val i = widgetIntent.value ?: return@LaunchedEffect
                        widgetIntent.value = null
                        // where the app was asked to open (a widget, a notification, a link): an app already open is not started again, so it turns to it here
                        val c = i.stateConfig() ?: return@LaunchedEffect
                        val sector = simplemodelview.Sector.all.firstOrNull { it.name == c.sector } ?: simplemodelview.Sector.all[0]
                        go(c.page.id)
                        c.day?.let { d -> if (d <= 3) overviewViewModel.pickTab(d) else { overviewViewModel.pickTab(4); overviewViewModel.pickDay(d) } }
                        c.place?.let { name -> todayViewModel.showFromWidget(name, c.hours) }
                        val valid = c.valid
                        // a widget's view: the model page, on its product, area and time
                        if (valid != null) when {
                            c.view == simplemodelview.StateConfig.VIEW_SEVERE -> viewModel.showSevere(valid, sector)
                            c.view == simplemodelview.StateConfig.VIEW_JET_DEW -> {          // the Jet + dew picture of the GFS: the 500 mb height with the three winds over the dewpoint
                                gfsViewModel.showView(valid, simplemodelview.WindProducts.STACK, "td2m", gfsViewModel.state.value.vorticity, GFS_SECTORS.firstOrNull { it.name == sector.name })
                            }
                            c.page == simplemodelview.AppPage.REFS -> c.product?.let { id -> viewModel.showWidgetView(id, valid, sector) }
                            c.page == simplemodelview.AppPage.MRMS -> mrmsViewModel.showWidgetView(sector, valid)
                            else -> {}
                        }
                        // a point: the crosshair on it
                        // (in the activity's scope: this effect ends as soon as the intent is cleared)
                        c.point?.let { (lat, lon) -> lifecycleScope.launch {
                            val p = simplemodelview.Place("Link", lat, lon)
                            // (a page just opened has no picture yet to put a crosshair on: wait for its first one, a minute at most)
                            val ready: () -> Boolean = when (c.page) {
                                simplemodelview.AppPage.REFS -> { { viewModel.state.value.map != null } }; simplemodelview.AppPage.MRMS -> { { mrmsViewModel.state.value.map != null } }
                                simplemodelview.AppPage.NBM -> { { nbmViewModel.state.value.map != null && nbmViewModel.state.value.style != null } }; simplemodelview.AppPage.GFS -> { { gfsViewModel.state.value.map != null && gfsViewModel.state.value.style != null } }
                                simplemodelview.AppPage.HOURLY -> { { hourlyViewModel.state.value.map != null && hourlyViewModel.state.value.style != null } }
                                else -> { { true } }
                            }
                            var waited = 0
                            while (!ready() && waited < 60_000) { kotlinx.coroutines.delay(250); waited += 250 }
                            when (c.page) {
                                simplemodelview.AppPage.REFS -> viewModel.goToPlace(p); simplemodelview.AppPage.MRMS -> mrmsViewModel.goToPlace(p)
                                simplemodelview.AppPage.NBM -> nbmViewModel.goToPlace(p); simplemodelview.AppPage.GFS -> gfsViewModel.goToPlace(p)
                                simplemodelview.AppPage.HOURLY -> hourlyViewModel.goToPlace(p)
                                else -> {}
                            }
                        } }
                    }
                    // the standard progress line of background work (Compare's scoring, renders): the model pages and Compare have it in their own footers, the other pages here, over their bottom edge
                    // the REFS page on the same view, when a REFS run has that time (it reaches about 60 hours); its 500 mb view with the same color and vorticity switch
                    val toRefsWind: (Long, String, Boolean, String) -> Unit = { valid, color, vort, sector ->
                        lifecycleScope.launch {
                            val run = refsRunWith(valid, pastHours = 24)
                            if (run == null) android.widget.Toast.makeText(applicationContext, "REFS does not reach that time", android.widget.Toast.LENGTH_SHORT).show()
                            else { viewModel.prepareWind(color, vort, Sector.all.firstOrNull { it.name == sector }); viewModel.showValid(valid, run); go("spc") }
                        }
                    }
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                    if (page == "today") TodayScreen(todayViewModel, go)
                    else if (page == "point") PointScreen(pointViewModel, go, toSynoptic)
                    else if (page == "gfs") GfsScreen(gfsViewModel, go, toRefsWind)
                    else if (page == "compare") CompareScreen(compareViewModel, go)
                    else if (page == "overview") OverviewScreen(overviewViewModel, go, { sector -> mrmsViewModel.showAlertArea(sector); go("mrms") }) { valid, run, sector ->
                        // the region of the overview goes with it: REFS, else GFS, opens on the same area
                        if (run != null) viewModel.pickSector(sector) else gfsViewModel.pickSector(sector)
                        toSynoptic(valid, run)
                    }
                    else if (page == "nbm") NbmScreen(nbmViewModel, go)
                    else if (page == "hourly") HourlyScreen(hourlyViewModel, go) { valid, color, sector -> toRefsWind(valid, color, color == "absv", sector) }
                    else if (page == "mrms") MrmsScreen(mrmsViewModel, go)
                    else {
                        LaunchedEffect(dark) { viewModel.setDark(dark) }
                        val colorsVersion by ColorChoices.version.collectAsStateWithLifecycle()
                        val colorsAtStart = remember { colorsVersion }
                        LaunchedEffect(colorsVersion) { if (colorsVersion != colorsAtStart) viewModel.colorsChanged() }
                        RefsScreen(viewModel, go) { valid, level, color, vort, sector ->
                            // the GFS page on the same view: area, then the time (which opens 500 mb), then the level, color and vorticity switch
                            gfsViewModel.showView(valid, level, color, vort, GFS_SECTORS.firstOrNull { it.name == sector })
                            go("gfs")
                        }
                    }
                    if (page == "today" || page == "point" || page == "overview")
                        BackgroundWorkLine(Modifier.align(Alignment.BottomCenter).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)).navigationBarsPadding())
                    // Settings > Developer > Timings on: says when the page has finished loading (only the shown page's model is read: reading another would start it)
                    val (busy, failed) = when (page) {
                        "today" -> todayViewModel.state.only { (it.busy || it.thunderBusy || it.windBusy || it.pointBusy || it.precipBusy || it.meteoBusy) to (it.error != null) }
                        "point" -> pointViewModel.state.only { it.busy to (it.error != null) }
                        "gfs" -> gfsViewModel.state.only { it.busy to (it.error != null) }
                        "nbm" -> nbmViewModel.state.only { it.busy to (it.error != null) }
                        "hourly" -> hourlyViewModel.state.only { it.busy to (it.error != null) }
                        "mrms" -> mrmsViewModel.state.only { it.busy to (it.error != null) }
                        "compare" -> compareViewModel.state.only { it.busy to (it.error != null) }
                        "overview" -> overviewViewModel.state.only { it.busy to (it.note != null && it.map == null) }
                        else -> viewModel.state.only { it.busy to (it.error != null) }
                    }
                    LoadFlag(page, busy, failed, Modifier.align(Alignment.BottomEnd))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RefsScreen(vm: RefsViewModel, onOpen: (String) -> Unit, onGfs: (Long, Int, String, Boolean, String) -> Unit) {
    val s by vm.state.exceptTurns { a, b -> a.copy(cam = b.cam) == b }       // (the globe below reads the camera itself)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var places by remember { mutableStateOf(false) }
    var soundingStations by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var savingPlace by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    // settings export / import go through the system file pickers: the app needs no storage permission
    var restartAsk by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { if (vm.importSettings(context.contentResolver, uri)) restartAsk = true }
    }
    LifecycleResumeEffect(Unit) { val watch = vm.watchRuns(); vm.promptForContact(); AppContainer.outlook.refreshIfStale(); onPauseOrDispose { watch.cancel() } }

    val dark = isSystemInDarkTheme()
    val mapBackground = if (dark) Color(0xFF202428) else Color(0xFFEDEFF2)     // the map picture's own background: no dead white around it
    val panel = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)

    // The map fills the whole screen (under the system bars); the controls are two thin translucent strips floating over the empty
    // bands above and below it. Tablets / landscape: controls in a column on the left, the map filling the rest.
    var topPx by remember { mutableIntStateOf(0) }       // the heights of the strips floating over the map: the compare's panes fit between them
    var bottomPx by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(mapBackground)) {
        val wide = maxWidth >= 720.dp && maxWidth > maxHeight
        val head: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
          // the header sizes its own buttons ([ButtonSize]) instead of having each padded out
          androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp) {
            // the time on show (the run is on its own chip); a probability over a span of hours says which hours
            val valid = s.times.getOrNull(s.timeIndex)
            val hour = s.forecastHour?.let { "  f${it.toString().padStart(2, '0')}" }.orEmpty()
            val guidance = simplemodelview.RefsGuidance.of(vm.activeProduct(s)?.id)?.takeIf { vm.activeProduct(s)?.id == s.product?.id }
            ModelHeader(
                page = "spc", onOpen = onOpen, bare = true, inline = true,
                top = {
                    val activeProduct = vm.activeProduct(s)
                    val stepped = vm.steppable(s)
                    val at = stepped.indexOfFirst { it.id == activeProduct?.id }
                    ProductStepButton(next = false, enabled = at > 0) { vm.stepProduct(-1) }
                    // (the radar page's product button: the whole width for the name, in its short form)
                    androidx.compose.material3.OutlinedButton(
                        onClick = { picker = true }, modifier = Modifier.weight(1f).chipSize(), shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text(activeProduct?.title?.let { simplemodelview.shortProductTitle(it) } ?: "Product", color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    ProductStepButton(next = true, enabled = at in 0 until stepped.size - 1) { vm.stepProduct(1) }
                    CycleMenu(if (s.compare && s.activePane == 1 && s.other != null) s.otherCycle ?: s.cycle else s.cycle, s.cycles, vm::pickCycleActive)
                },
                menu = { MoreMenu(onPlaces = { places = true }, onSettings = { settings = true }, onAbout = { about = true }, compare = s.compare, canCompare = s.other != null, onGlobe = s.globe, onCompare = vm::setCompare, onSwap = vm::swapPanes, canSound = s.tapLatLon != null, onSounding = { soundingStations = true }, diff = s.diff, onDiff = vm::setDifference) },
                product = {
                    Column(Modifier.fillMaxWidth()) {
                        // one row of chips for whatever the product offers, scrolled sideways when they do not fit
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            RefsHazardRow(s, vm.activeProduct(s), onProduct = { id -> s.products.firstOrNull { it.id == id }?.let(vm::pickProduct) }, onOverlay = vm::setOverlay)
                            RefsAmountRow(vm.activeProduct(s), s.products.mapTo(HashSet()) { it.id }) { id -> s.products.firstOrNull { it.id == id }?.let(vm::pickProduct) }
                            RefsFoldRow(vm.activeProduct(s), s.products.mapTo(HashSet()) { it.id }) { id -> s.products.firstOrNull { it.id == id }?.let(vm::pickProduct) }
                            if (vm.activeProduct(s)?.hasMembers == true && s.members.isNotEmpty()) MemberMenu(if (vm.activeProduct(s)?.id.let { it == "cref" || it == simplemodelview.MEMBER_HELICITY }) s.members else s.members.take(simplemodelview.PaintballLines.STORE_MEMBERS), if (s.compare && s.activePane == 1 && s.other != null) s.otherMember ?: s.member else s.member, vm::pickMemberActive)
                        }
                        vm.activeProduct(s)?.id?.let(simplemodelview.Amounts::parse)?.let { Text(it.sentence, style = MaterialTheme.typography.bodySmall) }
                        if (vm.activeProduct(s)?.let { simplemodelview.WindProducts.isWind(it.id) } == true) WindChooser(s.products, s.windLevel, s.windColor, vm::pickWindLevel, vm::pickWindColor, onSevere = vm::pickSevereWind, vorticity = s.settings.refsVorticity, onVorticity = { on -> vm.setSettings(s.settings.copy(refsVorticity = on)) },
                            otherLabel = "GFS, same time", onOther = s.times.getOrNull(s.timeIndex)?.let { valid -> { onGfs(valid, s.windLevel, s.windColor, s.settings.refsVorticity, s.sector.name) } })
                    }
                },
                timeText = valid?.let { (guidance?.span(it, System.currentTimeMillis() / 1000) ?: LocalTimes.day(it)) + hour }.orEmpty(),
                timeShort = listOfNotNull(valid?.takeIf { guidance == null }?.let { LocalTimes.day(it) }),
                busy = s.busy && s.map != null, run = {},
                sector = s.sector.name, onSector = vm::pickSector,
                region = { SectorMenu(if (s.globe) "Globe" else s.sector.name, onGlobe = { vm.setGlobe(true) }, onPick = { if (s.globe) vm.zoomGlobeTo(it) else { vm.setGlobe(false); vm.pickSector(it) } }, onMapHere = if (s.globe) vm::showMapHere else null) },
                canShare = s.map != null, onShare = { sharing = true },
                notice = s.notice, onDismissNotice = vm::dismissNotice,
                onReload = vm::goToNow, canReload = s.times.size > 1, status = null,
                extra = {
                    s.late?.let { LateLine(it) }
                    // (M04 is one more member, which only the reflectivity probability of all members counts: on any other map it is in the file info alone)
                    val counted = s.product?.id == "pbl_cref" && simplemodelview.PaintballLines.extraNames[0] in
                        simplemodelview.PaintballLines.extrasFor(AppContainer.prefs.getInt("mpas_which", simplemodelview.PaintballLines.SPC_ONLY), mpasOn())
                    if (counted) s.lateMember?.let { LateLine(it) }
                    s.newerCycle?.let {
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("New run ${it.label} is available", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = vm::loadNewerCycle) { Text("Load") }
                            TextButton(onClick = vm::dismissNewerCycle) { Text("Later") }
                        }
                    }
                },
            )
          }
        }
        val mapArea: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier, contentAlignment = Alignment.Center) {
                when {
                    s.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text(s.error!!, color = MaterialTheme.colorScheme.error)
                        Button(onClick = vm::load, modifier = Modifier.padding(top = 12.dp)) { Text("Retry") }
                    }
                    s.map != null || s.globe -> if (s.globe) GlobeView(vm, tapCard(s, vm, topPx, bottomPx) { savingPlace = true }) else MapView(s, vm, tapCard(s, vm, topPx, bottomPx) { savingPlace = true }, (if (MinimalUi.on) minimalCompareTop() else with(density) { topPx.toDp() }), (if (MinimalUi.on) minimalCompareBottom() else with(density) { bottomPx.toDp() }))
                    else -> BusySpinner(big = true)
                }
            }
        }
        val readoutBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            BackgroundWorkLine()
            s.overlayNote?.let { note ->
                // (which run and hours the laid-over contours are from is in the panel; on screen only when there are none, or they are from another run than the map)
                val from = Regex("""^REFS (\d\dZ) run""").find(note)?.groupValues?.get(1)
                val text = when {
                    note.startsWith("No ") -> note
                    from != null && s.cycle?.label?.endsWith(from) == false -> "Contours are from the $from run"
                    else -> null
                }
                text?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall) }
            }
            // the read-out is a card at the point on the map; the bar is left for where there is no one point: a compare's panes, or no crosshair
            s.readout?.takeIf { if (s.globe) s.tapLatLon == null else s.compare || s.crosshair == null }?.let {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (s.tapLatLon != null) TextButton(onClick = { savingPlace = true }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Save") }
                    TextButton(onClick = vm::clearTap, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Clear") }
                }
            }
        }
        val controlsBlock: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            MapLayersRow(PageMapFeatures.REFS, s.times.getOrNull(s.timeIndex), s.settings.contours, info = {
                RefsFileInfo(s.fileTime, s.cycle, s.progress?.takeIf { it.cycle == s.cycle && it.productId == s.product?.id }, s.overlayNote, s.nextRun, s.lateMember)
            }) { vm.setSettings(s.settings.copy(contours = it)) }
            TimingsLine(s.settings.showTimings)
            s.style?.let {
                val which = AppContainer.prefs.getInt("mpas_which", simplemodelview.PaintballLines.SPC_ONLY)
                val names = if (s.product?.id == "pbl_cref") simplemodelview.PaintballLines.legendNames(which, mpasOn(), s.members) else s.members.take(10)
                Legend(it, names, withMembers = s.product?.id?.let(simplemodelview.PaintballLines::isPaintballLines) == true) }
            s.memberNote?.let { Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 12.dp)) }
            if (s.product?.id == "pbl_cref") {
                val withMpas = mpasOn()
                var which by remember { mutableIntStateOf(AppContainer.prefs.getInt("mpas_which", simplemodelview.PaintballLines.SPC_ONLY)) }
                val chosen = simplemodelview.PaintballLines.effective(which, withMpas)
                // SPC REFS (the default): the store's ten, as SPC's own picture counts them. All members: those plus REFS M04 (AWS) and, with the MPAS runs on, the MPAS runs. MPAS: the MPAS runs alone.
                val P = simplemodelview.PaintballLines
                val sets = buildList { add("SPC REFS" to P.SPC_ONLY); add("All members" to P.BOTH); if (withMpas) add("MPAS only" to P.MPAS_ONLY) }
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Members", style = MaterialTheme.typography.labelSmall)
                    for ((name, id) in sets) FilterChip(chosen == id || (id == P.BOTH && chosen == P.REFS_ONLY), { which = id; vm.setMemberView(id) }, label = { Text(name, fontSize = 12.sp) }, modifier = Modifier.height(28.dp))
                }
            }
            if (s.compare && s.paneB != null) s.styleB?.let { Legend(it, s.members) }
            if (s.times.size > 1) {
                if (!AppMode.simple) LoopRangeBar(s.times, { vm.loopWindowFor(s) }, s.timeIndex, s.loopTimes != null, vm::setLoopTimes, TimeStep.frames(s.times, vm.upperAir(s))) { vm.setLoopLength(0) }
                TimeBar(
                    s.timeIndex, s.times.size, s.playing, vm::togglePlay, vm::pickTime, loopMenu = !AppMode.simple, length = s.loopLength, onLength = vm::setLoopLength,
                    more = { close -> TimeStepChoices(vm.upperAir(s), s.times) { close(); vm.restartLoop() } },
                    kept = TimeStep.frames(s.times, vm.upperAir(s)),
                ) {
                    TimeMenu(s.times, s.timeIndex, { i -> s.cycle?.let { c -> "${LocalTimes.day(s.times[i])}  (f${((s.times[i] - c.epochSeconds) / 3600).toString().padStart(2, '0')})" } ?: LocalTimes.day(s.times[i]) }, vm::pickTime)
                    if (AppMode.simple) TimeStepMenu(vm.upperAir(s), s.times, vm::restartLoop)
                }
            }
            s.prefetch?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        }
        val foot: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = { readoutBlock(); controlsBlock() }
        // the map fills the screen (on a wide one it leaves the left column its room); the controls come over it as on every model page
        LaunchedEffect(wide) { if (wide) { topPx = 0; bottomPx = 0 } }
        mapArea(Modifier.fillMaxSize().padding(start = if (wide && !MinimalUi.on) 380.dp else 0.dp))
        ModelLayout(
            wide = wide, head = head, foot = foot, onTopHeight = { topPx = it; vm.setGlobeInsets(topPx, bottomPx) }, onBottomHeight = { bottomPx = it; vm.setGlobeInsets(topPx, bottomPx) },
            minimal = {
            MinimalChrome(
                listOfNotNull(s.cycle?.let { "Run ${it.label.substringAfterLast(' ')}" }, s.times.getOrNull(s.timeIndex)?.let { "Valid ${LocalTimes.day(it)}" }, s.forecastHour?.let { "f${it.toString().padStart(2, '0')}" }).joinToString("  "),
                s.busy && s.map != null, panel, readoutBlock, { head(); controlsBlock() }, page = "spc", onOpenPage = onOpen,
                onStep = { d -> simplemodelview.stepNeighbor(TimeStep.frames(s.times, vm.upperAir(s)), s.timeIndex, d)?.let(vm::pickTime) },
                canBack = simplemodelview.stepNeighbor(TimeStep.frames(s.times, vm.upperAir(s)), s.timeIndex, -1) != null, canForward = simplemodelview.stepNeighbor(TimeStep.frames(s.times, vm.upperAir(s)), s.timeIndex, 1) != null, step = { TimeStepMenu(vm.upperAir(s), s.times, vm::restartLoop) },
            )
            },
        )
    }

    if (s.contactPrompt) ContactDialog(onSave = { vm.setSettings(s.settings.copy(contactEmail = it)); vm.dismissContactPrompt() }, onNotNow = vm::dismissContactPrompt,
        onImport = { vm.dismissContactPrompt(); importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) })
    var intoPane by remember(picker) { mutableIntStateOf(if (s.compare) s.activePane else 0) }          // the picker's 1 / 2: it opens on the selected pane
    val paneRow: (@Composable () -> Unit)? = if (AppMode.simple || s.globe) null else ({ PaneNumbers(intoPane) { intoPane = it } })
    val listed = simplemodelview.Catalog.forPicker(s.products)
    val coming = if (s.later.isEmpty()) emptyList() else simplemodelview.Catalog.forPicker(s.products + s.later).filter { p -> listed.none { it.id == p.id } }
    if (picker) ProductPicker(listed, pickerCurrent(s.products, vm.activeProduct(s)), s.favorites, onToggle = vm::toggleFavorite, onPick = { picker = false; vm.usePane(intoPane); vm.pickProduct(it) }, onDismiss = { picker = false }, simpleIds = simplemodelview.SimpleProducts.refs, topItem = paneRow, later = coming)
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
    if (places) PlacesDialog(
        s.places, onDismiss = { places = false },
        onGo = { places = false; vm.goToPlace(it) },
        onDelete = AppContainer.places::delete, live = live, onEdit = AppContainer.places::edit, read = vm::readAt, marked = s.tapLatLon,
    )
    if (restartAsk) RestartDialog(onLater = { restartAsk = false })
    if (settings) AppSettingsDialog(onDismiss = { settings = false }, onChange = vm::setSettings)
    if (sharing) ShareDialog(
        canLoop = s.times.size > 1, current = s.sector.name, globe = s.globe, comparing = s.compare && s.other != null, onDismiss = { sharing = false },
        initialSize = AppContainer.videoSize,
        estimate = { area, size -> vm.estimateLoopMegabytes(area, size) },
        onShare = { area, loop, size ->
            AppContainer.videoSize = size
            sharing = false
            scope.launch {
                if (!loop) {
                    try {
                        val file = vm.buildShareFile(area, size) ?: throw IllegalStateException("there is no map at this time")
                        shareFile(context, file, "image/png", "Share map")
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { vm.reportNotice("Could not make the picture: ${e.message}") }
                } else {
                    // made in the background (the Renders list and a notification show how far it is): the share sheet opens when it is done
                    AppContainer.renders.enqueueLoop("REFS loop · ${s.product?.title.orEmpty()}", vm::reportNotice) { progress -> vm.buildLoopFile(area, size, progress) }
                }
            }
        },
    )
    if (about) AboutDialog("About simplemodelview", { about = false },
        "simplemodelview is an unofficial viewer for the Storm Prediction Center's experimental REFS ensemble products.\n\n" +
            "Data: NOAA/NWS Storm Prediction Center. Not affiliated with or endorsed by NOAA, the NWS or SPC. " +
            "Experimental guidance only: do not use it for warnings or safety decisions; follow official NWS products.\n\n" +
            "License: GPLv3.",
    )
}

private fun tapCard(s: UiState, vm: RefsViewModel, top: Int, bottom: Int, onSave: () -> Unit): TapCard? =
    s.readout?.let {
        TapCard(it, onSave.takeIf { s.tapLatLon != null }, vm::clearTap, top, bottom,
            time = s.times.getOrNull(s.timeIndex)?.let { t -> LocalTimes.day(t) }, source = vm.activeProduct(s)?.title)
    }

/** The REFS globe (see [GlobeSurface]). */
@Composable
private fun GlobeView(vm: RefsViewModel, card: TapCard?) {
    Live(vm.state) { s -> GlobeSurface(s.map, s.cam, s.tapLatLon, "SPC REFS globe", onSize = vm::setGlobeSize, onGesture = vm::globeGesture, onTap = vm::onGlobeTap, gpuLines = vm.globeGpuLines(s) + s.globeContours + s.globeBarbs, gpuFields = listOfNotNull(s.globeField, s.globeUhFill), under = s.globeUnder, mapCam = s.mapCam, card = card, loading = s.product?.title.orEmpty().takeIf { s.busy }) }
}

/** The REFS map picture (see [ZoomableMap]). */
@Composable
private fun MapView(s: UiState, vm: RefsViewModel, card: TapCard?, insetTop: Dp = 0.dp, insetBottom: Dp = 0.dp) {
    LocationMarks.watch()
    val bitmap = s.map ?: return
    val second = s.paneB
    if (s.compare && (second != null || s.paneBLoading) && s.other != null && !s.playing) {
        ComparePanes(Modifier.padding(top = insetTop, bottom = insetBottom), bitmap, second, s.product?.title.orEmpty() + (if (s.otherMember != null) " \u00B7 " + simplemodelview.Palettes.memberDisplayName(s.members.getOrElse(s.member) { "?" }) else "") + (if (s.otherCycle != null) s.cycle?.let { c -> " \u00B7 ${c.hour.toString().padStart(2, '0')}Z f${s.forecastHour}" }.orEmpty() else ""), s.titleB ?: s.other.title, if (isSystemInDarkTheme()) Color(0xFF202428) else Color(0xFFEDEFF2), s.crosshair, s.detail, vm::setViewport, vm::onTap, vm::onTap, s.focus, vm::focusApplied, s.activePane, vm::selectPane,
            loadingA = s.product?.title.orEmpty().takeIf { s.busy }, loadingB = s.other.title.takeIf { s.busy || (s.paneBLoading && s.error == null) },
            gpuA = vm.gpuLayers()?.let { GpuPane(it, listOfNotNull(s.gpuField), vm.gpuText()) }, gpuB = s.gpuB, onGpuFailed = vm::gpuFailed)
        return
    }
    ZoomableMap(bitmap, s.crosshair, "SPC REFS map", detail = s.detail, onViewport = vm::setViewport, onTap = vm::onTap, focus = s.focus, onFocusApplied = vm::focusApplied, gpuLayers = vm.gpuLayers(), gpuField = s.gpuField, gpuFields = s.gpuFields, gpuText = vm.gpuText(), onGpuFailed = vm::gpuFailed, gpuParticles = s.gpuParticles, card = card)
    LoadingCover(s.product?.title.orEmpty().takeIf { s.busy && !s.playing })
}

/** How far along a color bar (0 to 1) a value falls: each stop owns an equal part of the bar, from its value to the next stop's (the last to [top], else as far as the one before it). */
internal fun legendPosition(stops: List<simplemodelview.Stop>, top: Double?, value: Float): Float {
    if (stops.isEmpty()) return 0f
    val n = stops.size
    val i = stops.indexOfLast { it.value <= value }
    if (i < 0) return 0.001f
    val lo = stops[i].value
    val hi = if (i + 1 < n) stops[i + 1].value else top ?: (lo + (if (n > 1) lo - stops[n - 2].value else 1.0))
    val inside = if (hi > lo) ((value - lo) / (hi - lo)).coerceIn(0.0, 1.0).toFloat() else 0f
    return ((i + inside) / n).coerceIn(0.001f, 1f)
}

/** A number under a color bar: where it starts (dp), the value it stands for, and whether it is one of the marks. */
internal class BarNumber(val text: String, val x: Float, val value: Double, val mark: Boolean, val upTo: Double = value)

/**
 * The number row of a bar with [marks] (the range of what is drawn): each mark's number starts at its value and wins its place (two too close are written as one),
 * the standard numbers (every [every]th stop) go where they do not run into one, and any stretch of more than [apart] left without a number gets one from the stops
 * in it, the nearest to its middle that fits. [width] is the bar's, in dp.
 */
internal fun markedLabels(stops: List<simplemodelview.Stop>, labels: List<String>, top: Double?, marks: List<Float>, every: Int, width: Float, apart: Double = 15.0): List<BarNumber> {
    fun wide(text: String) = text.length * 6.2f + 3f                // a small label: about 6.2 dp a character, and a gap
    fun place(text: String, at: Float) = (width * at).coerceAtMost(width - wide(text)).coerceAtLeast(0f)
    val placed = ArrayList<BarNumber>()
    fun fits(n: BarNumber) = placed.none { n.x < it.x + wide(it.text) && it.x < n.x + wide(n.text) }
    for (m in marks) {
        val text = Math.round(m).toString()
        val n = BarNumber(text, place(text, legendPosition(stops, top, m)), m.toDouble(), true)
        if (fits(n)) placed += n else {
            val other = placed.removeAt(placed.lastIndex)
            val both = "${other.text}\u2013$text"
            placed += BarNumber(both, other.x.coerceAtMost(width - wide(both)).coerceAtLeast(0f), other.value, true, m.toDouble())
        }
    }
    fun standard(i: Int) = BarNumber(labels[i], width * i / stops.size, stops[i].value, false)
    for (i in stops.indices step every) standard(i).let { if (it.x + wide(it.text) <= width + 3f && fits(it)) placed += it }
    var tries = stops.size * 2                 // (a bound: each round adds a number or takes a standard one out of the way)
    while (tries-- > 0) {
        val (a, b) = placed.sortedBy { it.value }.zipWithNext().firstOrNull { (a, b) -> b.value - a.upTo > apart } ?: break
        val middle = (a.upTo + b.value) / 2
        val fill = stops.indices.map(::standard).filter { it.value > a.upTo && it.value < b.value && fits(it) }.minByOrNull { kotlin.math.abs(it.value - middle) }
        // nothing fits between them: a standard number at one end gives up its place, so one nearer can be written
        if (fill != null) placed += fill else if (!b.mark) placed.remove(b) else if (!a.mark) placed.remove(a) else break
    }
    return placed.sortedBy { it.x }
}

/** What a member legend's colors stand for. */
@Composable
private fun MemberKey(members: List<String>, lines: Boolean, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Member colors") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Cells: a member over the threshold, in its color.", style = MaterialTheme.typography.bodySmall)
                if (lines) Text("Lines: the 40-km probability, the share of the members, in %.", style = MaterialTheme.typography.bodySmall)
                for (name in members) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(Color(0xFF000000.toInt() or (Palettes.memberColors[name] ?: 0x808080))))
                    Text("  " + Palettes.memberDisplayName(name), style = MaterialTheme.typography.bodyMedium)
                }
            }
        })
}

@Composable
internal fun Legend(given: Style, members: List<String>, withMembers: Boolean = false, marks: List<Float> = emptyList(), floor: Boolean = false,
    /** The one of [marks] that is not on screen, drawn faint; and the marks in words, for the bar's popup. */ faint: Float? = null, note: String? = null,
    /** A thin bar alone, for scales that share a row of numbers (winter's three); its colors, dimming and popup are the full bar's. */
    bare: Boolean = false) {
    val larger = androidx.compose.ui.platform.LocalDensity.current.fontScale       // (the numbers' places are worked out for normal text)
    // the color bar's choice for this scale: the safe colors put in, the bands outside the range faded; a tap opens the popup that sets them
    val colorsVersion by ColorChoices.version.collectAsState()
    val choice = remember(given, colorsVersion) { ColorChoices.of(given) }
    val style = remember(given, choice) {
        ColorScales.apply(given, choice?.copy(low = null, high = null)).let { s -> if (floor) s.copy(stops = s.stops.filter { it.value >= s.hideBelow }) else s }
    }
    val shownRange = remember(style, choice) { choiceRange(style.stops, choice) }
    var popup by remember { mutableStateOf(false) }
    val tappable = ColorScales.key(given) != null && style.stops.size >= 2 && style.kind != Kind.Categorical && style.kind != Kind.Paintball && !withMembers
    if (popup && tappable) ColorBarPopup(given, style.stops, note) { popup = false }
    // a member legend has no words under it: a tap on either bar opens them, with each member's name and color
    val memberLegend = style.kind == Kind.Paintball || withMembers
    var key by remember { mutableStateOf(false) }
    if (key) MemberKey(members, withMembers) { key = false }
    Column(Modifier.fillMaxWidth().then(if (tappable) Modifier.clickable { popup = true } else if (memberLegend) Modifier.clickable { key = true } else Modifier).padding(horizontal = 12.dp, vertical = 2.dp)) {
        if (memberLegend) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                for (name in members) Box(Modifier.weight(1f).height(10.dp).background(Color(0xFF000000.toInt() or (Palettes.memberColors[name] ?: 0x808080))))
            }
            if (style.kind == Kind.Paintball) return
        }
        if (style.stops.isEmpty()) return
        if (style.kind == Kind.Categorical) {      // a swatch and name per category
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                style.stops.forEachIndexed { i, stop ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(Color(0xFF000000.toInt() or stop.rgb)))
                        Text(" " + style.labels.getOrElse(i) { "" }, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            return
        }
        if (bare) {
            Row(Modifier.fillMaxWidth()) {
                for ((i, stop) in style.stops.withIndex()) Box(Modifier.weight(1f).height(5.dp).background(Color(0xFF000000.toInt() or stop.rgb).copy(alpha = if (hiddenBand(i, shownRange)) 0.15f else 1f)))
            }
            return
        }
        // the color bar with a number under the start of its colors, as many as fit (the shared picture's legend does the same), and the units over its right end
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stops = style.stops
            val labels = stops.map { MapRenderer.label(it, style) }
            val top = style.top?.let { MapRenderer.label(simplemodelview.Stop(it, 0), style) }
            val widest = (labels + listOfNotNull(top)).maxOf { it.length }
            val labelWidth = ((widest * 6.6f + 8f) * larger).dp                          // a small label: about 6.6 dp a character, and a gap
            val every = kotlin.math.ceil(stops.size * labelWidth.value / maxWidth.value).toInt().coerceAtLeast(1)
            val last = (stops.size - 1) / every * every
            val showTop = top != null && last <= stops.size - 2 * every
            // (the units sit to the right of the bar, not on a line of their own)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
              Column(Modifier.weight(1f)) {
                // the range of what is drawn (the surface temperature's coldest and warmest): lines across the bar, and its numbers in the row below
                Box(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth()) {
                        for ((i, stop) in stops.withIndex()) Box(Modifier.weight(1f).height(7.dp).background(Color(0xFF000000.toInt() or stop.rgb).copy(alpha = if (hiddenBand(i, shownRange)) 0.15f else 1f)))
                    }
                    for (m in marks) Box(Modifier.fillMaxWidth(legendPosition(stops, style.top, m)).height(7.dp), contentAlignment = Alignment.CenterEnd) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(Color.White.copy(alpha = if (m == faint) 0.5f else 1f))); Box(Modifier.width(1.dp).fillMaxHeight().background(Color.Black))
                    }
                }
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height((14f * maxOf(larger, 1f)).dp)) {
                    val width = maxWidth
                    if (marks.isEmpty()) {
                        Row(Modifier.fillMaxWidth()) {
                            for (i in stops.indices) Box(Modifier.weight(1f)) {
                                if (i % every == 0) Text(labels[i], Modifier.wrapContentWidth(Alignment.Start, unbounded = true), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                            }
                        }
                        if (showTop) Text(top!!, Modifier.align(Alignment.CenterEnd), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    } else for (n in markedLabels(stops, labels, style.top, marks, every, width.value / larger)) {
                        Text(n.text, Modifier.offset(x = (n.x * larger).dp), style = MaterialTheme.typography.labelSmall, fontWeight = if (n.mark) FontWeight.ExtraBold else null, color = if (faint != null && n.mark && n.value == faint.toDouble()) LocalContentColor.current.copy(alpha = 0.55f) else Color.Unspecified, maxLines = 1, softWrap = false)
                    }
                }
              }
              if (style.units.isNotEmpty()) Text(style.units, Modifier.padding(start = if (widest >= 3) 10.dp else 4.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
internal fun SectorMenu(current: String, onGlobe: (() -> Unit)?, onPick: (Sector) -> Unit, onMapHere: (() -> Unit)? = null, sectors: List<Sector> = Sector.all) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 10.dp)) { Text(current) }
    if (open) SectorPicker(
        current, sectors,
        onGlobe = onGlobe?.let { g -> { open = false; g() } }, onMapHere = onMapHere?.let { m -> { open = false; m() } },
        onPick = { open = false; onPick(it) }, onDismiss = { open = false },
    )
}

@Composable
private fun RowScope.CycleMenu(current: Cycle?, cycles: List<Cycle>, onPick: (Cycle) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(onClick = { open = true }, label = { Text(current?.let { "${it.hour.toString().padStart(2, '0')}Z" } ?: "Run") })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (cycle in cycles) DropdownMenuItem(text = { Text(cycle.label) }, onClick = { open = false; onPick(cycle) })
        }
    }
}

/** The Heights & Winds product's two choices: the level (500 / 700 / 850 mb, and 925 mb on the GFS) and what is in color under its height contours and barbs. */
@Composable
internal fun WindChooser(products: List<Product>, level: Int, colorKey: String, onLevel: (Int) -> Unit, onColor: (String) -> Unit, onSevere: (() -> Unit)? = null, vorticity: Boolean = false, onVorticity: ((Boolean) -> Unit)? = null, otherLabel: String? = null, onOther: (() -> Unit)? = null) {
    val ids = products.map { it.id }.toSet()
    val levels = (simplemodelview.WindProducts.levels + simplemodelview.WindProducts.STACK).filter { l -> simplemodelview.WindProducts.id(l) in ids }
    fun levelName(l: Int) = if (l == simplemodelview.WindProducts.STACK) "500 mb height, 850/700/500 winds" else "$l mb"
    val colors = simplemodelview.WindProducts.colors.filter { c -> simplemodelview.WindProducts.id(level, c) in ids }
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // the severe-weather setup in one tap: 500 mb height with the 850 / 700 / 500 mb jets (barbs) over the 2-m dewpoint
        if (onSevere != null) AssistChip(onClick = onSevere, label = { Text("Severe: jets + Td") })
        var levelOpen by remember { mutableStateOf(false) }
        Box {
            AssistChip(onClick = { levelOpen = true }, label = { Text(levelName(level) + " \u25BE") })
            DropdownMenu(expanded = levelOpen, onDismissRequest = { levelOpen = false }) {
                for (l in levels) DropdownMenuItem(text = { Text(levelName(l)) }, onClick = { levelOpen = false; onLevel(l) })
            }
        }
        // vorticity as a switch beside the winds: on, it is the color under the height lines and barbs; off, the color that was there before comes back (the GFS has it; REFS has no such field)
        // the other model's page on the same view: the level, color, vorticity switch, area and valid time go with it
        if (onOther != null && otherLabel != null) AssistChip(onClick = onOther, label = { Text(otherLabel) })
        if (onVorticity != null) FilterChip(selected = vorticity || colorKey == "absv", onClick = { if (colorKey == "absv") onColor("speed") else onVorticity(!vorticity) }, label = { Text("Vorticity") })
        var colorOpen by remember { mutableStateOf(false) }
        Box {
            AssistChip(onClick = { colorOpen = true }, label = { Text("Color: " + (colors.firstOrNull { it.key == colorKey }?.title ?: "Wind speed") + " \u25BE") })
            DropdownMenu(expanded = colorOpen, onDismissRequest = { colorOpen = false }) {
                for (c in colors) DropdownMenuItem(text = { Text(if (c.key == "tlev") "Temperature at ${if (level == simplemodelview.WindProducts.STACK) 500 else level} mb" else c.title) }, onClick = { colorOpen = false; onColor(c.key) })
            }
        }
    }
}

@Composable
private fun MemberMenu(members: List<String>, current: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(onClick = { open = true }, label = { Text("Member: " + (members.getOrNull(current)?.let { Palettes.memberDisplayName(it) } ?: "choose")) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            members.forEachIndexed { i, name ->
                // the members SPC's REFS does not have (M04 and the MPAS runs, from other sources) sit under their own heading
                if (name in Palettes.notInSpcRefs && members.getOrNull(i - 1)?.let { it !in Palettes.notInSpcRefs } != false)
                    Text("Not in SPC REFS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp))
                DropdownMenuItem(text = { Text(Palettes.memberMenuName(name)) }, onClick = { open = false; onPick(i) })
            }
        }
    }
}

internal const val FAVORITES = "Favorites"

/** Which pane of a compare the product picked next goes into, 1 or 2 (2 turns the compare on). Heads every product picker. */
@Composable
internal fun PaneNumbers(pane: Int, onPane: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Into pane", style = MaterialTheme.typography.labelLarge)
        for (i in 0..1) FilterChip(pane == i, { onPane(i) }, label = { Text("${i + 1}", fontWeight = FontWeight.Bold) })
    }
}

/** The picker's entry for the product on screen: the wind and hazard products are folded into one entry each. */
private fun pickerCurrent(products: List<Product>, shown: Product?): Product? {
    val id = shown?.id ?: return null
    val entry = if (simplemodelview.WindProducts.isWind(id)) simplemodelview.WindProducts.CHOOSER_ID else simplemodelview.RefsGuidance.of(id)?.hazard?.chooserId ?: simplemodelview.Amounts.parse(id)?.chooserId ?: simplemodelview.Folds.chooserId(id)
    return if (entry == null) shown else simplemodelview.Catalog.forPicker(products).firstOrNull { it.id == entry }
}

/** Under the header: a hazard's window chips and the period they cover, and the guidance overlay. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RefsHazardRow(s: UiState, shown: Product?, onProduct: (String) -> Unit, onOverlay: (simplemodelview.RefsGuidance?) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val guidance = simplemodelview.RefsGuidance.of(shown?.id)
    val overlayChip = !AppMode.simple || s.overlay != null
    if (guidance == null && !overlayChip) return
    guidance?.let { g -> RefsWindowChips(g, { onProduct(it.productId) }, s.products.mapTo(HashSet()) { it.id }) }
    if (overlayChip) AssistChip(onClick = { choosing = true }, label = { Text(s.overlay?.let { "+ ${it.hazard.label} ${it.window.chip} \u25BE" } ?: "Overlay \u25BE", maxLines = 1) })
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("REFS guidance overlay") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { RefsGuidancePicker(s.overlay, onOverlay) } },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text("Close") } },
    )
}

/**
 * Under the header: a winter amount's chips. A probability ("12 h probability of > 8 in"): its durations, then the values that duration has. An amount: its statistic (mean, PM mean, maximum),
 * then its durations. Only the combinations the run holds are offered; a change keeps what it can and takes the nearest otherwise.
 */
@Composable
private fun RefsAmountRow(shown: Product?, ids: Set<String>, onProduct: (String) -> Unit) {
    val now = simplemodelview.Amounts.parse(shown?.id ?: return) ?: return
    // the choices are everything the model makes; the ones this run does not hold yet (a new run has only its first hours) are listed but greyed
    val all = simplemodelview.Amounts.known
    val stats = simplemodelview.Amounts.stats(now, all)
    val durations = simplemodelview.Amounts.durations(now, all)
    val values = simplemodelview.Amounts.values(now, all)
    fun held(a: simplemodelview.Amount?) = a != null && a.id in ids
    // read left to right: "Mean over 12 h", "Over 12 h chance of > 8 in"; each is a dropdown
    if (stats.size > 1) AmountDrop(now.stat.chip, stats.map { it.chip }, stats.indexOf(now.stat), { i -> held(simplemodelview.Amounts.withStat(now, stats[i], all)) }) { i -> simplemodelview.Amounts.withStat(now, stats[i], all)?.let { onProduct(it.id) } }
    if (durations.size > 1) {
        Text(if (now.stat.isProbability) "Over" else "over", style = MaterialTheme.typography.labelMedium)
        AmountDrop("${now.hours} h", durations.map { "$it h" }, durations.indexOf(now.hours), { i -> held(simplemodelview.Amounts.withHours(now, durations[i], all)) }) { i -> simplemodelview.Amounts.withHours(now, durations[i], all)?.let { onProduct(it.id) } }
    }
    if (values.size > 1) {
        Text("chance of", style = MaterialTheme.typography.labelMedium)
        AmountDrop("> ${now.valueLabel} in", values.map { "> ${it.valueLabel} in" }, values.indexOfFirst { it.id == now.id }, { i -> held(values[i]) }) { i -> onProduct(values[i].id) }
    }
}

/**
 * Under the header: the chips of a folded product (a statistic, a duration, a threshold, a level: see [simplemodelview.Folds]). Each is a menu of what the model makes; the ones the run
 * does not hold yet are listed but greyed, and a change keeps what it can and takes the nearest otherwise.
 */
@Composable
private fun RefsFoldRow(shown: Product?, ids: Set<String>, onProduct: (String) -> Unit) {
    val now = simplemodelview.Folds.parse(shown?.id ?: return) ?: return
    val all = remember(ids) { simplemodelview.Folds.known(ids) }
    run {
        for (k in now.entry.axes.indices) {
            val axis = now.entry.axes[k]
            val options = simplemodelview.Folds.choices(now, k, all).filter { axis.label(it).isNotEmpty() }
            if (options.size < 2 && !(options.size == 1 && k == 0 && false)) continue
            AmountDrop(axis.label(now.values[k]), options.map(axis.label), options.indexOf(now.values[k]),
                { i -> simplemodelview.Folds.change(now, k, options[i], all)?.id in ids }) { i -> simplemodelview.Folds.change(now, k, options[i], all)?.let { onProduct(it.id) } }
        }
    }
}

/** One chip that opens a menu of the choices, the current one marked. */
@Composable
private fun AmountDrop(label: String, options: List<String>, selected: Int, enabled: (Int) -> Boolean, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(onClick = { open = true }, label = { Text("$label \u25BE") })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, o -> DropdownMenuItem(text = { Text(if (enabled(i)) o else "$o (not out yet)", fontWeight = if (i == selected) FontWeight.Bold else null) }, enabled = enabled(i), onClick = { open = false; onPick(i) }) }
        }
    }
}

/** The product list in collapsible buckets like SPC's own menu (Guidance, Synoptic, Severe, ...), with Favorites first. All start collapsed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProductPicker(
    products: List<Product>, current: Product?, favorites: Set<String>,
    onToggle: (Product) -> Unit, onPick: (Product) -> Unit, onDismiss: () -> Unit, groups: List<String> = Groups.ordered,
    topItem: (@Composable () -> Unit)? = null,
    /** Simple mode: only these ids (and the starred ones and the one on screen) are listed until "All products" is tapped; a search looks through everything. */
    simpleIds: Set<String>? = null,
    /** Products the run does not hold yet: listed, greyed, and not to be picked. */
    later: List<Product> = emptyList(),
) {
    var query by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(setOf<String>()) }        // buckets the user has expanded
    val words = query.split(' ').filter { it.isNotBlank() }
    val searching = words.isNotEmpty()
    val short = simpleIds != null && AppMode.simple && !showAll && !searching
    val coming = later.mapTo(HashSet()) { it.id }
    val shown = (products + later).filter { p -> words.all { p.title.contains(it, ignoreCase = true) } && (!short || p.id in simpleIds!! || p.id in favorites || p.id == current?.id) }
    // while searching, every bucket with a match is open; otherwise only the ones the user opened
    val buckets: List<Pair<String, List<Product>>> =
        listOf(FAVORITES to shown.filter { it.id in favorites }) + groups.map { g -> g to shown.filter { it.group == g } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        topItem?.invoke()
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, label = { Text("Search products") })
        LazyColumn(Modifier.fillMaxWidth()) {
            for ((name, list) in buckets) {
                if (list.isEmpty() && (name != FAVORITES || searching)) continue
                val expanded = if (searching || short) true else name in open
                item(key = "h-$name") {
                    BucketHeader(name, list.size, expanded) { if (!searching) open = if (expanded) open - name else open + name }
                }
                if (!expanded) continue
                if (list.isEmpty()) {
                    item(key = "e-$name") { Text("Tap the star on a product to keep it here.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall) }
                } else {
                    items(list, key = { "$name/${it.id}" }) { if (it.id in coming) LaterRow(it) else ProductRow(it, it.id == current?.id, it.id in favorites, onToggle, onPick) }
                }
            }
            if (simpleIds != null && AppMode.simple && !searching) item(key = "all-toggle") {
                TextButton(onClick = { showAll = !showAll }, Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { Text(if (showAll) "Fewer products" else "All products (${products.size})") }
            }
        }
    }
}

@Composable
private fun BucketHeader(name: String, count: Int, expanded: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (expanded) "\u25BE" else "\u25B8", Modifier.padding(end = 10.dp), fontSize = 16.sp)
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(count.toString(), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun LaterRow(product: Product) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        val grey = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
        Text(product.title, Modifier.weight(1f), fontSize = 15.sp, color = grey)
        Text("comes later", style = MaterialTheme.typography.labelSmall, color = grey)
    }
    HorizontalDivider()
}

/** The one line that says a run is late. */
@Composable
internal fun LateLine(late: simplemodelview.Late) {
    Text(
        late.text { LocalTimes.clock(it, System.currentTimeMillis() / 1000) },
        Modifier.fillMaxWidth().background(Color(0xFF5C4008)).padding(horizontal = 12.dp, vertical = 4.dp),
        color = Color(0xFFFFCD64), style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun ProductRow(product: Product, selected: Boolean, favorite: Boolean, onToggle: (Product) -> Unit, onPick: (Product) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onPick(product) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(product.title, Modifier.weight(1f), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, fontSize = 15.sp)
        TextButton(onClick = { onToggle(product) }) { Text(if (favorite) "★" else "☆", fontSize = 20.sp) }
    }
    HorizontalDivider()
}

@Composable
private fun MoreMenu(onPlaces: () -> Unit, onSettings: () -> Unit, onAbout: () -> Unit, compare: Boolean, canCompare: Boolean, onGlobe: Boolean, onCompare: (Boolean) -> Unit, onSwap: () -> Unit, canSound: Boolean, onSounding: () -> Unit, diff: Boolean = false, onDiff: ((Boolean) -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.height(ButtonSize.height).widthIn(min = ButtonSize.width), contentPadding = PaddingValues(horizontal = 6.dp)) { Text("\u22EE", fontSize = 22.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (!AppMode.simple) DropdownMenuItem(text = { Text(if (compare) "One picture" else if (onGlobe) "Compare (on the nearest region)" else "Compare two products") }, enabled = compare || canCompare, onClick = { open = false; onCompare(!compare) })
            if (compare && !AppMode.simple) DropdownMenuItem(text = { Text("Swap the two panes") }, onClick = { open = false; onSwap() })
            if (compare && onDiff != null && !AppMode.simple) DropdownMenuItem(text = { Text(if (diff) "Show the lower pane itself" else "Show 1 minus 2 in the lower pane") }, onClick = { open = false; onDiff(!diff) })
            if (!AppMode.simple) DropdownMenuItem(text = { Text(if (canSound) "Sounding stations near the crosshair" else "Sounding stations (tap the map first)") }, enabled = canSound, onClick = { open = false; onSounding() })
            DropdownMenuItem(text = { Text("Places") }, onClick = { open = false; onPlaces() })
            DropdownMenuItem(text = { Text("Settings") }, onClick = { open = false; onSettings() })
            DropdownMenuItem(text = { Text("About") }, onClick = { open = false; onAbout() })
        }
    }
}

@Composable
internal fun PlacesDialog(
    places: List<Place>, onDismiss: () -> Unit, onGo: (Place) -> Unit, onDelete: (Place) -> Unit, live: LiveControl? = null,
    /** Edit a place (old, new name, latitude, longitude), read the shown field at a position, and the position the crosshair is on (for "use the crosshair"). */
    onEdit: ((Place, String, Double, Double) -> Unit)? = null, read: ((Double, Double) -> String)? = null, marked: Pair<Double, Double>? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var reads by remember { mutableStateOf(mapOf<String, String>()) }
    var editing by remember { mutableStateOf<Place?>(null) }
    var finding by remember { mutableStateOf(false) }
    fun readMine() {
        finding = true
        reads = reads + (LiveLocation.NAME to "Finding where you are…")
        LiveLocation.once(context) { fix ->
            finding = false
            reads = reads + (LiveLocation.NAME to (if (fix == null) "No location fix (is location on, and allowed for this app?)" else read?.invoke(fix.lat, fix.lon) ?: placeLabel(fix.lat, fix.lon)))
        }
    }
    val permission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) readMine() else reads = reads + (LiveLocation.NAME to "Location is not allowed for this app.")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Places") },
        text = {
          Column {
            PlaceSearchBox { hit -> val saved = Place(hit.name, hit.lat, hit.lon); AppContainer.places.save(saved.name, saved.lat, saved.lon); onGo(saved) }
            live?.let {
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("My location (live)", fontWeight = FontWeight.Bold)
                        Text("Keeps the crosshair on where you are.", style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.material3.Switch(checked = it.on, onCheckedChange = it.set)
                }
                HorizontalDivider()
            }
            if (read != null) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text("Where I am now", fontWeight = FontWeight.Bold)
                    TextButton(enabled = !finding, onClick = {
                        if (LiveLocation.hasPermission(context)) readMine()
                        else permission.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
                    }) { Text("Read here") }
                    reads[LiveLocation.NAME]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                HorizontalDivider()
            }
            if (places.isEmpty()) Text("No saved places yet. Tap the map, then choose Save place; Show jumps back to it.")
            else Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                for (p in places) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(p.name, fontWeight = FontWeight.Bold)
                        Text(placeLabel(p.lat, p.lon), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // the order of the list is the order every page shows the places in
                            if (places.size > 1) {
                                val i = places.indexOf(p)
                                TextButton(enabled = i > 0, onClick = { AppContainer.places.move(p, -1) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Text("\u25B2") }
                                TextButton(enabled = i < places.lastIndex, onClick = { AppContainer.places.move(p, 1) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Text("\u25BC") }
                            }
                            TextButton(onClick = { onGo(p) }) { Text("Show") }
                            if (read != null) TextButton(onClick = { reads = reads + (p.name to read(p.lat, p.lon)) }) { Text("Read") }
                            if (onEdit != null) TextButton(onClick = { editing = p }) { Text("Edit") }
                            TextButton(onClick = { onDelete(p) }) { Text("Delete") }
                        }
                        reads[p.name]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    HorizontalDivider()
                }
            }
          }
        },
    )
    editing?.let { place ->
        EditPlaceDialog(place, marked, onUseMine = { done -> LiveLocation.once(context) { fix -> done(fix) } }, onDismiss = { editing = null }) { name, lat, lon ->
            onEdit?.invoke(place, name, lat, lon)
            reads = reads - place.name
            editing = null
        }
    }
}

/** Rename a place and refine where it is: type the coordinates, or take them from the crosshair or from where you are. */
@Composable
private fun EditPlaceDialog(place: Place, marked: Pair<Double, Double>?, onUseMine: (((Place?) -> Unit)) -> Unit, onDismiss: () -> Unit, onSave: (String, Double, Double) -> Unit) {
    var name by remember { mutableStateOf(place.name) }
    var lat by remember { mutableStateOf(fixed(place.lat, 4)) }
    var lon by remember { mutableStateOf(fixed(place.lon, 4)) }
    var note by remember { mutableStateOf<String?>(null) }
    val la = lat.trim().toDoubleOrNull(); val lo = lon.trim().toDoubleOrNull()
    val valid = la != null && lo != null && simplemodelview.validLatLon(la, lo)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit place") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val keys = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal)
                    androidx.compose.material3.OutlinedTextField(lat, { lat = it }, label = { Text("Latitude") }, singleLine = true, keyboardOptions = keys, modifier = Modifier.weight(1f))
                    androidx.compose.material3.OutlinedTextField(lon, { lon = it }, label = { Text("Longitude") }, singleLine = true, keyboardOptions = keys, modifier = Modifier.weight(1f))
                }
                Text("Degrees; north and east are positive (west is negative: -97.44).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row {
                    if (marked != null) TextButton(onClick = { lat = fixed(marked.first, 4); lon = fixed(marked.second, 4); note = null }) { Text("Use the crosshair") }
                    TextButton(onClick = { note = "Finding where you are…"; onUseMine { fix -> if (fix != null) { lat = fixed(fix.lat, 4); lon = fixed(fix.lon, 4); note = null } else note = "No location fix (is location on, and allowed for this app?)" } }) { Text("Use my location") }
                }
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (!valid) Text("Latitude -90 to 90, longitude -180 to 180.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onSave(name, la!!, lo!!) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun SettingsDialog(
    settings: Settings, onChange: (Settings) -> Unit, onExport: () -> Unit, onImport: () -> Unit,
    units: simplemodelview.Units, onUnits: (simplemodelview.Units) -> Unit, onDismiss: () -> Unit,
) {
    // a short list of groups, each on a page of its own: no screen holds everything. Back returns to the list, and from the list closes.
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun back() { if (page == null) onDismiss() else page = null }
    androidx.compose.ui.window.Dialog(onDismissRequest = ::back, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = ::back, modifier = Modifier.semantics { contentDescription = "Back" }) { Text("\u2190", fontSize = 22.sp) }
                    Text(page ?: "Settings", style = MaterialTheme.typography.titleLarge)
                }
                androidx.compose.runtime.key(page) {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when (page) {
                            null -> {
                                @Composable fun Group(name: String, holds: String) = Row(Modifier.fillMaxWidth().clickable { page = name }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(name, style = MaterialTheme.typography.bodyLarge)
                                        Text(holds, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text("\u203A", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Group("Display", listOf(if (AppMode.simple) "Simple" else "Advanced", if (ButtonSize.compact) "compact buttons" else "full buttons",
                                    if (units.celsius) "\u00B0C" else "\u00B0F", if (units.metricLength) "mm" else "in").joinToString(" \u00B7 "))
                                Group("Map", "Contours, barbs, counties, markers")
                                Group("Data and storage", "Wi-Fi only loops, cache, NOMADS, MPAS")
                                Group("Widgets", "Background use, forecast graph colors")
                                Group("Updates and backup", "Build ${Updater.installedCode(context)}, export and import")
                                Group("About and credits", "Version, ECMWF, NOAA and others")
                                Group("Developer", "Event log, crash reports, GPU, timings")
                            }
                            "Display" -> {
                                SectionTitle("Layout")
                Column {
                    Text("Pages")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(AppMode.simple, { AppMode.set(true) }, label = { Text("Simple") })
                        FilterChip(!AppMode.simple, { AppMode.set(false) }, label = { Text("Advanced") })
                    }
                    Text(
                        if (AppMode.simple) "Today, Radar (MRMS), Overview, REFS and Extended, with a shorter product list. Advanced adds NBM, GFS, HRRR/RRFS and Compare, " +
                            "the second pane, loop ranges, the flip button, sounding stations and the REFS hazard overlay."
                        else "Every page and control. Simple keeps Today, Radar (MRMS), Overview, REFS and Extended, with a shorter product list.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SwitchRow("Minimal layout", "The map fills the screen; the product, run, loop and overlay controls open from a menu button.", settings.minimalUi) {
                    onChange(settings.copy(minimalUi = it))
                }
                SwitchRow("Compact buttons", "Smaller buttons on the map pages leave more map. Off: full-size buttons, easier to hit.", ButtonSize.compact) {
                    ButtonSize.chooseCompact(it)
                }
                SectionTitle("Units")
                Column {      // (the radar page's fields follow these; the model fields have their own fixed units)
                    @Composable fun UnitRow(name: String, a: String, b: String, second: Boolean, pick: (Boolean) -> Unit) =
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(name, Modifier.width(72.dp))
                            FilterChip(!second, { pick(false) }, label = { Text(a) })
                            FilterChip(second, { pick(true) }, label = { Text(b) })
                        }
                    UnitRow("Rain", "in", "mm", units.metricLength) { onUnits(units.copy(metricLength = it)) }
                    UnitRow("Temp", "\u00B0F", "\u00B0C", units.celsius) { onUnits(units.copy(celsius = it)) }
                    UnitRow("Height", "kft", "km", units.kilometers) { onUnits(units.copy(kilometers = it)) }
                }
                            }
                            "Map" -> {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("How every map page draws; each page's own layers (highways, the SPC outlook) are under Map layers on the page.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwitchRow("Contour lines", "Draw lines for heights, sea-level pressure and temperatures over the colors (REFS), and for the freezing level and model temperatures (MRMS).", settings.contours) {
                    onChange(settings.copy(contours = it))
                }
                Column {
                    Text("Wind drawn as")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!settings.streamlines && !settings.windParticles, { onChange(settings.copy(streamlines = false, windParticles = false)) }, label = { Text("Barbs") })
                        FilterChip(settings.streamlines, { onChange(settings.copy(streamlines = true, windParticles = false)) }, label = { Text("Streamlines") })
                        FilterChip(settings.windParticles, { onChange(settings.copy(streamlines = false, windParticles = true)) }, label = { Text("Moving") })
                    }
                    Text(when {
                        settings.windParticles -> "Particles carried by the wind, leaving short trails (REFS and GFS Heights and winds colored by wind speed; the stack shows the 500 mb flow). Barbs on the dewpoint and other colors, the severe view, and the widgets. The MRMS page's surface wind has its own Moving choice (Surface > Barbs)."
                        settings.streamlines -> "Lines that follow the 500 mb wind, with arrowheads (Heights and winds at 500 mb, and the stack). Barbs elsewhere."
                        else -> "Wind barbs on every wind product."
                    }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (settings.windParticles) {
                    @Composable fun LevelRow(name: String, low: String, high: String, level: Int, set: (Int) -> Unit) = Column {
                        Text(name)
                        androidx.compose.material3.Slider(level.toFloat(), { set(Math.round(it)) }, valueRange = 1f..simplemodelview.WindParticleSettings.LEVELS.toFloat(), steps = simplemodelview.WindParticleSettings.LEVELS - 2)
                        Row { Text(low, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f)); Text(high, style = MaterialTheme.typography.labelSmall) }
                    }
                    LevelRow("Particles", "Fewer", "More", settings.particleDensity) { onChange(settings.copy(particleDensity = it)) }
                    LevelRow("Trail length", "Shorter", "Longer", settings.particleTrail) { onChange(settings.copy(particleTrail = it)) }
                    LevelRow("Particle size", "Smaller", "Bigger", settings.particleSize) { onChange(settings.copy(particleSize = it)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Color the trails by speed")
                            Text("Blue to purple with the wind's speed, and the particles then also show over the dewpoint, temperature and other colors, in place of barbs.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(settings.particleColor, { onChange(settings.copy(particleColor = it)) })
                    }
                    val d = simplemodelview.WindParticleSettings.DEFAULT_LEVEL
                    if (settings.particleDensity != d || settings.particleTrail != d || settings.particleSize != d)
                        TextButton(onClick = { onChange(settings.copy(particleDensity = d, particleTrail = d, particleSize = d)) }) { Text("Default") }
                }
                Column {
                    Text("Wind barb spacing")
                    androidx.compose.material3.Slider(
                        value = settings.barbDensity.toFloat(),
                        onValueChange = { v -> val d = Math.round(v).coerceIn(1, 5); if (d != settings.barbDensity) onChange(settings.copy(barbDensity = d)) },
                        valueRange = 1f..5f, steps = 3,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Sparse", style = MaterialTheme.typography.labelSmall); Text("Dense", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Column {
                    Text("County lines")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((mode, name) in listOf(0 to "Auto", 1 to "Always", 2 to "Never")) FilterChip(settings.counties == mode, { onChange(settings.copy(counties = mode)) }, label = { Text(name) })
                    }
                    Text("Auto draws them when the map is zoomed to a sector.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // the location markers: a dot for each saved place, a dot in a circle for the GPS position (while My location is on)
                var marks by remember { mutableStateOf(LocationMarks.master) }
                SwitchRow("Location markers", "A dot on the map for each saved place and a dot in a circle for your position (the position only while My location is on). Reopen a page after changing it.", marks) { marks = it; LocationMarks.master = it }
                if (marks) {
                    var savedOn by remember { mutableStateOf(LocationMarks.saved) }
                    var gpsOn by remember { mutableStateOf(LocationMarks.gps) }
                    var exportOn by remember { mutableStateOf(LocationMarks.inExports) }
                    SwitchRow("Saved places", "A dot for each place in your list.", savedOn) { savedOn = it; LocationMarks.saved = it }
                    SwitchRow("GPS position", "A dot in a circle where you are.", gpsOn) { gpsOn = it; LocationMarks.gps = it }
                    SwitchRow("Markers in exports", "Put them on shared pictures and loops too. Off: exports stay clean.", exportOn) { exportOn = it; LocationMarks.inExports = it }
                }
                SwitchRow("Use these in exports too", "Wind barb spacing and county lines in shared pictures and loops. Off: exports keep the standard look, so the screen can show more than reads well in a picture.", settings.optionsInExport) {
                    onChange(settings.copy(optionsInExport = it))
                }
                }
                                            }
                            "Data and storage" -> {
                SwitchRow("Download loops on Wi-Fi only", "Play will not start a loop on a metered connection (a loop is about 15 MB).", settings.wifiOnlyLoop) {
                    onChange(settings.copy(wifiOnlyLoop = it))
                }
                var storage by remember { mutableStateOf(false) }
                Column {
                    Text("Storage and cache")
                    Text("What the app keeps on the device (downloaded files, model data, rainfall days), how much space it takes, and how to clear it.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { storage = true }) { Text("Open\u2026") }
                }
                if (storage) StorageDialog(settings, onChange) { storage = false }
                SwitchRow("Crop regions with NOMADS", "Ask NOAA's NOMADS for just the sector's box of each GFS field (tens of kilobytes instead of about 0.8 MB). If NOMADS is off or does not answer, AWS gives the field down to the sector's south edge (about half), and only then the whole field.", settings.gfsCrop) {
                    onChange(settings.copy(gfsCrop = it))
                }
                var email by remember { mutableStateOf(settings.contactEmail) }
                // follow a change from outside the field (an imported settings file) without disturbing what is being typed
                LaunchedEffect(settings.contactEmail) { if (isValidEmail(settings.contactEmail) && settings.contactEmail != email.trim()) email = settings.contactEmail }
                OutlinedTextField(
                    value = email, onValueChange = { email = it; if (isValidEmail(it)) onChange(settings.copy(contactEmail = it.trim())) }, singleLine = true,
                    label = { Text("Your email (optional)") }, isError = email.isNotEmpty() && !isValidEmail(email),
                    supportingText = { Text(if (isValidEmail(email)) "Sent only to the weather data providers, in this app's User-Agent." else if (email.isEmpty()) "Optional. Sent only to the weather data providers, in this app's User-Agent." else "Enter a valid address; the last valid one stays in use.") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                run {
                    var on by remember { mutableStateOf(mpasOn()) }
                    SwitchRow("NSSL MPAS (tar reader)", "Experimental: NSSL can stop posting these without notice, and they are then simply absent. NSSL's MPAS runs (MPAS-RN and MPAS-HT2, 00Z and 12Z), read out of its tar files: two more REFS members and two more in the member probability (the newest posted run of each, to 84 hours), models of their own on the HRRR/RRFS page (storms: about 3 MB a product and hour), and on the Compare page both live and in \"Score the earlier runs\". A member's reflectivity has its updraft helicity over it: about 3 MB an hour, four hours for the first picture. About 7 MB a tar when scoring; they are posted about 15 hours after the run, and the first look takes some seconds.", on) {
                        on = it
                        AppContainer.prefs.edit { putBoolean("mpas", it) }
                    }
                    if (on) {
                        var runs by remember { mutableStateOf(AppContainer.prefs.getInt("mpas_runs", 4)) }
                        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                        androidx.compose.foundation.layout.FlowRow(Modifier.padding(start = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Score last (runs)", Modifier.align(Alignment.CenterVertically), fontSize = 12.sp)
                            for (n in listOf(2, 4, 8, 16, 30)) FilterChip(runs == n, { runs = n; AppContainer.prefs.edit { putInt("mpas_runs", n) } }, label = { Text("$n") })
                        }
                    }
                }
                            }
                            "Widgets" -> {
                Column {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val power = remember { context.getSystemService(android.os.PowerManager::class.java) }
                    var unrestricted by remember { mutableStateOf(power?.isIgnoringBatteryOptimizations(context.packageName) == true) }
                    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { unrestricted = power?.isIgnoringBatteryOptimizations(context.packageName) == true }
                    Text("Keep the widgets up to date")
                    Text("A phone that sits unused holds back background work, so a widget can be hours behind. Allowing the app to run unrestricted lets the radar and graph widgets refresh on time (about every half hour for the radar) at a small cost in battery. The scheduled refresh rests from 11 pm to 6 am. " +
                        (if (unrestricted) "Allowed now." else "Not allowed now."), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        val intent = if (unrestricted) android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            else android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, ("package:" + context.packageName).toUri())
                        try { launcher.launch(intent) } catch (_: Exception) { }
                    }) { Text(if (unrestricted) "Review the setting" else "Allow background use") }
                }
                Text("Forecast graph colors", fontWeight = FontWeight.Bold)
                MeteogramColorSettings()
                            }
                            "Updates and backup" -> {
                                SectionTitle("Updates")
                UpdateSettings()
                                SectionTitle("Backup")
                Column {
                    Text("Back up or move your settings")
                    Text("Favorites, saved places, starred sounding stations, compare products, these options, the display choices (units, barbs, contours, loops, each page's product, area and level) and the sources (LightningCast and ProbSevere links, the GFS crop switch), as a JSON file you choose where to save. Importing restarts the app.", style = MaterialTheme.typography.bodySmall)
                    val rain = remember { RainHistory.summary() }
                    var withRain by remember { mutableStateOf(false) }
                    var rainNote by remember { mutableStateOf<String?>(null) }
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val context = androidx.compose.ui.platform.LocalContext.current
                    // the rain history is its own file (it can be large): saved first, then the settings file's own save dialog follows
                    val rainLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                        if (uri == null) rainNote = "Rain history not saved."
                        else scope.launch {
                            val n = withContext(Dispatchers.IO) { try { context.contentResolver.openOutputStream(uri, "wt")?.use { RainHistory.write(AppContainer.rainDays, it) } } catch (e: Exception) { null } }
                            rainNote = if (n == null) "Could not write the rain history file." else "Rain history saved: $n days."
                        }
                        onExport()
                    }
                    if (rain != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(checked = withRain, onCheckedChange = { withRain = it })
                        Text("Include the rain history (${rain.first} days, ${if (rain.second >= 1_048_576) "%.1f MB".format(rain.second / 1048576.0) else "${rain.second / 1024} KB"}): another phone reads it and skips the download", style = MaterialTheme.typography.bodySmall)
                    }
                    Row {
                        TextButton(onClick = { if (withRain && rain != null) rainLauncher.launch("simplemodelview-rain-history.zip") else onExport() }) { Text("Export") }
                        TextButton(onClick = onImport) { Text("Import") }
                    }
                    rainNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                            }
                            "About and credits" -> {
                                Text(buildInfoLine(context), style = MaterialTheme.typography.bodySmall)
                                Disclaimer(text = SETTINGS_NOTE)
                                SectionTitle("Data credits")
                                DataCredits()
                            }
                            else -> {
                run {
                    var reports by remember { mutableStateOf(CrashReport.enabled()) }
                    SwitchRow("Offer crash reports", "After the app closes unexpectedly, the next start offers to open a GitHub issue with the error, the app version and your phone model. You read it and send it; nothing is sent by itself, and it has no places or location.", reports) {
                        reports = it; AppContainer.prefs.edit { putBoolean(CrashReport.ENABLED, it) }
                    }
                }
                // the newest crash, kept after the offer is dismissed: a crash that does not repeat can still be read, copied or sent later
                run {
                    val ctx = LocalContext.current
                    var lastCrash by remember { mutableStateOf(CrashReport.last(ctx)) }
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text("Last crash", style = MaterialTheme.typography.bodyLarge)
                        if (lastCrash == null) Text("None kept. A crash is kept here after the next start offers it (with the app version and your phone model, no places).", style = MaterialTheme.typography.bodySmall)
                        else {
                            val lines = lastCrash!!.lines()
                            Text(lines.take(1).joinToString() + "\n" + lines.drop(1).firstOrNull { it.contains("Exception") || it.contains("Error") || it.startsWith("Native") }.orEmpty().take(160), style = MaterialTheme.typography.bodySmall)
                            Row {
                                TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(lastCrash!!)) }) { Text("Copy") }
                                TextButton(onClick = { CrashReport.send(ctx, lastCrash!!.substringAfter('\n')) }) { Text("Open the issue") }
                                TextButton(onClick = { CrashReport.clearLast(ctx); lastCrash = null }) { Text("Clear") }
                            }
                        }
                    }
                }
                run {
                    var shown by remember { mutableStateOf<List<String>?>(null) }
                    val scope = rememberCoroutineScope()
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    fun read(then: (List<String>) -> Unit) { scope.launch { then(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { EventLog.lines() }) } }
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text("Event log", style = MaterialTheme.typography.bodyLarge)
                        Text("Page loads, failures, stalls, servers that did not answer and GPU trouble. Kept on this phone, with no places; nothing is sent.", style = MaterialTheme.typography.bodySmall)
                        shown?.let { lines -> Text(lines.take(40).joinToString("\n").ifEmpty { "Nothing yet." }, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall) }
                        Row {
                            TextButton(onClick = { if (shown != null) shown = null else read { shown = it } }) { Text(if (shown == null) "Show" else "Hide") }
                            TextButton(onClick = { read { clipboard.setText(androidx.compose.ui.text.AnnotatedString(it.joinToString("\n").ifEmpty { "Nothing yet." })) } }) { Text("Copy") }
                            TextButton(onClick = { EventLog.clear(); if (shown != null) shown = emptyList() }) { Text("Clear") }
                        }
                    }
                }
                // one switch for all GPU drawing, on unless switched off; a failing GPU puts the bitmap back and says so on the map
                run {
                    var gpuMap by remember { mutableStateOf(AppContainer.prefs.getInt("gpu_lines_test", 4) == 4) }
                    SwitchRow("Draw maps on the GPU", "Flat maps and globes, on every page: panning, zooming and turning stay smooth and sharp. Off draws them the old way (slower). If the GPU cannot draw, the map goes back to the old way by itself and says so at the top. Reopen the page after changing it." + (AppContainer.gpuFallbackReason?.let { "\n\nThe GPU gave up this run: $it" } ?: ""), gpuMap) {
                        gpuMap = it
                        AppContainer.prefs.edit { putInt("gpu_lines_test", if (it) 4 else 0) }
                    }
                }
                run {
                    // a lost GL context is made again from what the page holds (see GpuMapView.recover): this loses it on purpose, the next frame shows whether the map came back
                    var again by remember { mutableStateOf(AppContainer.glRecoveries) }
                    val scope = rememberCoroutineScope()
                    Column {
                        Text("GL context")
                        Text("Made again after a loss since the app started: $again. \"Lose it now\" takes the context away from the map that is shown; it should come back by itself, with nothing downloaded.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row {
                            TextButton(onClick = {
                                AppContainer.forceContextLoss = true
                                AppContainer.gpuRedraw?.invoke()          // (a still map draws no frame to lose the context in)
                                scope.launch { kotlinx.coroutines.delay(1200); again = AppContainer.glRecoveries }
                            }) { Text("Lose it now") }
                            TextButton(onClick = { again = AppContainer.glRecoveries }) { Text("Refresh") }
                        }
                    }
                }
                run {
                    // the old CPU picture's draws since the app started: what keeps a page off the GPU (the part, product and calling line; empty is the goal)
                    var shown by remember { mutableStateOf(CpuRenderStats.lines()) }
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    Column {
                        Text("CPU pictures")
                        Text(if (shown.isEmpty()) "None drawn since the app started: the GPU drew every picture." else "Pictures the old CPU drawing made since the app started (count, part, product, where from). Use the pages, then refresh.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        for (line in shown.take(40)) Text(line, style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { shown = CpuRenderStats.lines() }) { Text("Refresh") }
                            TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(CpuRenderStats.lines().joinToString("\n").ifEmpty { "none" })) }) { Text("Copy") }
                            TextButton(onClick = { CpuRenderStats.reset(); shown = emptyList() }) { Text("Reset") }
                        }
                    }
                }
                var logTimings by remember { mutableStateOf(AppContainer.prefs.getBoolean("log_timings", false)) }
                Column {
                    Text("Timings")
                    Text("How long the last picture took, stage by stage (data, raster, layers, lines, contours, barbs): a small line under the map, and optionally Logcat (tag Timings; adb logcat -s Timings) to measure a drag or a loop from a computer.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val mode = if (logTimings && settings.showTimings) 2 else if (settings.showTimings) 1 else 0
                        for ((m, name) in listOf(0 to "Off", 1 to "On screen", 2 to "+ Logcat")) FilterChip(mode == m, {
                            logTimings = m == 2; Timings.logging = m == 2; AppContainer.prefs.edit { putBoolean("log_timings", m == 2) }
                            onChange(settings.copy(showTimings = m > 0))
                        }, label = { Text(name) })
                    }
                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onChange)
    }
}

/** Saves [file] to Photos with no dialog; false when it could not (the caller may share instead). Says where it went. */
internal fun saveFile(context: android.content.Context, file: java.io.File, mime: String): Boolean {
    val ok = saveToGallery(context, file, mime)
    android.widget.Toast.makeText(context, if (ok) "Saved to ${if (mime.startsWith("video")) "Movies" else "Pictures"}/simplemodelview" else "Could not save it here: use Share", android.widget.Toast.LENGTH_LONG).show()
    return ok
}

/** Shares [file] with the share sheet, or (when the Share dialog's "Save to Photos" switch is on) saves it to Photos with no dialog. */
internal fun shareFile(context: android.content.Context, file: java.io.File, mime: String, title: String) {
    if (AppContainer.prefs.getBoolean("export_save", false) && saveFile(context, file, mime)) return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, title))
}

/** Choose what to export (this screen area, the whole map, or a meso sector) and in what form. */
@Composable
internal fun ShareDialog(
    canLoop: Boolean, current: String, globe: Boolean, initialSize: VideoSize, estimate: (ShareArea, VideoSize) -> Double,
    onDismiss: () -> Unit, onShare: (ShareArea, Boolean, VideoSize) -> Unit, disclaimer: String = DISCLAIMER,
    /** False for a rainfall total: it is only the sector on screen (or the part of it that shows), not another meso area. */
    mesoAreas: Boolean = true,
    /** A compare picture is large (two maps): its size is chosen with the video size. */
    comparing: Boolean = false,
) {
    var area by remember { mutableStateOf<ShareArea>(if (globe) ShareArea.Globe else ShareArea.Screen) }
    var size by remember { mutableStateOf(initialSize) }
    var renders by remember { mutableStateOf(false) }
    val jobs by AppContainer.renders.jobs.collectAsStateWithLifecycle()
    if (renders) RendersDialog { renders = false }
    var saveToPhotos by remember { mutableStateOf(AppContainer.prefs.getBoolean("export_save", false)) }
    val places by AppContainer.places.places.collectAsStateWithLifecycle()
    var radius by remember { mutableStateOf(AppContainer.prefs.getInt("export_radius_km", 200).let { if (it in AROUND_RADII) it else 200 }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share") },
        text = {
            Column {
                Text("Area", style = MaterialTheme.typography.labelLarge)
                LazyColumn(if (mesoAreas) Modifier.height(300.dp) else Modifier) {
                    if (globe) {
                        item { AreaRow("The globe, as turned now", area == ShareArea.Globe) { area = ShareArea.Globe } }
                    } else {
                        item { AreaRow("This screen area", area == ShareArea.Screen) { area = ShareArea.Screen } }
                        item { AreaRow("Whole map ($current)", area == ShareArea.Whole) { area = ShareArea.Whole } }
                    }
                    if (mesoAreas && places.isNotEmpty()) {
                        item { Text("Around a saved place", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge) }
                        item {
                            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (km in AROUND_RADII) FilterChip(radius == km, {
                                    radius = km; AppContainer.prefs.edit { putInt("export_radius_km", km) }
                                    (area as? ShareArea.Meso)?.takeIf { it.sector.name.startsWith("Around ") }?.let { cur -> places.firstOrNull { "Around ${it.name}" == cur.sector.name }?.let { p -> area = ShareArea.Meso(sectorAround(p, km)) } }
                                }, label = { Text("$km km") })
                            }
                        }
                        items(places) { place ->
                            val box = sectorAround(place, radius)
                            AreaRow("Around ${place.name} ($radius km)", (area as? ShareArea.Meso)?.sector == box) { area = ShareArea.Meso(box) }
                        }
                    }
                    if (mesoAreas) {
                        item { Text("Meso areas", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge) }
                        items(Sector.all) { sector ->
                            AreaRow(sector.name, (area as? ShareArea.Meso)?.sector == sector) { area = ShareArea.Meso(sector) }
                        }
                    }
                }
                if (canLoop || comparing) {
                    Text(if (canLoop) "Loop video size" + (if (comparing) " (and compare picture)" else "") else "Compare picture size", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (option in VideoSize.entries) {
                            val mb = estimate(area, option)
                            FilterChip(size == option, { size = option }, label = { Text(if (canLoop) "${option.label} ~${if (mb < 10) fixed(mb, 1) else mb.toInt().toString()} MB" else "${option.label} ${option.width} px") })
                        }
                    }
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Save to Photos", style = MaterialTheme.typography.labelLarge)
                        Text("No share sheet: the picture or video goes to Pictures / Movies in a simplemodelview folder (Android 10+).", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(saveToPhotos, { saveToPhotos = it; AppContainer.prefs.edit { putBoolean("export_save", it) } })
                }
                Disclaimer(Modifier.padding(top = 8.dp), disclaimer)
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onShare(area, false, size) }) { Text("Picture") }
                if (canLoop) TextButton(onClick = { onShare(area, true, size) }) { Text("Loop video") }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                if (jobs.isNotEmpty()) TextButton(onClick = { renders = true }) { Text("Renders (${jobs.size})") }
            }
        },
    )
}

@Composable
private fun AreaRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (selected) "●" else "○", Modifier.padding(end = 12.dp), fontSize = 18.sp)
        Text(text, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

internal const val SETTINGS_NOTE = "Data: NOAA (the National Weather Service, SPC, NSSL and others) and ECMWF. Experimental viewer, not a warning or decision-support tool."
internal const val DISCLAIMER = "Data: NOAA/NWS Storm Prediction Center. Experimental guidance, not a warning or decision-support tool."

@Composable
private fun Disclaimer(modifier: Modifier = Modifier, text: String = DISCLAIMER) =
    Text(text, modifier, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Asks for a contact address. Optional, but it comes back at every launch until one is saved; "Not now" closes it. */
@Composable
internal fun ContactDialog(onSave: (String) -> Unit, onNotNow: () -> Unit, provider: String = "the Storm Prediction Center", server: String = "SPC's server", onImport: (() -> Unit)? = null) {
    var email by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onNotNow,
        title = { Text("Your email address") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "This app reads $provider's public data directly. To be a polite client it would like to identify " +
                        "you to $server and the other weather services it reads: your address would be sent in the User-Agent header of requests to them, so they can " +
                        "contact you if the app ever causes them problems. It is not sent to anyone else and is kept only on this device. Optional; you can also " +
                        "set it later in Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = email, onValueChange = { email = it }, singleLine = true, label = { Text("Email") },
                    isError = email.isNotEmpty() && !isValidEmail(email),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                // a new install (or a new alpha / beta app) can take everything over from a settings file saved from another: the address is in it
                if (onImport != null) TextButton(onClick = onImport, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp)) { Text("Import settings from a file") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(email.trim()) }, enabled = isValidEmail(email)) { Text("Save") } },
        dismissButton = { TextButton(onClick = onNotNow) { Text("Not now") } },
    )
}

/** REFS' file info: the shared lines, how far the run has come (or when it finished), the M04 member's next run (or that it is late), and [note]: which run and hours the contours laid over the map come from. */
@Composable
private fun RefsFileInfo(fileTime: Long?, cycle: Cycle?, progress: simplemodelview.RunProgress?, note: String?, next: simplemodelview.NextRun?, lateMember: simplemodelview.Late?) {
    val now = nowEvery10Seconds()
    val run = progress?.let { p ->
        val end = p.expectedDone
        if (p.complete) "Run done " + LocalTimes.clock(p.lastFile, now) + if (cycle != null) " (" + formatPlus(cycle.epochSeconds, p.lastFile - cycle.epochSeconds) + ")" else ""
        else "Run " + p.posted + " of " + p.total + if (end == null) ", last " + LocalTimes.clock(p.lastFile, now) else if (end <= now) ", done any minute" else ", done ~" + LocalTimes.clock(end, now)
    }
    // (a member of another source has no known upload time: its frame carries the run's own start, which only says that there is a file)
    FileInfo(cycle?.label, fileTime?.takeIf { it != cycle?.epochSeconds }, cycle?.epochSeconds, next, before = listOfNotNull(run), more = listOfNotNull(lateMember?.text { LocalTimes.clock(it, now) } ?: simplemodelview.Lateness.nextM04(now).text(now) { LocalTimes.clock(it, now) }, note))
}

/** After an import: the display and source choices are read when the app starts, so offer to start it again. */
@Composable
internal fun RestartDialog(onLater: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text("Restart to apply") },
        text = { Text("The display choices and sources in that file are read when the app starts. Restart now?") },
        confirmButton = { TextButton(onClick = { SettingsTransfer.restart(context) }) { Text("Restart") } },
        dismissButton = { TextButton(onClick = onLater) { Text("Later") } },
    )
}

/** A name, a landmark or a zip code to look up (Wikipedia and OpenStreetMap, on Search only); a match is saved as a place and shown. */
@Composable
private fun PlaceSearchBox(onPick: (simplemodelview.PlaceHit) -> Unit) {
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<simplemodelview.PlaceSearchResult?>(null) }
    val scope = rememberCoroutineScope()
    fun go() {
        if (busy || query.trim().length < 2) return
        busy = true
        scope.launch { result = AppContainer.placeSearch.search(query); busy = false }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                query, { query = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Find a place or landmark") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { go() }),
            )
            TextButton(enabled = !busy && query.trim().length >= 2, onClick = { go() }) { Text("Search") }
        }
        if (busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        result?.let { r ->
            if (r.hits.isEmpty()) Text(
                if (r.failed.size == 2) "Could not reach the search services (is the network on?)." else "Nothing found for that.",
                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
            )
            for (h in r.hits) Column(Modifier.fillMaxWidth().clickable { onPick(h) }.padding(vertical = 6.dp)) {
                Text(h.name, fontWeight = FontWeight.Bold)
                Text(listOf(h.detail, h.source).filter { it.isNotBlank() }.joinToString("  \u00B7  "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (r.hits.isNotEmpty()) Text("Tap a match to save it as a place and show it.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (r.failed.size == 1) Text("${r.failed[0]} could not be reached.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            Text("Wikipedia, \u00A9 OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(Modifier.padding(top = 6.dp))
    }
}

/** A page asked for by name. The surface analysis page is gone: its fields are on the radar page, which an old link to it opens. */
/**
 * Where an intent asks the app to open: a link (its data), else its extras (`page`, `place`, `valid`, ...: widgets, notifications, the emulator scripts); null when it asks
 * for nothing (the launcher).
 */
internal fun Intent.stateConfig(): simplemodelview.StateConfig? {
    data?.toString()?.let { u -> simplemodelview.StateConfig.parse(u)?.let { return it } }
    val keys = listOf("page", "place", "view", "valid", "severe")
    if (keys.none { hasExtra(it) }) return null
    return simplemodelview.StateConfig.from { k -> getStringExtra(k) }
}

/** The page a saved or requested name means: the old Analysis page is the radar page, and the Outlook page was folded into the Overview. */
private fun pageNamed(name: String?): String? = when (name) { "analysis" -> "mrms"; "outlook", "alerts" -> "overview"; else -> name }
