package io.github.intelati26.simplemodelview

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import androidx.core.content.edit
import java.io.File

/**
 * A crash the user can report: the uncaught exception is written to a private file; the next start offers to open a GitHub issue prefilled with it (the user sends it, so
 * the app needs no server). A native crash (the GPU driver, the C++ core) kills the process before any handler runs: Android keeps why the process ended
 * ([ApplicationExitInfo], Android 11+), and the next start reads that. Nothing about places or location goes in.
 */
object CrashReport {
    private const val ISSUES = "https://github.com/intelati26/simplemodelviewer/issues/new"
    private const val SEEN_EXIT = "crash_exit_seen"
    const val ENABLED = "crash_reports"

    fun enabled(): Boolean = AppContainer.prefs.getBoolean(ENABLED, true)

    /** A place's coordinates (a pair of decimals, as in a request address that an error message may repeat) and an email address are taken out of a report: it has no places or contact. */
    internal fun scrub(text: String): String = text
        .replace(Regex("-?\\d{1,3}\\.\\d{2,}\\s*,\\s*-?\\d{1,3}\\.\\d{2,}"), "‹coordinates›")
        .replace(Regex("(?i)\\b([a-z]*(?:lat|lon)(?:itude|gitude)?)=-?\\d+(?:\\.\\d+)?"), "$1=‹coordinate›")
        .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "‹email›")

    private fun file(app: Context) = File(app.filesDir, "last_crash.txt")
    /** The newest crash, kept after the next start has offered it (the offer takes [file]): Settings → Developer shows it until cleared. */
    private fun kept(app: Context) = File(app.filesDir, "kept_crash.txt")

    /** The newest crash of this install (when it happened, then the report), or null. Kept past the dialog's "Not now", so a crash that does not repeat is not lost. */
    fun last(app: Context): String? = kept(app).takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }
    fun clearLast(app: Context) { kept(app).delete() }
    private fun keep(app: Context, report: String) {
        runCatching { kept(app).writeText(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date()) + " (when it was offered)\n" + report) }
    }

    private fun header(app: Context): String {
        val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        return buildString {
            append("App ").append(info?.versionName ?: "?").append(" (").append(info?.let { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it) } ?: 0).append(") ").append(app.packageName).append('\n')
            append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            AppContainer.gpuFallbackReason?.let { append("GPU gave up: ").append(it).append('\n') }
        }
    }

    /** Keeps the next uncaught exception for the next start, then lets the system handle it as before. */
    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                if (enabled()) file(app).writeText(scrub(header(app) + "Thread ${thread.name}\n" + error.stackTraceToString()).take(6000))
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The report waiting from the last run, or null: an exception that was kept, else the reason Android gives for a native crash of the last run. */
    fun pending(app: Context): String? {
        if (!enabled()) return null
        file(app).takeIf { it.exists() }?.let { f -> return runCatching { f.readText() }.getOrNull()?.also { keep(app, it); f.delete() } }
        if (Build.VERSION.SDK_INT < 30) return null
        return runCatching {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val last = am.getHistoricalProcessExitReasons(app.packageName, 0, 5).firstOrNull { it.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE } ?: return null
            if (last.timestamp <= AppContainer.prefs.getLong(SEEN_EXIT, 0L)) return null
            AppContainer.prefs.edit { putLong(SEEN_EXIT, last.timestamp) }
            // the tombstone is binary, but its text (the signal, the library, the function names) reads straight out of it
            val trace = runCatching { last.traceInputStream?.use { it.readBytes() } }.getOrNull()?.let { b ->
                Regex("[\\x20-\\x7E]{8,}").findAll(String(b, Charsets.ISO_8859_1)).joinToString("\n") { it.value }.take(4500)
            }.orEmpty()
            scrub(header(app) + "Native crash: ${last.description.orEmpty()}\n" + trace).also { keep(app, it) }
        }.getOrNull()
    }

    /** Opens a new GitHub issue, titled and filled in from [report] (the page limits the address, so a long trace is cut). */
    fun send(context: Context, report: String) {
        val first = report.lineSequence().drop(1).firstOrNull().orEmpty()
        val body = "The app closed unexpectedly. What were you doing? (optional)\n\n```\n" + report.take(3200) + "\n```"
        val uri = ISSUES.toUri().buildUpon().appendQueryParameter("title", "Crash: " + first.take(60)).appendQueryParameter("body", body).build()
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
