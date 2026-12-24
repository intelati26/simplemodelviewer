// *****************************************************************************
// * This file is part of SPC REFS Mobile (derived from wxqt).  Licensed under the GNU General Public License v3.
// *****************************************************************************
package io.github.intelati26.simplemodelview

import androidx.compose.foundation.clickable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.edit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The times in the headers as UTC (the default) or as the phone's local time, switched by a tap on the times line. Run names and the delay line stay in UTC,
 * as the models and files are named by it.
 */
object LocalTimes {
    private var chosen by mutableStateOf<Boolean?>(null)
    val on: Boolean get() = chosen ?: AppContainer.prefs.getBoolean("local_times", false)

    fun toggle() {
        val next = !on
        AppContainer.prefs.edit { putBoolean("local_times", next) }
        chosen = next
    }

    private fun at(epoch: Long) = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault())
    private fun text(epoch: Long, pattern: String) = DateTimeFormatter.ofPattern(pattern, Locale.US).format(at(epoch))

    /** A clock time: "19:56Z", or "1:56 PM"; the date goes ahead of it when it is not [now]'s day. */
    fun clock(epoch: Long, now: Long? = null): String {
        if (!on) return simplemodelview.formatClock(epoch, now)
        val otherDay = now != null && at(epoch).toLocalDate() != at(now).toLocalDate()
        return text(epoch, if (otherDay) "MM-dd h:mm a" else "h:mm a")
    }

    /** A valid time: "Thu 01 Oct 21Z", or "Thu 3 PM CDT" (the date is left off: the line has no room for both). */
    fun day(epoch: Long): String {
        if (!on) return simplemodelview.formatUtc(epoch)
        // a week or more out, the weekday alone would name two days, so the date comes too
        val far = kotlin.math.abs(epoch - System.currentTimeMillis() / 1000) >= 6 * 86400L
        return text(epoch, (if (far) "EEE dd " else "EEE ") + hour(epoch) + " z")
    }

    /** The day a time falls on, to head a list: "Thu 01 Oct", in the chosen zone. */
    fun date(epoch: Long): String = if (!on) simplemodelview.formatUtc(epoch).substringBeforeLast(' ') else text(epoch, "EEE dd MMM")

    /** "3 PM", or "3:30 PM" where the time zone or the frame has minutes. */
    private fun hour(epoch: Long) = if (at(epoch).minute == 0) "h a" else "h:mm a"

    /** An alert's "issued …, until …" line in the chosen zone; a summary that says something else is left as it is. */
    fun alertSummary(shape: simplemodelview.AlertShape): String {
        if (!on || !(shape.summary.startsWith("issued ") || shape.summary.startsWith("until "))) return shape.summary
        val now = System.currentTimeMillis() / 1000
        return listOfNotNull(shape.issued?.let { "issued ${clock(it, now)}" }, shape.expires?.let { "until ${clock(it, now)}" }).joinToString(", ")
    }

    /** A forecast frame: its valid time and its lead after the run. */
    fun frame(file: simplemodelview.NbmFile): String = "${day(file.valid)}  (+${file.leadHours} h)"
}

/** A line of times that a tap switches between UTC and local: every header's time lines use this one, so they behave alike. */
internal fun Modifier.tapLocalTimes(): Modifier = clickable(onClickLabel = "Switch between UTC and local time") { LocalTimes.toggle() }
