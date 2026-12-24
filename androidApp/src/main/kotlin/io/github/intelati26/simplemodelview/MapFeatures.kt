package io.github.intelati26.simplemodelview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * What a model page's map can show besides its field. Each page declares the ones its data supports ([MapFeature.Barbs] needs wind directions, [MapFeature.Globe] a
 * globe renderer), and the shared "Map layers" control offers exactly those, in the same place on every page. The choices themselves are shared: turning on the
 * outlook or the highways on one page turns them on for all of them.
 */
enum class MapFeature(val label: String) {
    Contours("Contours"),
    Highways("Highways"),
    Outlook("SPC outlook"),
    Barbs("Wind barbs"),
    Globe("Globe"),
}

/** The features of each model page (MRMS offers its highways and outlook in its own overlay list, with its radar overlays). */
object PageMapFeatures {
    val REFS = setOf(MapFeature.Contours, MapFeature.Highways, MapFeature.Outlook, MapFeature.Barbs, MapFeature.Globe)
    val GFS = REFS
    val NBM = REFS
    val HOURLY = REFS
}

/**
 * The map layers row of a page's footer: what is on ("Map layers: contours, highways"), then the outlook's own row (kind, day, valid times, color key) when the page
 * has the outlook. Either opens [MapLayersDialog].
 */
@Composable
internal fun MapLayersRow(
    features: Set<MapFeature>, valid: Long?, contours: Boolean,
    /** What the page knows of the file and run on show, at the foot of the panel. */
    info: (@Composable () -> Unit)? = null,
    onContours: (Boolean) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val extras by AppContainer.extras.state.collectAsStateWithLifecycle()
    val outlook by AppContainer.outlook.state.collectAsStateWithLifecycle()
    val on = listOfNotNull(
        "contours".takeIf { MapFeature.Contours in features && contours },
        "highways".takeIf { MapFeature.Highways in features && extras.roads },
    )
    Column(Modifier.fillMaxWidth()) {
        val summary = "Map layers: " + on.ifEmpty { listOf("none") }.joinToString(", ")
        // (beside the outlook's key only the panel's name fits: what is on is in the panel)
        // one row for the layers and the outlook (both open the same dialog); a text row, not a 48 dp touch target, as the MRMS footer's
        if (MapFeature.Outlook in features) OutlookRow(outlook, valid, onClick = { open = true }, layers = "Layers")
        else androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp) { TextButton(onClick = { open = true }, modifier = Modifier.height(ButtonSize.height), contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } }
    }
    if (open) MapLayersDialog(features, contours, onContours, onDismiss = { open = false }, info = info, valid = valid)
}

/** The clock (epoch seconds), read again every ten seconds. */
@Composable
internal fun nowEvery10Seconds(): Long {
    var now by remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis() / 1000) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis() / 1000; kotlinx.coroutines.delay(10_000) } }
    return now
}

/**
 * The file and run on show, the same on every map page, under "File info" in its layers: the clock, the run, when the file came and its delay after [since] (the run's
 * time; the scan's on the radar), then [before], the [next] run to come and [more]. A tap switches between UTC and local time.
 */
@Composable
internal fun FileInfo(
    run: String?, uploaded: Long?, since: Long?, next: simplemodelview.NextRun? = null,
    modifier: Modifier = Modifier, before: List<String> = emptyList(), more: List<String> = emptyList(),
) {
    val now = nowEvery10Seconds()
    val lines = simplemodelview.fileInfoLines(now, run, uploaded, since) { LocalTimes.clock(it, now) } + before + listOfNotNull(next?.text(now) { LocalTimes.clock(it, now) }) + more
    Column(modifier.fillMaxWidth().tapLocalTimes()) { for (line in lines) Text(line, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall) }
}

/** The page's map layers: switches for the lines it can draw, and the outlook kinds when it has the outlook. Every choice applies to every page. */
@Composable
internal fun MapLayersDialog(features: Set<MapFeature>, contours: Boolean, onContours: (Boolean) -> Unit, onDismiss: () -> Unit, info: (@Composable () -> Unit)? = null, valid: Long? = null) {
    val extras by AppContainer.extras.state.collectAsStateWithLifecycle()
    val outlook by AppContainer.outlook.state.collectAsStateWithLifecycle()
    SidePanel("Map layers", onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            @Composable fun switch(label: String, on: Boolean, set: (Boolean) -> Unit) {
                Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    Switch(on, set)
                }
            }
            if (MapFeature.Contours in features) switch("Contours", contours, onContours)
            if (MapFeature.Highways in features) switch("Highways", extras.roads) { AppContainer.extras.setRoads(it) }
            if (MapFeature.Outlook in features) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("SPC / WPC outlook", style = MaterialTheme.typography.titleSmall)
                OutlookChoices(outlook.type) { AppContainer.outlook.setType(it) }
                outlookHours(outlook, valid)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            if (info != null) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("File info", style = MaterialTheme.typography.titleSmall)
                info()
            }
        }
    }
}
