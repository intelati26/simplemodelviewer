package io.github.intelati26.simplemodelview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import simplemodelview.Grid
import simplemodelview.RefsGuidance
import simplemodelview.RefsHazard
import simplemodelview.RefsWindow
import simplemodelview.Style
import simplemodelview.formatClock

/** The lines of a guidance field for a picture, with what they are from ("REFS 06Z run, 11Z to 15Z"). */
class GuidanceLines(val lines: FieldLines, val from: String, val note: String)

/** Draws the chosen REFS guidance as lines over a picture (the radar page and the REFS page). */
class GuidanceDrawer {
    private val repo = simplemodelview.RefsGuidanceRepository(AppContainer.repo) { System.currentTimeMillis() / 1000 }
    private val prepared = LinkedHashMap<String, FloatArray>()      // the fields already put on a picture's grid (a pan or a loop asks again)

    /**
     * The guidance for [time] on [target] (the picture's grid, whose cells cover [dst]), or on its own grid for a globe ([target] null). Null when no run has it
     * for that time. The guidance is on 40 km cells: put on finer ones it is smoothed, so its lines are broad curves.
     */
    suspend fun at(guidance: RefsGuidance, time: Long, target: Grid?, dst: android.graphics.RectF? = null, ending: Boolean = false, low: Boolean = false): GuidanceLines? = try {
        repo.at(guidance, time, ending)?.let { field ->
            val grid = target ?: field.grid
            val key = "refs|${guidance.productId}|${field.cycle.label}|${field.valid}|${grid.id}|$low"
            val values = if (grid == field.grid) field.values else synchronized(prepared) { prepared[key] } ?: withContext(Dispatchers.Default) {
                simplemodelview.PaintballLines.blur(AppContainer.core.reproject(field.values, field.grid, grid), grid.columns, grid.rows, 6)
            }.also { v -> synchronized(prepared) { prepared[key] = v; while (prepared.size > 3) prepared.remove(prepared.keys.first()) } }
            val from = "REFS ${field.cycle.hour.toString().padStart(2, '0')}Z run, ${guidance.span(field.valid, System.currentTimeMillis() / 1000)}"
            GuidanceLines(
                FieldLines(values, grid, Style(units = "%", digits = 0), guidance.spec(low), key, dst, name = guidance.title),
                from,
                "$from: ${guidance.label.replaceFirstChar { it.lowercase() }} (${guidance.drawn(low).joinToString(", ") { it.toInt().toString() }}%)",     // (the run and time first: a one-line note may be cut)
            )
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    /** Reads the field for [time] ahead of its being drawn. */
    suspend fun ready(guidance: RefsGuidance, time: Long, ending: Boolean = false) {
        try { repo.at(guidance, time, ending) } catch (e: CancellationException) { throw e } catch (_: Exception) { } catch (_: OutOfMemoryError) { }
    }
}

/** The window chips of a hazard: only the windows it has (and, when [available] is given, those the run has). */
@Composable
internal fun RefsWindowChips(selected: RefsGuidance, onPick: (RefsGuidance) -> Unit, available: Set<String>? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (g in RefsGuidance.entries.filter { it.hazard == selected.hazard && (available == null || it.productId in available) }.sortedBy { it.window }) {
            FilterChip(selected = g == selected, onClick = { onPick(g) }, label = { Text(g.window.chip) })
        }
    }
}

/** Off or a hazard, then its window. */
@Composable
internal fun RefsGuidancePicker(selected: RefsGuidance?, onPick: (RefsGuidance?) -> Unit) {
    for (hazard in listOf<RefsHazard?>(null) + RefsHazard.entries) {
        val on = hazard == selected?.hazard
        val pick = { onPick(hazard?.let { RefsGuidance.pick(it, selected?.window ?: RefsWindow.Four) }) }
        Row(Modifier.fillMaxWidth().clickable(onClick = pick).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = on, onClick = pick)
            Text(hazard?.label ?: "Off")
        }
        if (on && selected != null) Row(Modifier.padding(start = 48.dp)) { RefsWindowChips(selected, onPick) }
    }
    selected?.let {
        Text(it.label, Modifier.padding(top = 2.dp), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    }
}
