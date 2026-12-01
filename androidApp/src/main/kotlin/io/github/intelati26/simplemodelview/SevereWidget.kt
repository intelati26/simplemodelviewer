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

/**
 * Home-screen widget of the severe-weather setup (no radar): the REFS mean 500 mb height and wind barbs over the 2-m dewpoint, for the hour nearest now,
 * over the area chosen for each widget (CONUS by default; the whole area is always shown), with the SPC categorical outlook of the day in force as outlines. Refreshes about hourly and when added; a tap opens the app.
 */
class SevereWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == SevereFrames.ACTION_STEP) {
            // a tap on the picture: the next hour (the nearest, then two hours on, then two more), from the pictures already drawn: no network
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            if (id != AppWidgetManager.INVALID_APPWIDGET_ID) { SevereFrames.step(context, id); SevereFrames.show(context, AppWidgetManager.getInstance(context), id) }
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
        AppContainer.prefs.edit().apply { for (id in ids) { remove(SevereWidgetArea.key(id)); remove(SevereWidgetSource.key(id)); WidgetUpdater.forget(context, id); SevereFrames.forget(context, id) } }.apply()
    }

    override fun onEnabled(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()   // (no battery condition: a widget that waits for a full battery was hours behind)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "severe_widget", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<SevereWidgetWorker>(1, TimeUnit.HOURS).setConstraints(constraints).build(),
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
    fun set(id: Int, sector: Sector) { AppContainer.prefs.edit().putString(key(id), sector.name).apply() }

    /** Puts the loading message on the widget and asks for a picture now (after its area was chosen). */
    fun refresh(context: Context, id: Int) {
        WidgetUpdater.forget(context, id)      // the old area's picture goes: the widget says it is loading
        SevereFrames.forget(context, id)
        WidgetUpdater.show(context, AppWidgetManager.getInstance(context), intArrayOf(id), null, "Loading jet + dew…")
        val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(context).enqueueUniqueWork("severe_widget_now", androidx.work.ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SevereWidgetWorker>().setConstraints(connected).build())      // (one render at a time: each holds about 60 MB)
    }
}

/** Which model a Jet + dew widget shows: the REFS (now, +12 h, +24 h) or the GFS (now, +12, +18, +24, +36 h). Chosen when the widget is added or reconfigured. */
object SevereWidgetSource {
    fun key(id: Int) = "severe_source_$id"
    fun gfs(id: Int): Boolean = AppContainer.prefs.getString(key(id), "refs") == "gfs"
    fun set(id: Int, gfs: Boolean) { AppContainer.prefs.edit().putString(key(id), if (gfs) "gfs" else "refs").apply() }
}

/**
 * The Jet + dew widget's pictures: the hour nearest now, and the two after it at two-hour steps (three pictures kept as files), and which one is showing. A tap on the picture steps
 * to the next; a small button opens the REFS page on the one showing. The caption of each starts with its valid time in Zulu.
 */
object SevereFrames {
    const val ACTION_STEP = "io.github.intelati26.simplemodelview.SEVERE_STEP"
    /** The most pictures a widget keeps (the GFS ones: now, +12, +18, +24, +36 h); the REFS ones are [REFS_FRAMES]. */
    const val FRAMES = 5
    const val REFS_FRAMES = 3
    private fun file(context: Context, id: Int, k: Int) = java.io.File(context.cacheDir, "severe_${id}_$k.png")
    private fun count(context: Context, id: Int) = (0 until FRAMES).count { file(context, id, it).exists() }
    fun has(context: Context, id: Int) = count(context, id) > 0

    fun forget(context: Context, id: Int) {
        for (k in 0 until FRAMES) file(context, id, k).delete()
        AppContainer.prefs.edit().remove("severe_step_$id").remove("severe_valids_$id").apply()
    }

    /** Keeps [pictures] (and the valid time of each, for the button), showing the first. */
    fun save(context: Context, id: Int, pictures: List<Bitmap>, valids: List<Long>, sector: String) {
        begin(context, id)
        pictures.forEachIndexed { k, b -> put(context, id, k, b, valids.take(k + 1), sector) }
    }

    /** A new set of pictures is coming: the old ones go, and the first one shown will be the first drawn. */
    fun begin(context: Context, id: Int) {
        for (k in 0 until FRAMES) file(context, id, k).delete()
        AppContainer.prefs.edit().putInt("severe_step_$id", 0).remove("severe_valids_$id").remove("severe_note_$id").apply()
    }

