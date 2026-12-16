package com.instinctappsv8.koshari.macrobenchmark

import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
 *
 * The taps themselves live in Journey.kt, shared with the baseline-profile rule, and they do not
 * return until the tap has been sent: the checks below are only worth their names if the taps they
 * follow actually happened.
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
     * The tap helper's own contract, which the journey alone cannot show: an ordinary run cannot tell
     * a helper that taps from one that gives up quietly. The helper this replaced fails both of these,
     * because it returned after two attempts whether or not either of them dispatched anything.
     */
    @Test
    fun a_tap_that_cannot_be_sent_is_reported_rather_than_counted() {
        var attempts = 0
        val failure = runCatching {
            retryTap("Accounts", windowMillis = 200) { attempts++; false }
        }.exceptionOrNull()
        assertTrue(
            "the helper returned as though it had tapped a control it never found",
            failure is IllegalStateException,
        )
        assertTrue(
            "the failure does not name the control: ${failure?.message}",
            failure?.message.orEmpty().contains("Accounts"),
        )
        assertTrue("the helper gave up after $attempts attempts", attempts > 1)
    }

    /** A control that is replaced twice and then answers still gets its tap, rather than the run's. */
    @Test
    fun a_control_that_is_replaced_twice_still_gets_its_tap() {
        var attempts = 0
        retryTap("Accounts", windowMillis = 2_000) { attempts++; attempts > 2 }
        assertEquals("the tap was not taken on the third attempt", 3, attempts)
    }
}
