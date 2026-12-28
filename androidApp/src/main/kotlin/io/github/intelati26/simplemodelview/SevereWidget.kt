package io.github.intelati26.simplemodelview

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.graphics.Bitmap
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.sync.withLock
import simplemodelview.OutlookChoice
import simplemodelview.OutlookRepository
import simplemodelview.OutlookType
import simplemodelview.Sector
import simplemodelview.View
import simplemodelview.WindProducts
import simplemodelview.epochSeconds
import simplemodelview.formatUtc
import simplemodelview.withAutoStops
import java.util.concurrent.TimeUnit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.core.content.edit

/**
 * Home-screen widget of the severe-weather setup (no radar): the REFS mean 500 mb height and wind barbs over the 2-m dewpoint, for the hour nearest now,
 * over the area chosen for each widget (CONUS by default; the whole area is always shown), with the SPC categorical outlook valid at each picture's time (Days 1 to 3) as outlines and, as yellow
 * contours, the chance of a thunderstorm from each picture's hour to the end of its convective day ([ThunderRest]). Refreshes about hourly and when added; a tap opens the app.
 */
class SevereWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == SevereFrames.ACTION_STEP) {
            // a tap on the picture or the › arrow: the next slide; the ‹ arrow: the one before (both wrap around), from the pictures already drawn: no network
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val by = intent.getIntExtra(SevereFrames.EXTRA_BY, 1)
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) { SevereFrames.step(context, id, by); SevereFrames.show(context, AppWidgetManager.getInstance(context), id) }
            return
        }
        super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // the system calls this again for reasons that are not the user's (see WidgetUpdater.due): a widget with a picture keeps it, and a render is not started every time
        val fresh = ids.filter { !SevereFrames.has(context, it) }
        for (id in ids) if (SevereFrames.has(context, id)) SevereFrames.show(context, manager, id)
        if (fresh.isNotEmpty()) WidgetUpdater.show(context, manager, fresh.toIntArray(), null, "Loading jet + dew…")
        if (fresh.isNotEmpty() || WidgetUpdater.due("severe_widget_time")) {
            val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueueUniqueWork("severe_widget_now", androidx.work.ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SevereWidgetWorker>().setConstraints(connected).build())      // (one render at a time: each holds about 60 MB)
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        AppContainer.prefs.edit { for (id in ids) { remove(SevereWidgetArea.key(id)); remove(SevereWidgetSource.key(id)); SevereWidgetPlan.forget(id); WidgetUpdater.forget(context, id); SevereFrames.forget(context, id) } }
    }

    override fun onEnabled(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()   // (no battery condition: a widget that waits for a full battery was hours behind)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "severe_widget", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<SevereWidgetWorker>(1, TimeUnit.HOURS).setConstraints(constraints).addTag(WidgetUpdater.SCHEDULED).build(),
        )
    }

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork("severe_widget")
    }
}

/** The area each Jet + dew widget shows (chosen when it is added, or from its reconfigure option): a sector's name, CONUS by default. */
object SevereWidgetArea {
    fun key(id: Int) = "severe_area_$id"
    fun of(id: Int): Sector = Sector.all.firstOrNull { it.name == AppContainer.prefs.getString(key(id), null) } ?: Sector.all[0]
    fun set(id: Int, sector: Sector) { AppContainer.prefs.edit { putString(key(id), sector.name) } }

    /** Puts the loading message on the widget and asks for a picture now (after its area was chosen). */
    fun refresh(context: Context, id: Int) {
        WidgetUpdater.forget(context, id)      // the old area's picture goes: the widget says it is loading
        SevereFrames.forget(context, id)
        WidgetUpdater.show(context, AppWidgetManager.getInstance(context), intArrayOf(id), null, "Loading jet + dew…")
        val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        // in place of one that is running: the system starts a render when the widget is added, before its area is chosen, and that one's first picture has just been thrown away
        // (kept instead, it left the widget on "Loading" until the next hour's refresh)
        WorkManager.getInstance(context).enqueueUniqueWork("severe_widget_now", androidx.work.ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SevereWidgetWorker>().setConstraints(connected).build())
    }
}

/**
 * Which model a Jet + dew widget shows: the REFS, the GFS, or both ("mixed": the REFS for the hours up to [MIXED_FROM] after now, the GFS for the later ones, in one run of slides).
 * Chosen when the widget is added or reconfigured.
 */
