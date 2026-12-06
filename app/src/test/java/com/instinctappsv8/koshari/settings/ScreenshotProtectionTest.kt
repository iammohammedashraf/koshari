package com.instinctappsv8.koshari.settings

import android.app.Activity
import android.view.WindowManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-131: the switch has to reach the window, and turning it off has to reach it too.
 *
 * Asserted on the window's own flags rather than on the setting, because a setting that is stored
 * and never applied is exactly the defect this test exists to catch: the screen would draw a switch
 * that does nothing. The activity here is a bare one; the flag belongs to the window, not to the
 * app's own activity, so the behaviour can be proved without launching the ledger.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ScreenshotProtectionTest {

    private fun window() = Robolectric.buildActivity(Activity::class.java).setup().get().window

    private fun hasFlag(window: android.view.Window): Boolean =
        (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0

    @Test
    fun enabling_sets_the_secure_flag_on_the_window() {
        val w = window()
        ScreenshotProtection.applyTo(w, true)
        assertTrue(hasFlag(w))
        assertTrue(ScreenshotProtection.isEnabled(w))
    }

    @Test
    fun disabling_clears_the_flag_again() {
        val w = window()
        ScreenshotProtection.applyTo(w, true)
        ScreenshotProtection.applyTo(w, false)
        assertFalse(hasFlag(w))
        assertFalse(ScreenshotProtection.isEnabled(w))
    }

    @Test
    fun applying_the_same_value_twice_is_harmless() {
        val w = window()
        ScreenshotProtection.applyTo(w, true)
        ScreenshotProtection.applyTo(w, true)
        assertTrue(hasFlag(w))
        ScreenshotProtection.applyTo(w, false)
        ScreenshotProtection.applyTo(w, false)
        assertFalse(hasFlag(w))
    }
}
