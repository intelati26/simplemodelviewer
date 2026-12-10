package io.github.intelati26.simplemodelview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.core.content.edit

/** One place to mark on a map: a saved place (a dot) or the device's position (a dot inside a circle). */
data class LocationMark(val lat: Double, val lon: Double, val gps: Boolean)

/**
 * The persistent location markers every flat map can show: a dot for each saved place, a dot inside a circle for the GPS position (only while "My location" is on, so
 * the marker needs no permission of its own). A master switch and a check for each kind, and a check for exports (off: a shared picture has no marker). Preferences
 * "loc_marks", "loc_marks_saved", "loc_marks_gps" (on) and "loc_marks_export" (off). It only draws: nothing here looks at where you are for an alert.
 */
object LocationMarks {
    private val prefs get() = AppContainer.prefs
    var master: Boolean
        get() = prefs.getBoolean("loc_marks", true)
        set(v) { prefs.edit { putBoolean("loc_marks", v) } }
    var saved: Boolean
        get() = prefs.getBoolean("loc_marks_saved", true)
        set(v) { prefs.edit { putBoolean("loc_marks_saved", v) } }
    var gps: Boolean
        get() = prefs.getBoolean("loc_marks_gps", true)
        set(v) { prefs.edit { putBoolean("loc_marks_gps", v) } }
    var inExports: Boolean
        get() = prefs.getBoolean("loc_marks_export", false)
        set(v) { prefs.edit { putBoolean("loc_marks_export", v) } }

    /** What to mark now (empty when the master switch is off). */
    fun current(): List<LocationMark> {
        if (!master) return emptyList()
        val out = ArrayList<LocationMark>()
        if (saved) for (p in AppContainer.places.places.value) out += LocationMark(p.lat, p.lon, false)
        if (gps) LiveLocation.fix.value?.let { out += LocationMark(it.lat, it.lon, true) }
        return out
    }

    /** What an export draws: nothing unless the export check is on. */
    fun forExport(): List<LocationMark> = if (inExports) current() else emptyList()

    /** Called in a page's composition so it is drawn again when a place or the fix changes. */
    @Composable
    fun watch() {
        val a: List<*> by AppContainer.places.places.collectAsState()
        val b: Any? by LiveLocation.fix.collectAsState()
        a.size; b?.hashCode()
    }
}
