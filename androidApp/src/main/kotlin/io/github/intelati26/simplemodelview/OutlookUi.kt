package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import simplemodelview.OutlookType
import simplemodelview.formatClock

/**
 * "SPC outlook: off", or the kind chosen with the day it is for the frame on screen ([valid]: Day 2 for a frame two days out), the times that outlook is valid
 * for, the areas it has (a color key) and a note when it could not be read. The polygons change as a loop plays, because each frame has its own day. The same
 * kind is drawn on every page; tapping the map adds what the outlook says at that point to the read-out.
 */
@Composable
internal fun OutlookRow(state: OutlookState, valid: Long?, onClick: () -> Unit,
    /** The map layers' summary the row starts with ("Map layers: contours"): one row for both, as both open the same dialog; the valid times go to the key line. */
    layers: String? = null,
) {
    val now = System.currentTimeMillis() / 1000
    val type = state.type
    val choice = type?.let { AppContainer.outlook.choiceFor(valid) }      // the one the map draws: for a time gone by that is the archive's
    val loaded = choice?.let { state.loaded[it.id] }
    Column(Modifier.fillMaxWidth()) {
        val shapes = loaded?.data?.shapes.orEmpty().filter { !it.hatched }.distinctBy { it.title }
        val source = if (type == simplemodelview.OutlookType.CpcTemp || type == simplemodelview.OutlookType.CpcPrecip) "CPC" else "SPC"
        val head = (if (layers != null) "$layers \u00B7 " else "") + source + " " + when {
            type == null -> "off"
            choice == null -> "${type.label} \u00B7 none covers this time"
            source == "CPC" -> choice.label
            else -> "D${choice.day}" + (if (type == simplemodelview.OutlookType.Categorical) "" else " " + type.label.lowercase()) + if (choice.id in state.reading) " \u2026" else ""
        }
        // one line: what is on, then the color key in the outlook's short names; the hours it is valid for are in the panel
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp) {
                TextButton(onClick = onClick, modifier = Modifier.height(ButtonSize.height).align(Alignment.CenterVertically), contentPadding = PaddingValues(start = 12.dp)) { Text(head, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            for (shape in shapes) Row(Modifier.height(ButtonSize.height).align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(Color(0xFF000000.toInt() or shape.color)))
                Text(" " + simplemodelview.outlookShortTitle(shape.title), style = MaterialTheme.typography.labelSmall)
            }
        }
        val note = choice?.let { state.notes[it.id] } ?: if (loaded != null && loaded.data.shapes.isEmpty()) "No risk areas in this outlook" else null
        note?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** "Day 1 categorical risk · valid 8:00 AM to Thu 7:00 AM" for the outlook that covers [valid]; null when none is shown or read. */
internal fun outlookHours(state: OutlookState, valid: Long?): String? {
    val now = System.currentTimeMillis() / 1000
    val choice = state.type?.let { AppContainer.outlook.choiceFor(valid) } ?: return null
    val data = state.loaded[choice.id]?.data ?: return null
    val from = data.valid ?: return null
    return "${choice.label} \u00B7 valid ${LocalTimes.clock(from, now)}" + (data.expires?.let { " to ${LocalTimes.clock(it, now)}" } ?: "")
}

/** The outlook kinds as short chips by group, with one line about the one picked; the day comes from the time of the frame shown. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun OutlookChoices(current: OutlookType?, onPick: (OutlookType?) -> Unit) {
    val groups = listOf(
        "Severe" to listOf(OutlookType.Categorical to "Categorical", OutlookType.Tornado to "Tornado", OutlookType.Wind to "Wind", OutlookType.Hail to "Hail"),
        "Rain and winter" to listOf(OutlookType.Rainfall to "Excessive rain", OutlookType.WinterStorm to "Winter storm"),
        "GEFS guidance" to listOf(OutlookType.MlSevere to "Severe", OutlookType.MlThunder to "Thunder"),
        "6-14 days" to listOf(OutlookType.CpcTemp to "Temperature", OutlookType.CpcPrecip to "Precipitation"),
    )
    androidx.compose.material3.FilterChip(current == null, { onPick(null) }, label = { Text("Off") })
    for ((group, kinds) in groups) {
        Text(group, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((type, label) in kinds) androidx.compose.material3.FilterChip(current == type, { onPick(type) }, label = { Text(label) })
        }
    }
    val detail = when (current) {
        OutlookType.Categorical -> "SPC risk, Days 1-3; later days show the severe chance."
        OutlookType.Tornado, OutlookType.Wind, OutlookType.Hail -> "SPC, Days 1-2; later days show the severe chance."
        OutlookType.Rainfall -> "WPC flash-flood risk, Days 1-5."
        OutlookType.WinterStorm -> "WPC winter impact, Days 1-3."
        OutlookType.MlSevere -> "Experimental machine-learning severe chance, Days 4-8."
        OutlookType.MlThunder -> "Chance of a thunderstorm, Days 2-8."
        OutlookType.CpcTemp, OutlookType.CpcPrecip -> "CPC odds of above or below normal."
        else -> null
    }
    detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    Text("Unofficial copy: use spc.noaa.gov.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * "LightningCast: off", or on with the scan shown and a color key of its contours: the chance of lightning in the next hour from GOES-East (NOAA and CIMSS),
 * lines at 10, 30, 50, 70 and 90 percent. Tapping switches it on or off; it is drawn on every page.
 */
@Composable
internal fun LightningCastRow(state: LightningState, onToggle: () -> Unit) {
    val frame = simplemodelview.lightningFrameFor(state.frames, null)
    Column(Modifier.fillMaxWidth()) {
        TextButton(onClick = onToggle, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(
                if (!state.enabled) "LightningCast: off" else
                    "LightningCast: lightning chance, next 60 min" + (frame?.let { " · scan ${formatClock(it.start)}" } ?: "") + if (state.busy) " · reading…" else "",
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        val levels = frame?.contours.orEmpty().distinctBy { it.percent }.sortedBy { it.percent }
        if (state.enabled && levels.isNotEmpty()) {
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (c in levels) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 14.dp, height = 3.dp).background(Color(0xFF000000.toInt() or c.color)))
                    Text(" ${c.percent}%", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (state.enabled) state.note?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** Asks for the LightningCast placefile's link (see [PlacefileLinkDialog]). */
@Composable
internal fun LightningLinkDialog(current: String?, onSave: (String) -> Boolean, onDismiss: () -> Unit) = PlacefileLinkDialog(
    "LightningCast", "The chance of lightning in the next hour, from NOAA and CIMSS (GOES-East).", simplemodelview.LightningCast.INFO_PAGE, current, onSave, onDismiss,
)

/** Asks for the ProbSevere placefile's link (see [PlacefileLinkDialog]). */
@Composable
internal fun ProbSevereLinkDialog(current: String?, onSave: (String) -> Boolean, onDismiss: () -> Unit) = PlacefileLinkDialog(
    "ProbSevere", "Storm outlines with their chances of severe weather, from NOAA and CIMSS (built on MRMS).", simplemodelview.ProbSevere.INFO_PAGE, current, onSave, onDismiss,
)

/**
 * Asks for a placefile's link. The app does not carry it: it is published on the provider's page, public for GRLevelX users, and the user copies it from
 * there and pastes it here ([onSave] gets the text and says whether it was kept).
 */
@Composable
internal fun PlacefileLinkDialog(title: String, what: String, page: String, current: String?, onSave: (String) -> Boolean, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current.orEmpty()) }
    var bad by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    "$what The placefile's link is published on CIMSS's page, where it is public for GRLevelX users: open the page, copy the link and paste it here.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { uri.openUri(page) }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Open the page") }
                OutlinedTextField(
                    text, { text = it; bad = false }, singleLine = true, label = { Text("Placefile link") }, isError = bad,
                    supportingText = { if (bad) Text("That is not an https link") },
                )
                Text("Unofficial copy of the data: not for safety decisions.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { if (onSave(text)) onDismiss() else bad = true }, enabled = text.isNotBlank()) { Text("Save and show") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
