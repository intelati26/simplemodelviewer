package io.github.intelati26.simplemodelview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** One thing the app is doing off the page the user is on, as the standard progress line shows it: "Compare · Scoring run 3 of 8 · hour 2 of 4  [Stop]". */
data class BackgroundItem(
    val id: String,
    /** Who is working ("Compare", "Render"). */
    val title: String,
    /** What it is doing now, or, once [finished], how it ended. */
    val detail: String,
    /** How far (done of total); a total of 0 is a task whose length is not known (no bar). */
    val done: Int = 0, val total: Int = 0,
    val finished: Boolean = false,
    /** Stops it (the line's Stop button); null: it cannot be stopped from here. */
    val onStop: (() -> Unit)? = null,
)

/**
 * The background work the user should be able to see from any page. A task [show]s itself, [update]s how far it has got, and [finish]es (the line then says how it ended for
 * a few seconds) or is [clear]ed. Every page that drops in [BackgroundWorkLine] shows the same line the same way; renders (see [RenderManager]) appear in it too.
 */
class BackgroundWork {
    val items = MutableStateFlow<List<BackgroundItem>>(emptyList())

    /** Called when a task is shown: the app starts [WorkService] here, so the work goes on, with a notification, when the app is put away. */
    @Volatile var onShown: (() -> Unit)? = null

    fun show(id: String, title: String, detail: String, total: Int = 0, onStop: (() -> Unit)? = null) {
        items.update { l -> l.filter { it.id != id } + BackgroundItem(id, title, detail, 0, total, false, onStop) }
        onShown?.invoke()
    }

    fun update(id: String, detail: String? = null, done: Int? = null, total: Int? = null) =
        items.update { l -> l.map { if (it.id == id) it.copy(detail = detail ?: it.detail, done = done ?: it.done, total = total ?: it.total) else it } }

    /** It ended: the line shows [message] for a few seconds (the page that is showing it clears it). */
    fun finish(id: String, message: String) =
        items.update { l -> l.map { if (it.id == id) it.copy(detail = message, finished = true, onStop = null) else it } }

    fun clear(id: String) = items.update { l -> l.filter { it.id != id } }
}

/**
 * The standard progress line for background work (this and renders), the same on every page that has it: one line, the newest task's words and a Stop button, a thin bar under
 * it when the length is known, "+N more" when several are running, and nothing when there is none. A finished task's line stays for a few seconds and goes.
 */
@Composable
internal fun BackgroundWorkLine(modifier: Modifier = Modifier) {
    val work by AppContainer.work.items.collectAsStateWithLifecycle()
    val renders by AppContainer.renders.jobs.collectAsStateWithLifecycle()
    // the renders as the same kind of item
    val all = work + renders.filter { it.active }.map { j ->
        BackgroundItem("render-${j.id}", "Render", j.title + if (j.state == RenderState.Queued) " (waiting)" else "", j.done, j.total, false) { AppContainer.renders.cancel(j.id) }
    }
    val item = all.lastOrNull() ?: return
    // a finished line goes after a few seconds
    LaunchedEffect(item.id, item.finished) {
        if (item.finished) { kotlinx.coroutines.delay(6000); AppContainer.work.clear(item.id) }
    }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(item.title + " · " + item.detail + if (all.size > 1) "  (+${all.size - 1} more)" else "", Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            item.onStop?.let { stop -> TextButton(onClick = stop, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("Stop", fontSize = 12.sp) } }
        }
        if (!item.finished && item.total > 0) LinearProgressIndicator(progress = { (item.done.toFloat() / item.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(horizontal = 12.dp))
    }
}
