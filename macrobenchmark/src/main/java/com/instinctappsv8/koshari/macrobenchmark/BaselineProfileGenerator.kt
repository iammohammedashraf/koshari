package com.instinctappsv8.koshari.macrobenchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Step 4 of Entry 025: baseline profile generation for the same journey the benchmark measures, so
 * the profile describes paths the app actually takes.
 *
 * The run is opt-in, driven by `androidx.benchmark.enabledRules=BaselineProfile`, and its output is
 * archived as an artifact. Committing the generated profile to the app is a separate reviewed change:
 * a profile nobody has looked at is not a profile the app should ship.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun profile() = rule.collect(
        packageName = PACKAGE,
    ) {
        pressHome()
        startActivityAndWait()
        // F-125: a fresh install opens on the onboarding. Walk it here, before the journey the profile
        // is for, so the profile describes the account list rather than the first-run chooser. The
        // probe for the account list comes first, so an install already past the gate skips the wait.
        if (!device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 3_000) &&
            device.wait(Until.hasObject(By.text(ONBOARDING_START)), 10_000)
        ) {
            clickText(ONBOARDING_START)
            device.waitForIdle()
            check(device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 10_000)) {
                "the first-run gate did not open onto the account list"
            }
        }
        pressHome()
        startActivityAndWait()
        // The waits are assertions, not pauses. A profile collected while the expected screen never
        // appeared would describe an empty screen, and the run would still look successful.
        check(device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)) {
            "the seeded account never appeared; a profile from this run would describe an empty screen"
        }
        tap(STATEMENTS_TAB)
        tap(ACCOUNTS_TAB)
        check(device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)) {
            "the account list did not come back after the round trip; the profile would be partial"
        }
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
     * for the screen it expects either way.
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
