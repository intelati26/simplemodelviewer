package io.github.intelati26.simplemodelview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import simplemodelview.civilFromEpoch
import simplemodelview.epochOf
import simplemodelview.timeSteps

/** "2 min", "1 hr", "1 day": a step of the time picker. */
private fun stepLabel(minutes: Int) = if (minutes % 1440 == 0) "${minutes / 1440} day" else if (minutes % 60 == 0) "${minutes / 60} hr" else "$minutes min"

/**
 * A time to go to, in UTC, as the radar site picks one: the date, the hour and the minute (the minutes are those the product has a scan at), and a step in
 * minutes, hours or days to move the time by. [hourlyBefore]: before this time only whole hours exist (the analysis before its rapid update).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TimePickerDialog(
    initial: Long, cadenceMinutes: Int, minTime: Long, hourlyBefore: Long,
    onShow: (Long) -> Unit, onNow: () -> Unit, onDismiss: () -> Unit,
) {
    val now = remember { System.currentTimeMillis() / 1000 }
    var t by remember { mutableLongStateOf((initial - initial % 60).coerceIn(minTime, now)) }
    val steps = remember(cadenceMinutes) { timeSteps(cadenceMinutes) }
    var step by remember { mutableIntStateOf(steps.firstOrNull { it >= 60 } ?: steps.last()) }
    var pickDate by remember { mutableStateOf(false) }
    val c = civilFromEpoch(t)
    val minutes = if (t < hourlyBefore || cadenceMinutes !in 1..30) listOf(0) else (0 until 60 step cadenceMinutes).toList()
    fun ok(y: Int, m: Int, d: Int, h: Int, mi: Int) = epochOf(y, m, d, h, mi, 0).let { it in minTime..now }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Go to a time (UTC)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { pickDate = true }) { Text("%04d-%02d-%02d  ▾".format(c[0], c[1], c[2])) }
                    Spacer(Modifier.weight(1f))
                    Text("%02d:%02dZ".format(c[3], c[4]), style = MaterialTheme.typography.headlineSmall)
                }
                Text("Hour", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (h in 0..23) Cell("%02d".format(h), h == c[3], ok(c[0], c[1], c[2], h, 0)) { t = epochOf(c[0], c[1], c[2], h, c[4], 0).coerceIn(minTime, now) }
                }
                Text("Minute", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (mi in minutes) Cell(":%02d".format(mi), mi == c[4], ok(c[0], c[1], c[2], c[3], mi)) { t = epochOf(c[0], c[1], c[2], c[3], mi, 0) }
                }
                Text("Move by", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (m in steps) Cell(stepLabel(m), m == step, wide = true) { step = m }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { t = (t - step * 60L).coerceIn(minTime, now) }, enabled = t - step * 60L >= minTime) { Text("‹ Earlier") }
                    OutlinedButton(onClick = { t = (t + step * 60L).coerceIn(minTime, now) }, enabled = t + step * 60L <= now) { Text("Later ›") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onShow(t) }) { Text("Show") } },
        dismissButton = { Row { TextButton(onClick = onNow) { Text("Now") }; TextButton(onClick = onDismiss) { Text("Cancel") } } },
    )
    if (pickDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = t / 86400L * 86_400_000L,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in (minTime / 86400L * 86_400_000L)..(now * 1000L)
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(enabled = state.selectedDateMillis != null, onClick = {
                    state.selectedDateMillis?.let { ms -> val d = civilFromEpoch(ms / 1000L); t = epochOf(d[0], d[1], d[2], c[3], c[4], 0).coerceIn(minTime, now) }
                    pickDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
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
