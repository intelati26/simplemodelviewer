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
import simplemodelview.outlookChoiceFor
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
    val choice = type?.let { outlookChoiceFor(it, valid ?: now, now) }
    val loaded = choice?.let { state.loaded[it.id] }
    Column(Modifier.fillMaxWidth()) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp) { TextButton(onClick = onClick, modifier = Modifier.height(32.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
            val validText = loaded?.data?.valid?.let { v -> "valid ${formatClock(v, now)}" + (loaded?.data?.expires?.let { e -> " to ${formatClock(e, now)}" } ?: "") }
            val source = if (type == simplemodelview.OutlookType.CpcTemp || type == simplemodelview.OutlookType.CpcPrecip) "CPC" else "SPC"
            val head = if (layers != null) "$layers \u00B7 $source " else "$source outlook: "
            Text(
                when {
                    type == null -> head + "off"
                    choice == null -> head + "${type.label} \u00B7 none covers this time"
                    else -> head + choice.label +
                        (validText?.takeIf { layers == null }?.let { " \u00B7 $it" } ?: "") +
                        if (choice.id in state.reading) " \u00B7 reading\u2026" else ""
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        } }
        val shapes = loaded?.data?.shapes.orEmpty().filter { !it.hatched }.distinctBy { it.title }
        val keyValid = if (layers != null && choice != null) loaded?.data?.valid?.let { v -> "Valid ${formatClock(v, now)}" + (loaded.data.expires?.let { e -> " to ${formatClock(e, now)}" } ?: "") } else null
        if (shapes.isNotEmpty() || keyValid != null) {
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(
                Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                keyValid?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                for (shape in shapes) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(Color(0xFF000000.toInt() or shape.color)))
                    Text(" " + shape.title, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        val note = choice?.let { state.notes[it.id] } ?: if (loaded != null && loaded.data.shapes.isEmpty()) "No risk areas in this outlook" else null
        note?.let { Text(it, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** The kinds of outlook map to choose from; the day comes from the time of the frame shown. */
@Composable
internal fun OutlookDialog(current: OutlookType?, onPick: (OutlookType?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("SPC outlook") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { OutlookChoices(current, onPick) } },
    )
}

/** The outlook kinds as a list to pick from (the selected one bold), with a note on what they are: the body of [OutlookDialog] and of the map layers dialog. */
@Composable
internal fun OutlookChoices(current: OutlookType?, onPick: (OutlookType?) -> Unit) {
    @Composable fun row(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
        Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
            Text(title, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, fontSize = 16.sp)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider()
    }
    row("No outlook", null, current == null) { onPick(null) }
    row("Categorical risk", "Days 1-3; later days show the chance of severe weather", current == OutlookType.Categorical) { onPick(OutlookType.Categorical) }
    row("Tornado chance", "Days 1-2; later days show the chance of severe weather", current == OutlookType.Tornado) { onPick(OutlookType.Tornado) }
    row("Damaging wind chance", "Days 1-2; later days show the chance of severe weather", current == OutlookType.Wind) { onPick(OutlookType.Wind) }
    row("Hail chance", "Days 1-2; later days show the chance of severe weather", current == OutlookType.Hail) { onPick(OutlookType.Hail) }
    row("Excessive rain (WPC)", "Flash-flood risk, Days 1-5: Marginal, Slight, Moderate, High", current == OutlookType.Rainfall) { onPick(OutlookType.Rainfall) }
    row("Winter storm severity (WPC)", "Snow, ice and blowing snow impact, Days 1-3: winter weather area, minor, moderate, major, extreme", current == OutlookType.WinterStorm) { onPick(OutlookType.WinterStorm) }
    row("GEFS ML probability (SPC)", "Experimental machine-learning chance of severe weather from GEFS, Days 4-8: shaded from 1%, darker toward the highest chances", current == OutlookType.MlSevere) { onPick(OutlookType.MlSevere) }
    row("GEFS thunder probability (SPC)", "Chance of a thunderstorm in 24 hours from GEFS, Days 2-8: shaded from 10%, darker toward the highest chances", current == OutlookType.MlThunder) { onPick(OutlookType.MlThunder) }
    row("Temperature outlook (CPC)", "Chance of above or below normal temperature, 6-10 day and 8-14 day (frames 6 to 14 days out): shaded by how strongly the odds lean", current == OutlookType.CpcTemp) { onPick(OutlookType.CpcTemp) }
    row("Precipitation outlook (CPC)", "Chance of above or below normal precipitation, 6-10 day and 8-14 day (frames 6 to 14 days out): shaded by how strongly the odds lean", current == OutlookType.CpcPrecip) { onPick(OutlookType.CpcPrecip) }
    Text(
        "The Storm Prediction Center's outlook areas for the day the frame on screen falls in (Day 1 is the convective day, 12Z to 12Z, that contains now, up to " +
            "Day 8; the Climate Prediction Center's 6-10 and 8-14 day outlooks cover frames 6 to 14 days out). In a loop the areas change as the frames move from day to day. Drawn on every page, in exports too. Unofficial copy: use spc.noaa.gov for the real outlooks.",
        Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
