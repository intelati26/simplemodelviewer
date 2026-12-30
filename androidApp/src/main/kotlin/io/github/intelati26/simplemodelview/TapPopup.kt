package io.github.intelati26.simplemodelview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** What a tapped point reads, for a card beside the point. [top] and [bottom] are the pixels of the map that strips float over. */
internal class TapCard(
    val text: String, val onSave: (() -> Unit)?, val onClose: () -> Unit, val top: Int = 0, val bottom: Int = 0,
    /** The time of the frame read, and what it was read from. */
    val time: String? = null, val source: String? = null,
    /** The watches and warnings over the point, and what "Read" on one opens. */
    val alerts: List<simplemodelview.AlertShape> = emptyList(), val onReadAlert: (simplemodelview.AlertShape) -> Unit = {},
    /** The station plot under the tap, in a line, and what its button opens; the storm reports near it. */
    val station: String? = null, val onStation: () -> Unit = {}, val reports: List<simplemodelview.StormReport> = emptyList(),
)

private val UNIT_GAP = Regex("(?<=\\d) (?=[A-Za-z]{1,4}\\b)")
private val SHORT_ASIDE = Regex("\\([^()\n]{1,16}\\)")

/**
 * [text] with its lines broken only where a reader would: a number stays with its unit, a short item ("T: 66 F") and a short aside ("(scan 20:36Z)") stay whole, and the dot
 * between two items ends a line instead of starting the next.
 */
internal fun keptTogether(text: String): String = text.split('\n').joinToString("\n") { line ->
    line.replace("x10^-3 /s", "x10\u207B\u00B3\u00A0/\u2060s").split(Regex(" *\u00B7 *")).filter { it.isNotBlank() }.joinToString("\u00A0\u00B7 ") { item ->
        val t = item.trim()
        if (t.length <= 20) t.replace(' ', '\u00A0')
        else t.replace(UNIT_GAP, "\u00A0").replace(SHORT_ASIDE) { it.value.replace(' ', '\u00A0') }
    }
}

/**
 * The card of [card] above the point at [anchor] (pixels of the map), with a pointer to it, where a finger does not cover it; below where there is no room above.
 * Kept inside the map. A callout as radar apps draw one: the value as its title, then the time and the source.
 */
