package com.instinctappsv8.koshari.macrobenchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TEMPORARY reproduction harness for the benchmark lane's "the account list did not come back after
 * the round trip" failure. Not part of the fix; deleted before review.
 *
 * It walks the journey the lane walks - launch, the seeded account, the other destination and back -
 * with the helper the lane used to have and with the shared one it has now, and reports how many
 * round trips each one loses. Run it with
 * `-Pandroid.testInstrumentationRunnerArguments.reproRepeat=<n>`.
 */
@RunWith(AndroidJUnit4::class)
class TabTapReproTest {

    private val device: UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val repeat: Int =
        InstrumentationRegistry.getArguments().getString("reproRepeat")?.toIntOrNull() ?: 40

    private fun launchToAccounts() {
        device.executeShellCommand("am force-stop $PACKAGE")
        device.executeShellCommand("am start -W -n $PACKAGE/.MainActivity")
        device.waitForIdle()
        if (!device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 3_000) &&
            device.wait(Until.hasObject(By.text(ONBOARDING_START)), 10_000)
        ) {
            shippedClick(ONBOARDING_START)
            device.waitForIdle()
            check(device.wait(Until.hasObject(By.text(ACCOUNTS_TAB)), 10_000)) {
                "the first-run gate did not open onto the account list"
            }
        }
        check(device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)) { "no seeded account on screen" }
    }

    /** The helper the lane shipped before the fix: one attempt, and a control that went stale counts. */
    private fun shippedClick(label: String) {
        repeat(2) {
            try {
                device.findObject(By.text(label))?.click()
                return
            } catch (_: StaleObjectException) {
                device.waitForIdle()
            }
        }
    }

    private fun tapWith(label: String, shipped: Boolean) {
        check(device.wait(Until.hasObject(By.text(label)), 10_000)) { "no \"$label\" control on screen" }
        if (shipped) shippedClick(label) else tapWhenDispatched(device, label)
        device.waitForIdle()
    }

    private fun journey(shipped: Boolean, iterations: Int): Int {
        var lost = 0
        for (i in 0 until iterations) {
            launchToAccounts()
            tapWith(STATEMENTS_TAB, shipped)
            tapWith(ACCOUNTS_TAB, shipped)
            if (!device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)) {
                lost++
                println("REPRO iteration $i (shipped=$shipped): the account list did not come back after the round trip")
            }
        }
        println("REPRO shipped=$shipped iterations=$iterations lost=$lost")
        return lost
    }

    /** The helper the lane used to have, under the lane's conditions: animations on, same two taps. */
    @Test
    fun shipped_helper_journey() {
        val lost = journey(shipped = true, iterations = repeat)
        assertTrue("the shipped helper lost no round trip in $repeat, so nothing was reproduced", lost > 0)
    }

    /** The same journey with the shared helper, which cannot return without dispatching a tap. */
    @Test
    fun shared_helper_journey() {
        val lost = journey(shipped = false, iterations = repeat)
        assertEquals("the shared helper lost $lost of $repeat round trips", 0, lost)
    }

    /**
     * The mechanism, without needing the race: a control cached before the destination change cannot
     * be tapped afterwards, and the shipped helper reads that as a completed tap.
     */
    @Test
    fun a_cached_control_cannot_be_tapped_across_the_destination_change() {
        launchToAccounts()
        val chip = device.findObject(By.text(SHOW_ARCHIVED))
        checkNotNull(chip) { "no \"$SHOW_ARCHIVED\" chip on the account list" }
        tapWhenDispatched(device, STATEMENTS_TAB)
        var stale: Throwable? = null
        try {
            chip.click()
        } catch (e: StaleObjectException) {
            stale = e
        }
        println("REPRO cached chip still tappable after the destination change: ${stale == null}")
        assertTrue("the cached control was still tappable, so the stale path was not exercised", stale != null)
    }

    private companion object {
        const val SHOW_ARCHIVED = "Show archived"
    }
}
