package io.github.intelati26.simplemodelview

import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.FilterChip
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import simplemodelview.AlertKind
import simplemodelview.MrmsCatalog
import simplemodelview.OverlayLayer
import simplemodelview.OverlayPresets
import simplemodelview.OutlookType
import simplemodelview.Stop
import simplemodelview.Style
import simplemodelview.formatClock
import simplemodelview.lightningFrameFor
import simplemodelview.outlookChoiceFor
import simplemodelview.overlayName
import simplemodelview.overlayThresholdChoices

/** One line for the strip under the map: what is drawn over it ("Overlays: Rotation, Warnings, Day 2 tornado, LightningCast"), or "Overlays: none". */
internal fun overlaySummary(
    layers: List<OverlayLayer>, alertKinds: Set<AlertKind>, outlook: OutlookState, valid: Long?, lightning: LightningState, contours: Boolean = false,
    probSevere: ProbSevereState = ProbSevereState(), stormMotion: Boolean = false, surface: String? = null, refs: String? = null, extras: MapExtrasState = MapExtrasState(),
): String {
    val now = System.currentTimeMillis() / 1000
    val parts = buildList {
        if (layers.isNotEmpty()) add(overlayName(layers))
        if (alertKinds.isNotEmpty()) add(alertKinds.sortedBy { it.ordinal }.joinToString(", ") { it.label })
        outlook.type?.let { add(outlookChoiceFor(it, valid ?: now, now)?.label ?: it.label) }
        if (lightning.enabled) add("LightningCast")
        if (probSevere.enabled) add("ProbSevere")
        if (stormMotion) add("Storm motion")
        if (extras.reports) add("Storm reports")
        if (extras.roads) add("Roads")
        if (extras.cities) add("Cities")
        if (contours) add("Contours")
        surface?.let { add(it) }
        refs?.let { add(it) }
    }
    return if (parts.isEmpty()) "Overlays: none" else "Overlays: " + parts.joinToString(", ")
}

