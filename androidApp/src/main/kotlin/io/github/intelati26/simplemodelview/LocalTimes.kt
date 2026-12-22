// *****************************************************************************
// * This file is part of SPC REFS Mobile (derived from wxqt).  Licensed under the GNU General Public License v3.
// *****************************************************************************
package io.github.intelati26.simplemodelview

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
    fun day(epoch: Long): String = if (!on) simplemodelview.formatUtc(epoch) else text(epoch, "EEE h a z")
}
