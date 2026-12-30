package io.github.intelati26.simplemodelview

import java.io.File
import android.app.Application
import android.content.Context
import simplemodelview.AlertsRepository
import simplemodelview.GfsRepository
import simplemodelview.LightningCastRepository
import simplemodelview.ProbSevereRepository
import simplemodelview.MrmsRepository
import simplemodelview.NbmRepository
import simplemodelview.NbmTextRepository
import simplemodelview.NwsPointClient
import simplemodelview.OutlookRepository
import simplemodelview.RefsRepository
import androidx.core.content.edit

/**
 * What a page can let go of when the system says memory is short (a call to [Application.onTrimMemory]): its decoded-frame caches, which are only a speed-up and are read again when needed.
 * A page adds its own while it is alive and removes it when it is gone.
 */
object MemoryTrim {
    val callbacks = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
}

/** One HTTP client (and its disk cache), core and repository for the whole process: the UI and the alert worker share them. */
class SimpleModelViewApp : Application() {
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) EventLog.add("Memory is short: caches let go")
        // running low (or the app is in the background and the system wants memory back): the caches go; the page on screen reads what it needs again
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) MemoryTrim.callbacks.forEach { try { it() } catch (_: Exception) { } }
    }

    @Volatile private var warmed = 0

    override fun onCreate() {
        super.onCreate()
        AppContainer.init(this)
        CrashReport.install(this)
        EventLog.start(this, runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?")
        // the other objects whose values are Compose states: made here too, so no composition or worker is the first to touch them
        // (the values are used, kept in [warmed]: a read nobody uses is removed by the release build, and the states would then be made by whoever first reads them: a composition or a worker)
        warmed = listOf(AppMode.simple, MinimalUi.on, PanLock.on, LoopBar.open, TimeStep.upper, MeteogramLook.load()).hashCode()      // (the meteogram look's states are made here, on the main thread, before the widget's worker or a page can first touch them)
        Timings.logging = AppContainer.prefs.getBoolean("log_timings", false)
        // the favorites used to be saved under the British spelling of the key: carry them over once
        AppContainer.prefs.let { p ->
            if (p.contains("favourites")) {
                val old = p.getStringSet("favourites", emptySet()).orEmpty()
                p.edit { if (!p.contains("favorites")) putStringSet("favorites", old); remove("favourites") }
            }
        }
        // a first launch has no saved places: Norman, OK is the one to start with, so the Extended page has a forecast to show (deleting it, or every place, is kept)
        AppContainer.prefs.let { p ->
            if (!p.contains("places")) p.edit { putString("places", simplemodelview.encodePlaces(listOf(simplemodelview.Place("Norman, OK", 35.2220, -97.4395)))) }
        }
        // location-based alerts were removed: drop any job a development build scheduled
        androidx.work.WorkManager.getInstance(this).cancelUniqueWork("alerts")
        AppContainer.prefs.edit { remove("rules").remove("alert_status") }
        // Data saver was removed (it drew fewer cells; downloads were the same)
        AppContainer.prefs.edit { remove("data_saver") }
    }
}

object AppContainer {
    /** Why the GPU map last gave up and the bitmap took over this run (null: it has not); shown under the alpha's GPU switch in Settings. */
    @Volatile var gpuFallbackReason: String? = null
    /** How many times a lost GL context was made again since the app started (Settings → Developer), and a request to lose it on purpose to see that. */
    @Volatile var glRecoveries = 0
    @Volatile var forceContextLoss = false
    /** Draws a frame of the map on screen now (the Developer "Lose it now" needs a frame to act on: a still map draws none); null when no GPU map is shown. */
    @Volatile var gpuRedraw: (() -> Unit)? = null

    private lateinit var app: Application

    /** The alpha app (not the beta) opens the MRMS, REFS, GFS, NBM and HRRR/RRFS pages on the globe, to try it on; the area chip leaves it. (The GFS globe takes the cropped NOMADS box, so it costs no more than the flat map.) */
    val alphaGlobe: Boolean get() = app.packageName.endsWith(".alpha")
    fun init(application: Application) { app = application }
    val context: Context get() = app

    val prefs by lazy { app.getSharedPreferences("simplemodelview", Context.MODE_PRIVATE) }

