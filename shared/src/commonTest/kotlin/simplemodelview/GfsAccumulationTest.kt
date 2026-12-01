package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GfsAccumulationTest {
    /** A GRIB2 shell: the 16-byte indicator and a product section of [template] with a time range of [length] in [unit]. */
    private fun message(template: Int, unit: Int, length: Int): ByteArray {
        val section = ByteArray(58)
        section[3] = 58; section[4] = 4; section[8] = template.toByte(); section[48] = unit.toByte(); section[52] = length.toByte()
        return ByteArray(16) + section
    }

    @Test fun theTimeRangeOfAnAccumulation() {
        assertEquals(3, gribAccumulationHours(message(8, 1, 3)))
        assertEquals(48, gribAccumulationHours(message(8, 2, 2)))
        assertNull(gribAccumulationHours(message(0, 1, 3)))        // an instant field
        assertNull(gribAccumulationHours(ByteArray(10)))
    }

    @Test fun bucketIsTheShortAndTotalTheLong() {
        assertEquals(0, pickAccumulation(listOf(3, 9), "bucket")); assertEquals(1, pickAccumulation(listOf(3, 9), "total"))
        assertEquals(1, pickAccumulation(listOf(48, 6), "bucket")); assertEquals(0, pickAccumulation(listOf(48, 6), "total"))
        assertEquals(0, pickAccumulation(listOf(null, null), ""))
    }

    @Test fun everySurfaceProductCanBeAskedOfNomads() {
        for (p in GfsCatalog.surface) for (m in p.wanted) assertNotNull(gfsCropSpec(m), "${p.title}: ${m.variable} at ${m.level}")
    }
}
