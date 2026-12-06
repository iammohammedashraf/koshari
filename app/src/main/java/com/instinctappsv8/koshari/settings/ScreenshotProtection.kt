package com.instinctappsv8.koshari.settings

import android.view.Window
import android.view.WindowManager

/**
 * F-131: screenshot and screen-recording protection, as one flag on the window.
 *
 * Android exposes one mechanism for all of it: `FLAG_SECURE` keeps the window out of screenshots,
 * out of screen recordings and out of the recent-apps preview. There is no separate API for the
 * preview, so a screen that looks protected in a screenshot and leaks in the task switcher is a bug
 * this shape cannot have.
 *
 * It is a plain object with a window parameter rather than an activity extension so the behaviour
 * can be tested against a real window without launching the app's own activity.
 */
object ScreenshotProtection {

    /** Turn the protection on or off. Idempotent: applying the same value twice is harmless. */
    fun applyTo(window: Window, enabled: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (enabled) {
            window.setFlags(flag, flag)
        } else {
            window.clearFlags(flag)
        }
    }

    /** Whether the window currently carries the flag, which is what a test and a reader can check. */
    fun isEnabled(window: Window): Boolean =
        (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
}