object SevereWidgetSource {
    /** The last hour after now a mixed widget takes from the REFS (it reaches about 60 h): the later slides are the GFS's. */
    const val MIXED_FROM = 48
    fun key(id: Int) = "severe_source_$id"
    fun mode(id: Int): String = AppContainer.prefs.getString(key(id), "refs").let { if (it == "gfs" || it == "mixed") it else "refs" }
    fun gfs(id: Int): Boolean = mode(id) == "gfs"
    fun mixed(id: Int): Boolean = mode(id) == "mixed"
    fun set(id: Int, mode: String) { AppContainer.prefs.edit { putString(key(id), mode) } }

    /** Whether slide [k] of the widget is a GFS picture. */
    fun gfsAt(id: Int, k: Int): Boolean = when (mode(id)) {
        "gfs" -> true
        "mixed" -> (SevereWidgetPlan.all(id).getOrNull(k) ?: 0) > MIXED_FROM
        else -> false
    }
}

/**
 * How many pictures a Jet + dew widget keeps ([SLIDES], 3 to 10) and how far apart they are ([STEPS]: 12 or 24 hours): 10 slides 12 hours apart are now, +12, +24 ... +108 h.
 * A widget with neither chosen keeps the sets it always had (REFS: now, +12 h, +24 h; GFS: now, +12, +18, +24, +36 h). The REFS reaches about 60 hours, so it has fewer slides than asked
 * when they would go beyond that.
 */
object SevereWidgetPlan {
    val SLIDES = (3..10).toList()
    val STEPS = listOf(12, 24)
    fun slidesKey(id: Int) = "severe_slides_$id"
    fun stepKey(id: Int) = "severe_step_hours_$id"
    fun slides(id: Int): Int = AppContainer.prefs.getInt(slidesKey(id), 0)       // 0: not chosen
    fun step(id: Int): Int = AppContainer.prefs.getInt(stepKey(id), 0)
    fun set(id: Int, slides: Int, step: Int) { AppContainer.prefs.edit { putInt(slidesKey(id), slides).putInt(stepKey(id), step) } }
    fun forget(id: Int) { AppContainer.prefs.edit { remove(slidesKey(id)).remove(stepKey(id)).remove("severe_span_$id").remove(streamlinesKey(id)) } }

    /** The widget's own way of drawing the 500 mb wind: barbs (the default) or streamlines, whatever the map's setting. */
    fun streamlinesKey(id: Int) = "severe_streamlines_$id"
    fun streamlines(id: Int): Boolean = AppContainer.prefs.getBoolean(streamlinesKey(id), false)
    fun setStreamlines(id: Int, on: Boolean) { AppContainer.prefs.edit { putBoolean(streamlinesKey(id), on) } }

    /** The hours after now of all the widget's pictures, the first being 0. */
    fun all(id: Int): List<Int> {
        val mode = SevereWidgetSource.mode(id)
        val n = slides(id); val step = step(id)
        if (n == 0 && step == 0 && mode != "mixed") return if (mode == "gfs") listOf(0, 12, 18, 24, 36) else listOf(0, 12, 24)
        val count = if (n > 0) n else when (mode) { "gfs" -> 5; "mixed" -> 6; else -> 3 }
        val apart = if (step > 0) step else 12
        return (0 until count).map { it * apart }
    }

    /** The hours the REFS pass ([gfsPass] false) or the GFS pass draws for the widget: all of them, except for a mixed widget, which splits at [SevereWidgetSource.MIXED_FROM]. */
    fun pass(id: Int, gfsPass: Boolean): List<Int> = if (SevereWidgetSource.mixed(id)) all(id).filter { (it > SevereWidgetSource.MIXED_FROM) == gfsPass } else all(id)

    /** The number a caption says ("3/10"): a mixed widget's slides come from two passes, so it is the whole set. */
    fun total(id: Int, mine: Int): Int = if (SevereWidgetSource.mixed(id)) all(id).size else mine
}

/**
 * The Jet + dew widget's pictures: the hour nearest now, and the two after it at two-hour steps (three pictures kept as files), and which one is showing. A tap on the picture steps
 * to the next; a small button opens the REFS page on the one showing. The caption of each starts with its valid time in Zulu.
 */
object SevereFrames {
    const val ACTION_STEP = "io.github.intelati26.simplemodelview.SEVERE_STEP"
    /** How many slides a step moves: 1 forward, -1 back. */
    const val EXTRA_BY = "by"
    /** The most pictures a widget keeps (see [SevereWidgetPlan]). */
    const val FRAMES = 10
    private fun file(context: Context, id: Int, k: Int) = java.io.File(context.cacheDir, "severe_${id}_$k.png")
    private fun count(context: Context, id: Int) = (0 until FRAMES).count { file(context, id, it).length() > 0 }          // (an empty file, left by a power cut, is no picture)
    fun has(context: Context, id: Int) = count(context, id) > 0
    /** How many pictures the widget has kept (a mixed widget's GFS pass goes on after its REFS ones). */
    fun saved(context: Context, id: Int) = count(context, id)
    fun validsOf(id: Int): List<Long> = AppContainer.prefs.getString("severe_valids_$id", null)?.split(",")?.mapNotNull { it.toLongOrNull() }.orEmpty()

