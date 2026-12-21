package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VilGateTest {
    @Test fun rotationStaysOnlyNearACellWithVil() {
        val values = FloatArray(25) { 12f }
        val vil = FloatArray(25) { 0f }.also { it[0] = 3f; it[24] = 1.9f }   // top left holds water; bottom right is just under the limit
        MrmsCatalog.dropAwayFromVil(values, vil, columns = 5, radius = 1)
        val kept = values.indices.filterNot { values[it].isNaN() }
        assertEquals(listOf(0, 1, 5, 6), kept)
    }

    @Test fun eachTrackLengthTakesASwathThatCoversIt() {
        fun swath(id: String) = MrmsCatalog.vilGateId(MrmsCatalog.byId(id)!!)
        assertEquals("VIL_Max_120min_00.50", swath("RotationTrack60min_00.50"))
        assertEquals("VIL_Max_120min_00.50", swath("RotationTrack120min_00.50"))
        assertEquals("VIL_Max_1440min_00.50", swath("RotationTrack240min_00.50"))
        assertTrue(MrmsCatalog.byId("VIL_Max_1440min_00.50") != null)
        assertFalse(swath("MergedReflectivityQCComposite_00.50") != null)
    }
}
