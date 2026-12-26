package io.github.intelati26.simplemodelview

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import simplemodelview.Place
import java.util.concurrent.TimeUnit
import androidx.core.content.edit

/**
 * Home-screen widget of the combined forecast graph (rain, cloud, wind and gusts, temperature and its change from a day earlier) for one saved place and one length, chosen for
 * each widget when it is added or reconfigured. Refreshes about every 3 hours (not from 11 pm to 6 am) and when added; a tap opens the Today page.
 */
class MeteogramWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val fresh = WidgetUpdater.restore(context, manager, ids, page = "today", clearBackground = true)
        if (fresh.isNotEmpty()) WidgetUpdater.show(context, manager, fresh.toIntArray(), null, "Loading forecast graph…", page = "today", clearBackground = true)
        if (fresh.isNotEmpty() || WidgetUpdater.due("meteogram_widget_time")) enqueueNow(context)
        onEnabled(context)       // (the schedule is kept up to date: the red bar for now moves every half hour)
    }

    /** The widget was resized: the graph is drawn again for its new shape (the picture is made to the widget's width and height, so a stretched one would blur). */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle?) { enqueueNow(context) }

    override fun onDeleted(context: Context, ids: IntArray) {
        AppContainer.prefs.edit { for (id in ids) { remove(MeteogramWidgetChoice.placeKey(id)); remove(MeteogramWidgetChoice.hoursKey(id)); remove(MeteogramWidgetChoice.styleKey(id)); remove(MeteogramWidgetChoice.opacityKey(id)); WidgetUpdater.forget(context, id) } }
    }

    override fun onEnabled(context: Context) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()   // (no battery condition: a widget that waits for a full battery was hours behind)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("meteogram_widget", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<MeteogramWidgetWorker>(30, TimeUnit.MINUTES).setConstraints(constraints).addTag(WidgetUpdater.SCHEDULED).build())
    }

    override fun onDisabled(context: Context) { WorkManager.getInstance(context).cancelUniqueWork("meteogram_widget") }

    companion object {
        fun enqueueNow(context: Context) {
            val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<MeteogramWidgetWorker>().setConstraints(connected).build())
        }
    }
}

/** The backgrounds a forecast-graph widget can have: its color, and the ink the graph is drawn in over it. */
enum class MeteogramBackground(val label: String, val color: Int, val ink: Int) {
    Dark("Dark", 0xFF202428.toInt(), 0xFFE8E8E8.toInt()), Black("Black", 0xFF000000.toInt(), 0xFFE8E8E8.toInt()), Light("Light", 0xFFF4F4F6.toInt(), 0xFF202124.toInt()),
    /** The colors of the first screenshot: an amber sky panel over a charcoal one (the panels are solid; the opacity is of the strip of day names). */
    Classic("Classic", 0xFF1A1C1E.toInt(), 0xFFE8E8E8.toInt()),
    /** The color picked in Settings (the dark one until one is picked); the ink follows how light it is. */
    Custom("Custom", 0xFF202428.toInt(), 0xFFE8E8E8.toInt());

    fun background(): Int = if (this == Custom) MeteogramLook.background ?: color else color
    fun inkColor(): Int = if (this == Custom) MeteogramLook.background?.let { MeteogramLook.inkOn(it).toArgb() } ?: ink else ink
}

/** The place (a saved place's name; the first saved place when none is chosen) and length each forecast-graph widget shows. */
object MeteogramWidgetChoice {
    fun placeKey(id: Int) = "meteogram_place_$id"
    fun hoursKey(id: Int) = "meteogram_hours_$id"
    fun place(id: Int): Place? { val list = AppContainer.places.places.value; return list.firstOrNull { it.name == AppContainer.prefs.getString(placeKey(id), null) } ?: list.firstOrNull() }
    fun hours(id: Int): Int = AppContainer.prefs.getInt(hoursKey(id), 72)
    fun styleKey(id: Int) = "meteogram_style_$id"
    fun opacityKey(id: Int) = "meteogram_opacity_$id"
    fun style(id: Int): MeteogramBackground = MeteogramBackground.entries.firstOrNull { it.name == AppContainer.prefs.getString(styleKey(id), null) } ?: MeteogramBackground.Dark
    /** How opaque the background is, 0 (see through) to 100 (solid); the graph's lines and text stay solid. */
    fun opacity(id: Int): Int = AppContainer.prefs.getInt(opacityKey(id), 100).coerceIn(0, 100)
    fun set(id: Int, place: Place, hours: Int, style: MeteogramBackground, opacity: Int) {
        AppContainer.prefs.edit { putString(placeKey(id), place.name).putInt(hoursKey(id), hours).putString(styleKey(id), style.name).putInt(opacityKey(id), opacity) }
    }

