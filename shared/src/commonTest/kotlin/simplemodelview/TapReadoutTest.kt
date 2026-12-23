package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class TapReadoutTest {
    @Test fun aLineToAKind() {
        val text = tapReadout("36.66N 94.41W   37.5 dBZ\nSPC Day 1: Marginal", listOf(
            TapValue("MESH_Max_60min_00.50", "1 h", null), TapValue("RotationTrack60min_00.50", "1 h (0-2 km)", "0"),
            TapValue("NLDN_CG_030min_AvgDensity_00.00", "30 min", null), TapValue("NLDN_CG_001min_AvgDensity_00.00", "1 min", null),
            TapValue("surface_t", "T", "56 F"),
        ))
        assertEquals("36.66N 94.41W   37.5 dBZ   · T: 56 F\nSPC Day 1: Marginal\nHail 1 h: none   · Rotation 1 h (0-2 km): 0\nStrikes: none within 8 km in 30 min", text)
    }

    @Test fun onlyTheStrikeWindowsWithStrikesAreListed() {
        val text = tapReadout("here", listOf(TapValue("NLDN_CG_030min_AvgDensity_00.00", "30 min", "0.2"), TapValue("NLDN_CG_001min_AvgDensity_00.00", "1 min", null)))
        assertEquals("here\nStrikes: 30 min 0.2", text)
    }

    @Test fun theSummaryHasShortNamesAndGathersWhatIsEmpty() {
        val head = "36.66N 94.41W   37.5 dBZ\n" + lightningReadout(90, "20:36Z")
        val full = tapReadout(head, listOf(TapValue("RotationTrack60min_00.50", "1 h (0-2 km)", null), TapValue("MESH_Max_60min_00.50", "1 h", "1.2 in"),
            TapValue("VIL_00.50", "Vertically Integrated Liquid", null), TapValue("NLDN_CG_030min_AvgDensity_00.00", "30 min", null)))
        assertEquals("LightningCast: 90% next hour (scan 20:36Z)", full.split('\n')[1])
        assertEquals("LCast: 90%   \u00B7 Hail 1 h: 1.2 in\nRot. 1 h, VIL, strikes: none", shortReadout(full.substringAfter('\n')))
    }

    @Test fun theSummaryKeepsAnUnknownLineAndNothingStaysNothing() {
        assertEquals("SPC Day 1: Marginal   \u00B7 LCast: <10%", shortReadout("SPC Day 1: Marginal\n" + lightningReadout(null, "20:36Z")))
        assertEquals("", shortReadout(""))
    }

    @Test fun theSummaryOfAStormIsItsChancesAndTheRadarToOpen() {
        val storm = "${STORM}Tor 3% \u00B7 Hail 20% \u00B7 Wind 50% \u00B7 any 55%\n${STORM_SHEAR}4.1, 3-6 km 5.0 (x10\u207B\u00B3 /s) \u00B7 52 dBZ \u00B7 open KJAX (22 km)"
        assertEquals("ProbW 50%   \u00B7 ProbH 20%   \u00B7 ProbTor 3%   \u00B7 PsV3 55%\nopen KJAX", shortReadout(storm))
    }

    @Test fun theSummaryLeavesOutARadarTooFarForVelocityAndTheRotationUnit() {
        assertEquals("", shortReadout("${STORM_SHEAR}1.0, 3-6 km 0.0 (x10\u207B\u00B3 /s) \u00B7 open KMLB (306 km)"))
        assertEquals("Rot. 1 h: 4", shortReadout("Rotation 1 h (0-2 km): 4 x10^-3 /s"))
    }
}