@Composable
internal fun TapPopup(card: TapCard, anchor: Offset) {
    val fill = MaterialTheme.colorScheme.surfaceVariant
    // (in the minimal view the strips are not there: only its row of buttons and the system's bar)
    val minimalTop = with(LocalDensity.current) { minimalCompareTop().roundToPx() }
    val minimalBottom = with(LocalDensity.current) { minimalCompareBottom().roundToPx() }
    val top = if (MinimalUi.on) minimalTop else card.top
    val bottom = if (MinimalUi.on) minimalBottom else card.bottom
    @Composable fun pointer(down: Boolean) = Canvas(Modifier.size(width = 16.dp, height = 8.dp)) {
        val tip = if (down) size.height else 0f
        val base = size.height - tip
        drawPath(Path().apply { moveTo(0f, base); lineTo(size.width, base); lineTo(size.width / 2f, tip); close() }, fill)
    }
    Layout(
        content = {
            // (a touch on the card is the card's: it must not read the map under it)
            Surface(
                Modifier.width(IntrinsicSize.Max).widthIn(min = 150.dp, max = 300.dp).pointerInput(Unit) { detectTapGestures { } },
                shape = RoundedCornerShape(10.dp), color = fill, shadowElevation = 4.dp,
            ) {
                // "39.10N 97.20W   42.5 dBZ": the value reads first, where it was taken under it
                val where = card.text.substringBefore("   ", "")
                val value = card.text.substringAfter("   ")
                // a summary first, the full wording when asked for (it stays while the point is moved, until the card is closed)
                var full by remember { mutableStateOf(false) }
                val details = value.substringAfter('\n', "")
                val summary = simplemodelview.shortReadout(details)
                val source = card.source?.let { simplemodelview.shortProductTitle(it) }
                val more = summary != details || source != card.source || card.alerts.isNotEmpty() || card.reports.isNotEmpty()
                Column(Modifier.padding(start = 10.dp, bottom = 2.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(keptTogether(value.substringBefore('\n')), Modifier.weight(1f).padding(top = 6.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("\u2715", Modifier.clickable(onClickLabel = "Close", onClick = card.onClose).padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    // the summary names what is in force on one line; the full view lists each with its times and its text
                    if (!full && card.alerts.isNotEmpty()) Text(buildAnnotatedString {
                        card.alerts.forEachIndexed { i, shape ->
                            if (i > 0) append("  ")
                            withStyle(SpanStyle(color = Color(0xFF000000.toInt() or simplemodelview.WarningLook.line(shape)))) { append("\u25A0\u00A0") }
                            append((shape.tag ?: simplemodelview.shortAlertTitle(shape.title)).replace(' ', '\u00A0'))
                        }
                    }, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    if (full) for (shape in card.alerts.take(8)) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(Color(0xFF000000.toInt() or simplemodelview.WarningLook.line(shape))))
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(simplemodelview.WarningLook.words(shape), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            if (shape.summary.isNotEmpty()) Text(LocalTimes.alertSummary(shape), style = MaterialTheme.typography.labelSmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                        Text("Read", Modifier.clickable(onClickLabel = "Read ${shape.title}") { card.onReadAlert(shape) }.padding(horizontal = 10.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    val hidden = card.alerts.size - 8
                    if (full && hidden > 0) Text("+ $hidden more", style = MaterialTheme.typography.labelSmall)
                    (if (full) details else summary).takeIf { it.isNotEmpty() }?.let { Text(keptTogether(it), Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodySmall) }
                    card.station?.let { Text("$it \u00B7 obs \u203A", Modifier.clickable(onClickLabel = "Open the station", onClick = card.onStation).padding(end = 10.dp, top = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                    if (card.reports.isNotEmpty()) {
                        fun count(kind: simplemodelview.ReportKind) = card.reports.count { it.kind == kind }
                        Text("Reports (${card.reports.size}): W(${count(simplemodelview.ReportKind.Wind)}) H(${count(simplemodelview.ReportKind.Hail)}) T(${count(simplemodelview.ReportKind.Tornado)})", Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        // the newest few, scrolled within the card where they are long
                        if (full) Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(end = 10.dp)) {
                            for (r in card.reports.take(12)) {
                                Text(r.headline, style = MaterialTheme.typography.labelMedium)
                                if (r.comment.isNotEmpty()) Text(r.comment, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall)
                            }
                            if (card.reports.size > 12) Text("+ ${card.reports.size - 12} more", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (full || card.time == null) {
                        card.time?.let { Text(it, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold) }
                        card.source?.let { Text(it, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodySmall) }
                    } else Text(buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(card.time) }
                        source?.let { append(" \u00B7 "); append(it) }
                    }, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(where, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (more) Text(if (full) "View less" else "View more", Modifier.clickable { full = !full }.padding(horizontal = 10.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        card.onSave?.let { Text("Save", Modifier.clickable(onClick = it).padding(horizontal = 10.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
            pointer(down = true)
            pointer(down = false)
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val free = constraints.copy(minWidth = 0, minHeight = 0)
        val (box, downward, upward) = measurables.map { it.measure(free) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val edge = 8.dp.roundToPx()
            val gap = 10.dp.roundToPx()                  // the arm of the crosshair
            val x = (anchor.x.roundToInt() - box.width / 2).coerceIn(edge, maxOf(edge, constraints.maxWidth - box.width - edge))
            val above = anchor.y.roundToInt() - gap - downward.height - box.height
            val fits = above >= top + edge
            val y = if (fits) above else anchor.y.roundToInt() + gap + upward.height
            box.place(x, y.coerceAtMost(maxOf(top + edge, constraints.maxHeight - bottom - edge - box.height)))
            val tail = (anchor.x.roundToInt() - downward.width / 2).coerceIn(x + edge, maxOf(x + edge, x + box.width - edge - downward.width))
            if (fits) downward.place(tail, above + box.height) else upward.place(tail, y - upward.height)
        }
    }
}
