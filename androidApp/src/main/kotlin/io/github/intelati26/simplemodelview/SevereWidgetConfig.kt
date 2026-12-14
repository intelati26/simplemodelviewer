package io.github.intelati26.simplemodelview

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import simplemodelview.Sector

/** Asked when a Jet + dew widget is added (and from its reconfigure option on Android 12+): which area it shows. The whole area is always visible. */
class SevereWidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))       // backing out leaves no widget
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val current = SevereWidgetArea.of(id)
        val startMode = SevereWidgetSource.mode(id)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.statusBarsPadding().padding(20.dp).verticalScroll(rememberScrollState())) {
                        var mode by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(startMode) }
                        Text("Jet + dew: which model?", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        for ((which, label) in listOf("refs" to "REFS: now, +12 h, +24 h", "gfs" to "GFS: now, +12, +18, +24, +36 h", "mixed" to "Mixed: REFS up to +48 h, then GFS (the slides below)")) Row(Modifier.fillMaxWidth().clickable { mode = which; SevereWidgetSource.set(id, which) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (mode == which) "\u25CF" else "\u25CB", Modifier.padding(end = 12.dp), fontSize = 18.sp)
                            Text(label, fontSize = 16.sp, fontWeight = if (mode == which) FontWeight.Bold else FontWeight.Normal)
                        }
                        var slides by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(SevereWidgetPlan.slides(id)) }
                        var step by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(SevereWidgetPlan.step(id)) }
                        Text("Slides and spacing", Modifier.padding(top = 16.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("How many pictures the widget keeps (the ‹ › arrows step through them both ways; a tap on the picture goes on) and how far apart they are, from now: 10 slides 12 h apart reach +108 h (the REFS reaches about +60 h). Default: the usual set (REFS now, +12, +24 h; GFS now, +12, +18, +24, +36 h).", Modifier.padding(top = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium)
                        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.FilterChip(selected = slides == 0, onClick = { slides = 0; SevereWidgetPlan.set(id, slides, step) }, label = { Text("Default slides") })
                            for (n in SevereWidgetPlan.SLIDES) androidx.compose.material3.FilterChip(selected = slides == n, onClick = { slides = n; SevereWidgetPlan.set(id, slides, step) }, label = { Text("$n slides") })
                        }
                        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                        androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.FilterChip(selected = step == 0, onClick = { step = 0; SevereWidgetPlan.set(id, slides, step) }, label = { Text("Default spacing") })
                            for (h in SevereWidgetPlan.STEPS) androidx.compose.material3.FilterChip(selected = step == h, onClick = { step = h; SevereWidgetPlan.set(id, slides, step) }, label = { Text("+$h h apart") })
                        }
                        var lines500 by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(SevereWidgetPlan.streamlines(id)) }
                        Text("500 mb wind", Modifier.padding(top = 16.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("Barbs, or streamlines along the 500 mb jet. The 850 and 700 mb barbs are drawn either way. This widget only; the map keeps its own setting.", Modifier.padding(top = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.FilterChip(selected = !lines500, onClick = { lines500 = false; SevereWidgetPlan.setStreamlines(id, false) }, label = { Text("Barbs") })
                            androidx.compose.material3.FilterChip(selected = lines500, onClick = { lines500 = true; SevereWidgetPlan.setStreamlines(id, true) }, label = { Text("Streamlines") })
                        }
                        Text("Jet + dew: which area?", Modifier.padding(top = 16.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("The whole area is always shown. The widget keeps this area until you reconfigure it.", Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
                        for (sector in Sector.all) {
                            Row(Modifier.fillMaxWidth().clickable { choose(id, sector) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (sector == current) "\u25CF" else "\u25CB", Modifier.padding(end = 12.dp), fontSize = 18.sp)
                                Text(sector.name, fontSize = 16.sp, fontWeight = if (sector == current) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun choose(id: Int, sector: Sector) {
        SevereWidgetArea.set(id, sector)
        SevereWidgetArea.refresh(applicationContext, id)
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        finish()
    }
}
