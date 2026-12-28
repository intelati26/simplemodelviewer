package io.github.intelati26.simplemodelview

import androidx.core.content.edit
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
import androidx.compose.foundation.layout.height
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
import simplemodelview.overlayName
import simplemodelview.overlayThresholdChoices

/**
 * Every overlay in one tree, so the page can keep the map clear: a button in the header opens this panel.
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
    /** What the page knows of the file on show, at the foot of the panel. */
    info: (@Composable () -> Unit)? = null,
    /** The Radar fields row's switch: off clears the overlays, on brings back the last ones. */
    onRadarSwitch: (Boolean) -> Unit = {},
) {
    var open by remember { mutableStateOf(emptySet<String>()) }
    fun toggle(key: String) { open = if (key in open) open - key else open + key }
    val now = System.currentTimeMillis() / 1000
    SidePanel("Overlays", onDismiss) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Group("Radar")
                    // radar fields
                    TreeNode("Radar fields", if (layers.isEmpty()) "" else simplemodelview.shortProductTitle(overlayName(layers)), "radar" in open, { toggle("radar") }, switch = layers.isNotEmpty() to onRadarSwitch) {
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
                        if (rotationEcho != null) {
                            Text("Rotation noise", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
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
                    }
                    if (winter != null) SwitchRow("Winter colors", winter, onWinter)
                    // contours
                    SwitchRow("Contours", contours, onContours, enabled = contoursAvailable || contours, note = if (contoursAvailable) null else "none for this field")
                    Group("Warnings and guidance")
                    // alerts
                    TreeNode("Alerts", alertKinds.sortedBy { it.ordinal }.joinToString(", ") { it.label }, "alerts" in open, { toggle("alerts") }, switch = alertKinds.isNotEmpty() to { on: Boolean ->
                        if (on) {
                            val last = lastChoice("alerts")?.split(",").orEmpty()
                            onAlertKinds(AlertKind.entries.filter { it.name in last }.toSet().ifEmpty { setOf(AlertKind.Warning, AlertKind.Watch) })
                        } else { keepChoice("alerts", alertKinds.joinToString(",") { it.name }); onAlertKinds(emptySet()) }
                    }) {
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
                            Note((alertsAsOf?.let { "As of ${formatClock(it)}. " } ?: "") + (alertNote?.let { "$it." } ?: if (newestOnly && AlertKind.Discussion in alertKinds) "Discussions are shown on the newest frame only." else ""), alertNote != null)
                        }
                        Note("Tap an outline for its text. Unofficial copy of public NWS, SPC and WPC data, can be late or incomplete: use weather.gov for warnings.")
                    }
                    // SPC outlook
                    val choice = outlook.type?.let { outlook.current(it, valid ?: now, now) }
                    TreeNode("Outlook", outlook.type?.let { choice?.label ?: it.label }.orEmpty(), "outlook" in open, { toggle("outlook") }, switch = (outlook.type != null) to { on: Boolean ->
                        if (on) onOutlook(OutlookType.entries.firstOrNull { it.name == lastChoice("outlook") } ?: OutlookType.Categorical)
                        else { outlook.type?.let { keepChoice("outlook", it.name) }; onOutlook(null) }
                    }) {
                        OutlookChoices(outlook.type, onOutlook)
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
                    }
                    if (onRefs != null) TreeNode("REFS guidance", refs?.label.orEmpty(), "refs" in open, { toggle("refs") }, switch = (refs != null) to { on: Boolean ->
                        if (on) onRefs(simplemodelview.RefsGuidance.entries.firstOrNull { it.name == lastChoice("refs") } ?: simplemodelview.RefsGuidance.Thunder4)
                        else { refs?.let { keepChoice("refs", it.name) }; onRefs(null) }
                    }) {
                        RefsGuidancePicker(refs, onRefs)
                        Note("SPC's REFS-based probabilities as labeled contours, from the newest run that has the scan's time. A forecast, not an observation: the line under the map names the run and the time.")
                    }
                    // ProbSevere
                    TreeNode("ProbSevere", listOfNotNull("outlines".takeIf { probSevere.enabled }, "arrows".takeIf { stormMotion.enabled }, stormMotion.checkAt.takeIf { it > 0 }?.let { "$it%+" }).joinToString(", ").let { on -> if (on.isEmpty()) "" else "${simplemodelview.ShortNames.PROBSEVERE} $on" }, "probsevere" in open, { toggle("probsevere") },
                        switch = (probSevere.enabled || stormMotion.enabled || stormMotion.checkAt > 0) to { on: Boolean ->
                            if (on) {
                                val last = lastChoice("probsevere")?.split(",") ?: listOf("true", "false", "0")
                                if (last.getOrNull(0) == "true") onProbSevere(true)
                                if (last.getOrNull(1) == "true") onStormMotion(true)
                                last.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 }?.let(onCheckAt)
                            } else {
                                keepChoice("probsevere", "${probSevere.enabled},${stormMotion.enabled},${stormMotion.checkAt}")
                                onProbSevere(false); onStormMotion(false); onCheckAt(0)
                            }
                        }) {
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
                    // LightningCast
                    val frame = lightningFrameFor(lightning.frames, null)
                    TreeNode("LightningCast", if (lightning.enabled) simplemodelview.ShortNames.LIGHTNINGCAST else "", switch = lightning.enabled to onLightning, expanded = "lightning" in open, onToggle = { toggle("lightning") }) {
                        Text("Lightning chance in the next 60 min from GOES-East (NOAA and CIMSS): lines at 10, 30, 50, 70 and 90 %" + (frame?.takeIf { lightning.enabled }?.let { " \u00B7 scan ${formatClock(it.start)}" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Group("Surface")
                    // the surface under the radar
                    if (underTemp != null) {
                        val summary = listOfNotNull(surfaceFillName(underFill).takeIf { underTemp }, (if (underBarbs == "moving") "moving wind" else "$underBarbs barbs").takeIf { underBarbs != "off" }, "Td lines".takeIf { underDew }, "T lines".takeIf { underTLines }, "RH lines".takeIf { underRh }, "500 mb".takeIf { underHeight }, "850 mb".takeIf { underHeight850 }).joinToString(" + ")
                        val surface = listOf(underTemp, underBarbs != "off", underDew, underTLines, underRh, underHeight, underHeight850)
                        TreeNode("Fill and lines", summary, "surface" in open, { toggle("surface") }, switch = surface.any { it } to { on: Boolean ->
                            if (on) {
                                val last = lastChoice("surface")?.split(",") ?: listOf("true", "off")
                                if (last.getOrNull(0) == "true") onUnderTemp(true)
                                last.getOrNull(1)?.takeIf { it != "off" }?.let(onUnderBarbs)
                                for ((i, set) in listOf(onUnderDew, onUnderTLines, onUnderRh, onUnderHeight, onUnderHeight850).withIndex()) if (last.getOrNull(i + 2) == "true") set(true)
                            } else {
                                keepChoice("surface", listOf(underTemp, underBarbs, underDew, underTLines, underRh, underHeight, underHeight850).joinToString(","))
                                if (underTemp) onUnderTemp(false)
                                if (underBarbs != "off") onUnderBarbs("off")
                                for ((was, set) in listOf(underDew to onUnderDew, underTLines to onUnderTLines, underRh to onUnderRh, underHeight to onUnderHeight, underHeight850 to onUnderHeight850)) if (was) set(false)
                            }
                        }) {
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
                    // METAR stations
                    if (stations != null) TreeNode("Stations", if (stations) "METAR" else "", "stations" in open, { toggle("stations") }, switch = stations to onStations) {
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
                    Group("Map")
                    if (extras != null) TreeNode("Places", listOfNotNull("reports".takeIf { extras.reports }, "roads".takeIf { extras.roads }, "cities".takeIf { extras.cities }).joinToString(", "), "extras" in open, { toggle("extras") },
                        switch = (extras.reports || extras.roads || extras.cities) to { on: Boolean ->
                            if (on) {
                                val last = lastChoice("extras")?.split(",") ?: listOf("true", "false", "false")
                                for ((i, set) in listOf(onReports, onRoads, onCities).withIndex()) if (last.getOrNull(i) == "true") set(true)
                            } else {
                                keepChoice("extras", "${extras.reports},${extras.roads},${extras.cities}")
                                onReports(false); onRoads(false); onCities(false)
                            }
                        }) {
                        for ((title, on, set) in listOf(Triple("SPC storm reports", extras.reports, onReports), Triple("Highways", extras.roads, onRoads), Triple("City names", extras.cities, onCities)))
                            Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                Switch(checked = on, onCheckedChange = set)
                            }
                        Note("Reports: a red triangle is a tornado, a blue square wind, a green circle hail; tap near one to read it. They are those of the frame's day (12Z to 12Z) up to its time, from SPC's unfiltered list, so one storm can be reported more than once. Highways and cities are the wX project's.")
                        extras.note?.let { Note(it) }
                    }
                    if (info != null) {
                        androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text("File info", Modifier.padding(horizontal = 14.dp), style = MaterialTheme.typography.titleSmall)
                        info()
                    }
                }
    }
}

/** What a row of the panel had when its switch was turned off, to bring back when it is turned on again. */
private fun lastChoice(row: String): String? = AppContainer.prefs.getString("overlay_last_$row", null)

private fun keepChoice(row: String, value: String) = AppContainer.prefs.edit { putString("overlay_last_$row", value) }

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

/** A branch of the tree: a tappable header (arrow, name, what is on, or a switch) that opens to [content], indented. */
@Composable
private fun TreeNode(title: String, summary: String, expanded: Boolean, onToggle: () -> Unit, switch: Pair<Boolean, (Boolean) -> Unit>? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 14.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 15.sp, maxLines = 1)
            Text(summary, Modifier.padding(start = 8.dp).weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (expanded) " \u25BE" else " \u25B8", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            switch?.let { (on, set) -> Switch(on, set, Modifier.padding(start = 8.dp).height(32.dp)) }
        }
        if (expanded) Column(Modifier.fillMaxWidth().padding(start = 28.dp, end = 8.dp, bottom = 12.dp), content = content)
    }
}

/** A row that is only a switch. */
@Composable
private fun SwitchRow(title: String, on: Boolean, set: (Boolean) -> Unit, enabled: Boolean = true, note: String? = null) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { set(!on) }.padding(horizontal = 14.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 15.sp)
        note?.let { Text(it, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
        Switch(on, set, Modifier.height(32.dp), enabled = enabled)
    }
}

/** The name over a group of rows. */
@Composable
private fun Group(title: String) {
    HorizontalDivider()
    Text(title, Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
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
