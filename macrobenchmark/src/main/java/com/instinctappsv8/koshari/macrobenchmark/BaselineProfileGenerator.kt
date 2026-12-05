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
        iterations = 3,
    ) {
        pressHome()
        startActivityAndWait()
        device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)
        tap(STATEMENTS_TAB)
        tap(ACCOUNTS_TAB)
        device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)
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
