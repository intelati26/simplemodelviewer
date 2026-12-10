package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StormMotionTest {
    private fun feature(east: String, south: String) =
        """{"geometry":{"type":"Polygon","coordinates":[[[-95.0,36.0],[-94.8,36.0],[-94.8,36.2],[-95.0,36.2],[-95.0,36.0]]]},"properties":{"ID":"1","MOTION_EAST":"$east","MOTION_SOUTH":"$south","ProbTor":"23","MAXLLAZ":"0.011","AVG_BEAM_HGT":"1.2"}}"""

    @Test
    fun readsMiddleAndMotionSouthPositive() {
        val storms = parseStormTracks("""{"features":[${feature("10", "-5")},${feature("0.5", "0")},{"properties":{}}]}""")
        assertEquals(2, storms.size)          // the damaged one is left out; the slow one is kept (it can still rotate) but gets no arrow
        assertTrue(storms[0].moving); assertTrue(!storms[1].moving)
        val s = storms[0]
        assertEquals(8, s.outline.size)       // four corners (the closing point dropped), as lat, lon pairs
        assertEquals(36.0, s.outline[0], 1e-9); assertEquals(-95.0, s.outline[1], 1e-9)
        assertEquals(36.1, s.lat, 1e-9)
        assertEquals(-94.9, s.lon, 1e-9)
        assertEquals(5.0, s.north)            // a negative southward motion is northward
        val later = s.after(60)
        assertEquals(36.1 + 18000 / 111320.0, later[0], 1e-9)
        assertTrue(later[1] > s.lon)
        assertEquals(23, s.probTor); assertEquals(0.011, s.lowShear); assertEquals(1.2, s.beamKm)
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
