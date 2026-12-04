package com.instinctappsv8.koshari.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The tokens of docs/design/motion.md, section 1. These lock the numbers the spec names, so a change
 * to one of them is a deliberate edit here and in the document, not a drift.
 */
class MotionTokensTest {

    @Test
    fun staggerStartsAtZeroForTheFirstItem() {
        assertEquals(0, Motion.staggerDelayMillis(0))
    }

    @Test
    fun staggerAdvancesByOneUnitPerItem() {
        assertEquals(Motion.StaggerMillis, Motion.staggerDelayMillis(1))
        assertEquals(3 * Motion.StaggerMillis, Motion.staggerDelayMillis(3))
    }

    @Test
    fun staggerStopsGrowingAtTheCap() {
        assertEquals(Motion.StaggerMaxIndex * Motion.StaggerMillis, Motion.staggerDelayMillis(Motion.StaggerMaxIndex))
        assertEquals(Motion.staggerDelayMillis(Motion.StaggerMaxIndex), Motion.staggerDelayMillis(60))
    }

    @Test
    fun negativeIndexDoesNotDelayBackwards() {
        assertEquals(0, Motion.staggerDelayMillis(-4))
    }

    @Test
    fun pressScaleIsTheValueTheSpecNames() {
        assertEquals(0.97f, Motion.PressScale, 0.0f)
    }

    @Test
    fun theStaggerUnitAndCapAreTheValuesTheSpecNames() {
        assertEquals(40, Motion.StaggerMillis)
        assertEquals(5, Motion.StaggerMaxIndex)
    }
}
