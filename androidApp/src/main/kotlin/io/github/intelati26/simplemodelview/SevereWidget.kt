package io.github.intelati26.simplemodelview

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.graphics.Bitmap
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // the system calls this again for reasons that are not the user's (see WidgetUpdater.due): a widget with a picture keeps it, and a render is not started every time
        val fresh = WidgetUpdater.restore(context, manager, ids)
        if (fresh.isNotEmpty()) WidgetUpdater.show(context, manager, fresh.toIntArray(), null, "Loading jet + dew…")
        if (fresh.isNotEmpty() || WidgetUpdater.due("severe_widget_time")) {
            val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<SevereWidgetWorker>().setConstraints(connected).build())
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        AppContainer.prefs.edit().apply { for (id in ids) { remove(SevereWidgetArea.key(id)); WidgetUpdater.forget(context, id) } }.apply()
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
        WidgetUpdater.show(context, AppWidgetManager.getInstance(context), intArrayOf(id), null, "Loading jet + dew…")
        val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<SevereWidgetWorker>().setConstraints(connected).build())
    }
}

class SevereWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manager = AppWidgetManager.getInstance(applicationContext)
        val ids = WidgetUpdater.ids(applicationContext, SevereWidgetProvider::class.java)
        if (ids.isEmpty()) return Result.success()
        return try {
            renderAll(manager, ids)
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
    private suspend fun renderAll(manager: AppWidgetManager, ids: IntArray) {
        val repo = AppContainer.repo
        val core = AppContainer.core
        val now = System.currentTimeMillis() / 1000
        val cycle = repo.findCycles(now, wanted = 1).firstOrNull() ?: error("no REFS run found")
        val store = repo.open(cycle)
        val product = store.products.firstOrNull { it.id == WindProducts.id(WindProducts.STACK, WindProducts.colors.first { c -> c.key == "td2m" }) } ?: error("this run has no wind or dewpoint arrays")
        val times = repo.validTimes(store, product)
        val t = times.indexOfFirst { it >= now }.let { if (it < 0) times.lastIndex.coerceAtLeast(0) else it }
        val values = repo.readFrame(store, product, t, 0)
        val style = withAutoStops(product.style, values)
        val renderer = MapRenderer(core, AppContainer.lines)
        // the SPC categorical outlook in force (Day 1: the convective day that contains now), drawn as outlines; left out when it cannot be read or has run out
        val outlook = try { OutlookRepository(AppContainer.http).load(OutlookChoice(1, OutlookType.Categorical)).takeIf { it.expires == null || it.expires!! > now } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        val risk = outlook?.let { o -> o.shapes.maxByOrNull { it.rank }?.title?.removeSuffix(" Risk")?.replace("General Thunderstorms", "General Tstm") ?: "none" }
        val hour = if (times.isEmpty()) 0 else (times[t] - cycle.epochSeconds) / 3600
        val when_ = "${if (times.isEmpty()) "" else formatUtc(times[t])} · f${hour.toString().padStart(2, '0')}"
        for (id in ids) {
            val sector = SevereWidgetArea.of(id)
            val view = if (sector.name == "CONUS") View.whole(product.grid) else sector.view(core, product.grid)
            val alerts = outlook?.let { outlookDrawsOfData(core, it, view) }.orEmpty()
            // a glance, not a chart: dense small barbs, no legend or title block
            val map = renderer.render(product, style, values, emptyList(), view, dark = true, alerts = alerts, contours = true, barbDensity = 4)
            val picture = SynopticWidgetRefresh.caption(fitTo(map, SynopticWidgetRefresh.aspectOf(manager, intArrayOf(id))), "Jet + dew · ${sector.name}${risk?.let { " · SPC D1 $it" } ?: ""} · $when_")
            // a tap opens the REFS page on this view: the same stack over the dewpoint, area and hour
            WidgetUpdater.setTarget(id, "spc", "severe" to "1", "sector" to sector.name, "valid" to (if (times.isEmpty()) now else times[t]).toString())
            WidgetUpdater.show(applicationContext, manager, intArrayOf(id), picture, null)
        }
        WidgetUpdater.stamp("severe_widget_time")
    }

    /**
     * The whole area, never cut: [map] is centered on a dark canvas of the widget's shape (bands above and below when the widget is taller than the map, at the sides when it is
     * wider). The caption is drawn over the bottom edge of the canvas.
     */
    private fun fitTo(map: Bitmap, aspect: Float?): Bitmap {
        if (aspect == null) return map
        val have = map.width.toFloat() / map.height
        val width = if (have >= aspect) map.width else (map.height * aspect).toInt()
        val height = if (have >= aspect) (map.width / aspect).toInt() else map.height
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(0xFF202428.toInt())
        canvas.drawBitmap(map, (width - map.width) / 2f, (height - map.height) / 2f, null)
        return out
    }
}