    /** Loops start at the frame shown (and run the chosen number of steps after it) instead of at the page's usual start. One choice for every page. */
    val loopFromShown by lazy { kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("loop_from_shown", false)) }
    fun setLoopFromShown(on: Boolean) { prefs.edit { putBoolean("loop_from_shown", on) }; loopFromShown.value = on }

    /** The warning types left out of the maps and the Overview's Alerts list (MRMS > Alerts > Warnings); none by default. One choice for every page. */
    val hiddenWarnings by lazy { kotlinx.coroutines.flow.MutableStateFlow(prefs.getString("hidden_warnings", null)?.split('|')?.filter { it.isNotEmpty() }?.toSet() ?: simplemodelview.AlertTypes.hiddenByDefault) }
    fun setWarningShown(types: List<String>, shown: Boolean) {
        val now = if (shown) hiddenWarnings.value - types.toSet() else hiddenWarnings.value + types
        prefs.edit { putString("hidden_warnings", now.sorted().joinToString("|")) }; hiddenWarnings.value = now
    }
    val core by lazy { NativeCore() }

    /** The size chosen for videos and compare pictures: one choice for every page. */
    var videoSize: simplemodelview.VideoSize
        get() = simplemodelview.VideoSize.byName(prefs.getString("video_size", null))
        set(value) { prefs.edit { putString("video_size", value.name) } }

    /** Whether the page should ask for a contact e-mail now: not when one is set, and at most once in 30 days (the asking is remembered). */
    fun contactPromptDue(email: String): Boolean {
        val now = System.currentTimeMillis()
        val last = prefs.getLong("contact_asked", 0L)
        if (simplemodelview.isValidEmail(email) || last != 0L && now - last < 30L * 24 * 3600 * 1000) return false
        prefs.edit { putLong("contact_asked", now) }
        return true
    }

    /** True when the connection is metered (loops set to Wi-Fi only do not download then). */
    fun isMetered(): Boolean = (app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered

    /** The loop videos being made in the background (see [RenderManager]). */
    val renders by lazy { RenderManager(app) }
    /** What else the app is doing off the page in view (Compare scoring the earlier runs): the standard progress line shows it ([BackgroundWorkLine]). */
    val work = BackgroundWork().also { w -> w.onShown = { WorkService.start(app) } }
    val lines by lazy { MapLines(app, core) }
    val places by lazy { PlacesStore(prefs) }
    val placeSearch by lazy { simplemodelview.PlaceSearch(SearchHttp()) }
    val okHttp by lazy { OkHttpHttp(app.cacheDir, prefs.getInt("cache_mb", 150).toLong()) { prefs.getString("contact_email", "").orEmpty() } }   // a new cache size applies on the next launch
    /** What the app asks through: the same request at once is one download, one nobody waits for is stopped, and a failure that may pass is tried again. */
    val http by lazy { simplemodelview.SharedHttp(okHttp, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)) }
    val repo by lazy { RefsRepository(http, core).also { it.paintballExtras = MpasPaintball::fields; it.extraMember = MpasPaintball::one; it.extraHelicity = MpasPaintball::helicity; it.paintballWhich = { simplemodelview.PaintballLines.effective(prefs.getInt("mpas_which", simplemodelview.PaintballLines.SPC_ONLY), mpasOn(prefs)) } } }
    val mrms by lazy { MrmsRepository(http, core, analysis) { System.currentTimeMillis() / 1000 } }
    val awsMember by lazy { simplemodelview.RefsAwsMember(http, core) }
    val mpas by lazy { simplemodelview.MpasSource(http, core, FileTarIndexStore(File(app.filesDir, "mpas_index")), gribStore, rawInflate, ::gunzipPrefix) }
    val gribStore by lazy { DiskGribStore(app, File(app.cacheDir, "grib"), capBytes = { prefs.getInt("cache_mb", 150).toLong() * 1024 * 1024 }) }
    /** The finished rainfall days (see [RainDayStore]). */
    val rainDays by lazy {
        // app storage, not the cache folder: Android does not empty it when space is short (the days that were in the cache folder move over)
        val dir = File(app.filesDir, "rain-days")
        val old = File(app.cacheDir, "rain-days")
        if (old.isDirectory) {
            dir.mkdirs()
            old.listFiles { f -> f.name.endsWith(".rd") }?.forEach { f -> if (!f.renameTo(File(dir, f.name))) f.delete() }
            old.deleteRecursively()
        }
        RainDayStore(dir)
    }
    val nbm by lazy { NbmRepository(http, core, gribStore) }
    val gfs by lazy { GfsRepository(http, core, gribStore) }
    val nbmText by lazy { NbmTextRepository(http) }
    val nws by lazy { NwsPointClient(http) }
    val bufkit by lazy { simplemodelview.BufkitStations(http, nws) { System.currentTimeMillis() / 1000 } }
    val outlook by lazy { OutlookModel(OutlookRepository(http, core), prefs) }
    val probSevere by lazy { ProbSevereModel(ProbSevereRepository(http) { prefs.getString("probsevere_url", null)?.takeIf { it.isNotBlank() } }, prefs) }
    val extras by lazy { MapExtrasModel(app, simplemodelview.StormReportRepository(http), prefs) }
    val stormMotion by lazy { StormMotionModel(simplemodelview.StormMotionRepository(http), prefs) }
    val radarSites by lazy { RadarSitesModel(http) }
    val lightning by lazy { LightningCastModel(LightningCastRepository(http) { prefs.getString("lightningcast_url", null)?.takeIf { it.isNotBlank() } }, simplemodelview.LightningArchiveRepository(http), prefs) }
    val alerts by lazy { AlertsRepository(http) }
    /** The surface analysis under the MRMS radar: RTMA (every 15 minutes), NBM when there is none; its messages are kept with the other GRIB messages. */
    /** The surface analysis' files (RTMA, URMA), for the radar page; their messages are kept with the other GRIB messages. */
    val analysis by lazy { simplemodelview.AnalysisRepository(http, core, gribStore) }
    /** METAR reports from the Aviation Weather Center (the bulk file is gzipped). */
    val metars by lazy { simplemodelview.MetarRepository(http) { bytes -> java.util.zip.GZIPInputStream(bytes.inputStream()).use { it.readBytes() } } }
    val surface by lazy { simplemodelview.SurfaceRepository(http, core, gribStore) }
}
