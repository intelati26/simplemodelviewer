package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** SPC's Day 3-8 fire weather outlook as the NWS map service serves it (checked on the live service 2026-12-20: layers 7 and 8 for Day 3, three layers a day, probabilities by `dn`). */
class FireOutlookDaysTest {
    private val polygon = """{"type":"Polygon","coordinates":[[[-106.0,36.0],[-101.0,36.0],[-101.0,45.0],[-106.0,45.0],[-106.0,36.0]]]}"""
    private fun feature(dn: Int, label: String, geometry: String = polygon, extra: String = "") =
        """{"type":"Feature","properties":{"dn":$dn,"label":"$label","valid":"202612211200","expire":"202612221200","issue":"202612192155"$extra},"geometry":$geometry}"""

    @Test fun layersAreThreeADayFromDay3() {
        assertEquals(listOf(8, 7), FireOutlook.extendedLayers(3))
        assertEquals(listOf(11, 10), FireOutlook.extendedLayers(4))
        assertEquals(listOf(23, 22), FireOutlook.extendedLayers(8))
        assertEquals(emptyList(), FireOutlook.extendedLayers(2))
        assertEquals(emptyList(), FireOutlook.extendedLayers(9))
    }

    @Test fun theNextDayIsTriedBecauseTheFilesAreADayBehindUntilTheAfternoonIssue() {
        assertEquals(listOf(3, 4), FireOutlook.candidates(3))
        assertEquals(listOf(8), FireOutlook.candidates(8))
        assertEquals(emptyList(), FireOutlook.candidates(2))
    }

    @Test fun aWindsLayerWithAFortyPercentAreaIsOneShapeWithItsTimes() {
        val data = FireOutlook.parseExtended("""{"features":[${feature(40, "0.40")}]}""", 8)
        assertEquals(1, data.shapes.size)
        val shape = data.shapes[0]
        assertEquals("40% chance of critical fire weather", shape.title)
        assertEquals(5, shape.rank)
        assertEquals(1, shape.polygons.size)
        assertEquals(outlookTime("202612192155"), data.issued)
        assertEquals(outlookTime("202612211200"), data.valid)
        assertEquals(outlookTime("202612221200"), data.expires)
        assertNull(data.note)
    }

    @Test fun seventyPercentOutranksFortyAndTheColorsComeFromTheFileWhenItHasThem() {
        val data = FireOutlook.parseExtended("""{"features":[${feature(70, "0.70", extra = ",\"stroke\":\"#FF0000\",\"fill\":\"#FFA0A0\"")},${feature(40, "0.40")}]}""", 11)
        assertEquals(listOf(5, 8), data.shapes.map { it.rank })
        assertEquals(0xFF0000, data.shapes[1].color)
        assertEquals(0xFFA0A0, data.shapes[1].fill)
        assertNull(data.shapes[0].fill)
    }

    @Test fun theDryThunderstormLayerHasItsOwnNames() {
        val data = FireOutlook.parseExtended("""{"features":[${feature(10, "0.10")},${feature(40, "0.40")}]}""", 10)
        assertEquals(listOf("10% chance of dry thunderstorms", "40% chance of dry thunderstorms"), data.shapes.map { it.title })
        // the same dn on the winds layer is not a dry thunderstorm
        assertEquals(listOf("40% chance of critical fire weather"), FireOutlook.parseExtended("""{"features":[${feature(40, "0.40")}]}""", 11).shapes.map { it.title })
    }

    @Test fun aDayWithNoAreaGivesNoShapesAndSaysWhy() {
        val data = FireOutlook.parseExtended("""{"features":[${feature(0, "Probability Too Low")}]}""", 11)
        assertTrue(data.shapes.isEmpty())
        assertEquals("Probability Too Low", data.note)
        assertEquals(outlookTime("202612211200"), data.valid)
    }

    @Test fun damagedTextOrAnUnknownLevelGivesNoAreasAndNoException() {
        kotlin.test.assertFailsWith<RefsException> { FireOutlook.parseExtended("not json", 8) }
        assertTrue(FireOutlook.parseExtended("""{"features":[${feature(55, "0.55")},{"properties":null}]}""", 8).shapes.isEmpty())
        assertTrue(FireOutlook.parseExtended("""{"features":[${feature(40, "0.40", geometry = "null")}]}""", 8).shapes.isEmpty())
    }

    @Test fun mergingKeepsTheIssueTimeAndTheNoteOnlyWhenThereIsNoArea() {
        val winds = FireOutlook.parseExtended("""{"features":[${feature(0, "Probability Too Low")}]}""", 11)
        val dry = FireOutlook.parseExtended("""{"features":[${feature(0, "Probability Too Low")}]}""", 10)
        val empty = FireOutlook.merge(listOf(winds, dry))
        assertEquals("Probability Too Low", empty.note)
        assertNotNull(empty.issued)
        val some = FireOutlook.merge(listOf(FireOutlook.parseExtended("""{"features":[${feature(40, "0.40")}]}""", 11), dry))
        assertEquals(1, some.shapes.size)
        assertNull(some.note)
    }
}
