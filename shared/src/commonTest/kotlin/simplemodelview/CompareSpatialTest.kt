package simplemodelview

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CompareSpatialTest {
    private val n = 120

    /** A round echo: [peak] dBZ at the center, falling [slope] dBZ a cell, no echo (-10) past 10 dBZ. */
    private fun bump(cx: Int, cy: Int, peak: Float, slope: Float): FloatArray = FloatArray(n * n) {
        val d = hypot((it % n - cx).toDouble(), (it / n - cy).toDouble()).toFloat()
        val v = peak - slope * d
        if (v >= 10f) v else -10f
    }

    @Test fun anIdenticalFieldIsPerfectAtEveryScale() {
        val f = bump(60, 60, 50f, 2f)
        val radii = intArrayOf(0, 2, 5)
        val curve = CompareSpatial.fssCurve(f, f, n, n, 30.0, radii)
        for (c in curve) assertEquals(1.0, c.fss, 1e-12)
        assertEquals(0, CompareSpatial.usefulScale(curve, radii))
    }

    @Test fun aMissedPlaceGainsSkillWithTheScaleAndTheUsefulScaleIsFound() {
        val obs = bump(40, 60, 50f, 2f)
        val model = bump(64, 60, 50f, 2f)           // 24 cells east: the 30 dBZ echoes (10 cells across) do not touch
        val radii = intArrayOf(0, 3, 6, 9, 12, 15, 18, 24, 30)
        val curve = CompareSpatial.fssCurve(model, obs, n, n, 30.0, radii)
        assertEquals(0.0, curve[0].fss, 1e-12)
        for (k in 1 until curve.size) assertTrue(curve[k].fss >= curve[k - 1].fss - 1e-12, "the score does not fall as the scale grows")
        val useful = CompareSpatial.usefulScale(curve, radii)
        assertTrue(useful in 12..30, "useful scale $useful")      // about the miss distance
        assertTrue(curve[0].obsFraction > 0.0 && curve[0].obsFraction < 0.05)
    }

    @Test fun aWetModelScoresLowAtTheSameThresholdAndWellOnPlacement() {
        val obs = bump(60, 60, 50f, 2f)             // 30 dBZ out to 10 cells
        val model = bump(60, 60, 50f, 1f)           // the same center, 30 dBZ out to 20 cells: four times the area
        val plain = CompareSpatial.fss(model, obs, n, n, 30.0, 2)
        val (placed, t) = CompareSpatial.placementFss(model, obs, n, n, 30.0, 2)
        assertTrue(plain.fss < 0.5, "plain ${plain.fss}")
        assertTrue(placed.fss > 0.95, "placement ${placed.fss}")
        assertTrue(abs(t - 40.0) < 1.0, "the model's 40 dBZ contour is the radar's 30 dBZ area: $t")
        assertTrue(placed.modelEvents.toDouble() / placed.obsEvents in 0.9..1.1)
    }

    @Test fun noRadarEventMeansNoMatchedThreshold() {
        val none = FloatArray(n * n) { -10f }
        assertEquals(Double.POSITIVE_INFINITY, CompareSpatial.matchedThreshold(bump(60, 60, 50f, 2f), none, 30.0))
        assertEquals(0, CompareSpatial.obsEvents(bump(60, 60, 50f, 2f), none, 30.0))
    }

    @Test fun theRadarAloneDecidesTheEventCount() {
        val obs = bump(60, 60, 35f, 2f)             // 30 dBZ only out to 2.5 cells: a handful
        val model = bump(60, 60, 60f, 0.5f)         // a huge 30 dBZ area
        val radar = CompareSpatial.obsEvents(model, obs, 30.0)
        assertTrue(radar < CompareScore.MIN_EVENTS, "radar events $radar")
        assertTrue(CompareSpatial.fss(model, obs, n, n, 30.0, 2).modelEvents > CompareScore.MIN_EVENTS)
    }

    @Test fun salSeesAmountAndPlaceApart() {
        val obs = bump(40, 60, 50f, 2f)
        val moved = bump(70, 60, 50f, 2f)
        val a = CompareSpatial.sal(moved, obs, n, n)!!
        assertTrue(abs(a.amplitude) < 0.02, "same rain, other place: ${a.amplitude}")
        assertTrue(abs(a.location - 30.0 / hypot(119.0, 119.0)) < 0.01, "location ${a.location}")
        val wet = CompareSpatial.sal(bump(40, 60, 50f, 1f), obs, n, n)!!
        assertTrue(wet.amplitude > 0.5 && wet.location < 0.01, "wet ${wet.amplitude} ${wet.location}")
        assertEquals(null, CompareSpatial.sal(FloatArray(n * n) { -10f }, obs, n, n))
    }
}
