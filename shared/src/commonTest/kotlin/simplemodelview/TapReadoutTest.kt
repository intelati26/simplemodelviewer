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
}