    /**
     * Keeps picture [k] as soon as it is drawn ([valids]: the valid times of the pictures so far), so a later hour that cannot be read or drawn does not take the earlier ones with it
     * (the widget used to be saved only when all three were done, and a failure on the second left it on a picture of an older version for good).
     */
    fun put(context: Context, id: Int, k: Int, picture: Bitmap, valids: List<Long>, sector: String) {
        try { file(context, id, k).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (_: Exception) { }
        // (frame 0 is also the widget's picture for the code that only asks whether it has one)
        if (k == 0) try { java.io.File(context.cacheDir, "widget_$id.png").outputStream().use { o -> picture.compress(Bitmap.CompressFormat.PNG, 100, o) } } catch (_: Exception) { }
        AppContainer.prefs.edit().putString("severe_valids_$id", valids.joinToString(",")).putString("severe_sector_$id", sector).apply()
    }

    /** Why the pictures after the last one kept could not be made (shown as a "!" on the button, and in the log). */
    fun note(id: Int, text: String) { AppContainer.prefs.edit().putString("severe_note_$id", text).apply() }

    fun step(context: Context, id: Int) {
        val n = count(context, id).coerceAtLeast(1)
        AppContainer.prefs.edit().putInt("severe_step_$id", (AppContainer.prefs.getInt("severe_step_$id", 0) + 1) % n).apply()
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
        val valid = AppContainer.prefs.getString("severe_valids_$id", null)?.split(",")?.getOrNull(k)
        val sector = AppContainer.prefs.getString("severe_sector_$id", null)
        val gfs = SevereWidgetSource.gfs(id)
        // the REFS page on the same view, or (for a GFS picture) the GFS page
        val open = Intent(context, MainActivity::class.java).forOpenApp().putExtra("page", if (gfs) "gfs" else "spc").apply { if (valid != null && sector != null) { if (gfs) putExtra("view", "gfsSevere") else putExtra("severe", "1"); putExtra("sector", sector); putExtra("valid", valid) } }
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
        return try {
            gate.withLock { renderAll(manager, ids) }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // a picture that is already there stays (old, but better than a message); only an empty widget says what went wrong (the exact error)
            ids.filter { !WidgetUpdater.hasPicture(applicationContext, it) }.takeIf { it.isNotEmpty() }?.let { empty -> WidgetUpdater.show(applicationContext, manager, empty.toIntArray(), null, "Could not load jet + dew: ${e.message ?: e.javaClass.simpleName}") }
            Result.retry()
        }
    }

    /** One REFS hour (the stack over the dewpoint) and the SPC outlook are read once, then drawn for each widget in its own area and shape. */
    private suspend fun renderAll(manager: AppWidgetManager, all: IntArray) {
        val gfsIds = all.filter { SevereWidgetSource.gfs(it) }.toIntArray()
        val ids = all.filter { !SevereWidgetSource.gfs(it) }.toIntArray()
        // (each kind of widget is drawn even when the other fails; the first failure is the worker's)
        var failure: Exception? = null
        if (gfsIds.isNotEmpty()) try { renderGfs(manager, gfsIds) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = e }
        if (ids.isNotEmpty()) try { renderRefs(manager, ids) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = failure ?: e }
        failure?.let { throw it }
        WidgetUpdater.stamp("severe_widget_time")
    }

    /** The GFS widgets: now, then +12, +18, +24 and +36 h, from the newest run that reaches +36 h, the stack over the 2-m dewpoint on each widget's own area, one frame held at a time. */
    private suspend fun renderGfs(manager: AppWidgetManager, ids: IntArray) {
        val gfs = AppContainer.gfs
        val core = AppContainer.core
        val now = System.currentTimeMillis() / 1000
        val targets = listOf(0L, 12 * 3600L, 18 * 3600L, 24 * 3600L, 36 * 3600L).map { now + it }      // now, then half a day, 18 h, the next day and a day and a half on
        var chosen: List<simplemodelview.NbmFile>? = null
        for (cycle in gfs.listCycles(now)) {
            val frames = try { gfs.listFrames(cycle, "gfs") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
            val picked = targets.mapNotNull { t -> frames.minByOrNull { kotlin.math.abs(it.valid - t) }?.takeIf { kotlin.math.abs(it.valid - t) <= 3 * 3600L } }.distinct()
            if (picked.size == targets.size) { chosen = picked; break }      // (a run that is still being written does not reach +36 h: the one before it does; "now" is the hour of the run nearest the present)
            if (chosen == null || picked.size > chosen.size) chosen = picked
        }
        val files = chosen?.takeIf { it.isNotEmpty() } ?: error("no GFS run found")
        val renderer = MapRenderer(core, AppContainer.lines)
        val color = WindProducts.colors.first { it.key == "td2m" }
        val valids = ArrayList<Long>()
        for ((k, file) in files.withIndex()) {
            try {
                valids += file.valid
                for (id in ids) {
                    if (k == 0) SevereFrames.begin(applicationContext, id)
                    val sector = SevereWidgetArea.of(id)
                    val grid = core.planLambertBox(sector.west, sector.south, sector.east, sector.north, 25_000.0)
                    val region = doubleArrayOf(maxOf(-180.0, sector.west - 3), maxOf(-90.0, sector.south - 3), minOf(180.0, sector.east + 3), minOf(90.0, sector.north + 3))
                    val values = gfs.loadWind(file, WindProducts.STACK, "td2m", grid, {}, region, true)
                    val product = simplemodelview.Product(WindProducts.id(WindProducts.STACK, color), "Jet + dew", simplemodelview.GfsCatalog.HEIGHTS_AND_WINDS, simplemodelview.GfsCatalog.colorStyle("td2m", 500), false, null, grid)
                    val view = if (sector.name == "CONUS") View.whole(grid) else sector.view(core, grid)
                    val map = renderer.render(product, product.style, values, emptyList(), view, dark = true, alerts = emptyList(), contours = true, barbDensity = 4)
                    val picture = withCaptionBar(map, SynopticWidgetRefresh.aspectOf(manager, intArrayOf(id)), "${SynopticWidgetRefresh.zulu(file.valid)} · Jet + dew · GFS · ${sector.name} · f${file.leadHours.toString().padStart(3, '0')} · ${k + 1}/${files.size}")
                    SevereFrames.put(applicationContext, id, k, picture, valids, sector.name)
                    if (k == 0) SevereFrames.show(applicationContext, manager, id)
                    System.gc()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (k == 0) throw (e as? Exception ?: RuntimeException(e))
                android.util.Log.w("SevereWidget", "GFS picture ${k + 1} failed", e)
                for (id in ids) SevereFrames.note(id, "${e.javaClass.simpleName}: ${e.message}")
                break
            }
        }
        for (id in ids) SevereFrames.show(applicationContext, manager, id)
    }

    /** The REFS widgets (now, +12 h, +24 h). */
    private suspend fun renderRefs(manager: AppWidgetManager, ids: IntArray) {
        val repo = AppContainer.repo
        val core = AppContainer.core
        val now = System.currentTimeMillis() / 1000
        // the newest run that reaches far enough for all three pictures (the hour nearest now, then +12 h and +24 h): a run that is still being written ends too soon, and the one before it is used
        val wantedId = WindProducts.id(WindProducts.STACK, WindProducts.colors.first { c -> c.key == "td2m" })
        var best: Triple<simplemodelview.Cycle, simplemodelview.CycleStore, simplemodelview.Product>? = null
        var bestTimes: List<Long> = emptyList(); var bestSteps: List<Int> = emptyList()
        for (candidate in repo.findCycles(now, wanted = 3)) {
            val st = try { repo.open(candidate) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
            val pr = st.products.firstOrNull { it.id == wantedId } ?: continue
            val tm = try { repo.validTimes(st, pr) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
            val first = tm.indexOfFirst { it >= now }.let { if (it < 0) tm.lastIndex.coerceAtLeast(0) else it }
            val st3 = (0 until SevereFrames.REFS_FRAMES).map { first + 12 * it }.filter { it < tm.size || (tm.isEmpty() && it == first) }.ifEmpty { listOf(first) }
            if (best == null || st3.size > bestSteps.size) { best = Triple(candidate, st, pr); bestTimes = tm; bestSteps = st3 }
            if (st3.size >= SevereFrames.REFS_FRAMES) break
        }
        val (cycle, store, product) = best ?: error("no REFS run found")
        val times = bestTimes
        val steps = bestSteps
        val renderer = MapRenderer(core, AppContainer.lines)
        // the SPC categorical outlook in force (Day 1: the convective day that contains now), drawn as outlines; left out when it cannot be read or has run out
        val outlook = try { OutlookRepository(AppContainer.http).load(OutlookChoice(1, OutlookType.Categorical)).takeIf { it.expires == null || it.expires!! > now } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        val risk = outlook?.let { o -> o.shapes.maxByOrNull { it.rank }?.title?.removeSuffix(" Risk")?.replace("General Thunderstorms", "General Tstm") ?: "none" }
        // one hour at a time: a whole-country frame of the stack is about 60 MB, so only one is held, drawn for every widget before the next is read
        var style: simplemodelview.Style? = null
        val done = ArrayList<Long>()
        for ((k, s) in steps.withIndex()) {
            try {
                var values: FloatArray? = repo.readFrame(store, product, s, 0)
                val styleNow = style ?: withAutoStops(product.style, values!!).also { style = it }      // (the colors of the first hour for all of them, so the pictures can be compared)
                val valid = if (times.isEmpty()) now else times[s]
                val hour = if (times.isEmpty()) 0 else (valid - cycle.epochSeconds) / 3600
                done += valid
                for (id in ids) {
                    if (k == 0) SevereFrames.begin(applicationContext, id)
                    val sector = SevereWidgetArea.of(id)
                    val view = if (sector.name == "CONUS") View.whole(product.grid) else sector.view(core, product.grid)
                    val alerts = outlook?.let { outlookDrawsOfData(core, it, view) }.orEmpty()
                    // a glance, not a chart: dense small barbs, no legend or title block
                    val map = renderer.render(product, styleNow, values!!, emptyList(), view, dark = true, alerts = alerts, contours = true, barbDensity = 4)
                    // the valid time in Zulu first, then the rest, and which of the pictures it is
                    val picture = withCaptionBar(map, SynopticWidgetRefresh.aspectOf(manager, intArrayOf(id)), "${SynopticWidgetRefresh.zulu(valid)} · Jet + dew · ${sector.name}${risk?.let { " · SPC D1 $it" } ?: ""} · f${hour.toString().padStart(2, '0')} · ${k + 1}/${steps.size}")
                    // kept and shown as soon as it is drawn: the first picture is on the widget while the others are still being read
                    SevereFrames.put(applicationContext, id, k, picture, done, sector.name)
                    if (k == 0) SevereFrames.show(applicationContext, manager, id)
                }
                values = null          // (held by nothing before the next hour is read: a frame of the stack is about 60 MB, and the phone gives an app about 190 MB)
                System.gc()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // (an out-of-memory is an Error: it must not take the pictures already kept with it) the first hour failing is the worker's failure; a later one only ends the set
                if (k == 0) throw (e as? Exception ?: RuntimeException(e))
                android.util.Log.w("SevereWidget", "hour ${k + 1} of ${steps.size} failed", e)
                for (id in ids) SevereFrames.note(id, "${e.javaClass.simpleName}: ${e.message}")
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
        val m = if (map.width > width) Bitmap.createScaledBitmap(map, width, map.height * width / map.width, true) else map
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = (width / 34f).coerceAtLeast(12f) }
        while (paint.measureText(text) > width - 16f && paint.textSize > 8f) paint.textSize -= 1f
        val band = (paint.textSize * 1.9f).toInt()
        val height = if (aspect == null) m.height + band else maxOf((width / aspect).toInt(), band + 40)
        val area = height - band
        // the map is fitted inside the area above the bar (smaller when the area is smaller; never stretched)
        val k = minOf(1f, minOf(width.toFloat() / m.width, area.toFloat() / m.height))
        val drawn = if (k < 1f) Bitmap.createScaledBitmap(m, (m.width * k).toInt().coerceAtLeast(1), (m.height * k).toInt().coerceAtLeast(1), true) else m
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(0xFF202428.toInt())
        canvas.drawBitmap(drawn, (width - drawn.width) / 2f, (area - drawn.height) / 2f, null)
        canvas.drawRect(0f, area.toFloat(), width.toFloat(), height.toFloat(), android.graphics.Paint().apply { color = 0xFF14171A.toInt() })
        canvas.drawText(text, 8f, area + (band + paint.textSize * 0.72f) / 2f, paint)
        return out
    }
}
