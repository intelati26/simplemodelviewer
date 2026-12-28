package io.github.intelati26.simplemodelview

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import simplemodelview.Contours
import simplemodelview.HourlyCatalog
import simplemodelview.HourlyModel
import simplemodelview.HourlyRepository
import simplemodelview.HourlyRun
import simplemodelview.FrameTarget
import simplemodelview.MrmsCatalog
import simplemodelview.Product
import simplemodelview.Sector
import simplemodelview.Style
import simplemodelview.Underlay
import simplemodelview.Units
import simplemodelview.View
import simplemodelview.formatClock
import simplemodelview.mrmsHasHalo
import simplemodelview.mrmsStep
import simplemodelview.styleIn
import java.util.concurrent.TimeUnit
import androidx.core.graphics.scale
import androidx.core.content.edit

/**
 * Home-screen widget: the newest MRMS composite reflectivity over the sector the MRMS page showed last, on the surface temperature (RTMA, translucent) with the
 * 500 mb height (REFS mean) as lines, and a line of valid times and the temperature range. Refreshes about every half hour and when added; a tap opens the MRMS page.
 */
class SynopticWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // the system calls this again for reasons that are not the user's (see WidgetUpdater.due): a picture that is there stays, and a render is not started every time
        val missing = WidgetUpdater.restore(context, manager, ids, "mrms")
        if (missing.isNotEmpty()) WidgetUpdater.show(context, manager, missing.toIntArray(), null, "Loading radar + 500 mb…", "mrms")
        // not before there is a network (a refresh asked for at the moment the widget is added, or after a restart, often has none yet)
        val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        if (missing.isNotEmpty() || WidgetUpdater.due("synoptic_widget_time")) WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<SynopticWidgetWorker>().setConstraints(connected).build())
    }

    override fun onEnabled(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()   // (no battery condition: a widget that waits for a full battery was hours behind)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "synoptic_widget", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<SynopticWidgetWorker>(30, TimeUnit.MINUTES).setConstraints(constraints).addTag(WidgetUpdater.SCHEDULED).build(),
        )
    }

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork("synoptic_widget")
    }
}

class SynopticWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ids = WidgetUpdater.ids(applicationContext, SynopticWidgetProvider::class.java)
        if (WidgetUpdater.resting(this, ids.all { WidgetUpdater.hasPicture(applicationContext, it) })) return Result.success()
        return if (SynopticWidgetRefresh.refresh(applicationContext)) Result.success() else WidgetUpdater.failed(this)
    }
}

/**
 * Draws the widget's picture and puts it on the widgets. Run by the refresh job in the background and by the app itself whenever it is opened: a phone may keep a background
 * job off the network (Data Saver, a battery setting set to Restricted, a VPN that is not up yet), while the app in front is always allowed.
 */