/**
 * Every overlay in one tree, so the page can keep the map clear: a strip under the map shows what is on ([overlaySummary]), and this popup holds the controls.
 * Four branches, each opening to its own choices, color key and notes: radar fields (any MRMS product, the lightning nest), alerts, the SPC outlook and
 * LightningCast.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverlayTreeDialog(
    layers: List<OverlayLayer>, styles: List<Style>, onRadarNone: () -> Unit, onRadarCombo: (Boolean, Boolean, Boolean) -> Unit, rotationChoice: String, hailChoice: String, onRotationChoice: (String) -> Unit, onHailChoice: (String) -> Unit, onRadarProduct: () -> Unit, onThreshold: (Int) -> Unit,
    alertKinds: Set<AlertKind>, alertsAsOf: Long?, alertNote: String?, newestOnly: Boolean, onAlertKinds: (Set<AlertKind>) -> Unit,
    outlook: OutlookState, valid: Long?, onOutlook: (OutlookType?) -> Unit,
    lightning: LightningState, onLightning: (Boolean) -> Unit, onLightningLink: () -> Unit = {},
    probSevere: ProbSevereState = ProbSevereState(), onProbSevere: (Boolean) -> Unit = {}, onProbSevereLink: () -> Unit = {},
    stormMotion: StormMotionState = StormMotionState(), onStormMotion: (Boolean) -> Unit = {}, onCheckAt: (Int) -> Unit = {},
    contours: Boolean, contoursAvailable: Boolean, onContours: (Boolean) -> Unit,
    /** The surface layers under the radar (MRMS page only; null: not offered): the temperature fill and the dewpoint lines. */
    underTemp: Boolean? = null, onUnderTemp: (Boolean) -> Unit = {}, underFill: String = simplemodelview.Underlay.DEFAULT_FILL, onUnderFill: (String) -> Unit = {}, underBarbs: String = "off", onUnderBarbs: (String) -> Unit = {}, underDew: Boolean = false, onUnderDew: (Boolean) -> Unit = {}, underTLines: Boolean = false, onUnderTLines: (Boolean) -> Unit = {}, underRh: Boolean = false, onUnderRh: (Boolean) -> Unit = {}, underHeight: Boolean = false, onUnderHeight: (Boolean) -> Unit = {}, underHeight850: Boolean = false, onUnderHeight850: (Boolean) -> Unit = {}, onSynoptic: (() -> Unit)? = null, rotationEcho: Boolean? = null, onRotationEcho: (Boolean) -> Unit = {}, rotationVil: Boolean = false, onRotationVil: (Boolean) -> Unit = {},
    /** Winter mode (MRMS page only; null: not offered). */
    winter: Boolean? = null, onWinter: (Boolean) -> Unit = {},
    /** REFS probability guidance as contours (MRMS page only: [onRefs] null where it is not offered). */
    refs: simplemodelview.RefsGuidance? = null, onRefs: ((simplemodelview.RefsGuidance?) -> Unit)? = null,
    /** METAR station plots (MRMS page only; null: not offered). */
    stations: Boolean? = null, onStations: (Boolean) -> Unit = {}, stationDensity: Int = 2, onStationDensity: (Int) -> Unit = {},
    /** Storm reports, highways and city names (MRMS page only; null: not offered). */
    extras: MapExtrasState? = null, onReports: (Boolean) -> Unit = {}, onRoads: (Boolean) -> Unit = {}, onCities: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
) {
    var open by remember { mutableStateOf(emptySet<String>()) }
    fun toggle(key: String) { open = if (key in open) open - key else open + key }
    val now = System.currentTimeMillis() / 1000
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.94f).heightIn(max = 620.dp), shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Overlays", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
                HorizontalDivider()
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    // radar fields
                    TreeNode("Radar fields", if (layers.isEmpty()) "off" else overlayName(layers), "radar" in open, { toggle("radar") }) {
                        val current = overlayName(layers)
                        val combo = OverlayPresets.comboOf(layers.map { it.product.id })
                        val rotation = combo?.rotation != null
                        val hail = combo?.hail != null
                        val lightningOn = combo?.lightning == true
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Rotation", fontWeight = FontWeight.Bold)
                                ProductChoice(combo?.rotation ?: rotationChoice, OverlayPresets.rotationChoices, onRotationChoice)
                            }
                            Switch(checked = rotation, onCheckedChange = { onRadarCombo(it, hail, lightningOn) })
                        }
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Hail", fontWeight = FontWeight.Bold)
                                ProductChoice(combo?.hail ?: hailChoice, OverlayPresets.hailChoices, onHailChoice)
                            }
                            Switch(checked = hail, onCheckedChange = { onRadarCombo(rotation, it, lightningOn) })
                        }
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Lightning (cloud-to-ground)", fontWeight = FontWeight.Bold)
                                Text("Cloud-to-ground strikes only (NLDN; in-cloud flashes are not in this data), as crosses by recency: yellow the last minute, orange 5 minutes, red 15, purple 30", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = lightningOn, onCheckedChange = { onRadarCombo(rotation, hail, it) })
                        }
                        if (layers.isNotEmpty() && combo == null) Choice("No overlay", null, false, onRadarNone)
                        Choice("Choose a product…", "Any other field: hail size, strike density, rain and more (replaces the switches above)", layers.isNotEmpty() && combo == null, onRadarProduct)
                        val style = styles.singleOrNull()
                        if (layers.size == 1 && style != null) {
                            val choices = overlayThresholdChoices(style)
                            if (choices.isNotEmpty()) {
                                var menu by remember { mutableStateOf(false) }
                                val index = layers[0].thresholdIndex.coerceIn(0, choices.size - 1)
                                Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Show values at or above", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    Box {
                                        TextButton(onClick = { menu = true }) { Text("≥ ${thresholdLabel(choices[index], style)} ▾") }
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                            choices.forEachIndexed { i, v -> DropdownMenuItem(text = { Text("≥ ${thresholdLabel(v, style)}") }, onClick = { menu = false; onThreshold(i) }) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // alerts
                    TreeNode("Alerts", if (alertKinds.isEmpty()) "off" else alertKinds.sortedBy { it.ordinal }.joinToString(", ") { it.label }, "alerts" in open, { toggle("alerts") }) {
                        val detail = mapOf(
                            AlertKind.Warning to "Tornado, severe thunderstorm, flash flood and other warnings (NWS)",
                            AlertKind.Watch to "Tornado, severe thunderstorm and flash flood watches (NWS / SPC)",
                            AlertKind.Discussion to "SPC mesoscale discussions and WPC precipitation discussions, dashed",
                        )
                        for (kind in AlertKind.entries) {
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(kind.label, fontWeight = FontWeight.Bold)
                                    Text(detail.getValue(kind), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = kind in alertKinds, onCheckedChange = { on -> onAlertKinds(if (on) alertKinds + kind else alertKinds - kind) })
                            }
                            // which warning types: one choice for the maps and the Overview's Alerts list
                            if (kind == AlertKind.Warning && kind in alertKinds) {
                                val hidden by AppContainer.hiddenWarnings.collectAsStateWithLifecycle()
                                FlowRow(Modifier.padding(top = 2.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    for ((name, types) in simplemodelview.AlertTypes.filterChips) FilterChip(
                                        selected = types.none { it in hidden }, onClick = { AppContainer.setWarningShown(types, types.any { it in hidden }) },
                                        label = { Text(name, style = MaterialTheme.typography.labelMedium) },
                                    )
                                }
                                val off = simplemodelview.AlertTypes.filterChips.filter { (_, types) -> types.any { it in hidden } }.map { it.first.lowercase() }
                                if (off.isNotEmpty()) Note("Left out on the radar and in the Overview's Alerts list: " + off.joinToString(", ") + ".")
                            }
                        }
                        if (alertKinds.isNotEmpty()) {
                            Note((alertsAsOf?.let { "As of ${formatClock(it)}. " } ?: "") + (alertNote ?: if (newestOnly) "Alerts are shown on the newest frame only." else ""), alertNote != null || newestOnly)
                        }
                        Note("Tap an outline for its text. Unofficial copy of public NWS, SPC and WPC data, can be late or incomplete: use weather.gov for warnings.")
                    }
                    // SPC outlook
                    val choice = outlook.type?.let { outlookChoiceFor(it, valid ?: now, now) }
                    TreeNode("SPC / WPC outlook", outlook.type?.let { choice?.label ?: it.label } ?: "off", "outlook" in open, { toggle("outlook") }) {
                        Choice("No outlook", null, outlook.type == null) { onOutlook(null) }
                        Choice("Categorical risk", "Days 1-3; later days show the chance of severe weather", outlook.type == OutlookType.Categorical) { onOutlook(OutlookType.Categorical) }
                        Choice("Tornado chance", "Days 1-2; later days show the chance of severe weather", outlook.type == OutlookType.Tornado) { onOutlook(OutlookType.Tornado) }
                        Choice("Damaging wind chance", "Days 1-2; later days show the chance of severe weather", outlook.type == OutlookType.Wind) { onOutlook(OutlookType.Wind) }
                        Choice("Hail chance", "Days 1-2; later days show the chance of severe weather", outlook.type == OutlookType.Hail) { onOutlook(OutlookType.Hail) }
                        Choice("Excessive rain (WPC)", "Flash-flood risk, Days 1-5: Marginal, Slight, Moderate, High", outlook.type == OutlookType.Rainfall) { onOutlook(OutlookType.Rainfall) }
                        Choice("Winter storm severity (WPC)", "Snow, ice and blowing snow impact, Days 1-3: winter weather area, minor, moderate, major, extreme", outlook.type == OutlookType.WinterStorm) { onOutlook(OutlookType.WinterStorm) }
                        Choice("GEFS ML probability (SPC)", "Experimental machine-learning chance of severe weather from GEFS, Days 4-8: shaded from 1%, darker toward the highest chances", outlook.type == OutlookType.MlSevere) { onOutlook(OutlookType.MlSevere) }
                        Choice("GEFS thunder probability (SPC)", "Chance of a thunderstorm in 24 hours from GEFS, Days 2-8: shaded from 10%, darker toward the highest chances", outlook.type == OutlookType.MlThunder) { onOutlook(OutlookType.MlThunder) }
                        Choice("Temperature outlook (CPC)", "Chance of above or below normal temperature, 6-10 day and 8-14 day (frames 6 to 14 days out): shaded by how strongly the odds lean", outlook.type == OutlookType.CpcTemp) { onOutlook(OutlookType.CpcTemp) }
                        Choice("Precipitation outlook (CPC)", "Chance of above or below normal precipitation, 6-10 day and 8-14 day (frames 6 to 14 days out): shaded by how strongly the odds lean", outlook.type == OutlookType.CpcPrecip) { onOutlook(OutlookType.CpcPrecip) }
                        val loaded = choice?.let { outlook.loaded[it.id] }
                        loaded?.data?.valid?.let { v -> Note("${choice?.label}: valid ${formatClock(v, now)}" + (loaded?.data?.expires?.let { e -> " to ${formatClock(e, now)}" } ?: "")) }
                        val shapes = loaded?.data?.shapes.orEmpty().filter { !it.hatched }.distinctBy { it.title }
                        if (shapes.isNotEmpty()) FlowRow(Modifier.padding(top = 4.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            for (shape in shapes) Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(12.dp).background(Color(0xFF000000.toInt() or shape.color)))
                                Text(" " + shape.title, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        val note = choice?.let { outlook.notes[it.id] } ?: if (loaded != null && loaded.data.shapes.isEmpty()) "No risk areas in this outlook" else null
                        if (choice != null && choice.id in outlook.reading) Note("Reading…")
                        note?.let { Note(it, true) }
                        Note("The area for the day the frame on screen falls in (Day 1 is the convective day, 12Z to 12Z, that contains now). In a loop the areas change from day to day. Unofficial copy: use spc.noaa.gov.")
                    }
                    // LightningCast
                    val frame = lightningFrameFor(lightning.frames, null)
                    TreeNode("LightningCast", if (lightning.enabled) "on" else "off", "lightning" in open, { toggle("lightning") }) {
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Lightning chance, next 60 min", fontWeight = FontWeight.Bold)
                                Text("GOES-East, NOAA and CIMSS: lines at 10, 30, 50, 70 and 90 %" + (frame?.takeIf { lightning.enabled }?.let { " · scan ${formatClock(it.start)}" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = lightning.enabled, onCheckedChange = onLightning)
                        }
                        val levels = frame?.contours.orEmpty().distinctBy { it.percent }.sortedBy { it.percent }
                        if (lightning.enabled && levels.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (c in levels) Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(width = 14.dp, height = 3.dp).background(Color(0xFF000000.toInt() or c.color)))
                                Text(" ${c.percent}%", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        TextButton(onClick = onLightningLink, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Placefile link\u2026") }
                        if (lightning.busy) Note("Reading…")
                        if (lightning.enabled) lightning.note?.let { Note(it, true) }
                    }
                    // ProbSevere
                    TreeNode("ProbSevere", listOfNotNull(if (probSevere.enabled) "on" else "off", stormMotion.checkAt.takeIf { it > 0 }?.let { "check ProbTor $it%+" }).joinToString(", "), "probsevere" in open, { toggle("probsevere") }) {
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Storm objects", fontWeight = FontWeight.Bold)
                                Text(
                                    "NOAA and CIMSS ProbSevere: outlines of storms with their chances of severe weather" + (probSevere.asOf?.takeIf { probSevere.enabled }?.let { " \u00B7 read ${formatClock(it)}" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = probSevere.enabled, onCheckedChange = onProbSevere)
                        }
                        TextButton(onClick = onProbSevereLink, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Placefile link\u2026") }
                        if (probSevere.busy) Note("Reading\u2026")
                        if (probSevere.enabled) probSevere.note?.let { Note(it, true) }
                        Text("Check velocity", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                        Text("Outline in magenta the storms whose ProbSevere tornado chance (ProbTor) reaches this, and list each with the closest radar that is scanning now, to open its velocity in wX.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (p in listOf(0, 5, 10, 20, 30, 50)) FilterChip(selected = stormMotion.checkAt == p, onClick = { onCheckAt(p) }, label = { Text(if (p == 0) "Off" else "$p%+") })
                        }
                        Note("Unofficial copy: use the NWS warnings for decisions.")
                    }
                    // storm motion
                    TreeNode("Storm motion", if (stormMotion.enabled) "arrows" else "off", "stormmotion" in open, { toggle("stormmotion") }) {
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Arrows from each storm", fontWeight = FontWeight.Bold)
                                Text(
                                    "Where each storm of NOAA's ProbSevere would be in an hour at its present motion, with a mark every 15 minutes" + (stormMotion.asOf?.takeIf { stormMotion.enabled }?.let { " \u00B7 storms of ${formatClock(it)}" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = stormMotion.enabled, onCheckedChange = onStormMotion)
                        }
                        if (stormMotion.busy) Note("Reading\u2026")
                        if (stormMotion.enabled) stormMotion.note?.let { Note(it, true) }
                        Note("A straight-line extension, not a forecast: storms turn, grow and die.")
                        Note("With the arrows or Check velocity on, a tap on a storm reads its ProbSevere chances (tornado, hail, wind), shear, hail size and the closest working radar.")
                    }
                    // the surface under the radar
                    if (underTemp != null) {
                        val summary = listOfNotNull(surfaceFillName(underFill).takeIf { underTemp }, (if (underBarbs == "moving") "moving wind" else "$underBarbs barbs").takeIf { underBarbs != "off" }, "Td lines".takeIf { underDew }, "T lines".takeIf { underTLines }, "RH lines".takeIf { underRh }, "500 mb".takeIf { underHeight }, "850 mb".takeIf { underHeight850 }).joinToString(" + ").ifEmpty { "off" }
                        TreeNode("Surface", summary, "surface" in open, { toggle("surface") }) {
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Fill", fontWeight = FontWeight.Bold)
                                    FillChoice(underFill, onUnderFill)
                                    Text("A field of NOAA's surface analysis (RTMA, every 15 minutes), translucent, under the radar", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = underTemp, onCheckedChange = onUnderTemp)
                            }
                            Column(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp)) {
                                Text("Barbs", fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for ((kind, name) in simplemodelview.Underlay.BARBS) FilterChip(underBarbs == kind, { onUnderBarbs(kind) }, label = { Text(name) })
                                }
                                Text("The analysis' 10 m wind over the radar (knots); Gust adds a red barb under each, the gust's excess over the wind", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Dewpoint lines", fontWeight = FontWeight.Bold)
                                    Text("The analysis' 2 m dewpoint: every 10 F, the 60 F line heavier", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = underDew, onCheckedChange = onUnderDew)
                            }
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Temperature lines", fontWeight = FontWeight.Bold)
                                    Text("The analysis' 2 m temperature: every 10 F, the freezing line heavier, in red", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = underTLines, onCheckedChange = onUnderTLines)
                            }
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Relative humidity lines", fontWeight = FontWeight.Bold)
                                    Text("Worked out from the temperature and dewpoint: every 10 %, the 50 % line heavier, in blue", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = underRh, onCheckedChange = onUnderRh)
                            }
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("500 mb height lines", fontWeight = FontWeight.Bold)
                                    Text("SPC's REFS (the RRFS ensemble mean) for the hour of the analysis: every 6 dam, the 540 / 570 / 600 heavier", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = underHeight, onCheckedChange = onUnderHeight)
                            }
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("850 mb height lines", fontWeight = FontWeight.Bold)
                                    Text("The same REFS ensemble mean at 850 mb: every 3 dam, the 150 m steps heavier, in brown", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = underHeight850, onCheckedChange = onUnderHeight850)
                            }
                            onSynoptic?.let { TextButton(onClick = it, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Radar + temperature + 500 mb") } }
                            Note("Drawn after the radar and its overlays: they show first, the surface follows as it arrives. Each scan takes the newest analysis at or before it (about 6 MB per field, one per 15 minutes); when there is none, the National Blend of Models' forecast for that hour.")
                        }
                    }
                    if (onRefs != null) TreeNode("REFS guidance", refs?.label ?: "off", "refs" in open, { toggle("refs") }) {
                        RefsGuidancePicker(refs, onRefs)
                        Note("SPC's REFS-based probabilities as labeled contours, from the newest run that has the scan's time. A forecast, not an observation: the line under the map names the run and the time.")
                    }
                    // METAR stations
                    if (stations != null) TreeNode("Stations", if (stations) "METAR" else "off", "stations" in open, { toggle("stations") }) {
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("METAR station plots", fontWeight = FontWeight.Bold)
                                Text("Temperature (red), dewpoint (green), wind barb, present weather, and a dot in the flight category's color (VFR green, MVFR blue, IFR red, LIFR magenta). Tap a station for its reports and a chart of the last day.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = stations, onCheckedChange = onStations)
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Density")
                            for ((level, name) in listOf(1 to "Normal", 2 to "Dense", 3 to "Densest")) FilterChip(stationDensity == level, { onStationDensity(level) }, label = { Text(name) })
                        }
                        Note("From the Aviation Weather Center (aviationweather.gov): the latest report of every station, read every few minutes; past scans show the report in force then (the app keeps six hours of them). The chart's 5-minute wind is from the Iowa Environmental Mesonet, which has it.")
                    }
                    if (extras != null) TreeNode("Reports and places", listOfNotNull("reports".takeIf { extras.reports }, "roads".takeIf { extras.roads }, "cities".takeIf { extras.cities }).joinToString(", ").ifEmpty { "off" }, "extras" in open, { toggle("extras") }) {
                        for ((title, on, set) in listOf(Triple("SPC storm reports", extras.reports, onReports), Triple("Highways", extras.roads, onRoads), Triple("City names", extras.cities, onCities)))
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                Switch(checked = on, onCheckedChange = set)
                            }
                        Note("Reports: a red triangle is a tornado, a blue square wind, a green circle hail; tap near one to read it. They are those of the frame's day (12Z to 12Z) up to its time, from SPC's unfiltered list, so one storm can be reported more than once. Highways and cities are the wX project's.")
                        extras.note?.let { Note(it) }
                    }
                    // winter mode
                    if (winter != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Winter mode", fontWeight = FontWeight.Bold)
                            Text(
                                "Reflectivity colored by MRMS' precipitation type: rain, snow, hail. It does not tell sleet or freezing rain apart.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = winter, onCheckedChange = onWinter)
                    }
                    // rotation
                    if (rotationEcho != null) TreeNode("Rotation", listOfNotNull("needs an echo".takeIf { rotationEcho }, "needs storm depth".takeIf { rotationVil }).joinToString(", ").ifEmpty { "as is" }, "rotation" in open, { toggle("rotation") }) {
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Only where the radar saw an echo", fontWeight = FontWeight.Bold)
                                Text(
                                    "Drops shear where the composite reflectivity (the scan and the hour before) never reached ${simplemodelview.MrmsCatalog.ECHO_GATE_DBZ.toInt()} dBZ: clear-air, bird and clutter noise. Applies to the shear now and to tracks of an hour or less.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = rotationEcho, onCheckedChange = onRotationEcho)
                        }
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Only where a storm had depth (VIL)", fontWeight = FontWeight.Bold)
                                Text(
                                    "Stricter: drops shear more than ${simplemodelview.MrmsCatalog.VIL_GATE_KM.toInt()} km from any storm that held some water (VIL swath), such as the speckle of a snow shield. Applies to every track length.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = rotationVil, onCheckedChange = onRotationVil)
                        }
                    }
                    // contours
                    TreeNode("Contours", if (!contoursAvailable) "none for this field" else if (contours) "on" else "off", "contours" in open, { toggle("contours") }) {
                        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Lines of equal value", fontWeight = FontWeight.Bold)
                                Text(
                                    if (contoursAvailable) "Smoothed lines over the field, the freezing level and the 32 F line drawn heavier" else "This field has no contour lines; temperatures, heights and pressure do",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = contours, onCheckedChange = onContours, enabled = contoursAvailable || contours)
                        }
                    }
                }
            }
        }
    }
}

/** The short name of a fill field, for the summaries. */
internal fun surfaceFillName(id: String): String = when (id) {
    "t2m_anl" -> "T"; "td2m_anl" -> "Td fill"
    else -> simplemodelview.AnalysisCatalog.byId(id)?.title ?: "fill"
}

/** The fill's field: its name, and a menu of every analysis field. */
@Composable
private fun FillChoice(selected: String, onPick: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { menu = true }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
            Text((simplemodelview.AnalysisCatalog.byId(selected)?.title ?: selected) + " \u25BE", style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for (p in simplemodelview.AnalysisCatalog.all) DropdownMenuItem(text = { Text(p.title, fontWeight = if (p.id == selected) FontWeight.Bold else FontWeight.Normal) }, onClick = { menu = false; onPick(p.id) })
        }
    }
}

/** The product behind a switch: its name, and a menu to pick another. */
@Composable
private fun ProductChoice(selected: String, ids: List<String>, onPick: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    fun title(id: String) = MrmsCatalog.byId(id)?.displayTitle ?: id
    Box {
        TextButton(onClick = { menu = true }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
            Text(title(selected) + " ▾", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for (id in ids) DropdownMenuItem(text = { Text(title(id), fontWeight = if (id == selected) FontWeight.Bold else FontWeight.Normal) }, onClick = { menu = false; onPick(id) })
        }
    }
}

private fun thresholdLabel(value: Double, style: Style) = "${MapRenderer.label(Stop(value, 0), style)} ${style.units}"

/** A branch of the tree: a tappable header (arrow, name, what is on) that opens to [content], indented. */
@Composable
private fun TreeNode(title: String, summary: String, expanded: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 20.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (expanded) "▾" else "▸", Modifier.padding(end = 10.dp), fontSize = 16.sp)
            Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(summary, Modifier.padding(start = 8.dp).weight(1f, fill = false), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (expanded) Column(Modifier.fillMaxWidth().padding(start = 44.dp, end = 8.dp, bottom = 12.dp), content = content)
        HorizontalDivider()
    }
}

@Composable
private fun Choice(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick, modifier = Modifier.size(36.dp), colors = androidx.compose.material3.RadioButtonDefaults.colors())
        Column(Modifier.padding(start = 6.dp)) {
            Text(title, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Note(text: String, warning: Boolean = false) {
    if (text.isBlank()) return
    Text(
        text, Modifier.padding(top = 6.dp, end = 12.dp), style = MaterialTheme.typography.labelSmall,
        color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
