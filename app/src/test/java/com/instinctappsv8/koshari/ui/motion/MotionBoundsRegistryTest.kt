package com.instinctappsv8.koshari.ui.motion

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Step 2 of the back resolution (docs/design/motion.md, section 2): the bounds an element last
 * occupied, so a transform has a real target after the element is gone.
 */
class MotionBoundsRegistryTest {

    private val card = Rect(left = 16f, top = 200f, right = 360f, bottom = 320f)
    private val later = Rect(left = 16f, top = 120f, right = 360f, bottom = 240f)

    @Test
    fun anUnrecordedKeyHasNoBounds() {
        assertNull(MotionBoundsRegistry().boundsFor("account/1"))
    }

    @Test
    fun aRecordedKeyReturnsItsBounds() {
        val registry = MotionBoundsRegistry()
        registry.record("account/1", card)
        assertEquals(card, registry.boundsFor("account/1"))
    }

    @Test
    fun theLatestLayoutPassWins() {
        val registry = MotionBoundsRegistry()
        registry.record("account/1", card)
        registry.record("account/1", later)
        assertEquals(later, registry.boundsFor("account/1"))
        assertEquals(1, registry.size)
    }

    @Test
    fun keysAreIndependent() {
        val registry = MotionBoundsRegistry()
        registry.record("account/1", card)
        registry.record("account/2", later)
        assertEquals(card, registry.boundsFor("account/1"))
        assertEquals(later, registry.boundsFor("account/2"))
    }

    @Test
    fun forgettingOneKeyLeavesTheOthers() {
        val registry = MotionBoundsRegistry()
        registry.record("account/1", card)
        registry.record("account/2", later)
        registry.forget("account/1")
        assertNull(registry.boundsFor("account/1"))
        assertEquals(later, registry.boundsFor("account/2"))
    }

    @Test
    fun clearingRemovesEverything() {
        val registry = MotionBoundsRegistry()
        registry.record("account/1", card)
        registry.clear()
        assertEquals(0, registry.size)
        assertNull(registry.boundsFor("account/1"))
    }
}
