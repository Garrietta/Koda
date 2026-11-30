package com.ivor.ivormusic.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class BlockStepsTest {

    @Test
    fun stepToStaysWithinTheSteps() {
        val steps = HomeSteps().apply { count = 6 }
        steps.stepTo(9)
        assertEquals(4, steps.target)
        steps.stepTo(-2)
        assertEquals(0, steps.target)
    }

    @Test
    fun theBarTurnsIntoTheLastBlockOnTheLastStep() {
        val steps = HomeSteps().apply { count = 6; endsWithBar = true }
        assertEquals(4, steps.lastStep)
        kotlinx.coroutines.runBlocking { steps.position.snapTo(3f) }
        assertEquals(0f, steps.morph, 1e-6f)
        kotlinx.coroutines.runBlocking { steps.position.snapTo(3.5f) }
        assertEquals(0.5f, steps.morph, 1e-6f)
        kotlinx.coroutines.runBlocking { steps.position.snapTo(4f) }
        assertEquals(1f, steps.morph, 1e-6f)
        steps.endsWithBar = false
        assertEquals(0f, steps.morph, 1e-6f)
    }

    @Test
    fun aFingerHoldingTheBlocksIsWhereTheyAreDrawn() {
        val steps = HomeSteps().apply { count = 6 }
        kotlinx.coroutines.runBlocking { steps.position.snapTo(2f) }
        steps.fingerAt = 2.4f
        steps.held = true
        assertEquals(2.4f, steps.shown, 0f)
        steps.held = false
        assertEquals(2f, steps.shown, 0f)
    }
}
