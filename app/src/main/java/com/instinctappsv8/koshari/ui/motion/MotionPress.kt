package com.instinctappsv8.koshari.ui.motion

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role

/**
 * The two press paths of docs/design/motion.md, section 4. A surface takes exactly one of them, and
 * which one is decided by what the surface does, not by how it looks:
 *
 * - [navigationalPressSource] for a card or row that is the source of a container transform into a
 *   destination: the 0.97 press scale on [Motion.Press], and no Material indication on that surface.
 * - [ordinaryPressSource] for buttons, icon buttons, chips, navigation items, switches, checkboxes,
 *   radios, inline actions, and cards or rows that act without becoming the next destination: the
 *   platform's indication stays and no scale is added.
 *
 * Both keep click semantics, focus behaviour and the touch target the surface already had. A nested
 * actionable control inside a navigational card keeps its own path, because it is its own surface.
 *
 * Reduced motion is read, not assumed. [LocalReducedMotion] carries the system animation scale, and a
 * reduced surface gets its pressed state on the next frame with no interpolation, because the spring
 * is replaced by [snap] rather than trusted to collapse on its own. Ripple is never reintroduced
 * locally to compensate.
 */

/**
 * Whether motion is reduced, as the system animation scale says. `null` (the default) means "read the
 * platform"; a test or a preview can provide `true` or `false` to pin the behaviour.
 */
val LocalReducedMotion = staticCompositionLocalOf<Boolean?> { null }

/** The system animation scale, kept current while composed: zero means the user turned motion off. */
@Composable
fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    var reduced by remember { mutableStateOf(isAnimationScaleZero(context)) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = isAnimationScaleZero(context)
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}

private fun isAnimationScaleZero(context: Context): Boolean =
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) == 0f

/** The press scale for one surface, on [Motion.Press]. 1 when the surface is not pressed or is off. */
@Composable
fun rememberPressScale(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current ?: rememberSystemReducedMotion()
    return animateFloatAsState(
        targetValue = if (pressed && enabled) Motion.PressScale else 1f,
        animationSpec = if (reduced) snap() else Motion.Press,
        label = "pressScale",
    )
}

/**
 * A navigational source: press scale, no Material indication, click semantics kept.
 *
 * Use it on the surface that opens the destination. The transform itself is wired by the caller with
 * the shared bounds primitives, so the press and the transform read as one interaction.
 */
@Composable
fun Modifier.navigationalPressSource(
    onClick: () -> Unit,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = Role.Button,
): Modifier {
    val scale by rememberPressScale(interactionSource = interactionSource, enabled = enabled)
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onClick = onClick,
        )
}

/**
 * An ordinary control: the platform's indication stays, and no scale is added. It exists so a screen
 * names the path it is on instead of writing its own `clickable` and drifting.
 */
@Composable
fun Modifier.ordinaryPressSource(
    onClick: () -> Unit,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = Role.Button,
): Modifier = this.clickable(
    interactionSource = interactionSource,
    enabled = enabled,
    onClickLabel = onClickLabel,
    role = role,
    onClick = onClick,
)
