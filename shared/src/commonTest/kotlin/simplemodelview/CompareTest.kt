package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CompareTest {
    private val cols = 60; private val rows = 40

    /** A field of -10 dBZ with a block of [dbz] at columns [x0], rows [y0] of size 8 x 8. */
    private fun blob(x0: Int, y0: Int, dbz: Float = 50f) = FloatArray(cols * rows) { i -> val x = i % cols; val y = i / cols; if (x in x0 until x0 + 8 && y in y0 until y0 + 8) dbz else -10f }

    @Test fun theCombinedScoreWeighsTheThresholdsThatHaveEnoughEcho() {
        val n = 60; val obs = FloatArray(n * n) { 0f }; val model = FloatArray(n * n) { 0f }
        // a 20 dBZ area both have, a 40 dBZ core only the radar has
        for (r in 10 until 50) for (c in 10 until 50) { obs[r * n + c] = 25f; model[r * n + c] = 25f }
        for (r in 25 until 35) for (c in 25 until 35) obs[r * n + c] = 40f
        val s = CompareScore.score(model, obs, n, n, fssRadius = 2)
        assertEquals(1.0, s.fssAt[0], 1e-9)                  // 10 dBZ
        assertEquals(1.0, s.fssAt[1], 1e-9)                  // 20
        assertEquals(0.0, s.fssAt[2], 1e-9)                  // 30: the core only the radar has
        assertEquals(0.0, s.fssAt[3], 1e-9)                  // 35
        assertTrue(s.fssAt[4].isNaN())                       // nothing reaches 45 dBZ: left out
        assertEquals((1.0 + 1.0 + 0.0 + 2 * 0.0) / 5.0, s.combined, 1e-9)   // weights 1-1-1-2-1 over the four that count
        assertEquals(0.0, CompareScore.missing().combined, 1e-9)
    }

    @Test fun aMissingFrameCountsAsZeroNotAsLeftOut() {
        fun at(fss: Double) = MatchScore(CompareScore.THRESHOLDS, DoubleArray(5), DoubleArray(5), fss, 0.0, 1, fssAt = DoubleArray(5) { fss })
        val full = MemberRank("full", 0, listOf(at(0.3), at(0.5), at(0.6)))
        val late = MemberRank("late", 1, listOf(CompareScore.missing(), at(0.5), at(0.6)))
        assertEquals(0.3667, late.headline, 1e-3)
        assertEquals("full", rankMembers(listOf(late, full)).first().name)
    }

    @Test fun aPerfectMatchScoresOne() {
        val s = CompareScore.score(blob(20, 10), blob(20, 10), cols, rows)
        assertEquals(1.0, s.csi[1], 1e-9); assertEquals(1.0, s.bias[1], 1e-9); assertEquals(1.0, s.fss, 1e-9); assertEquals(0.0, s.meanAbsError, 1e-9)
    }

    @Test fun aShiftedBlobMissesCellForCellButMatchesInANeighborhood() {
        val s = CompareScore.score(blob(20, 10), blob(40, 10), cols, rows)   // 20 cells apart: no overlap at all
        assertEquals(0.0, s.csi[1], 1e-9)
        val near = CompareScore.score(blob(20, 10), blob(24, 10), cols, rows)   // 4 cells apart: overlapping, and inside the 15-cell neighborhood
        assertTrue(near.csi[1] in 0.2..0.8, near.csi[1].toString())
        assertTrue(near.fss > 0.9, near.fss.toString())
        assertTrue(near.fss > s.fss)
    }

    @Test fun aModelWithTooMuchHasABiasOverOne() {
        val big = FloatArray(cols * rows) { i -> if (i % cols in 18 until 34 && i / cols in 8 until 24) 50f else -10f }
        val s = CompareScore.score(big, blob(20, 10), cols, rows)
        assertTrue(s.bias[1] > 3.0, s.bias[1].toString())
        assertEquals(64.0 / 256.0, s.csi[1], 1e-9)
    }

    @Test fun quietMapsHaveNoScoreAndMissingCellsAreLeftOut() {
        val quiet = FloatArray(cols * rows) { -10f }
        val s = CompareScore.score(quiet, quiet, cols, rows)
        assertTrue(s.fss.isNaN() && s.csi[1].isNaN() && s.meanAbsError.isNaN())
        val gone = blob(20, 10).also { for (i in 0 until cols * 20) it[i] = Float.NaN }   // the top half unusable
        assertEquals((rows - 20) * cols, CompareScore.score(blob(20, 10), gone, cols, rows).cells)
    }

    @Test fun aRegionScoresOnlyItsCells() {
        val s = CompareScore.score(blob(20, 10), blob(20, 10), cols, rows, intArrayOf(0, 0, 9, 9))
        assertEquals(100, s.cells)
    }

    @Test fun theDifferenceIsModelMinusRadarWhereThereIsAnEcho() {
        val d = CompareScore.difference(blob(20, 10, 40f), blob(20, 10, 55f))
        assertEquals(-15f, d[10 * cols + 21], 1e-6f)
        assertTrue(d[0].isNaN())   // no echo in either
    }

    @Test fun membersAreRankedByTheirMeanNeighborhoodScore() {
        fun sc(f: Double) = MatchScore(CompareScore.THRESHOLDS, DoubleArray(5), DoubleArray(5), f, 0.0, 1, fssAt = DoubleArray(5) { f })
        val ranked = rankMembers(listOf(MemberRank("a", 0, listOf(sc(0.5), sc(0.7))), MemberRank("b", 1, listOf(sc(0.9), null)), MemberRank("quiet", 2, listOf(sc(Double.NaN))), MemberRank("c", 3, listOf(sc(0.3)))))
        assertEquals(listOf("b", "a", "c", "quiet"), ranked.map { it.name })
    }

    @Test fun earlyTimesAreTheRunsFirstHoursThatRadarCovers() {
        val start = 1_000_000L
        val times = (0..10).map { start + it * 3600L }
        assertEquals(listOf(0, 1, 2, 3), earlyTimeIndices(start, times, start + 5 * 3600L))
        assertEquals(listOf(0, 1), earlyTimeIndices(start, times, start + 3600L + 60))
        assertEquals(3, nearestTimeIndex(times, start + 3 * 3600L + 100))
    }

    @Test fun aThresholdIsScoredOnTheRadarsEventsNotTheModels() {
        val n = 60; val obs = FloatArray(n * n) { -10f }; val model = FloatArray(n * n) { -10f }
        for (r in 10 until 50) for (c in 10 until 50) { obs[r * n + c] = 25f; model[r * n + c] = 25f }
        for (r in 25 until 35) for (c in 25 until 35) model[r * n + c] = 50f      // a core only the model has: a hundred cells at 45 dBZ
        val s = CompareScore.score(model, obs, n, n, fssRadius = 2)
        assertTrue(s.fssAt[4].isNaN(), "the radar has no 45 dBZ, so no member is scored there")
        assertTrue(s.fssAt[0] > 0.9)
    }

    @Test fun placementIgnoresHowMuchEchoTheModelHas() {
        val n = 80; val obs = FloatArray(n * n) { -10f }; val model = FloatArray(n * n) { -10f }
        // the same storm center, the model's four times too wide, falling off smoothly so a cutoff can match the radar's area
        for (i in obs.indices) {
            val d = kotlin.math.hypot((i % n - 40).toDouble(), (i / n - 40).toDouble()).toFloat()
            if (50f - 2f * d >= 10f) obs[i] = 50f - 2f * d
            if (50f - 1f * d >= 10f) model[i] = 50f - 1f * d
        }
        val s = CompareScore.score(model, obs, n, n, fssRadius = 2)
        assertTrue(s.combined < 0.6, "plain ${s.combined}")
        assertTrue(s.placement > 0.9, "placement ${s.placement}")
        assertTrue(s.biasConvective > 2.0, "bias ${s.biasConvective}")
        assertTrue(CompareScore.missing().placement == 0.0)
    }
}