    fun refresh(context: Context, id: Int) {
        WidgetUpdater.forget(context, id)
        WidgetUpdater.show(context, AppWidgetManager.getInstance(context), intArrayOf(id), null, "Loading forecast graph…", page = "today", clearBackground = true)
        MeteogramWidgetProvider.enqueueNow(context)
    }
}

class MeteogramWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manager = AppWidgetManager.getInstance(applicationContext)
        val ids = WidgetUpdater.ids(applicationContext, MeteogramWidgetProvider::class.java)
        if (ids.isEmpty()) return Result.success()
        if (WidgetUpdater.resting(this, ids.all { WidgetUpdater.hasPicture(applicationContext, it) })) return Result.success()
        return try {
            val now = System.currentTimeMillis() / 1000
            val reader = MeteogramReader(AppContainer.nbmText, PointForecastReader(AppContainer.nbmText, AppContainer.nws), AppContainer.nws)
            val read = HashMap<String, MeteogramData?>()            // a place two widgets share is read once
            var failed: String? = null
            for (id in ids) {
                val place = MeteogramWidgetChoice.place(id)
                if (place == null) { WidgetUpdater.show(applicationContext, manager, intArrayOf(id), null, "Save a place in the app first.", page = "today", clearBackground = true); continue }
                val data = read.getOrPut(place.name) { try { reader.read(place, now) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failed = e.message ?: e.javaClass.simpleName; null } }
                if (data == null) {
                    if (!WidgetUpdater.hasPicture(applicationContext, id)) WidgetUpdater.show(applicationContext, manager, intArrayOf(id), null, "Could not load the forecast graph${failed?.let { ": $it" } ?: " for ${place.name}"}", page = "today", clearBackground = true)
                    continue
                }
                val aspect = SynopticWidgetRefresh.aspectOf(manager, intArrayOf(id)) ?: 2f
                // the graph begins at the place's local midnight whatever the observations have: the day stays where it is and the red bar for now moves across it
                val midnight = java.time.Instant.ofEpochSecond(now).atZone(data.zone).toLocalDate().atStartOfDay(data.zone).toEpochSecond()
                val shown = if (data.meteogram.start > midnight) MeteogramData(data.meteogram.withStart(midnight), data.zone, data.source, data.station) else data
                // a tap opens the Today page on this place, with the same length of graph
                WidgetUpdater.setTarget(id, simplemodelview.StateConfig(simplemodelview.AppPage.TODAY, place = place.name, hours = MeteogramWidgetChoice.hours(id)))
                val picture = meteogramBitmap(shown, MeteogramWidgetChoice.hours(id), place.name, aspect, MeteogramWidgetChoice.style(id), MeteogramWidgetChoice.opacity(id), MeteogramLook.palette)
                WidgetUpdater.show(applicationContext, manager, intArrayOf(id), picture, null, page = "today", clearBackground = true)
            }
            WidgetUpdater.stamp("meteogram_widget_time")
            if (failed != null) WidgetUpdater.failed(this) else Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ids.filter { !WidgetUpdater.hasPicture(applicationContext, it) }.takeIf { it.isNotEmpty() }?.let { WidgetUpdater.show(applicationContext, manager, it.toIntArray(), null, "Could not load the forecast graph: ${e.message ?: e.javaClass.simpleName}", page = "today", clearBackground = true) }
            WidgetUpdater.failed(this)
        }
    }

    /** The graph on a dark picture of the widget's shape: 1000 pixels wide, drawn at a fixed density so the text is the same size on every phone. */
    private fun meteogramBitmap(data: MeteogramData, hours: Int, title: String, aspect: Float, style: MeteogramBackground, opacity: Int, colors: MeteogramColors): Bitmap {
        val w = 1000; val h = (w / aspect).toInt().coerceIn(120, 900)
        val density = Density(3.2f, 1f)
        val image = ImageBitmap(w, h)
        val measurer = TextMeasurer(createFontFamilyResolver(applicationContext), density, LayoutDirection.Ltr)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(w.toFloat(), h.toFloat())) {
            drawRect(Color(style.background()).copy(alpha = opacity / 100f))
            drawMeteogram(data, hours, measurer, Color(style.inkColor()), null, title = "$title · ${METEOGRAM_LENGTHS.firstOrNull { it.first == hours }?.second ?: "${hours} h"}", legend = false, classic = style == MeteogramBackground.Classic, palette = colors, marksOnLine = true)
        }
        return image.asAndroidBitmap()
    }
}

