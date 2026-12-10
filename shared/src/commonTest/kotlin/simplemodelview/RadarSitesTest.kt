package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RadarSitesTest {
    private fun site(id: String, lon: Double, lat: Double, status: String, last: String) =
        """{"geometry":{"type":"Point","coordinates":[$lon,$lat]},"properties":{"id":"$id","name":"$id site","latency":{"levelTwoLastReceivedTime":"$last"},"rda":{"properties":{"status":"$status"}}}}"""

    private val now = isoToEpoch("2026-12-10T18:00:00+00:00")!!
    private val text = """{"features":[${site("KINX", -95.56, 36.18, "Operate", "2026-12-10T17:58:00+00:00")},${site("KSRX", -94.36, 35.29, "Operate", "2026-12-10T17:59:00+00:00")},""" +
        """${site("KTLX", -97.28, 35.33, "Start-Up", "2026-12-10T17:59:00+00:00")},${site("KVNX", -98.13, 36.74, "Operate", "2026-12-10T16:00:00+00:00")},{"properties":{}}]}"""

    @Test fun readsTheSitesAndWhichAreWorking() {
        val sites = parseRadarSites(text)
        assertEquals(listOf("KINX", "KSRX", "KTLX", "KVNX"), sites.map { it.id })
        assertEquals(36.18, sites[0].lat); assertEquals(-95.56, sites[0].lon)
        assertEquals(listOf(true, true, false, false), sites.map { it.active(now) })   // KTLX not operating, KVNX's data two hours old
        assertTrue(parseRadarSites("not json").isEmpty())
    }

    @Test fun aFlaggedStormGetsTheClosestWorkingRadar() {
        val sites = parseRadarSites(text)
        // a storm next to KTLX (down) and KVNX (stale): the closest working one is KINX
        val near = StormTrack(35.4, -97.3, 10.0, 5.0, probTor = 30)
        val weak = StormTrack(35.4, -96.0, 10.0, 5.0, probTor = 4)
        val stronger = StormTrack(36.0, -95.0, 10.0, 5.0, probTor = 55)
        val checks = velocityChecks(listOf(near, weak, stronger), sites, 10, now)
        assertEquals(listOf(55, 30), checks.map { it.storm.probTor })
        assertEquals("KINX", checks[1].site.id)
        assertEquals(distanceKm(35.4, -97.3, 36.18, -95.56), checks[1].km, 1e-9)
        assertTrue(velocityChecks(listOf(near), sites, 0, now).isEmpty())          // off
    }

    @Test fun distancesAreGreatCircleKilometers() {
        assertEquals(111.19, distanceKm(35.0, -97.0, 36.0, -97.0), 0.05)
    }

    @Test fun oneRowARadar() {
        val sites = parseRadarSites(text)
        val storms = listOf(StormTrack(36.0, -95.6, 1.0, 1.0, probTor = 20), StormTrack(35.3, -94.4, 1.0, 1.0, probTor = 40), StormTrack(36.3, -95.5, 1.0, 1.0, probTor = 35))
        val groups = radarGroups(velocityChecks(storms, sites, 10, now))
        assertEquals(listOf("KSRX", "KINX"), groups.map { it.site.id })        // KSRX's 40% first
        assertEquals(listOf(35, 20), groups[1].checks.map { it.storm.probTor })
        assertEquals(35, groups[1].topProbTor)
    }
}
