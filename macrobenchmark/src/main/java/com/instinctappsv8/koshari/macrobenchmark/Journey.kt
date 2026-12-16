package com.instinctappsv8.koshari.macrobenchmark

import android.os.SystemClock
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until

/**
 * The journey both rules walk, in one place: the frame-timing rule and the baseline-profile rule used
 * to carry a copy each, so a fix to one would have left the other with the defect.
 *
 * The labels are the English strings because `ci/benchmark.sh` pins the app locale to en-US; a locale
 * change fails the journey loudly rather than silently measuring a screen it never left.
 */
internal const val PACKAGE = "com.instinctappsv8.koshari"
internal const val ACCOUNTS_TAB = "Accounts"
internal const val STATEMENTS_TAB = "Statements"
internal const val SEEDED_ACCOUNT = "Cash"
internal const val ONBOARDING_START = "Start"

/** How long a tap is retried for, and how long to wait between attempts. */
internal const val TAP_WINDOW_MILLIS: Long = 5_000
internal const val TAP_RETRY_PAUSE_MILLIS: Long = 20

/**
 * F-125: walks the first-run gate the way a user does, and ends on the home screen so the caller's
 * measured launch starts from the same place every time.
 *
 * The probe for the account list comes first, so an install that is already past the gate does not
 * sit out the full wait for a button that is not there.
 */
internal fun MacrobenchmarkScope.passOnboarding() {
    startActivityAndWait()
    if (!device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 3_000) &&
        device.wait(Until.hasObject(By.text(ONBOARDING_START)), 10_000)
    ) {
        tapWhenDispatched(ONBOARDING_START)
        device.waitForIdle()
        // The click is only half the work: the gate's record has to reach disk before the harness
        // kills the process, so the wait is for the screen the gate opens rather than a pause.
        check(device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 10_000)) {
            "the first-run gate did not open onto the account list"
        }
    }
    pressHome()
}

/** Waits for [label], taps it, and does not return until the tap has been sent. */
internal fun MacrobenchmarkScope.tap(label: String) {
    check(device.wait(Until.hasObject(By.text(label)), 10_000)) { "no \"$label\" control on screen" }
    tapWhenDispatched(label)
    device.waitForIdle()
}

/**
 * Taps [label] until a tap has actually gone out, and fails rather than returning having done
 * nothing.
 *
 * uiautomator resolves a control to an AccessibilityNodeInfo and reads it again when the tap is
 * dispatched. A Compose destination change rebuilds the semantics tree, so a control found a moment
 * earlier can be gone by the time the tap goes out, and `click()` then throws StaleObjectException
 * without dispatching anything at all. The journey used to catch that exception twice and return,
 * which is how this lane reported "the account list did not come back after the round trip" on two
 * heads while the app was still sitting on the statements screen: the tap it was waiting for had
 * never been sent. A tap that can return without tapping makes the check behind it meaningless.
 *
 * The retry is of the tap, not of the assertion. The journey still has to reach the account list with
 * the seeded account on it, and a list that genuinely does not come back still fails.
 */
internal fun MacrobenchmarkScope.tapWhenDispatched(label: String) {
    retryTap(label) {
        try {
            val node = device.findObject(By.text(label))
            if (node == null) {
                false
            } else {
                node.click()
                true
            }
        } catch (replaced: StaleObjectException) {
            // The control was replaced between being found and being tapped: look again.
            device.waitForIdle()
            false
        }
    }
}

/**
 * Runs [attempt] until it reports that a tap was sent, and throws naming [label] when the window
 * closes without one.
 *
 * [attempt] answers true only when it dispatched a tap. A control that could not be resolved, or a
 * tap the platform refused, is a false and is retried, which is the whole difference between this and
 * the helper it replaced: that one counted a control it never tapped as a control it had tapped.
 */
internal fun retryTap(label: String, windowMillis: Long = TAP_WINDOW_MILLIS, attempt: () -> Boolean) {
    val deadline = SystemClock.uptimeMillis() + windowMillis
    while (SystemClock.uptimeMillis() < deadline) {
        if (attempt()) return
        SystemClock.sleep(TAP_RETRY_PAUSE_MILLIS)
    }
    throw IllegalStateException(
        "could not tap \"$label\": every attempt in ${windowMillis}ms hit a control that had already been replaced",
    )
}
