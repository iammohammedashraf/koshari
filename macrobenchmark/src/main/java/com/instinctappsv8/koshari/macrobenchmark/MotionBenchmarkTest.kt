package com.instinctappsv8.koshari.macrobenchmark

import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Step 4 of Entry 025: frame timing for the journey the motion lane records, reported by
 * [FrameTimingMetric] as P50/P90/P95/P99 frame duration and frame overrun.
 *
 * The journey is fixed and repeatable on purpose: launch warm, wait for the seeded account, move to
 * the other destination and back. Every iteration does the same three taps in the same order, so a
 * change in the numbers is a change in the app rather than in the script.
 *
 * Where the launch happens matters, and the lane got it wrong once. A launch in the setup block sits
 * outside the measured block, so its frames are missing from the numbers while the report still reads
 * like a launch measurement. The launch therefore happens here, as the first statement of the
 * measured block, so launch frames are in the percentiles. That is also the only version of this test
 * that has ever put the app on screen: with the launch left to setup, the first real run found no app
 * at all and failed on the seeded-account check below.
 *
 * Two honest limits. These are emulator numbers: they say whether a change made things better or
 * worse, and they never support a release smoothness claim. And the selectors are the English labels
 * because the job pins the app locale to en-US; a locale change fails this loudly rather than
 * silently measuring a journey that never left the first screen.
 */
@RunWith(AndroidJUnit4::class)
class MotionBenchmarkTest {

    @get:Rule
    val rule = MacrobenchmarkRule()

    // Only saves the wait: the gate's own record is the app's preference, which survives the process
    // kills between iterations. This says "the first iteration already walked it".
    private var onboardingPassed = false

    @Test
    fun accounts_to_statements_and_back() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        setupBlock = {
            // Only the starting position. The launch is the first thing in the measured block.
            pressHome()
            // F-125 puts the first-run gate in front of a fresh install, and this journey measures the
            // account list. The gate is walked here, once, in the setup block: outside the measured
            // block, and the flag it writes lives in the app's own preferences, so every measured
            // launch - the first one and the four after it - begins on the account list.
            if (!onboardingPassed) {
                passOnboarding()
                onboardingPassed = true
            }
        },
    ) {
        startActivityAndWait()
        check(device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 10_000)) {
            "the app never came up; nothing after this would be measuring the app"
        }
        // The seeded account is the proof the list rendered, not just the shell.
        check(device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)) {
            "the seeded account never appeared; the journey would measure an empty screen"
        }

        tap(STATEMENTS_TAB)
        tap(ACCOUNTS_TAB)

        check(device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)) {
            "the account list did not come back after the round trip"
        }
    }

    /**
     * Walks the first-run gate the way a user does. The probe for the account list comes first, so an
     * install that is already past the gate does not sit out the full wait for a button that is not
     * there.
     */
    private fun androidx.benchmark.macro.MacrobenchmarkScope.passOnboarding() {
        startActivityAndWait()
        if (!device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 3_000) &&
            device.wait(Until.hasObject(By.text(ONBOARDING_START)), 10_000)
        ) {
            clickText(ONBOARDING_START)
            device.waitForIdle()
            // The click is only half the work: the gate's record has to reach disk before the harness
            // kills the process, so the wait is for the screen the gate opens rather than a pause.
            check(device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 10_000)) {
                "the first-run gate did not open onto the account list"
            }
        }
        pressHome()
    }

    private fun androidx.benchmark.macro.MacrobenchmarkScope.tap(label: String) {
        check(device.wait(Until.hasObject(By.text(label)), 10_000)) { "no \"$label\" control on screen" }
        clickText(label)
        device.waitForIdle()
    }

    /**
     * A click that survives a tree swap. Compose replaces the whole hierarchy when the gate opens or
     * the destination changes, and a tap dispatched into a node that is replaced mid-gesture fails
     * with StaleObjectException even though the tap landed. Retrying is safe because the caller waits
     * for the screen it expects either way; without this the run died on the first-run gate's button.
     */
    private fun androidx.benchmark.macro.MacrobenchmarkScope.clickText(label: String) {
        repeat(2) {
            try {
                device.findObject(By.text(label))?.click()
                return
            } catch (_: androidx.test.uiautomator.StaleObjectException) {
                device.waitForIdle()
            }
        }
    }

    private companion object {
        const val PACKAGE = "com.instinctappsv8.koshari"
        const val ACCOUNTS_TAB = "Accounts"
        const val STATEMENTS_TAB = "Statements"
        const val SEEDED_ACCOUNT = "Cash"
        const val ONBOARDING_START = "Start"
    }
}
