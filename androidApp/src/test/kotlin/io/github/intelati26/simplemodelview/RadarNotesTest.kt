package io.github.intelati26.simplemodelview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import simplemodelview.AlertKind
import simplemodelview.MrmsFile
import simplemodelview.OutlookType

/** What the radar page says is missing: a layer that could not be read must not look like a quiet map. */
class RadarNotesTest {
    private val files = listOf(MrmsFile("a", 100, null, 0), MrmsFile("b", 200, null, 0))
    private val newest = MrmsState(files = files, index = 1)

    private fun lines(s: MrmsState, outlook: OutlookState = OutlookState(), lightning: LightningState = LightningState(), probSevere: ProbSevereState = ProbSevereState(), storms: StormMotionState = StormMotionState(), extras: MapExtrasState = MapExtrasState()) =
        unreadLayers(s, outlook, lightning, probSevere, storms, extras) { "day1" }

    @Test fun nothingWrongSaysNothing() {
        assertEquals(emptyList<String>(), lines(newest))
        // a remark is not a failure, nor is a note of a layer that is off
        assertEquals(emptyList<String>(), lines(newest, probSevere = ProbSevereState(enabled = true, note = "No storm outlines"), storms = StormMotionState(enabled = true, note = "No moving storms"), extras = MapExtrasState(note = "x"), lightning = LightningState(note = "x")))
    }

    @Test fun warningsNotReadAreSaidWhereTheyBelong() {
        val s = newest.copy(alertKinds = setOf(AlertKind.Warning, AlertKind.Watch), alertNote = "Watches and warnings could not be read", alertsUnread = setOf(AlertKind.Warning))
        assertEquals(listOf("Watches and warnings could not be read."), lines(s))
        assertEquals(listOf("Warnings of this time could not be read."), lines(s.copy(index = 0)))
        assertEquals(emptyList<String>(), lines(s.copy(index = 0, playing = true)))
        assertEquals(emptyList<String>(), lines(s.copy(alertKinds = emptySet())))
    }

    @Test fun theLayersNotReadAreNamed() {
        val outlook = OutlookState(type = OutlookType.Categorical, notes = mapOf("day1" to "HTTP 503"))
        assertEquals(listOf("Could not be read: outlook, ProbSevere, storm reports."), lines(newest, outlook, probSevere = ProbSevereState(enabled = true, failed = true, note = "x"), extras = MapExtrasState(reports = true, note = "x")))
        assertEquals(emptyList<String>(), lines(newest, outlook.copy(notes = mapOf("day3" to "x"))))
    }

    @Test fun aMissingFieldIsSaidHoweverItIsSpelled() {
        assertTrue(saysMissing("RTMA 21:00Z  \u00B7  no dewpoint"))
        assertTrue(saysMissing("No Rotation data near this time"))
        assertTrue(saysMissing("Hail 21:00Z  (1 without data)"))
        assertFalse(saysMissing("RTMA 21:00Z  \u00B7  500 mb REFS 12Z +6 h"))
    }
}
