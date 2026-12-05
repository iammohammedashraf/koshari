package com.instinctappsv8.koshari.macrobenchmark

import android.content.Context
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

    @Test
    fun accounts_to_statements_and_back() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        setupBlock = {
            // Only the starting position. The launch is the first thing in the measured block.
            pressHome()
            // F-125: a fresh install opens on the onboarding, and this journey measures the account
            // list. The flag is written before the app starts so every iteration begins on the same
            // screen, rather than the first one paying for a screen the rest never see. The names are
            // PrefsSettingsStore's (app/src/main/java/com/instinctappsv8/koshari/settings), which this
            // module cannot import; if they change, the seeded-account check below fails loudly.
            InstrumentationRegistry.getInstrumentation().targetContext
                .getSharedPreferences("koshari_settings", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("onboarding_done", true)
                .commit()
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

    private fun androidx.benchmark.macro.MacrobenchmarkScope.tap(label: String) {
        check(device.wait(Until.hasObject(By.text(label)), 10_000)) { "no \"$label\" control on screen" }
        device.findObject(By.text(label)).click()
        device.waitForIdle()
    }

    private companion object {
        const val PACKAGE = "com.instinctappsv8.koshari"
        const val ACCOUNTS_TAB = "Accounts"
        const val STATEMENTS_TAB = "Statements"
        const val SEEDED_ACCOUNT = "Cash"
    }
}
