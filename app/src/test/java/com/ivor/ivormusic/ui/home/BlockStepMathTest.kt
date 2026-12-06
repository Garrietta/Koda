package com.ivor.ivormusic.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BlockStepMathTest {

    private val slot = 300f
    private val gap = 10f

    @Test
    fun theTwoBlocksInViewAreWhole() {
        assertEquals(StepWindow(0f, 300f), stepWindow(0f, slot, gap))
        assertEquals(StepWindow(310f, 610f), stepWindow(1f, slot, gap))
        assertEquals(null, stepWindow(-1f, slot, gap))
        assertEquals(null, stepWindow(2f, slot, gap))
    }

    @Test
    fun theTopBlockClosesIntoTheTopEdge() {
        val half = stepWindow(-0.5f, slot, gap)!!
        assertEquals(0f, half.top, 0f)
        // One gap above the block rising into the top slot.
        assertEquals(145f, half.bottom, 1e-3f)
        assertTrue(stepWindow(-0.999f, slot, gap) == null)
    }

    @Test
    fun theNextBlockOpensUpFromTheFoot() {
        val half = stepWindow(1.5f, slot, gap)!!
        assertEquals(610f, half.bottom, 1e-3f)
        assertEquals(465f, half.top, 1e-3f)
    }

    @Test
    fun withRoomBelowTheNextBlockComesUpFromTheScreensFoot() {
        val rising = stepWindow(1.5f, slot, gap, foot = 760f)!!
        assertEquals(465f, rising.top, 1e-3f)
        assertEquals(760f, rising.bottom, 1e-3f)
        // Still whole and in place in the bottom slot, with the room below free.
        assertEquals(310f, stepWindow(1f, slot, gap, foot = 760f)!!.top, 1e-3f)
        // And faded out entirely by the time it leaves the foot.
        assertEquals(0f, stepFade(2f), 1e-6f)
    }

    @Test
    fun theWindowsTileTheBoxWithOneGapBetweenThem() {
        var shown = 0f
        while (shown <= 1f) {
            // Blocks 0, 1 and 2 as the steps go from 0 to 1.
            val windows = (0..2).mapNotNull { stepWindow(it - shown, slot, gap) }
            for (k in 0 until windows.size - 1) {
                assertEquals("at $shown", gap, windows[k + 1].top - windows[k].bottom, 1e-3f)
            }
            assertEquals(0f, windows.first().top, 0.5f)
            assertEquals(2 * slot + gap, windows.last().bottom, 1e-3f)
            shown += 0.05f
        }
    }

    @Test
    fun aClosingBlockFadesBackAndAnOpeningOneComesUpFaint() {
        assertEquals(1f, stepFade(0f), 0f)
        assertEquals(1f, stepFade(1f), 0f)
        assertTrue(stepFade(-0.5f) < 1f)
        assertTrue(stepFade(1.9f) < stepFade(1.2f))
    }

    @Test
    fun theBlocksFollowTheFingerBetweenTheEnds() {
        assertEquals(0f, stepEdge(0f, 4), 0f)
        assertEquals(2.37f, stepEdge(2.37f, 4), 0f)
        assertEquals(4f, stepEdge(4f, 4), 0f)
    }

    @Test
    fun pastAnEndTheyGiveLessAndLess() {
        val little = -stepEdge(-0.05f, 4)
        val more = -stepEdge(-0.5f, 4)
        val far = -stepEdge(-5f, 4)
        assertTrue(little > 0f && little < 0.05f)
        assertTrue(more > little && more < 0.5f)
        assertTrue(far > more && far <= STEP_EDGE_MOST)
        // The same at the far end.
        assertEquals(4f + more, stepEdge(4.5f, 4), 1e-6f)
        // Each further stretch of travel gives less than the one before.
        val first = -stepEdge(-0.25f, 4)
        val second = -stepEdge(-0.5f, 4) - first
        assertTrue(second < first)
    }

    @Test
    fun aFingerCatchingTheBlocksPastAnEndDoesNotMoveThem() {
        for (shown in listOf(-0.12f, -0.03f, 0f, 1.7f, 4f, 4.02f, 4.1f)) {
            val raw = stepUnedge(shown, 4)
            assertEquals("at $shown", shown, stepEdge(raw, 4), 1e-4f)
        }
    }

    @Test
    fun aSlowReleaseSettlesOnTheNearerStep() {
        assertEquals(2, releaseTarget(2.3f, 0.2f, 5))
        assertEquals(3, releaseTarget(2.6f, -0.5f, 5))
        assertEquals(2, releaseTarget(2f, 0f, 5))
    }

    @Test
    fun aFlickGoesOnToTheNextStepHoweverShort() {
        assertEquals(3, releaseTarget(2.05f, 2f, 5))
        assertEquals(1, releaseTarget(1.95f, -2f, 5))
        // Released on a step exactly, a flick still moves one.
        assertEquals(3, releaseTarget(2f, STEP_FLICK, 5))
        assertEquals(1, releaseTarget(2f, -STEP_FLICK, 5))
    }

    @Test
    fun aHardFlingCarriesOnFurtherButStaysWithinTheSteps() {
        val one = releaseTarget(1.1f, 3f, 8)
        val far = releaseTarget(1.1f, 12f, 8)
        assertEquals(2, one)
        assertTrue(far > one)
        assertEquals(8, releaseTarget(7.6f, 12f, 8))
        assertEquals(0, releaseTarget(0.4f, -12f, 8))
        // Absurd speeds are taken as the fastest there is.
        assertEquals(far, releaseTarget(1.1f, 400f, 8))
        // Released beyond an end, the blocks come back to it.
        assertEquals(0, releaseTarget(-0.1f, -3f, 8))
        assertEquals(8, releaseTarget(8.1f, 0f, 8))
    }

    @Test
    fun withOneStepThereIsNowhereElseToGo() {
        assertEquals(0, releaseTarget(0.3f, 10f, 0))
        assertEquals(0, releaseTarget(-0.1f, -10f, 0))
    }

    @Test
    fun theSpringStartsAtTheFingersSpeedButBouncesOffTheEnds() {
        assertEquals(3f, carriedVelocity(3f, target = 2, last = 5), 0f)
        assertEquals(-3f, carriedVelocity(-3f, target = 2, last = 5), 0f)
        assertTrue(carriedVelocity(40f, target = 2, last = 5) < 40f)
        // Pointing past the first or last step, it starts slower.
        assertTrue(abs(carriedVelocity(-3f, target = 0, last = 5)) < 3f)
        assertTrue(abs(carriedVelocity(3f, target = 5, last = 5)) < 3f)
        // Pointing back into the steps from beyond an end, it keeps its speed.
        assertEquals(3f, carriedVelocity(3f, target = 0, last = 5), 0f)
    }

    @Test
    fun theSpringIsBouncyOverOneStepAndFirmerOverSeveral() {
        assertEquals(STEP_DAMPING, stepDamping(0.4f), 0f)
        assertEquals(STEP_DAMPING, stepDamping(-1f), 0f)
        assertTrue(stepDamping(2f) > stepDamping(1f))
        assertTrue(stepDamping(-3f) > stepDamping(2f))
        assertEquals(stepDamping(3f), stepDamping(9f), 0f)
        assertTrue(stepDamping(9f) < 1f)
        // The swing past the step, as a share of the travel, times the
        // travel, stays about the size of one step's.
        fun swing(distance: Float): Float {
            val z = stepDamping(distance).toDouble()
            return (distance * kotlin.math.exp(-Math.PI * z / kotlin.math.sqrt(1 - z * z))).toFloat()
        }
        assertTrue(swing(3f) <= swing(1f))
        assertTrue(swing(2f) <= swing(1f))
    }

    @Test
    fun theTickFallsHalfWayBetweenSteps() {
        assertEquals(2, nearestStep(2.49f))
        assertEquals(3, nearestStep(2.51f))
        assertEquals(0, nearestStep(-0.12f))
    }
}
