package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An empty outlook is "no risk" only where the outlook looks. */
class CoverageTest {
    @Test fun borderTownsAndIslandsAreCovered() {
        for ((lat, lon) in listOf(48.99 to -122.75, 48.60 to -93.41, 49.37 to -95.15, 46.50 to -84.35, 42.97 to -82.42, 42.33 to -83.05, 42.89 to -78.88, 43.26 to -79.04, 44.13 to -76.33, 47.36 to -68.33, 44.91 to -66.98,
            41.28 to -70.10, 35.25 to -75.53, 24.56 to -81.78, 24.63 to -82.87, 29.95 to -90.07, 25.90 to -97.50, 27.51 to -99.51, 29.56 to -104.37, 31.76 to -106.49, 31.34 to -109.55, 31.34 to -110.94, 32.54 to -117.03, 33.35 to -118.33, 40.44 to -124.41, 48.38 to -124.73))
            assertTrue(Coverage.outlooks(lat, lon), "$lat $lon")
    }

    @Test fun otherCountriesAndStatesAreNot() {
        for ((lat, lon) in listOf(43.65 to -79.38, 45.42 to -75.70, 45.50 to -73.57, 49.28 to -123.12, 49.90 to -97.14, 48.38 to -89.25, 45.27 to -66.06, 25.67 to -100.30, 29.07 to -110.96, 25.05 to -77.35, 23.10 to -82.40, 61.20 to -149.90, 21.31 to -157.86, 18.47 to -66.11, 51.50 to -0.12))
            assertFalse(Coverage.outlooks(lat, lon), "$lat $lon")
    }

    @Test fun warningsReachTheStatesAndTerritories() {
        for ((lat, lon) in listOf(35.2 to -97.4, 61.2 to -149.9, 58.3 to -134.4, 52.0 to 173.1, 21.31 to -157.86, 18.47 to -66.11, 13.47 to 144.75, -14.28 to -170.70)) assertTrue(Coverage.warnings(lat, lon), "$lat $lon")
        for ((lat, lon) in listOf(43.65 to -79.38, 60.72 to -135.06, 25.67 to -100.30, 51.50 to -0.12)) assertFalse(Coverage.warnings(lat, lon), "$lat $lon")
        assertTrue(Coverage.of(OutlookType.CpcTemp, 61.2, -149.9)); assertFalse(Coverage.of(OutlookType.Rainfall, 61.2, -149.9))
    }

    @Test fun theReadOutSaysSo() {
        assertEquals("SPC Day 1 categorical risk: does not cover this place", outlookReadout(OutlookChoice(1, OutlookType.Categorical), null, covered = false))
        assertEquals("SPC Day 1 categorical risk: no risk area here", outlookReadout(OutlookChoice(1, OutlookType.Categorical), null))
    }
}
