package com.instinctappsv8.koshari.ui

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * F-128: the haptics setting is a real gate, not a stored value.
 *
 * The fake records what the app asked the phone to do, so "off" is proved by the absence of a call
 * rather than by a flag being read somewhere.
 */
class HapticsTest {

    private class Recording : HapticFeedback {
        val calls = mutableListOf<HapticFeedbackType>()
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            calls += hapticFeedbackType
        }
    }

    @Test
    fun with_haptics_on_a_tap_and_a_confirm_reach_the_phone() {
        val recording = Recording()
        val haptics = Haptics(recording, enabled = true)
        haptics.tap()
        haptics.confirm()
        assertEquals(2, recording.calls.size)
    }

    @Test
    fun with_haptics_off_nothing_reaches_the_phone() {
        val recording = Recording()
        val haptics = Haptics(recording, enabled = false)
        haptics.tap()
        haptics.confirm()
        assertEquals(emptyList<HapticFeedbackType>(), recording.calls)
    }
}
