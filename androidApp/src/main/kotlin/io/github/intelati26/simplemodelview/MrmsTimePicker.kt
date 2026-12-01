package io.github.intelati26.simplemodelview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.filter
import simplemodelview.Cycle
import simplemodelview.civilFromEpoch
import simplemodelview.epochOf
import simplemodelview.timeSteps

/** "2 min", "1 hr", "1 day": a step of the time picker. */
private fun stepLabel(minutes: Int) = if (minutes % 1440 == 0) "${minutes / 1440} day" else if (minutes % 60 == 0) "${minutes / 60} hr" else "$minutes min"

/**
 * A time to go to, in UTC: wheels for the year, month, day and hour, the minutes the product has a scan at, and a step in minutes, hours or days to move
 * the time by. [hourlyBefore]: before this time only whole hours exist (the analysis before its rapid update).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimePickerDialog(
    initial: Long, cadenceMinutes: Int, minTime: Long, hourlyBefore: Long,
    onShow: (Long) -> Unit, onNow: () -> Unit, onDismiss: () -> Unit,
) {
    val now = remember { System.currentTimeMillis() / 1000 }
    var t by remember { mutableLongStateOf((initial - initial % 60).coerceIn(minTime, now)) }
    val steps = remember(cadenceMinutes) { timeSteps(cadenceMinutes) }
    var step by remember { mutableIntStateOf(steps.firstOrNull { it >= 60 } ?: steps.last()) }
    val c = civilFromEpoch(t)
    val minutes = if (t < hourlyBefore || cadenceMinutes !in 1..30) listOf(0) else (0 until 60 step cadenceMinutes).toList()
    val years = remember { (civilFromEpoch(minTime)[0]..civilFromEpoch(now)[0]).toList() }
    fun set(y: Int, m: Int, d: Int, h: Int, mi: Int) { t = epochOf(y, m, minOf(d, Cycle.daysIn(y, m)), h, mi, 0).coerceIn(minTime, now) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to a time (UTC)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Wheel("Year", years.map { "$it" }, years.indexOf(c[0]).coerceAtLeast(0), t, 64.dp) { set(years[it], c[1], c[2], c[3], c[4]) }
                    Wheel("Month", (1..12).map { "%02d".format(it) }, c[1] - 1, t, 48.dp) { set(c[0], it + 1, c[2], c[3], c[4]) }
                    Wheel("Day", (1..Cycle.daysIn(c[0], c[1])).map { "%02d".format(it) }, c[2] - 1, t, 48.dp) { set(c[0], c[1], it + 1, c[3], c[4]) }
                    Wheel("Hour", (0..23).map { "%02d".format(it) }, c[3], t, 48.dp) { set(c[0], c[1], c[2], it, c[4]) }
                }
                Text("Minute", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (mi in minutes) Cell(":%02d".format(mi), mi == c[4], epochOf(c[0], c[1], c[2], c[3], mi, 0) in minTime..now) { t = epochOf(c[0], c[1], c[2], c[3], mi, 0) }
                }
                Text("Move by", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (m in steps) Cell(stepLabel(m), m == step, wide = true) { step = m }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { t = (t - step * 60L).coerceIn(minTime, now) }, enabled = t - step * 60L >= minTime) { Text("‹ Earlier") }
                    OutlinedButton(onClick = { t = (t + step * 60L).coerceIn(minTime, now) }, enabled = t + step * 60L <= now) { Text("Later ›") }
                }
                Text("%04d-%02d-%02d %02d:%02dZ".format(c[0], c[1], c[2], c[3], c[4]), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onShow(t) }) { Text("Show") } },
        dismissButton = { Row { TextButton(onClick = onNow) { Text("Now") }; TextButton(onClick = onDismiss) { Text("Cancel") } } },
    )
}

private val WHEEL_ROW = 36.dp

/** The item of a wheel nearest the middle of its window. */
private fun centered(state: androidx.compose.foundation.lazy.LazyListState): Int? {
    val info = state.layoutInfo
    val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - mid) }?.index
}

/**
 * A scroll wheel of [items] with three rows showing: it snaps to a row, and [onSelect] gets the row it settles on. [selected] (and [sync], the time it
 * belongs to) put it back on the value when the time is changed elsewhere (another wheel, the steps, a clamp to the limits).
 */
@Composable
private fun Wheel(label: String, items: List<String>, selected: Int, sync: Long, width: Dp, onSelect: (Int) -> Unit) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, selected - 1))
    val fling = rememberSnapFlingBehavior(state)
    val current by rememberUpdatedState(selected)
    val pick by rememberUpdatedState(onSelect)
    LaunchedEffect(selected, sync, items.size) { if (!state.isScrollInProgress && centered(state) != selected) state.scrollToItem(selected) }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.filter { !it }.collect { centered(state)?.takeIf { c -> c != current }?.let(pick) }
    }
    val middle by remember { derivedStateOf { centered(state) } }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.width(width).height(WHEEL_ROW * 3), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(WHEEL_ROW).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)))
            LazyColumn(state = state, flingBehavior = fling, contentPadding = PaddingValues(vertical = WHEEL_ROW), modifier = Modifier.fillMaxWidth()) {
                itemsIndexed(items) { i, text ->
                    Box(Modifier.fillMaxWidth().height(WHEEL_ROW).clickable { pick(i) }, contentAlignment = Alignment.Center) {
                        Text(
                            text, style = MaterialTheme.typography.titleMedium, fontWeight = if (i == middle) FontWeight.Bold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (i == middle) 1f else 0.5f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Cell(text: String, selected: Boolean, enabled: Boolean = true, wide: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.width(if (wide) 56.dp else 34.dp).height(32.dp).clip(shape)
            .background(if (selected) scheme.primaryContainer else scheme.surfaceVariant.copy(alpha = 0.4f))
            .then(if (selected) Modifier.border(1.5.dp, scheme.primary, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.3f), style = MaterialTheme.typography.bodyMedium) }
}
