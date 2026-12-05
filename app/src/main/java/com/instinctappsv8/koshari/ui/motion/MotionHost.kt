package com.instinctappsv8.koshari.ui.motion

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * The transition host of docs/design/motion.md, sections 2 and 7: one shared-transition layout above
 * the app's content, so any screen can become a container-transform destination without inventing
 * its own navigation or its own host.
 *
 * It provides two things to everything beneath it: the [SharedTransitionScope] the transform
 * primitives need, and the [MotionBoundsRegistry] that back resolution reads when a source element
 * is gone. A screen reads them through [LocalMotionSharedTransitionScope] and
 * [LocalMotionBoundsRegistry]; reading the scope outside a host is an error, not a silent no-op.
 *
 * Hosting changes nothing visible by itself: no element shares bounds until a screen opts in with a
 * stable key, and the existing tab arrangement is untouched.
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