object SynopticWidgetRefresh {
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Refreshes the picture when the widget is on a home screen and the last good one is older than [maxAgeSeconds]. True when there is nothing to do or it worked. */
    suspend fun refresh(context: Context, maxAgeSeconds: Long = 0): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        val ids = WidgetUpdater.ids(context, SynopticWidgetProvider::class.java)
        if (ids.isEmpty()) return true
        val prefs = AppContainer.prefs
        val now = System.currentTimeMillis() / 1000
        if (maxAgeSeconds > 0 && now - prefs.getLong("synoptic_widget_time", 0L) < maxAgeSeconds) return true
        if (!running.compareAndSet(false, true)) return true         // one at a time
        try {
            var failure: Exception? = null
            // a connection that is not ready yet (just after boot, a radio waking up) fixes itself: try again a few times before giving up, as the app does
            for (attempt in 0..2) {
                try {
                    val picture = render(aspectOf(manager, ids), ids)
                    WidgetUpdater.show(context, manager, ids, picture, null, "mrms")
                    prefs.edit { putLong("synoptic_widget_time", System.currentTimeMillis() / 1000) }
                    return true
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e
                    if (attempt < 2) kotlinx.coroutines.delay(3000L shl attempt)      // 3 s, 6 s
                }
            }
            // a picture that is already on the widget stays (old, but better than a message); only an empty widget says what went wrong
            ids.filter { !WidgetUpdater.hasPicture(context, it) }.takeIf { it.isNotEmpty() }?.let { WidgetUpdater.show(context, manager, it.toIntArray(), null, friendly(failure), "mrms") }
            return false
        } finally { running.set(false) }
    }

    /** What went wrong: the exact error first (as the client words it: "could not list MRMS files (HTTP 0)"), and for a request that never got an answer a line on what to try. */
    private fun friendly(e: Exception?): String {
        val text = e?.message.orEmpty().ifEmpty { e?.javaClass?.simpleName ?: "unknown error" }
        val hint = if ("HTTP 0" in text || e is java.io.IOException) "\nNo answer from the server: the phone may be keeping the background job off the network. Opening the app refreshes the widget." else ""
        return "Could not load the radar: $text$hint"
    }

    private suspend fun render(aspect: Float?, ids: IntArray): Bitmap {
        val core = AppContainer.core
        val now = System.currentTimeMillis() / 1000
        val product = MrmsCatalog.byId("MergedReflectivityQCComposite_00.50") ?: MrmsCatalog.default
        val sector = Sector.all.firstOrNull { it.name == AppContainer.prefs.getString("mrms_sector", null) } ?: Sector.all[0]
        val file = AppContainer.mrms.listFiles(product, now).lastOrNull() ?: error("no recent ${product.title} scans")
        val step = mrmsStep(product.cellDegrees, sector.west, sector.east, 1200)
        val margin = 0.05
        val frame = AppContainer.mrms.loadFrame(product, file, sector.west - margin, sector.south - margin, sector.east + margin, sector.north + margin, step, FrameTarget.Planned)
        val grid = frame.window.grid
        val picture = Product(product.directory, product.displayTitle, product.group, product.styleIn(Units()), hasMembers = false, timeDimension = null, grid = grid)
        val view = View(sector.name, 0, 0, grid.columns, grid.rows, 1, 1, grid)
        val whole = RectF(0f, 0f, view.pixelWidth.toFloat(), view.pixelHeight.toFloat())

        // the surface temperature (RTMA at or before the scan; NBM when there is none) on the picture's grid, translucent under the radar
        var fill: Overlay? = null
        var range = ""
        var surface = ""
        val pick = try { AppContainer.surface.pick(file.validTime, now) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        val temp = pick?.let { p -> try { AppContainer.surface.temperature(p).let { f -> core.reproject(f.values, f.grid, grid) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } }
        if (pick != null && temp != null) {
            val tempStyle = (MrmsCatalog.byId(Underlay.TEMP_STYLE)?.styleIn(Units()) ?: Style()).copy(opacity = Underlay.FILL_OPACITY)
            val argb = IntArray(grid.cells)
            core.render(temp, View("under", 0, 0, grid.columns, grid.rows, 1, 1, grid), tempStyle, IntArray(10), argb)
            fill = Overlay(Bitmap.createBitmap(argb, grid.columns, grid.rows, Bitmap.Config.ARGB_8888), whole, bold = false)
            val lo = temp.filter { !it.isNaN() }.minOrNull(); val hi = temp.filter { !it.isNaN() }.maxOrNull()
            if (lo != null && hi != null) range = " · ${Math.round(lo * 9f / 5f + 32f)}–${Math.round(hi * 9f / 5f + 32f)} F"
            surface = pick.label
        }
        // the temperature lines (freezing, heavier, then 50 and 90 F, in red) from the same analysis
        var lines = emptyList<FieldLines>()
        if (pick != null && temp != null) {
            val tStyle = MrmsCatalog.byId(Underlay.TEMP_STYLE)?.styleIn(Units()) ?: Style()
            lines = lines + FieldLines(temp, grid, tStyle, Underlay.widgetTemperatureSpec(), "tlw|${pick.url}|${grid.id}", widthScale = 1.6f)
        }
        // the 500 mb height of the hour of that analysis, on the same grid
        var upper = ""
        val z = pick?.let { SynopticHeights(AppContainer.repo).at(it.valid, now) }
        if (z != null) {
            val onGrid = core.reproject(z.values, z.grid, grid)
            lines = lines + FieldLines(onGrid, grid, Style(), Contours.specFor("z500", "m")!!, "z5|${z.run}|${z.valid}|${grid.id}")
            upper = "500 mb +${z.lead} h"
        }
        // the sea level pressure (HRRR's analysis hour at the scan's hour, every 4 hPa, the 1000 and 1020 lines heavier; the station pressure of the analysis itself follows the terrain)
        if (pick != null) {
            val slp = HourlyCatalog.byId(HourlyModel.HRRR, "pmsl_gfs")
            val repo = HourlyRepository(AppContainer.http, core, AppContainer.gribStore)
            for (back in 0..1) {
                val run = HourlyRun(HourlyModel.HRRR, pick.valid / 3600 * 3600 - back * 3600L)
                val field = try { repo.loadProduct(run, 0, slp!!) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } ?: continue
                lines = lines + FieldLines(core.reproject(field.values, field.grid, grid), grid, Style(), Contours.specFor("pmsl", "hPa")!!.copy(color = 0x6A1B9A), "slp|${run.epoch}|${grid.id}")
                upper += (if (upper.isEmpty()) "" else " · ") + "SLP"
                break
            }
        }
        // (the 850 mb lines too, when the radar page has them on)
        if (pick != null && AppContainer.prefs.getBoolean("mrms_under_z850", false)) SynopticHeights(AppContainer.repo).at(pick.valid, now, 850)?.let { z8 ->
            val onGrid = core.reproject(z8.values, z8.grid, grid)
            lines = lines + FieldLines(onGrid, grid, Style(), Contours.specFor("z850", "m")!!.copy(color = 0x8D5A2B), "z8|${z8.run}|${z8.valid}|${grid.id}")
            upper += (if (upper.isEmpty()) "" else " · ") + "850 mb"
        }
        val map = MapRenderer(core, AppContainer.lines).render(picture, picture.style, frame.window.values, emptyList(), view, dark = true, contours = false, halo = mrmsHasHalo(product), underlay = fill, fieldLines = lines, gpu = true)
        // a tap opens the radar page on what this picture shows: the scan, its area, the temperature and the heights
        for (id in ids) WidgetUpdater.setTarget(id, simplemodelview.StateConfig(simplemodelview.AppPage.MRMS, sector = sector.name, valid = file.validTime))
        return caption(cropTo(map, aspect), zuluDay(file.validTime) + (if (surface.isNotEmpty()) " · ${surface.replace("RTMA ", "RTMA\u00A0")}" else "") + range + (if (upper.isNotEmpty()) " · $upper" else ""))
    }

    /** Width over height of the first widget (from its size in dp), or null when the launcher does not say. */
    internal fun aspectOf(manager: AppWidgetManager, ids: IntArray): Float? {
        val o = manager.getAppWidgetOptions(ids[0])
        val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0); val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        return if (w > 0 && h > 0) w.toFloat() / h else null
    }

    /** [map] set whole inside a picture of width over height [aspect], on the widget's own dark backdrop: the area shown is the page's, not a cut of it (a bar of backdrop where the shapes differ). */
    internal fun cropTo(map: Bitmap, aspect: Float?): Bitmap {
        if (aspect == null) return map
        val have = map.width.toFloat() / map.height
        if (kotlin.math.abs(have - aspect) < 0.01f) return map
        val w = if (have > aspect) map.width else (map.height * aspect).toInt()
        val h = if (have > aspect) (map.width / aspect).toInt() else map.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(0xFF202428.toInt())
        canvas.drawBitmap(map, (w - map.width) / 2f, (h - map.height) / 2f, null)
        return out
    }

    /** [map] scaled to at most 900 pixels wide, with [text] over its bottom edge on a translucent dark band (the picture keeps all the room). */
    /** A time as Zulu on the clock only: "22:00Z" (the map widgets start their captions with it). */
    internal fun zulu(epoch: Long): String = java.time.format.DateTimeFormatter.ofPattern("HH:mm'Z'").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochSecond(epoch))

    /** The same with its (UTC) day ahead, "Mon 22:00Z": a picture that has not been renewed since yesterday must not read as today's. */
    internal fun zuluDay(epoch: Long): String = java.time.format.DateTimeFormatter.ofPattern("EEE ", java.util.Locale.US).withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochSecond(epoch)) + zulu(epoch)

    /** The same time with the device's own clock after it: "22:00Z (Thu 12/03 5 PM CST)" (the zone the phone is in when the picture is drawn; the day and date are there since a slide can be days ahead). */
    internal fun zuluLocal(epoch: Long): String =
        zulu(epoch) + " (" + java.time.format.DateTimeFormatter.ofPattern("EEE MM/dd h a zzz", java.util.Locale.getDefault()).withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochSecond(epoch)) + ")"

    internal fun caption(map: Bitmap, text: String): Bitmap {
        val width = minOf(map.width, 900)
        val out = (if (map.width > width) map.scale(width, map.height * width / map.width) else map).copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val size = (width / 34f).coerceAtLeast(12f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = size }
        while (paint.measureText(text) > width - 12f && paint.textSize > 8f) paint.textSize -= 1f
        val band = paint.textSize * 1.5f
        canvas.drawRect(0f, out.height - band, width.toFloat(), out.height.toFloat(), Paint().apply { color = Color.argb(150, 0, 0, 0) })
        canvas.drawText(text, 6f, out.height - band + paint.textSize * 1.12f, paint)
        return out
    }
}