    fun forget(context: Context, id: Int) {
        for (k in 0 until FRAMES) file(context, id, k).delete()
        AppContainer.prefs.edit { remove("severe_step_$id").remove("severe_valids_$id") }
    }

    /** Keeps [pictures] (and the valid time of each, for the button), showing the first. */
    fun save(context: Context, id: Int, pictures: List<Bitmap>, valids: List<Long>, sector: String) {
        begin(context, id)
        pictures.forEachIndexed { k, b -> put(context, id, k, b, valids.take(k + 1), sector) }
    }

    /** A new set of pictures is coming: the old ones go, and the first one shown will be the first drawn. */
    fun begin(context: Context, id: Int) {
        for (k in 0 until FRAMES) file(context, id, k).delete()
        AppContainer.prefs.edit { putInt("severe_step_$id", 0).remove("severe_valids_$id").remove("severe_note_$id") }
    }

    /**
     * Keeps picture [k] as soon as it is drawn ([valids]: the valid times of the pictures so far), so a later hour that cannot be read or drawn does not take the earlier ones with it
     * (the widget used to be saved only when all three were done, and a failure on the second left it on a picture of an older version for good).
     */
    fun put(context: Context, id: Int, k: Int, picture: Bitmap, valids: List<Long>, sector: String) {
        try { file(context, id, k).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (_: Exception) { }
        // (frame 0 is also the widget's picture for the code that only asks whether it has one)
        if (k == 0) try { java.io.File(context.cacheDir, "widget_$id.png").outputStream().use { o -> picture.compress(Bitmap.CompressFormat.PNG, 100, o) } } catch (_: Exception) { }
        AppContainer.prefs.edit { putString("severe_valids_$id", valids.joinToString(",")).putString("severe_sector_$id", sector) }
    }

    /** Why the pictures after the last one kept could not be made (shown as a "!" on the button, and in the log). */
    fun note(id: Int, text: String) { AppContainer.prefs.edit { putString("severe_note_$id", text) } }

    fun step(context: Context, id: Int, by: Int = 1) {
        val n = count(context, id).coerceAtLeast(1)
        AppContainer.prefs.edit { putInt("severe_step_$id", Math.floorMod(AppContainer.prefs.getInt("severe_step_$id", 0) + by, n)) }
    }

    fun show(context: Context, manager: AppWidgetManager, id: Int) {
        val n = count(context, id)
        if (n == 0) return
        val k = AppContainer.prefs.getInt("severe_step_$id", 0).coerceIn(0, n - 1)
        val bitmap = try { android.graphics.BitmapFactory.decodeFile(file(context, id, k).path) } catch (_: Exception) { null } ?: return
        val views = RemoteViews(context.packageName, R.layout.severe_widget)
        views.setImageViewBitmap(R.id.severe_image, bitmap)
        val step = PendingIntent.getBroadcast(
            context, 2000 + id, Intent(context, SevereWidgetProvider::class.java).setAction(ACTION_STEP).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        views.setOnClickPendingIntent(R.id.severe_root, step)
        views.setOnClickPendingIntent(R.id.severe_image, step)
        views.setOnClickPendingIntent(R.id.severe_next, step)
        // (its own request code: the same action with other extras would otherwise replace the forward one)
        views.setOnClickPendingIntent(R.id.severe_back, PendingIntent.getBroadcast(
            context, 3000 + id, Intent(context, SevereWidgetProvider::class.java).setAction(ACTION_STEP).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra(EXTRA_BY, -1),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ))
        views.setOnClickPendingIntent(R.id.severe_refresh, WidgetRefreshReceiver.intentFor(context, id))
        // one slide: nothing to step through
        val arrows = if (n > 1) android.view.View.VISIBLE else android.view.View.GONE
        views.setViewVisibility(R.id.severe_back, arrows); views.setViewVisibility(R.id.severe_next, arrows)
        val valid = AppContainer.prefs.getString("severe_valids_$id", null)?.split(",")?.getOrNull(k)
        val sector = AppContainer.prefs.getString("severe_sector_$id", null)
        val gfs = SevereWidgetSource.gfsAt(id, k)
        // the REFS page on the same view, or (for a GFS picture) the GFS page
        val target = simplemodelview.StateConfig(if (gfs) simplemodelview.AppPage.GFS else simplemodelview.AppPage.REFS).let { c ->
            if (valid != null && sector != null) c.copy(sector = sector, valid = valid.toLongOrNull(), view = if (gfs) simplemodelview.StateConfig.VIEW_JET_DEW else simplemodelview.StateConfig.VIEW_SEVERE) else c
        }
        val open = Intent(context, MainActivity::class.java).forOpenApp().setData(target.toUri().toUri())
        views.setOnClickPendingIntent(R.id.severe_open, PendingIntent.getActivity(context, 1000 + id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        views.setTextViewText(R.id.severe_open, (if (gfs) "GFS \u2197  " else "REFS \u2197  ") + "${k + 1}/$n" + if (AppContainer.prefs.getString("severe_note_$id", null) != null) " !" else "")
        manager.updateAppWidget(id, views)
    }
}

class SevereWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private companion object { val gate = kotlinx.coroutines.sync.Mutex() }
    override suspend fun doWork(): Result {
        val manager = AppWidgetManager.getInstance(applicationContext)
        val ids = WidgetUpdater.ids(applicationContext, SevereWidgetProvider::class.java)
        if (ids.isEmpty()) return Result.success()
        if (WidgetUpdater.resting(this, ids.all { SevereFrames.has(applicationContext, it) })) return Result.success()
        return try {
            gate.withLock { renderAll(manager, ids) }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // a picture that is already there stays (old, but better than a message); only an empty widget says what went wrong (the exact error)
            ids.filter { !WidgetUpdater.hasPicture(applicationContext, it) }.takeIf { it.isNotEmpty() }?.let { empty -> WidgetUpdater.show(applicationContext, manager, empty.toIntArray(), null, "Could not load jet + dew: ${e.message ?: e.javaClass.simpleName}") }
            WidgetUpdater.failed(this)
        }
    }

    /** One REFS hour (the stack over the dewpoint) and the SPC outlook are read once, then drawn for each widget in its own area and shape. */
    private suspend fun renderAll(manager: AppWidgetManager, all: IntArray) {
        val gfsIds = all.filter { SevereWidgetSource.gfs(it) || SevereWidgetSource.mixed(it) }.toIntArray()
        val ids = all.filter { !SevereWidgetSource.gfs(it) }.toIntArray()
        // (each kind of widget is drawn even when the other fails; the first failure is the worker's)
        var failure: Exception? = null
        // (the REFS pass first: a mixed widget's GFS slides go on after its REFS ones)
        if (ids.isNotEmpty()) try { renderRefs(manager, ids) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = e }
        if (gfsIds.isNotEmpty()) try { renderGfs(manager, gfsIds) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = failure ?: e }
        failure?.let { throw it }
        WidgetUpdater.stamp("severe_widget_time")
    }

    /**
     * The GFS widgets: each one's hours (see [SevereWidgetPlan]) from the newest run that reaches all of them, the stack over the 2-m dewpoint on each widget's own area, one frame
     * held at a time. Widgets with different hours share the frames they have in common.
     */
    private suspend fun renderGfs(manager: AppWidgetManager, ids: IntArray) {
        val gfs = AppContainer.gfs
        val core = AppContainer.core
        val now = System.currentTimeMillis() / 1000
        val wanted = ids.associateWith { SevereWidgetPlan.pass(it, true) }
        val union = wanted.values.flatten().distinct().sorted()
        var chosen: Map<Int, simplemodelview.NbmFile> = emptyMap()
        for (cycle in gfs.listCycles(now)) {
            val frames = try { gfs.listFrames(cycle, "gfs") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
            val picked = union.mapNotNull { h -> frames.minByOrNull { kotlin.math.abs(it.valid - (now + h * 3600L)) }?.takeIf { kotlin.math.abs(it.valid - (now + h * 3600L)) <= 3 * 3600L }?.let { f -> h to f } }.toMap()
            if (picked.size == union.size) { chosen = picked; break }      // (a run that is still being written does not reach the far hours: the one before it does; "now" is the hour of the run nearest the present)
            if (picked.size > chosen.size) chosen = picked
        }
        if (chosen.isEmpty()) error("no GFS run found")
        // each widget's own frames: its hours that the run has, a frame two hours would share kept once
        val mine = ids.associateWith { id -> wanted.getValue(id).mapNotNull { h -> chosen[h]?.let { h to it } }.distinctBy { it.second.valid }.map { it.first } }
        val renderer = MapRenderer(core, AppContainer.lines)
        val color = WindProducts.colors.first { it.key == "td2m" }
        val base = ids.associateWith { if (SevereWidgetSource.mixed(it)) SevereFrames.saved(applicationContext, it) else 0 }      // (a mixed widget's REFS slides are already kept)
        val valids = HashMap<Int, ArrayList<Long>>().also { m -> for (id in ids) if (base.getValue(id) > 0) m[id] = ArrayList(SevereFrames.validsOf(id).take(base.getValue(id))) }
        var first = true
        val outlooks = SlideOutlooks(now)
        val gefs = GefsThunder(core, now)
        for (h in union) {
            val file = chosen[h] ?: continue
            val users = ids.filter { h in mine.getValue(it) }
            if (users.isEmpty()) continue
            try {
                val outlook = outlooks.at(file.valid)
                for (id in users) {
                    if (first && !SevereWidgetSource.mixed(id)) SevereFrames.begin(applicationContext, id)
                    val k = base.getValue(id) + mine.getValue(id).indexOf(h)
                    valids.getOrPut(id) { ArrayList() } += file.valid
                    val sector = SevereWidgetArea.of(id)
                    val grid = core.planLambertBox(sector.west, sector.south, sector.east, sector.north, 25_000.0)
                    val region = doubleArrayOf(maxOf(-180.0, sector.west - 3), maxOf(-90.0, sector.south - 3), minOf(180.0, sector.east + 3), minOf(90.0, sector.north + 3))
                    val values = gfs.loadWind(file, WindProducts.STACK, "td2m", grid, {}, region, true)
                    val product = simplemodelview.Product(WindProducts.id(WindProducts.STACK, color), "Jet + dew", simplemodelview.GfsCatalog.HEIGHTS_AND_WINDS, simplemodelview.GfsCatalog.colorStyle("td2m", 500), false, null, grid)
                    val view = if (sector.name == "CONUS") View.whole(grid) else sector.view(core, grid)
                    val map = renderer.render(product, product.style, values, emptyList(), view, dark = true, alerts = outlook?.let { outlookDrawsOfData(core, it.data, view) }.orEmpty(), contours = true, barbDensity = 4, streamlines500 = SevereWidgetPlan.streamlines(id), gpu = true)
                    // past where the REFS thunder guidance stops: SPC's GEFS chance of a thunderstorm in the convective day (the same contours)
                    val storms = gefs.field(file.valid, grid)
                    if (storms != null) ThunderRest.draw(map, storms, grid, view)
                    val picture = withCaptionBar(map, SynopticWidgetRefresh.aspectOf(manager, intArrayOf(id)), "${SynopticWidgetRefresh.zuluLocal(file.valid)} · Jet + dew · GFS · ${sector.name}${outlook?.caption ?: ""}${if (storms != null) " · \u26A1 GEFS 24 h" else ""} · f${file.leadHours.toString().padStart(3, '0')} · ${k + 1}/${SevereWidgetPlan.total(id, mine.getValue(id).size)}")
                    SevereFrames.put(applicationContext, id, k, picture, valids.getValue(id), sector.name)
                    if (k == 0) SevereFrames.show(applicationContext, manager, id)
                    System.gc()
                }
                first = false
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (first) throw (e as? Exception ?: RuntimeException(e))
                android.util.Log.w("SevereWidget", "GFS picture at +$h h failed", e)
                for (id in users) SevereFrames.note(id, "${e.javaClass.simpleName}: ${e.message}")
                break
            }
        }
        for (id in ids) SevereFrames.show(applicationContext, manager, id)
    }

    /** The REFS widgets: each one's hours (see [SevereWidgetPlan]), the pictures of an hour drawn for every widget that has it before the next is read. */
    private suspend fun renderRefs(manager: AppWidgetManager, ids: IntArray) {
        val repo = AppContainer.repo
        val core = AppContainer.core
        val now = System.currentTimeMillis() / 1000
        val wanted = ids.associateWith { SevereWidgetPlan.pass(it, false) }
        val union = wanted.values.flatten().distinct().sorted()
        // the newest run that reaches far enough for all the hours (the hour nearest now, then the later ones): a run that is still being written ends too soon, and the one before it is used
        val wantedId = WindProducts.id(WindProducts.STACK, WindProducts.colors.first { c -> c.key == "td2m" })
        var best: Triple<simplemodelview.Cycle, simplemodelview.CycleStore, simplemodelview.Product>? = null
        var bestTimes: List<Long> = emptyList(); var bestSteps: List<Pair<Int, Int>> = emptyList()      // (hour after now, index of the frame)
        for (candidate in repo.findCycles(now, wanted = 3)) {
            val st = try { repo.open(candidate) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
            val pr = st.products.firstOrNull { it.id == wantedId } ?: continue
            val tm = try { repo.validTimes(st, pr) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
            val first = tm.indexOfFirst { it >= now }.let { if (it < 0) tm.lastIndex.coerceAtLeast(0) else it }
            val reach = union.map { it to first + it }.filter { it.second < tm.size || (tm.isEmpty() && it.second == first) }.ifEmpty { listOf(0 to first) }.toMutableList()
            // (a run lists its hours before their files are written, in order of time: the unwritten end is left off, so an empty map is never drawn for one)
            while (reach.isNotEmpty() && repo.frameWritten(st, pr, reach.last().second) == null) reach.removeAt(reach.lastIndex)
            if (reach.isEmpty()) continue
            if (best == null || reach.size > bestSteps.size) { best = Triple(candidate, st, pr); bestTimes = tm; bestSteps = reach }
            if (reach.size >= union.size) break
        }
        val (cycle, store, product) = best ?: error("no REFS run found")
        val times = bestTimes
        val steps = bestSteps
        val reached = steps.map { it.first }.toSet()
        val mine = ids.associateWith { id -> wanted.getValue(id).filter { it in reached } }
        val renderer = MapRenderer(core, AppContainer.lines)
        val outlooks = SlideOutlooks(now)
        val thunder = ThunderRest(repo, core, store, cycle)
        // one hour at a time: a whole-country frame of the stack is about 60 MB, so only one is held, drawn for every widget before the next is read
        var style: simplemodelview.Style? = null
        val done = HashMap<Int, ArrayList<Long>>()
        for ((n, step) in steps.withIndex()) {
            val (h, s) = step
            val users = ids.filter { h in mine.getValue(it) }
            if (users.isEmpty()) continue
            try {
                var values: FloatArray? = repo.readFrameTimed(store, product, s, 0).also { if (it.fileTime == null) error("the hour is not on the server") }.values
                val styleNow = style ?: withAutoStops(product.style, values!!).also { style = it }      // (the colors of the first hour for all of them, so the pictures can be compared)
                val valid = if (times.isEmpty()) now else times[s]
                val hour = if (times.isEmpty()) 0 else (valid - cycle.epochSeconds) / 3600
                val storms = thunder.field(valid, product.grid)
                val outlook = outlooks.at(valid)
                for (id in users) {
                    if (n == 0) SevereFrames.begin(applicationContext, id)
                    val k = mine.getValue(id).indexOf(h)
                    done.getOrPut(id) { ArrayList() } += valid
                    val sector = SevereWidgetArea.of(id)
                    val view = if (sector.name == "CONUS") View.whole(product.grid) else sector.view(core, product.grid)
                    val alerts = outlook?.let { outlookDrawsOfData(core, it.data, view) }.orEmpty()
                    // a glance, not a chart: dense small barbs, no legend or title block
                    val map = renderer.render(product, styleNow, values!!, emptyList(), view, dark = true, alerts = alerts, contours = true, barbDensity = 4, streamlines500 = SevereWidgetPlan.streamlines(id), gpu = true)
                    if (storms != null) ThunderRest.draw(map, storms, product.grid, view)
                    // the valid time in Zulu first, then the rest, and which of the pictures it is
                    val picture = withCaptionBar(map, SynopticWidgetRefresh.aspectOf(manager, intArrayOf(id)), "${SynopticWidgetRefresh.zuluLocal(valid)} · Jet + dew · ${sector.name}${outlook?.caption ?: ""}${if (storms != null) " · \u26A1 to 12Z" else ""} · f${hour.toString().padStart(2, '0')} · ${k + 1}/${SevereWidgetPlan.total(id, mine.getValue(id).size)}")
                    // kept and shown as soon as it is drawn: the first picture is on the widget while the others are still being read
                    SevereFrames.put(applicationContext, id, k, picture, done.getValue(id), sector.name)
                    if (k == 0) SevereFrames.show(applicationContext, manager, id)
                }
                values = null          // (held by nothing before the next hour is read: a frame of the stack is about 60 MB, and the phone gives an app about 190 MB)
                System.gc()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // (an out-of-memory is an Error: it must not take the pictures already kept with it) the first hour failing is the worker's failure; a later one only ends the set
                if (n == 0) throw (e as? Exception ?: RuntimeException(e))
                android.util.Log.w("SevereWidget", "hour +$h of the REFS widgets failed", e)
                for (id in users) SevereFrames.note(id, "${e.javaClass.simpleName}: ${e.message}")
                break
            }
        }
        for (id in ids) SevereFrames.show(applicationContext, manager, id)
    }

    /**
     * The whole area, never cut, with the caption in a bar of its own under it (not over the map's bottom edge): the widget's shape is a dark canvas, the caption's bar is its
     * bottom strip, and [map] is centered in the rest (bands above and below when that is taller than the map, at the sides when it is wider).
     */
    private fun withCaptionBar(map: Bitmap, aspect: Float?, text: String): Bitmap {
        val width = minOf(map.width, 900)
        val m = if (map.width > width) map.scale(width, map.height * width / map.width) else map
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = (width / 34f).coerceAtLeast(12f) }
        while (paint.measureText(text) > width - 16f && paint.textSize > 8f) paint.textSize -= 1f
        val band = (paint.textSize * 1.9f).toInt()
        val height = if (aspect == null) m.height + band else maxOf((width / aspect).toInt(), band + 40)
        val area = height - band
        // the map is fitted inside the area above the bar (smaller when the area is smaller; never stretched)
        val k = minOf(1f, minOf(width.toFloat() / m.width, area.toFloat() / m.height))
        val drawn = if (k < 1f) m.scale((m.width * k).toInt().coerceAtLeast(1), (m.height * k).toInt().coerceAtLeast(1)) else m
        val out = createBitmap(width, height)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(0xFF202428.toInt())
        canvas.drawBitmap(drawn, (width - drawn.width) / 2f, (area - drawn.height) / 2f, null)
        canvas.drawRect(0f, area.toFloat(), width.toFloat(), height.toFloat(), android.graphics.Paint().apply { color = 0xFF14171A.toInt() })
        canvas.drawText(text, 8f, area + (band + paint.textSize * 0.72f) / 2f, paint)
        return out
    }
}

/**
 * The SPC categorical outlook valid at each slide's own time (Days 1 to 3; SPC issues no categories beyond). The file is chosen by the day it is valid for, so an outlook of
 * another day is never drawn; a slide past Day 3, or whose file cannot be had, has none.
 */
private class SlideOutlooks(private val now: Long) {
    class Slide(val data: simplemodelview.OutlookData, val caption: String)

    private val read = HashMap<Int, simplemodelview.OutlookData?>()

    private suspend fun file(day: Int) = if (day in read) read[day] else (
        try { OutlookRepository(AppContainer.http).load(OutlookChoice(day, OutlookType.Categorical), now) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    ).also { read[day] = it }

    suspend fun at(valid: Long): Slide? {
        val target = simplemodelview.convectiveDayStart(valid)
        val day = ((target - simplemodelview.convectiveDayStart(now)) / 86400L).toInt() + 1
        if (day !in 1..3) return null
        // after 12Z, until SPC's next issue, today is still in the file of the next number
        for (n in listOf(day, day + 1, day - 1).filter { it in 1..3 }) {
            val data = file(n) ?: continue
            val from = data.valid ?: continue
            if (simplemodelview.convectiveDayStart(from) != target) continue
            val risk = data.shapes.maxByOrNull { it.rank }?.title?.removeSuffix(" Risk")?.replace("General Thunderstorms", "General Tstm") ?: "none"
            return Slide(data, " · SPC D$day $risk")
        }
        return null
    }
}

/**
 * The chance of a thunderstorm from an hour to the end of its convective day (12Z), from SPC's REFS-based thunder guidance ("remainder of convective day"), drawn as a
 * few smooth contours. The whole-day files of a run come later than the rest of it, so the run before is read when [run] does not have the hour yet. Optional: a
 * picture without it is better than none, so a failure only leaves the contours off.
 */
private class ThunderRest(private val repo: simplemodelview.RefsRepository, private val core: simplemodelview.Core, private val run: simplemodelview.CycleStore, private val cycle: simplemodelview.Cycle) {
    private var earlier: simplemodelview.CycleStore? = null

    /** The chance (percent) on [target]'s cells for the day left from [valid], smoothed (the guidance's cells are 40 km), or null when neither run has it. */
    suspend fun field(valid: Long, target: simplemodelview.Grid): FloatArray? = try {
        from(run, valid, target) ?: from(earlier ?: repo.open(cycle.previous()).also { earlier = it }, valid, target)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        android.util.Log.w("SevereWidget", "no thunder contours", e)
        null
    }

    private suspend fun from(store: simplemodelview.CycleStore, valid: Long, target: simplemodelview.Grid): FloatArray? {
        val product = store.products.firstOrNull { it.id == "refsct-full/thunder_prob" } ?: return null
        val i = repo.validTimes(store, product).indexOfFirst { kotlin.math.abs(it - valid) < 1800 }
        if (i < 0) return null
        val coarse = repo.readFrame(store, product, i, 0)
        if (coarse.all { it.isNaN() }) return null                   // (listed before its file is there)
        return simplemodelview.PaintballLines.blur(core.reproject(coarse, product.grid, target), target.columns, target.rows, 7)
    }

    companion object {
    /** The 10, 40 and 70 % contours (SPC's thunder outlook levels) on [map], the picture of [view]: yellow, heavier for the higher chance, each labeled. */
    fun draw(map: Bitmap, chance: FloatArray, grid: simplemodelview.Grid, view: View) {
        val lines = simplemodelview.Contours.lines(
            chance, grid, view, simplemodelview.Style(), simplemodelview.ContourSpec(10.0, labelSuffix = "%"), smoothing = 1, levelsOverride = listOf(10.0, 40.0, 70.0),
        )
        val canvas = android.graphics.Canvas(map)
        val k = map.width / 900f                        // (the picture is shown about 900 pixels wide)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeJoin = android.graphics.Paint.Join.ROUND }
        for (line in lines) {
            val p = line.points
            if (p.size < 4) continue
            val path = android.graphics.Path().apply { moveTo(p[0], p[1]); for (j in 2 until p.size - 1 step 2) lineTo(p[j], p[j + 1]); if (line.closed) close() }
            val width = k * when { line.level >= 70 -> 3.6f; line.level >= 40 -> 2.7f; else -> 1.8f }
            paint.color = 0xC0000000.toInt(); paint.strokeWidth = width + 1.8f * k; canvas.drawPath(path, paint)
            paint.color = 0xFFFFE23A.toInt(); paint.strokeWidth = width; canvas.drawPath(path, paint)
        }
        val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f * k; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true }
        for (line in lines) {
            val at = line.labelAt                       // (the position of its x in the points)
            if (line.labelAt < 0 || at + 1 >= line.points.size) continue
            val label = "${line.level.toInt()}%"
            val x = line.points[at]; val y = line.points[at + 1] + text.textSize * 0.35f
            text.style = android.graphics.Paint.Style.STROKE; text.strokeWidth = 3f * k; text.color = 0xE0000000.toInt(); canvas.drawText(label, x, y, text)
            text.style = android.graphics.Paint.Style.FILL; text.color = 0xFFFFE23A.toInt(); canvas.drawText(label, x, y, text)
        }
    }
    }
}

/**
 * SPC's GEFS thunder chance ([simplemodelview.SpcPostMl.THUNDER]: the chance of a thunderstorm in the 24 hours to 12Z, from about 36 hours out) for the slides past where the REFS
 * thunder guidance stops (about 60 hours): the file of the convective day a slide's hour is in, put onto the slide's grid and drawn as the same 10, 40 and 70 % contours.
 * Optional like [ThunderRest]: a failure only leaves the contours off.
 */
private class GefsThunder(private val core: simplemodelview.Core, private val now: Long) {
    private var files: List<simplemodelview.SpcPostFile>? = null
    private val decoded = HashMap<String, simplemodelview.GridField?>()

    private suspend fun listing(): List<simplemodelview.SpcPostFile> = files ?: run {
        val http = AppContainer.http
        val out = ArrayList<simplemodelview.SpcPostFile>()
        for (back in 0..1) {
            val date = java.time.Instant.ofEpochSecond(now - back * 86400L).atZone(java.time.ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"))
            val text = try { http.get(simplemodelview.SpcPostMl.directory(date, simplemodelview.SpcPostMl.THUNDER)).takeIf { it.status == 200 }?.body?.decodeToString() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            if (text != null) out += simplemodelview.SpcPostMl.parse(text, date, simplemodelview.SpcPostMl.THUNDER)
        }
        out.also { files = it }
    }

    /** The chance (percent) on [target]'s cells for the convective day [valid] is in, or null when the files do not reach it. */
    suspend fun field(valid: Long, target: simplemodelview.Grid): FloatArray? = try {
        val file = simplemodelview.SpcPostMl.pick(listing(), simplemodelview.convectiveDayStart(valid) + 86400L)
        val grib = file?.let { f ->
            decoded.getOrPut(f.url) {
                val got = AppContainer.http.get(f.url)
                if (got.status == 200 && got.body.isNotEmpty()) core.decodeGrib(got.body) else null
            }
        }
        grib?.let { simplemodelview.PaintballLines.blur(core.reproject(it.values, it.grid, target), target.columns, target.rows, 3) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        android.util.Log.w("SevereWidget", "no GEFS thunder contours", e)
        null
    }
}
