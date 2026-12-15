package com.instinctappsv8.koshari.repro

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
 * It walks the same journey the lane walks - launch, the seeded account, the other destination and
 * back - with the shipped tap helper and with a tap that refuses to return until the tap has been
 * dispatched, and reports how many round trips each one loses.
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

    /** The shipped helper: one attempt, and a control that went stale is treated as tapped. */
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

    /** A tap that does not return until it has actually been dispatched. */
    private fun dispatchedTap(label: String) {
        val deadline = System.currentTimeMillis() + 5_000
        var last: Throwable? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                val node = device.findObject(By.text(label))
                if (node != null) {
                    node.click()
                    return
                }
            } catch (stale: StaleObjectException) {
                last = stale
            }
            device.waitForIdle()
            Thread.sleep(20)
        }
        throw IllegalStateException("could not tap \"$label\"", last)
    }

    private fun tap(label: String, fixed: Boolean) {
        check(device.wait(Until.hasObject(By.text(label)), 10_000)) { "no \"$label\" control on screen" }
        if (fixed) dispatchedTap(label) else shippedClick(label)
        device.waitForIdle()
    }

    private fun journey(fixed: Boolean, iterations: Int): Int {
        var lost = 0
        for (i in 0 until iterations) {
            launchToAccounts()
            tap(STATEMENTS_TAB, fixed)
            tap(ACCOUNTS_TAB, fixed)
            if (!device.wait(Until.hasObject(By.text(SEEDED_ACCOUNT)), 20_000)) {
                lost++
                println("REPRO iteration $i (fixed=$fixed): the account list did not come back after the round trip")
            }
        }
        println("REPRO fixed=$fixed iterations=$iterations lost=$lost")
        return lost
    }

    /** The shipped helper, under the lane's conditions: animations on, the same two taps. */
    @Test
    fun shipped_helper_journey() {
        val lost = journey(fixed = false, iterations = repeat)
        assertTrue("the shipped helper lost no round trip in $repeat, so nothing was reproduced", lost > 0)
    }

    /** The same journey with a tap that cannot return without dispatching. */
    @Test
    fun dispatched_tap_journey() {
        val lost = journey(fixed = true, iterations = repeat)
        assertEquals("the dispatched tap lost $lost of $repeat round trips", 0, lost)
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
        tap(STATEMENTS_TAB, fixed = true)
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
        const val PACKAGE = "com.instinctappsv8.koshari"
        const val ACCOUNTS_TAB = "Accounts"
        const val STATEMENTS_TAB = "Statements"
        const val SEEDED_ACCOUNT = "Cash"
        const val ONBOARDING_START = "Start"
        const val SHOW_ARCHIVED = "Show archived"
    }
}
