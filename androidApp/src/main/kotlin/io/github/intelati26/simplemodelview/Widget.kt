package io.github.intelati26.simplemodelview

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import simplemodelview.Sector
import simplemodelview.View
import simplemodelview.epochSeconds
import simplemodelview.formatUtc
import simplemodelview.withAutoStops
import java.util.concurrent.TimeUnit
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.core.content.edit

/** Home-screen widget: the newest picture of the product and sector the app showed last. Refreshes about hourly (not from 11 pm to 6 am) and when added. */
class RefsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val missing = WidgetUpdater.restore(context, manager, ids)
        if (missing.isNotEmpty()) WidgetUpdater.show(context, manager, missing.toIntArray(), null, "Loading SPC REFS...")
        // (not before there is a network: a refresh asked for after a restart often has none yet)
        val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        if (missing.isNotEmpty() || WidgetUpdater.due("refs_widget_time")) WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<WidgetWorker>().setConstraints(connected).build())
    }

    override fun onEnabled(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()   // (no battery condition: a widget that waits for a full battery was hours behind)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "widget", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<WidgetWorker>(1, TimeUnit.HOURS).setConstraints(constraints).addTag(WidgetUpdater.SCHEDULED).build(),
        )
    }

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork("widget")
    }
}

/**
 * A widget's tap handed to the app: an app already open gets it (and goes to the view asked for). Without these flags Android only brings the open app forward and
 * drops what the tap asked for.
 */
internal fun Intent.forOpenApp(): Intent = addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

object WidgetUpdater {
    /**
     * Whether a render is due: the last good one (its time kept under [key], epoch seconds) is older than [minAgeSeconds]. The system calls a provider's onUpdate again and again for
     * reasons that are not the user's (a package change, which WorkManager itself causes when it switches one of its receivers), so onUpdate must not put "Loading" over a picture
     * or start a render each time: that was a loop.
     */
    fun due(key: String, minAgeSeconds: Long = 120): Boolean = System.currentTimeMillis() / 1000 - AppContainer.prefs.getLong(key, 0L) >= minAgeSeconds

