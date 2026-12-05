package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StormMotionTest {
    private fun feature(east: String, south: String) =
        """{"geometry":{"type":"Polygon","coordinates":[[[-95.0,36.0],[-94.8,36.0],[-94.8,36.2],[-95.0,36.2],[-95.0,36.0]]]},"properties":{"ID":"1","MOTION_EAST":"$east","MOTION_SOUTH":"$south"}}"""

    @Test
    fun readsMiddleAndMotionSouthPositive() {
        val storms = parseStormTracks("""{"features":[${feature("10", "-5")},${feature("0.5", "0")},{"properties":{}}]}""")
        assertEquals(1, storms.size)          // the slow one and the damaged one are left out
        val s = storms[0]
        assertEquals(36.1, s.lat, 1e-9)
        assertEquals(-94.9, s.lon, 1e-9)
        assertEquals(5.0, s.north)            // a negative southward motion is northward
        val later = s.after(60)
        assertEquals(36.1 + 18000 / 111320.0, later[0], 1e-9)
        assertTrue(later[1] > s.lon)
        assertTrue(parseStormTracks("not json").isEmpty())
    }

    @Test
    fun picksTheNearestFile() {
        val files = stormFiles("""<a href="MRMS_PROBSEVERE_20261205_194839.json">x</a><a href="MRMS_PROBSEVERE_20261205_195038.json">y</a>""")
        assertEquals(2, files.size)
        val newest = files.keys.max()
        assertEquals("MRMS_PROBSEVERE_20261205_195038.json", files[nearestStormTime(files.keys, newest + 90)])
        assertNull(nearestStormTime(files.keys, newest + 3600))
    }
}
