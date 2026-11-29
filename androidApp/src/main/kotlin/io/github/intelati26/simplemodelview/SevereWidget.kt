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
import simplemodelview.View
import simplemodelview.WindProducts
import simplemodelview.epochSeconds
import simplemodelview.formatUtc
import simplemodelview.withAutoStops
import java.util.concurrent.TimeUnit

/**
 * Home-screen widget of the severe-weather setup (no radar): the REFS mean 500 mb height and wind barbs over the 2-m dewpoint, for the hour nearest now,
 * over the whole country (CONUS), with the SPC categorical outlook of the day in force as outlines. Refreshes about hourly and when added; a tap opens the app.
 */
class SevereWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.show(context, manager, ids, null, "Loading jets + dewpoint…")
        val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<SevereWidgetWorker>().setConstraints(connected).build())
    }

    override fun onEnabled(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "severe_widget", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<SevereWidgetWorker>(1, TimeUnit.HOURS).setConstraints(constraints).build(),
        )
    }

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork("severe_widget")
    }
}

class SevereWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manager = AppWidgetManager.getInstance(applicationContext)
        val ids = WidgetUpdater.ids(applicationContext, SevereWidgetProvider::class.java)
        if (ids.isEmpty()) return Result.success()
        return try {
            WidgetUpdater.show(applicationContext, manager, ids, render(SynopticWidgetRefresh.aspectOf(manager, ids)), null)
            AppContainer.prefs.edit().putBoolean("severe_widget_shown", true).apply()
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // a picture that is already there stays (old, but better than a message); only an empty widget says what went wrong (the exact error)
            if (!AppContainer.prefs.getBoolean("severe_widget_shown", false)) WidgetUpdater.show(applicationContext, manager, ids, null, "Could not load jets + dewpoint: ${e.message ?: e.javaClass.simpleName}")
            Result.retry()
        }
    }

    private suspend fun render(aspect: Float?): Bitmap {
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
        val view = View.whole(product.grid)      // always the whole country
        val renderer = MapRenderer(core, AppContainer.lines)
        // a glance, not a chart: the 850 / 700 / 500 mb barbs, no legend or title block, cut to the widget's shape with one line of text
        // the SPC categorical outlook in force (Day 1: the convective day that contains now), drawn as outlines; left out when it cannot be read or has run out
        val outlook = try { OutlookRepository(AppContainer.http).load(OutlookChoice(1, OutlookType.Categorical)).takeIf { it.expires == null || it.expires!! > now } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        val alerts = outlook?.let { outlookDrawsOfData(core, it, view) }.orEmpty()
        val risk = outlook?.let { o -> o.shapes.maxByOrNull { it.rank }?.title?.removeSuffix(" Risk")?.replace("General Thunderstorms", "General Tstm") ?: "none" }
        val map = renderer.render(product, style, values, emptyList(), view, dark = true, alerts = alerts, contours = true, barbDensity = 2)
        val hour = if (times.isEmpty()) 0 else (times[t] - cycle.epochSeconds) / 3600
        return SynopticWidgetRefresh.caption(SynopticWidgetRefresh.cropTo(map, aspect), "Jets + dewpoint${risk?.let { " · SPC D1 $it" } ?: ""} · ${if (times.isEmpty()) "" else formatUtc(times[t])} · f${hour.toString().padStart(2, '0')}")
    }
}