    /** The hours the scheduled refresh rests (local time, 11 pm to 6 am): a widget nobody looks at does not wake the radio. */
    fun quiet(hour: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)): Boolean = hour >= 23 || hour < 6

    /** Tag on the repeating refresh, so a worker can tell it from a refresh the user asked for (a resize, a new area, a new widget), which always runs. */
    const val SCHEDULED = "scheduled"

    /** Whether this run of [worker] should rest: it is the repeating one, it is quiet hours, and every widget already has a picture to keep showing. */
    fun resting(worker: androidx.work.ListenableWorker, allHavePicture: Boolean): Boolean {
        if (SCHEDULED !in worker.tags || !allHavePicture) return false
        // (Battery Saver on: the system holds background work back, so a run that gets through would only undo the saving)
        val saver = worker.applicationContext.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
        return quiet() || saver
    }

    /** What a failed run returns: the repeating one waits for its next turn (a backed-off retry loop on a bad connection costs more than an old picture); a refresh asked for tries up to three times. */
    fun failed(worker: androidx.work.ListenableWorker): androidx.work.ListenableWorker.Result =
        if (SCHEDULED in worker.tags || worker.runAttemptCount >= 2) androidx.work.ListenableWorker.Result.success() else androidx.work.ListenableWorker.Result.retry()

    fun stamp(key: String) { AppContainer.prefs.edit { putLong(key, System.currentTimeMillis() / 1000) } }

    /**
     * Puts the background refresh of every widget that is on a home screen back with its current schedule and conditions: the system keeps the work it was given when the widget was
     * added, so a change to the schedule (or a condition taken away) would not reach a widget that is already there until it was added again.
     */
    fun reschedule(context: Context) {
        fun has(p: Class<*>) = ids(context, p).isNotEmpty()
        if (has(RefsWidgetProvider::class.java)) RefsWidgetProvider().onEnabled(context)
        if (has(SynopticWidgetProvider::class.java)) SynopticWidgetProvider().onEnabled(context)
        if (has(SevereWidgetProvider::class.java)) SevereWidgetProvider().onEnabled(context)
        if (has(MeteogramWidgetProvider::class.java)) MeteogramWidgetProvider().onEnabled(context)
    }

    fun ids(context: Context, provider: Class<*> = RefsWidgetProvider::class.java): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, provider))

    /** Puts [picture] (or [message]) on the widgets [ids]; a tap opens the app, on [page] when it is given. */
    private fun cacheFile(context: Context, id: Int) = java.io.File(context.cacheDir, "widget_$id.png")

    fun hasPicture(context: Context, id: Int) = cacheFile(context, id).length() > 0          // (an empty file, left by a power cut, is no picture)

    fun forget(context: Context, id: Int) { cacheFile(context, id).delete(); AppContainer.prefs.edit { remove("widget_open_$id") } }

    /** Where a tap on widget [id] goes (a widget whose picture is a view of a page opens that view: the Jet + dew widget opens the REFS page on the same area and hour). Kept as its link. */
    fun setTarget(id: Int, target: simplemodelview.StateConfig) {
        AppContainer.prefs.edit { putString("widget_open_$id", target.toUri()) }
    }

    private fun targetIntent(context: Context, id: Int): Intent? {
        val saved = AppContainer.prefs.getString("widget_open_$id", null) ?: return null
        if (simplemodelview.StateConfig.parse(saved) != null) return Intent(context, MainActivity::class.java).forOpenApp().setData(saved.toUri())
        // (a widget set up by an older build: "page|key=value|...", read as extras)
        val parts = saved.split("|")
        return Intent(context, MainActivity::class.java).forOpenApp().apply {
            putExtra("page", parts[0])
            for (p in parts.drop(1)) p.split("=", limit = 2).takeIf { it.size == 2 }?.let { putExtra(it[0], it[1]) }
        }
    }

    /**
     * Puts each widget's last picture back (from the file kept when it was drawn: no network) and returns the ids that have none yet. An app update, or a launcher, can reset a
     * widget to its placeholder, and the system calls onUpdate for reasons of its own; this answers those at once, and a render is started only when one is due.
     */
    fun restore(context: Context, manager: AppWidgetManager, ids: IntArray, page: String? = null, clearBackground: Boolean = false): List<Int> {
        val missing = ArrayList<Int>()
        for (id in ids) {
            val bitmap = try { cacheFile(context, id).takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.path) } } catch (_: Exception) { null }
            if (bitmap == null) missing += id else show(context, manager, intArrayOf(id), bitmap, null, page, save = false, clearBackground = clearBackground)
        }
        return missing
    }

    /** [clearBackground]: the widget's own backdrop is left clear, because the picture carries its own (a color with an opacity the user chose). */
    fun show(context: Context, manager: AppWidgetManager, ids: IntArray, picture: Bitmap?, message: String?, page: String? = null, save: Boolean = true, clearBackground: Boolean = false) {
        if (picture != null && save) for (id in ids) try { cacheFile(context, id).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (_: Exception) {}
        val open = PendingIntent.getActivity(context, if (page == null) 0 else 1, Intent(context, MainActivity::class.java).forOpenApp().apply { simplemodelview.AppPage.named(page)?.let { setData(simplemodelview.StateConfig(it).toUri().toUri()) } }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget)
            if (picture != null) views.setImageViewBitmap(R.id.widget_image, picture)
            views.setTextViewText(R.id.widget_text, message ?: "")
            views.setViewVisibility(R.id.widget_text, if (message == null) android.view.View.GONE else android.view.View.VISIBLE)
            if (clearBackground) views.setInt(R.id.widget_root, "setBackgroundColor", 0)
            // (a request code of its own: widgets with different targets must not share one pending intent)
            val own = targetIntent(context, id)?.let { PendingIntent.getActivity(context, 1000 + id, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
            views.setOnClickPendingIntent(R.id.widget_root, own ?: open)
            views.setOnClickPendingIntent(R.id.widget_refresh, WidgetRefreshReceiver.intentFor(context, id))
            manager.updateAppWidget(id, views)
        }
    }
}

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manager = AppWidgetManager.getInstance(applicationContext)
        val ids = WidgetUpdater.ids(applicationContext)
        if (ids.isEmpty()) return Result.success()
        if (WidgetUpdater.resting(this, ids.all { WidgetUpdater.hasPicture(applicationContext, it) })) return Result.success()
        return try {
            val picture = render(ids)
            WidgetUpdater.show(applicationContext, manager, ids, picture, null)
            WidgetUpdater.stamp("refs_widget_time")
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // a picture that is already there stays (its header says its run and time); only an empty widget says what went wrong
            ids.filter { !WidgetUpdater.hasPicture(applicationContext, it) }.takeIf { it.isNotEmpty() }?.let { WidgetUpdater.show(applicationContext, manager, it.toIntArray(), null, "Could not load SPC REFS: ${e.message ?: e.javaClass.simpleName}") }
            WidgetUpdater.failed(this)
        }
    }

    private suspend fun render(ids: IntArray): Bitmap {
        val prefs = AppContainer.prefs
        val repo = AppContainer.repo
        val core = AppContainer.core
        val wanted = prefs.getString("product", null)
        val now = System.currentTimeMillis() / 1000
        // the newest run that has the hour on the server: a run lists its hours before their files are written, and an unwritten one would be an empty map that looks like calm weather
        var found: Triple<simplemodelview.CycleStore, simplemodelview.Product, Int>? = null
        var times: List<Long> = emptyList()
        for (candidate in repo.findCycles(now, wanted = 3)) {
            val st = try { repo.open(candidate) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
            val pr = st.products.firstOrNull { it.id == wanted } ?: st.products.first()
            val tm = try { repo.validTimes(st, pr) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { continue }
            val at = tm.indexOfFirst { it >= now }.let { if (it < 0) tm.lastIndex.coerceAtLeast(0) else it }
            if (repo.frameWritten(st, pr, at) != null) { found = Triple(st, pr, at); times = tm; break }
        }
        val (store, product, t) = found ?: error("no REFS run has this hour yet")
        val cycle = store.cycle
        val values = repo.readFrame(store, product, t, 0)
        val style = withAutoStops(product.style, values)
        val sector = Sector.all.firstOrNull { it.name == prefs.getString("sector", null) } ?: Sector.all[0]
        val view = if (sector.name == "CONUS") View.whole(product.grid) else sector.view(core, product.grid)
        val renderer = MapRenderer(core, AppContainer.lines)
        val map = renderer.render(product, style, values, repo.members(store), view, dark = true)
        val hour = if (times.isEmpty()) 0 else (times[t] - cycle.epochSeconds) / 3600
        val header = "Run ${cycle.label}   Valid ${if (times.isEmpty()) "" else formatUtc(times[t])}  (f${hour.toString().padStart(2, '0')})"
        var picture = renderer.shareImage(map, product, style, header, repo.members(store))
        if (picture.width > 900) picture = picture.scale(900, picture.height * 900 / picture.width)
        // a tap opens the REFS page on what this picture shows: its product, area and time
        for (id in ids) if (times.isNotEmpty()) WidgetUpdater.setTarget(id, simplemodelview.StateConfig(simplemodelview.AppPage.REFS, product = product.id, sector = sector.name, valid = times[t]))
        return picture
    }
}

/**
 * The refresh button on every widget: a tap queues one update for the widget now (it ignores the night rest and Battery Saver, which only hold back the repeating one, because the user asked)
 * and says so in a short message; a second tap within a minute is answered but not run, so a tap cannot hammer the servers. The button is a corner of the widget's own picture view.
 */
class WidgetRefreshReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
        if (intent.action != ACTION || id < 0) return
        val provider = AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?.className ?: return
        val now = System.currentTimeMillis() / 1000
        val key = "widget_refresh_at_$id"
        if (now - AppContainer.prefs.getLong(key, 0L) < MIN_GAP_SECONDS) { toast(context, "Updated a moment ago"); return }
        AppContainer.prefs.edit { putLong(key, now) }
        val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val work = WorkManager.getInstance(context)
        when (provider) {
            RefsWidgetProvider::class.java.name -> work.enqueue(OneTimeWorkRequestBuilder<WidgetWorker>().setConstraints(connected).build())
            SynopticWidgetProvider::class.java.name -> work.enqueue(OneTimeWorkRequestBuilder<SynopticWidgetWorker>().setConstraints(connected).build())
            MeteogramWidgetProvider::class.java.name -> MeteogramWidgetProvider.enqueueNow(context)
            SevereWidgetProvider::class.java.name -> work.enqueueUniqueWork("severe_widget_now", androidx.work.ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SevereWidgetWorker>().setConstraints(connected).build())
            else -> return
        }
        toast(context, "Refreshing\u2026")
    }

    private fun toast(context: Context, text: String) { android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show() }

    companion object {
        const val ACTION = "io.github.intelati26.simplemodelview.WIDGET_REFRESH"
        const val MIN_GAP_SECONDS = 60L

        /** The tap of widget [id]'s refresh button (a request code of its own for each widget). */
        fun intentFor(context: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
            context, 5000 + id, Intent(context, WidgetRefreshReceiver::class.java).setAction(ACTION).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
