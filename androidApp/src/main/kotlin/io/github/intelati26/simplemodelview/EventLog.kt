package io.github.intelati26.simplemodelview

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * What went wrong (or was slow) without a crash: a page that failed, stalled or loaded, a server that did not answer, memory running short, the GPU giving up, why the last
 * run ended. A small private file that outlives the app's runs; Settings → Developer shows, copies and clears it, and nothing is sent. No places: a request is named by its
 * server, and by its file only where the files are the same for everyone ([describe]).
 */
object EventLog {
    private const val MAX_BYTES = 48 * 1024L
    private const val REPEAT_MS = 120_000L
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "event-log").apply { isDaemon = true } }
    @Volatile private var file: File? = null
    private val noted = HashMap<String, Pair<Long, Int>>()          // what was noted lately: when, and how often again since

    /** Opens the log and notes this start and how the run before it ended. */
    fun start(app: Context, version: String) {
        file = File(app.filesDir, "events.txt")
        writer.execute { runCatching { endOfLastRun(app)?.let { add(it) } }; add("App started, $version") }
    }

    /** Notes [text] with the time. The same thing again within [REPEAT_MS] is only counted, and the count is told the next time it is noted (no connection: every server fails, over and over). */
    @Synchronized
    fun add(text: String) {
        val t = System.currentTimeMillis()
        val before = noted[text]
        if (before != null && t - before.first < REPEAT_MS) { noted[text] = before.first to before.second + 1; return }
        if (noted.size > 100) noted.clear()
        noted[text] = t to 0
        val again = before?.second?.takeIf { it > 0 }?.let { " (and $it more since the last line of this)" }.orEmpty()
        val line = "${SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(t))} ${CrashReport.scrub(text).replace('\n', ' ').take(300)}$again\n"
        val f = file ?: return
        writer.execute { runCatching { f.appendText(line); if (f.length() > MAX_BYTES) f.writeText(trimmed(f.readText())) } }
    }

    /** The newest half of a log grown too long, from a whole line on. */
    internal fun trimmed(text: String): String = text.substring(text.length / 2).substringAfter('\n')

    /** The lines, newest first. (Reads the file: not on the main thread.) */
    fun lines(): List<String> = runCatching { file?.takeIf { it.exists() }?.readLines()?.asReversed() }.getOrNull().orEmpty()

    @Synchronized
    fun clear() { noted.clear(); val f = file ?: return; writer.execute { f.delete() } }

    /**
     * A failed request as the log names it, or null when it is not worth a line: "not there" (403, 404, 416) is how the pages ask whether a run is out yet. Only the server's
     * name, since an address can hold a place (a forecast office's grid, a sounding station, a map box); the file's name too on the servers that hold model and radar files.
     */
    internal fun describe(url: String, status: Int, error: String? = null): String? {
        if (status in 200..399 || status in listOf(403, 404, 416)) return null
        val host = url.substringAfter("://").substringBefore('/').substringBefore(':')
        val path = url.substringAfter("://").substringBefore('?').substringAfter('/', "").trimEnd('/')
        val name = if (host.endsWith(".amazonaws.com") || host == "nomads.ncep.noaa.gov" || host == "mrms.ncep.noaa.gov") path.substringAfterLast('/').ifEmpty { "listing" }.let { " " + it.take(80) } else ""
        return "Request failed (${if (status > 0) "HTTP $status" else error ?: "no answer"}): $host$name"
    }

    private fun endOfLastRun(app: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val exit = am.getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull() ?: return null
        val why = when (exit.reason) {
            ApplicationExitInfo.REASON_CRASH -> "a crash"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "a native crash"
            ApplicationExitInfo.REASON_ANR -> "the app not responding"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "the system needing memory"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "using too much of the phone"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "not starting up"
            else -> return null          // (closed by the user, updated, stopped by the system while idle: ordinary)
        }
        return "The run before ended ${SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(exit.timestamp))}: $why"
    }
}
