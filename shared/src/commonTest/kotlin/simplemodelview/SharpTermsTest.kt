package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

/** The parts of the composite indices that fade between their limits; the expected numbers are worked by hand from SPC's and the NWS's published formulas. */
class SharpTermsTest {
    /** Everything at its unit value (1500 J/kg, 150 m2/s2, 20 m/s, low cloud base, little inhibition): 1. */
    private fun effective(cape: Double = 1500.0, srh: Double = 150.0, shear: Double = 20.0, lcl: Double = 500.0, cin: Double = -10.0) = SharpIndices.stpEffective(cape, srh, shear, lcl, cin)

    @Test fun aHigherCloudBaseFadesTheTornadoParameter() {
        assertEquals(1.0, effective(), 1e-9)
        assertEquals(0.75, effective(lcl = 1250.0), 1e-9)
        assertEquals(0.5, effective(lcl = 1500.0), 1e-9)
        assertEquals(0.25, effective(lcl = 1750.0), 1e-9)
    }

    @Test fun inhibitionFadesTheTornadoParameter() {
        assertEquals(0.5, effective(cin = -125.0), 1e-9)
        assertEquals(0.0, effective(cin = -250.0), 1e-9)
    }

    @Test fun strongShearCountsUpToThirtyMetersPerSecond() {
        assertEquals(1.25, effective(shear = 25.0), 1e-9)
        assertEquals(1.5, effective(shear = 45.0), 1e-9)
    }

    @Test fun theFixedLayerParameterFadesTheSameWay() {
        assertEquals(1.0, SharpIndices.stpFixed(1500.0, 500.0, 150.0, 20.0), 1e-9)
        assertEquals(0.75, SharpIndices.stpFixed(1500.0, 1250.0, 150.0, 20.0), 1e-9)
        assertEquals(0.0, SharpIndices.stpFixed(1500.0, 2100.0, 150.0, 20.0), 1e-9)
        assertEquals(0.0, SharpIndices.stpFixed(1500.0, 500.0, 150.0, 12.0), 1e-9)
        assertEquals(1.5, SharpIndices.stpFixed(1500.0, 500.0, 150.0, 45.0), 1e-9)
    }

    @Test fun dryAndVeryHumidAirCorrectTheHeatIndex() {
        assertEquals(94.12, SharpIndices.heatIndex(100.0, 10.0), 0.01)       // 94.75 before the dry correction
        assertEquals(91.99, SharpIndices.heatIndex(82.0, 90.0), 0.01)        // half a degree of it is the humid correction
    }
}
