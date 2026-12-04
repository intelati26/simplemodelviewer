package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Picking a span of past days (UTC), for any page with a history. [first] is the earliest day offered (epoch seconds);
 * [onPick] gets the span in epoch seconds, ending at [lastHour] of the last day (the day's last file), never after now.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateRangeDialog(title: String, first: Long, lastHour: Int = 23, onPick: (Pair<Long, Long>) -> Unit, onDismiss: () -> Unit) {
    val now = System.currentTimeMillis()
    val from = first * 1000L
    val state = rememberDateRangePickerState(
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in from..now
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedStartDateMillis != null,
                onClick = {
                    val a = state.selectedStartDateMillis ?: return@TextButton
                    val b = state.selectedEndDateMillis ?: a
                    onPick(a / 1000L to minOf(now / 1000L, b / 1000L + lastHour * 3600L))
                },
            ) { Text("Show") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DateRangePicker(state, modifier = Modifier.weight(1f, fill = false), title = { Text(title, Modifier.padding(start = 24.dp, top = 16.dp)) })
    }
}
