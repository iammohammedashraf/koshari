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
 *
 * The journey and its taps are the ones in Journey.kt, shared with the frame-timing rule: the profile
 * this generates is only the journey it claims if the taps it follows actually happened.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun profile() = rule.collect(
        packageName = PACKAGE,
    ) {
        // F-125: a fresh install opens on the onboarding. Walk it here, before the journey the profile
        // is for, so the profile describes the account list rather than the first-run chooser.
        passOnboarding()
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
}
