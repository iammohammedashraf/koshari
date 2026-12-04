package com.instinctappsv8.koshari.ui.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * The last known bounds of every element that can open a destination, keyed by the same stable key
 * its shared bounds use. This is step 2 of the back resolution in docs/design/motion.md, section 2:
 * when the element that opened a destination has been disposed (list scrolled, list reloaded), back
 * still has somewhere real to go.
 *
 * It holds positions, not state: a value is only ever read to aim a transform, and a stale one is
 * corrected by the next layout pass of the same key. Main thread only.
 */
class MotionBoundsRegistry {

    private val recorded = LinkedHashMap<Any, Rect>()

    fun record(key: Any, bounds: Rect) {
        recorded[key] = bounds
    }

    fun boundsFor(key: Any): Rect? = recorded[key]

    fun forget(key: Any) {
        recorded.remove(key)
    }

    fun clear() {
        recorded.clear()
    }

    val size: Int get() = recorded.size
}

@Composable
fun rememberMotionBoundsRegistry(): MotionBoundsRegistry = remember { MotionBoundsRegistry() }

/** Records this element's bounds on every layout pass, so back can find it after it is gone. */
fun Modifier.recordMotionBounds(registry: MotionBoundsRegistry, key: Any): Modifier =
    onGloballyPositioned { coordinates -> registry.record(key, coordinates.boundsInRoot()) }
