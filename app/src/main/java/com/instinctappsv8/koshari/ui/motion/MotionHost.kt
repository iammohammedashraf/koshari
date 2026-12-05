package com.instinctappsv8.koshari.ui.motion

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * The transition host of docs/design/motion.md, sections 2 and 7: one shared-transition layout that
 * wraps exactly the pair that transforms, a list and its detail, so the two can share bounds without
 * either inventing its own host.
 *
 * Scope: it is NOT placed around the whole app or around the form screens. Two reproductions on the
 * pinned versions (compose-bom 2026.11.01, API 29 emulator smoke lane) showed that hosting around the
 * Scaffold throws "performMeasureAndLayout called during measure layout", and hosting around the
 * screen content leaves the add-account form unable to close after Save. They are reproductions, not
 * a diagnosis; see PR 75. The host therefore goes around a list and its detail when that destination
 * exists, and nothing else.
 *
 * It provides the [SharedTransitionScope] the transform primitives need and the
 * [MotionBoundsRegistry] that back resolution reads, through [LocalMotionSharedTransitionScope] and
 * [LocalMotionBoundsRegistry]. Requiring the scope outside a host is an error, not a silent no-op.
 * Hosting shares no bounds until a screen opts in with a stable key.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MotionHost(
    modifier: Modifier = Modifier,
    registry: MotionBoundsRegistry = rememberMotionBoundsRegistry(),
    content: @Composable () -> Unit,
) {
    MotionSharedTransitionLayout(modifier = modifier) {
        CompositionLocalProvider(
            LocalMotionSharedTransitionScope provides this,
            LocalMotionBoundsRegistry provides registry,
        ) { content() }
    }
}

/** The host's shared transition scope. Null outside a [MotionHost]. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalMotionSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** The host's bounds registry. Null outside a [MotionHost]. */
val LocalMotionBoundsRegistry = staticCompositionLocalOf<MotionBoundsRegistry?> { null }

/** The scope a destination needs, or a clear failure if the screen is not under a [MotionHost]. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun requireMotionSharedTransitionScope(): SharedTransitionScope =
    checkNotNull(LocalMotionSharedTransitionScope.current) {
        "A container transform needs a MotionHost above it (docs/design/motion.md, section 7)"
    }
