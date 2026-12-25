package io.github.intelati26.simplemodelview

import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * How long each stage of the last picture took, for the read-out Settings can switch on ("Show timings"): the data (download and decode, only when the frame was
 * not already kept), the native raster, the layer under the data (the MRMS temperature) and the layers over it (overlays), the map lines, the contour lines, the barbs, and the whole picture. Stages that did not run keep their last time.
 */
object Timings {
    private val order = listOf("data", "raster", "vorticity", "underlay", "overlay", "gpu field", "lines", "contours", "barbs", "picture")
    private val times = HashMap<String, Long>()
    val line = MutableStateFlow("")

    /** Settings → "Log timings": every stage time also goes to Logcat (tag "Timings"), for measuring a drag or a loop with `adb logcat -s Timings`. */
    @Volatile var logging = false

    // the GPU's frames, for LoadFlag: how many are being drawn now, and when the last still one ended (frames of moving particles never stop, so they do not count)
    private val drawing = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var lastFrame = 0L
    fun frameStarted() { drawing.incrementAndGet() }

    /** The last paintball frame was drawn without the MPAS runs: reading them took longer than a frame is given (the next frames go on with it). */
    val mpasLeftOut = MutableStateFlow(false)
    fun frameEnded() { lastFrame = android.os.SystemClock.elapsedRealtime(); drawing.decrementAndGet() }
    /** When the GPU's drawing last ended, or null while a frame is being drawn or one ended less than [quiet] ms ago. */
    fun drawnSince(quiet: Long): Long? = lastFrame.takeIf { drawing.get() == 0 && android.os.SystemClock.elapsedRealtime() - it >= quiet }

    @Synchronized
    fun record(stage: String, millis: Long) {
        times[stage] = millis
        if (logging) android.util.Log.d("Timings", "$stage $millis ms")
        line.value = order.mapNotNull { k -> times[k]?.let { "$k $it ms" } }.joinToString(" · ")
    }

    /** Runs [block] and records how long it took under [stage]. */
    inline fun <T> timed(stage: String, block: () -> T): T {
        val start = System.nanoTime()
        try { return block() } finally { record(stage, (System.nanoTime() - start) / 1_000_000) }
    }
}

/** The stage times of the last picture, in a small line; nothing unless [show]. */
@Composable
internal fun TimingsLine(show: Boolean) {
    if (!show) return
    val text by Timings.line.collectAsStateWithLifecycle()
    if (text.isNotEmpty()) Text(text, Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Times the page's loads: into the [EventLog] (the first of each page, then only slow ones, failures and stalls), and with "Show timings" on also on the screen: "Loading…" while the page is busy, then how long it took (or that it ended in an error), also in Logcat ("loaded <page> <ms> ms" or "failed ...", tag Timings; scripts/random_walk.sh waits
 * for it). The time counts from the page being opened, or from it turning busy again, to the later of the page's busy state clearing and the GPU's last frame. A layer
 * read on its own that arrives after that is not counted.
 */
@Composable
internal fun LoadFlag(page: String, busy: Boolean, failed: Boolean, modifier: Modifier = Modifier) {
    var show by remember { mutableStateOf(AppContainer.prefs.getBoolean("show_timings", false)) }
    DisposableEffect(Unit) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key -> if (key == "show_timings") show = p.getBoolean(key, false) }
        AppContainer.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { AppContainer.prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var since by remember(page) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var took by remember(page) { mutableStateOf<Long?>(null) }
    var first by remember(page) { mutableStateOf(true) }
    LaunchedEffect(page, busy, failed) {
        if (busy) {
            if (took != null) { since = SystemClock.elapsedRealtime(); took = null }
            delay(STALL_MS)
            EventLog.add("$page: still loading after ${STALL_MS / 1000} s")
        } else {
            val idle = SystemClock.elapsedRealtime()
            delay(SETTLE_MS)         // (a page is briefly idle between one part of a load and the next)
            if (took == null) {
                // the data is in; wait for the GPU to finish drawing it (a playing loop draws all the time: given up after a while)
                var drawn = Timings.drawnSince(SETTLE_MS)
                while (drawn == null && SystemClock.elapsedRealtime() - idle < DRAW_LIMIT_MS) { delay(100); drawn = Timings.drawnSince(SETTLE_MS) }
                val millis = maxOf(idle, drawn ?: SystemClock.elapsedRealtime()) - since
                took = millis.coerceAtLeast(0)
                val loaded = maxOf(idle, drawn ?: idle) - since          // (a playing loop never stops drawing: then only the data counts)
                if (failed || first || loaded >= SLOW_MS) EventLog.add("$page: ${if (failed) "failed" else "loaded"} after %.1f s".format(java.util.Locale.US, loaded / 1000.0))
                first = false
                android.util.Log.d("Timings", "${if (failed) "failed" else "loaded"} $page $took ms")
            }
        }
    }
    if (!show) return
    // work that goes on after the page itself is in: a background task (Compare's scoring, a render), or MPAS runs not read in time for the frame
    val work by AppContainer.work.items.collectAsStateWithLifecycle()
    val mpasOut by Timings.mpasLeftOut.collectAsStateWithLifecycle()
    val more = listOfNotNull("still working".takeIf { work.any { !it.finished } }, "without MPAS".takeIf { mpasOut && page == "spc" })
    Text(
        (took?.let { (if (failed) "Failed after %.1f s" else "Loaded in %.1f s").format(it / 1000.0) } ?: "Loading…") + more.joinToString("") { " · $it" },
        modifier.navigationBarsPadding().padding(4.dp).background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiaryContainer,
    )
}

private const val SETTLE_MS = 1000L
private const val SLOW_MS = 10_000L
private const val STALL_MS = 60_000L
private const val DRAW_LIMIT_MS = 30_000L
