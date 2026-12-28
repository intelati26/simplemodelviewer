package io.github.intelati26.simplemodelview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import simplemodelview.BackupPrefs
import java.io.File

/** Every choice the app saves is either carried by a settings backup or listed here with why not: a new setting cannot be forgotten. */
class BackupKeysTest {
    private val notCarried = setOf(
        "wifi_only", "cache_mb", "contact_email", "favorites", "places",          // (fields of their own in the file)
        "asked_notifications", "contact_asked", "seen_alerts", "update_checked", "update_found", "analysis_choices_taken",          // (what this phone has been asked, seen or done)
        "synoptic_widget_time", "gpu_lines_test",          // (this phone's widgets and tests)
    )
    private val notCarriedStarts = listOf("severe_", "widget_open_")          // (kept per widget on this phone's home screen)

    @Test fun everySavedChoiceIsInTheBackupOrLeftOutOnPurpose() {
        val written = Regex("""\bput(?:Boolean|Int|String|Float|StringSet|Long)\(\s*"([^"$]+)(\$?)""")
        val keys = File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.flatMap { f -> written.findAll(f.readText()).map { it.groupValues[1] + if (it.groupValues[2].isEmpty()) "" else "x" } }.toSet()
        assertTrue("the sources were not found", keys.size > 50)
        assertEquals(emptyList<String>(), keys.filter { k -> k !in notCarried && notCarriedStarts.none { k.startsWith(it) } && BackupPrefs.specFor(k) == null }.sorted())
    }

    @Test fun aCrashReportHasNoPlace() {
        assertEquals("GET /x?lat=‹coordinate›&lon=‹coordinate›&n=5", CrashReport.scrub("GET /x?lat=36.4&lon=-94.21&n=5"))
        assertEquals("at ‹coordinates› for ‹email›", CrashReport.scrub("at 36.37,-94.21 for a.b@example.com"))
        assertEquals("translation=5 at Foo.kt:12", CrashReport.scrub("translation=5 at Foo.kt:12"))
    }
}
