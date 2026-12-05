package com.instinctappsv8.koshari.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.instinctappsv8.koshari.settings.AppSettings

/**
 * F-128: haptics, and the setting that turns them off.
 *
 * Two kinds only, because a vocabulary of buzzes is not worth inventing: [tap] for a navigation
 * move, [confirm] for something that was saved. Both are silent when the user has switched haptics
 * off, which is the whole point of holding the flag here rather than at each call site.
 */
class Haptics(
    private val feedback: HapticFeedback,
    private val enabled: Boolean,
) {
    fun tap() {
        if (enabled) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun confirm() {
        if (enabled) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
    }
}

@Composable
fun rememberHaptics(settings: AppSettings): Haptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback, settings.hapticsEnabled) { Haptics(feedback, settings.hapticsEnabled) }
}
