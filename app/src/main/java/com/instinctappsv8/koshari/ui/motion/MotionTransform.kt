package com.instinctappsv8.koshari.ui.motion

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The container transform primitives of docs/design/motion.md, sections 2 and 7.
 *
 * The shared element API is experimental on the pinned Compose version (compose-bom 2026.11.01,
 * animation 1.13.0). The opt-in is declared on each function here, so the experimental surface is
 * visible and small; there is no module-wide opt-in and no independently versioned Compose artifact.
 * A screen uses these functions and never the experimental API directly.
 *
 * The key passed to every function is the stable identity of the thing being opened
 * (`account/<accountId>`, `statement/<accountId>/<date>`), never a list position or an instance.
 */

/** The layout that hosts shared bounds. One per app, above the navigation host. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MotionSharedTransitionLayout(
    modifier: Modifier = Modifier,
    content: @Composable SharedTransitionScope.() -> Unit,
) {
    SharedTransitionLayout(modifier = modifier) { this.content() }
}

/**
 * The container of a destination, or the card that opens it: the two ends of one transform.
 *
 * This is the default resize mode, `ResizeMode.scaleToBounds()`, where the destination's content is
 * scaled and never re-measured during the transition.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SharedTransitionScope.motionContainer(
    key: Any,
    animatedVisibilityScope: AnimatedVisibilityScope,
    modifier: Modifier = Modifier,
): Modifier = modifier.sharedBounds(
    sharedContentState = rememberSharedContentState(key = key),
    animatedVisibilityScope = animatedVisibilityScope,
    boundsTransform = Motion.BoundsSpring,
)

/**
 * The same container where the destination's content must reflow rather than scale: it asks for
 * `ResizeMode.RemeasureToBounds`, so the content is laid out again to the bounds the transform is
 * passing through instead of being scaled into them. That re-layout is the cost of the mode, so it is
 * only correct where the content genuinely cannot scale, and the reason is a parameter the call site
 * has to state (docs/design/motion.md, section 6).
 *
 * What this does not claim is how often Compose re-measures inside the mode. An earlier version of
 * this comment said "at a transition state change, not once per frame", which is a guarantee about
 * the animation framework's internals that nothing in this repository can check, so it is not
 * repeated here. There is no production call site today: the function exists for content that cannot
 * scale, and the first screen that needs it states its reason.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SharedTransitionScope.motionContainerRemeasuring(
    key: Any,
    animatedVisibilityScope: AnimatedVisibilityScope,
    reason: String,
    modifier: Modifier = Modifier,
): Modifier {
    require(reason.isNotBlank()) {
        "RemeasureToBounds needs a stated reason (docs/design/motion.md, section 6)"
    }
    return modifier.sharedBounds(
        sharedContentState = rememberSharedContentState(key = key),
        animatedVisibilityScope = animatedVisibilityScope,
        boundsTransform = Motion.BoundsSpring,
        resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
    )
}

/**
 * The hero content inside the container: the title, the amount, the thing the card was showing. It
 * travels with the container on the same transform instead of fading in separately.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SharedTransitionScope.motionHero(
    key: Any,
    animatedVisibilityScope: AnimatedVisibilityScope,
    modifier: Modifier = Modifier,
): Modifier = modifier.sharedElement(
    sharedContentState = rememberSharedContentState(key = key),
    animatedVisibilityScope = animatedVisibilityScope,
    boundsTransform = Motion.BoundsSpring,
)
