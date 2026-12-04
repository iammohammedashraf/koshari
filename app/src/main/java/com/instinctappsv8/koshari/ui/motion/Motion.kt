package com.instinctappsv8.koshari.ui.motion

import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * docs/design/motion.md, section 1: the app's motion tokens, in one place.
 *
 * PROVISIONAL TUNING VALUES. These are the starting point agreed for Phase 1, not a validated feel.
 * They are confirmed or replaced only against recordings on a real device at an effective 360dp
 * width, with frame timing from the motion lane behind the change. When that happens the edit is
 * here and nowhere else: no screen picks its own spring, duration or scale.
 */
object Motion {

    /** Card to destination, and the same spring on the way back. */
    val Container: SpringSpec<Float> = spring(ContainerDamping, ContainerStiffness)

    /** Press and release on a navigational surface. Fast, effectively no overshoot. */
    val Press: SpringSpec<Float> = spring(dampingRatio = 0.90f, stiffness = 700f)

    /** Sheets, list placement and content reveal inside a destination. No bounce. */
    val Gentle: SpringSpec<Float> = spring(dampingRatio = 1.0f, stiffness = 220f)

    /** The scale a pressed navigational surface sits at. */
    const val PressScale: Float = 0.97f

    /** Delay per item of a staggered reveal. */
    const val StaggerMillis: Int = 40

    /** Items past this index share this index's delay, so the last one is never late by seconds. */
    const val StaggerMaxIndex: Int = 5

    /** How far content travels while it reveals inside a destination. */
    val RevealTranslation: Dp = 8.dp

    /**
     * The delay for an item at [index] going in, or at its reversed index coming back out. The delay
     * belongs in the item's transition spec, so it is cancelled with the transition; it is never a
     * sleep before an animation starts.
     */
    fun staggerDelayMillis(index: Int): Int = StaggerMillis * index.coerceIn(0, StaggerMaxIndex)

    /** The container transform's bounds spring: the same values as [Container], on [Rect]. */
    val BoundsSpring: BoundsTransform = BoundsTransform { _, _ -> ContainerBounds }

    private const val ContainerDamping = 0.85f
    private const val ContainerStiffness = 380f

    private val ContainerBounds: SpringSpec<Rect> =
        spring(dampingRatio = ContainerDamping, stiffness = ContainerStiffness)
}