/** Shown when a forecast-graph widget is added or reconfigured: which saved place, and how long a stretch. */
class MeteogramWidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val places = AppContainer.places.places.value
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                var place by androidx.compose.runtime.remember { mutableStateOf(MeteogramWidgetChoice.place(id)) }
                var hours by androidx.compose.runtime.remember { mutableIntStateOf(MeteogramWidgetChoice.hours(id)) }
                var style by androidx.compose.runtime.remember { mutableStateOf(MeteogramWidgetChoice.style(id)) }
                var opacity by androidx.compose.runtime.remember { mutableFloatStateOf(MeteogramWidgetChoice.opacity(id).toFloat()) }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.statusBarsPadding().padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Forecast graph", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (places.isEmpty()) Text("There is no saved place yet: save one in the app (Today or Extended), then add the widget again.")
                        else {
                            Text("Place", fontWeight = FontWeight.SemiBold)
                            for (p in places) Row(Modifier.fillMaxWidth().clickable { place = p }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (p == place) "●" else "○", Modifier.padding(end = 12.dp), fontSize = 18.sp)
                                Text(p.name, fontSize = 16.sp, fontWeight = if (p == place) FontWeight.Bold else FontWeight.Normal)
                            }
                            Text("Length", Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for ((h, name) in METEOGRAM_LENGTHS) FilterChip(selected = hours == h, onClick = { hours = h }, label = { Text(name, fontSize = 12.sp) }) }
                            Text("Background", Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold)
                            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (b in MeteogramBackground.entries) FilterChip(selected = style == b, onClick = { style = b }, label = { Text(b.label, fontSize = 12.sp) }) }
                            if (style == MeteogramBackground.Custom) Text("Custom is the color picked in the app: Settings, Forecast graph colors.", fontSize = 12.sp)
                            if (style == MeteogramBackground.Classic) Text("(The Classic background has its own colors.)", fontSize = 12.sp)
                            Text("Opacity ${opacity.toInt()}%" + if (opacity < 5f) " (see-through: the graph is drawn straight on the wallpaper)" else "", fontSize = 13.sp)
                            androidx.compose.material3.Slider(value = opacity, onValueChange = { opacity = (it / 5f).toInt() * 5f }, valueRange = 0f..100f)
                            Box(Modifier.fillMaxWidth().height(36.dp).background(Color(style.background()).copy(alpha = opacity / 100f)).border(1.dp, MaterialTheme.colorScheme.outline), contentAlignment = Alignment.Center) { Text("Preview", color = Color(style.ink), fontSize = 12.sp) }
                            androidx.compose.material3.Button(onClick = {
                                place?.let { MeteogramWidgetChoice.set(id, it, hours, style, opacity.toInt()); MeteogramWidgetChoice.refresh(applicationContext, id) }
                                setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)); finish()
                            }, Modifier.padding(top = 12.dp)) { Text("Add") }
                        }
                    }
                }
            }
        }
    }
}
