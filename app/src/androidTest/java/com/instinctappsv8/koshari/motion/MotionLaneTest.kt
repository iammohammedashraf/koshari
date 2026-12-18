package com.instinctappsv8.koshari.motion

import android.content.Intent
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.graphics.Bitmap
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import android.view.WindowInsets
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.instinctappsv8.koshari.MainActivity
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.ui.UI_WAIT_MILLIS
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The API 36 motion lane (Director Entry 025, step 3; docs/design/motion.md, section 8).
 *
 * This lane exists so a motion change is judged against evidence taken on a device with animations
 * actually running: an effective 360dp width, the keyboard up, English LTR and Arabic RTL, with a
 * recording and stills archived next to the test output.
 *
 * Two things are checked rather than assumed. The lane first asserts its own preconditions - the
 * width is 360dp and the three animation scales are 1 - so a mis-set emulator fails here instead of
 * quietly producing a smooth-looking recording of snap animations. And the direction it asserts is
 * passed in from the workflow (`-e motionLane.expectedDirection`), matched against both the
 * configuration and the strings on screen, so an app-locale command that silently did nothing shows
 * up as a failure rather than as an English run filed under Arabic.
 *
 * It is diagnostic evidence, not a smoothness claim: emulator frame timing says nothing about a
 * release build on a phone (motion.md, section 8). Frame timing proper is step 4's macrobenchmark.
 */
@RunWith(AndroidJUnit4::class)
// API 36 only. Without this the API 29 smoke lane picks the class up and fails on the 360dp
// precondition, which is a real gate turning red for a lane that does not apply to it. The test
// also reads platform insets APIs that do not exist below 30.
@SdkSuppress(minSdkVersion = 36)
class MotionLaneTest {

    private companion object {
        /** One still per second of the journey, so the archived sequence has a known cadence. */
        const val CADENCE_MS = 1_000L

        /** How far past its grid point one capture may land before the gap is no longer a whole interval. */
        const val CADENCE_SLACK_MS = 400L
    }

    /**
     * Issue 116: the v2 rule, for the same reason the smoke lane moved to it. The v1 rule builds its
     * environment with an UnconfinedTestDispatcher, which can run composition and effect work on the
     * instrumentation thread while the activity's views belong to the main thread. This lane had not
     * failed that way yet; it is the same latent race, on a lane that is diagnostic rather than a
     * merge gate. The rule type is identical, so nothing else in the test changes.
     */
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val args = InstrumentationRegistry.getArguments()
    private val localeTag: String = args.getString("motionLane.locale") ?: "en"
    private val expectedDirection: String = args.getString("motionLane.expectedDirection") ?: "ltr"

    /**
     * The directory this run's evidence goes into, named by the lane with the run and its attempt
     * (issue 120, item 42). It used to be the locale alone, so a still left by an earlier run of the
     * same locale sat exactly where this run's still would be written, and a pass that never reached
     * one could still have an older run's pulled as its evidence.
     */
    private val runDir: String = args.getString("motionLane.runDir") ?: "local"

    // Each pass names its own account, so neither depends on the database being empty: the APKs stay
    // installed between passes (pm clear is what broke window focus and with it the keyboard).
    private val accountName: String = if (expectedDirection.equals("rtl", ignoreCase = true)) "Wallet-AR" else "Wallet-EN"

    private fun text(id: Int) = rule.activity.getString(id)

    /** What the window manager thinks has focus, for the failure message. */
    private fun focusedWindow(): String =
        rule.activity.window.decorView.rootWindowInsets?.let { "ime=${it.isVisible(WindowInsets.Type.ime())}" } ?: "no insets"

    /**
     * Waits for the activity to be the focused window, dismissing the keyguard as often as it takes.
     * The emulator re-locks itself between passes, and one dismiss that lands while it is re-locking
     * leaves the activity unfocused and the keyboard unable to show at all.
     */
    private fun awaitFocus(required: Boolean = false) {
        var focused = rule.activity.hasWindowFocus()
        for (attempt in 0 until 6) {
            if (focused) return
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            val deadline = System.currentTimeMillis() + 5_000
            while (!focused && System.currentTimeMillis() < deadline) {
                rule.waitForIdle()
                Thread.sleep(200)
                focused = rule.activity.hasWindowFocus()
            }
        }
        if (required) {
            assertTrue("the activity must be the focused window before the journey starts", focused)
        }
    }

    /** A shell command run as the instrumentation's own automation, for device state, not app state. */
    private fun shell(command: String) {
        val fd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
    }

    /**
     * A short text note beside the stills. The lane pulls it the same way it pulls a still, so a
     * number the test knows can be stated in the job log without parsing a report or a logcat.
     */
    // The stills' cadence (issue 120, item 42): one second between grid points, and one capture may
    // overshoot its grid point by up to the slack before the gap stops being a whole interval.
    private var cadenceStartAt = 0L
    private val shotOffsets = mutableListOf<Pair<String, Long>>()

    private fun note(name: String, body: String) {
        val dir = File(rule.activity.filesDir, "motion-lane/$runDir/$localeTag").apply { mkdirs() }
        File(dir, name).writeText(body)
    }

    private fun shot(name: String) {
        // A fixed cadence, and the interval actually achieved is asserted and archived with the
        // stills (issue 120, item 42). The stills are what gets archived and looked at, so the
        // timing claim belongs on them rather than on the recording's duration, which would only
        // prove the pass took as long as it took. The wait is to the next point on the grid, so an
        // action that ran long delays a still to the following grid point instead of moving the
        // grid with it.
        if (cadenceStartAt == 0L) cadenceStartAt = SystemClock.uptimeMillis()
        val elapsed = SystemClock.uptimeMillis() - cadenceStartAt
        val nextBoundary = ((elapsed / CADENCE_MS) + 1) * CADENCE_MS
        val wait = cadenceStartAt + nextBoundary - SystemClock.uptimeMillis()
        if (wait > 0) Thread.sleep(wait)
        // The still's place on the grid is taken here, when the capture begins, and not after it
        // finishes: a capture takes a few hundred milliseconds on the emulator, and counting that
        // time as part of the interval would measure the screenshot rather than the spacing the
        // cadence is about. The first run of this assertion did count it, and reported gaps of
        // 4760ms and 4505ms for stills that were in fact paced a whole number of intervals apart.
        val atGridPoint = SystemClock.uptimeMillis()
        // The app's internal files dir, not external storage: the lane pulls these through
        // `run-as`, and adb's shell user cannot read /sdcard/Android/data on Android 11+.
        val dir = File(rule.activity.filesDir, "motion-lane/$runDir/$localeTag").apply { mkdirs() }
        // The capture is the app's own root, not the display: the stills carry the app's surface and
        // nothing of the system bars or whatever else the device had in front of it. The video
        // beside them is `screenrecord`, which the platform only offers for the display, and the
        // lane says so rather than claiming a scoped capture it does not have.
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val offset = atGridPoint - cadenceStartAt
        shotOffsets += name to offset
        println("motion lane: still $name at ${offset}ms (captured in ${SystemClock.uptimeMillis() - atGridPoint}ms)")
    }

    /**
     * The cadence the stills were actually taken on, asserted rather than described: every gap
     * between consecutive stills has to be a whole number of cadence intervals, within the slack one
     * capture is allowed to overshoot by. A cadence nobody checks is a claim in a comment.
     */
    private fun assertCadenceAndArchive() {
        val gaps = shotOffsets.map { it.second }.zipWithNext { a, b -> b - a }
        assertTrue("the pass must take at least two stills to have a cadence", gaps.isNotEmpty())
        // A gap has to be a whole number of intervals within the slack, which is not the same test as
        // its remainder modulo the interval: a still that lands a few milliseconds before a grid point
        // has a remainder near the interval itself, and the first version of this check called that a
        // failure when the still was 3ms from the point it was paced to.
        val offGrid = gaps.filter {
            kotlin.math.abs(it - Math.round(it.toDouble() / CADENCE_MS) * CADENCE_MS) > CADENCE_SLACK_MS
        }
        assertTrue(
            "every still must land on the ${CADENCE_MS}ms cadence grid within ${CADENCE_SLACK_MS}ms; " +
                "gaps were $gaps",
            offGrid.isEmpty(),
        )
        note(
            "cadence.txt",
            "cadence=${CADENCE_MS}ms slack=${CADENCE_SLACK_MS}ms\n" +
                shotOffsets.joinToString("") { (name, offset) -> "$name at ${offset}ms\n" } +
                "gaps=${gaps.joinToString(",")}ms\n",
        )
        println("motion lane: stills at ${shotOffsets.joinToString(", ") { "${it.first}=${it.second}ms" }}")
    }

    // Platform insets, not the compat library: this lane only ever runs on API 36.
    /**
     * Puts the app back in front when the emulator has surfaced something over it. Nothing about the
     * app is reset: the activity is reordered to the front rather than restarted, so the form and the
     * state this lane is measuring survive the retry.
     */
    private fun bringAppToFront() {
        val intent = Intent(rule.activity, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        rule.activity.runOnUiThread { rule.activity.startActivity(intent) }
        awaitFocus(required = false)
    }

    private fun imeVisible(): Boolean =
        rule.activity.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) ?: false

    private fun imeBottomPx(): Int =
        rule.activity.window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0

    /**
     * Where the keyboard's top edge sits, measured in the compose root's own coordinates.
     *
     * The IME inset is a window measurement and the node's bounds are root measurements, and the two
     * origins differ by wherever the content view sits inside the decor view (a status bar's height on
     * a device that fits system windows). Measuring that difference is what lets the assertion drop
     * the 100px of slack it used to carry.
     */
    private fun keyboardTopInRoot(): Int {
        val decor = rule.activity.window.decorView
        val content = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val decorAt = IntArray(2)
        val contentAt = IntArray(2)
        decor.getLocationOnScreen(decorAt)
        content.getLocationOnScreen(contentAt)
        val rootOffset = contentAt[1] - decorAt[1]
        return decor.height - imeBottomPx() - rootOffset
    }

    private fun dismissKeyboard() {
        val imm = rule.activity.getSystemService(InputMethodManager::class.java)
        rule.activity.runOnUiThread {
            imm.hideSoftInputFromWindow(rule.activity.window.decorView.windowToken, 0)
        }
        rule.waitForIdle()
    }

    @Test
    fun motion_lane_journey() {
        // Preconditions first: this lane is worthless if the emulator handed back a different width
        // or the platform's animator scale is zero, because every motion assertion then measures snap.
        val config: Configuration = rule.activity.resources.configuration
        assertEquals("effective width must be 360dp (wm size 1080x2340 at density 480)", 360, config.screenWidthDp)

        val resolver = rule.activity.contentResolver
        assertEquals(
            "animator_duration_scale must be 1: this lane measures animation, not snap",
            1f,
            Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f),
            0.001f,
        )
        assertEquals(
            "transition_animation_scale must be 1",
            1f,
            Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 0f),
            0.001f,
        )
        assertEquals(
            "window_animation_scale must be 1",
            1f,
            Settings.Global.getFloat(resolver, Settings.Global.WINDOW_ANIMATION_SCALE, 0f),
            0.001f,
        )

        // The direction the workflow asked for, as the platform resolved it and as the app rendered it.
        val rtl = expectedDirection.equals("rtl", ignoreCase = true)
        assertEquals(
            "configuration layout direction must be ${if (rtl) "RTL" else "LTR"} for locale $localeTag",
            if (rtl) android.view.View.LAYOUT_DIRECTION_RTL else android.view.View.LAYOUT_DIRECTION_LTR,
            config.layoutDirection,
        )
        // Localised text proves the app-locale switch reached the resources, not just the configuration.
        val accountsLabel = text(R.string.nav_accounts)
        val englishAccounts = "Accounts"
        assertEquals(
            "the app must render $localeTag resources; the accounts tab reads \"$accountsLabel\"",
            rtl,
            accountsLabel != englishAccounts,
        )

        // Device state, not app state: the emulator's keyguard comes back between passes and pauses the
        // activity, which is what leaves it unfocused and the keyboard unable to show. Wake it and
        // dismiss the keyguard from inside the test, so the lane does not depend on how long ago the
        // script last did it.
        awaitFocus(required = false)

        // F-125: a fresh install opens on the onboarding. Walk it the way a user does, so the lane
        // records the screens it is about rather than the first-run chooser.
        val onboardingStart = text(R.string.onboarding_start)
        if (rule.onAllNodesWithText(onboardingStart).fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithText(onboardingStart).performScrollTo().performClick()
            rule.waitForIdle()
        }

        // Start of the journey: the seeded cash account, at 360dp, animations running.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Cash").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(text(R.string.accounts_show_archived)).assertExists()
        shot("01-accounts-start")

        // Open the form and put the keyboard up. The form is the screen that moved under the IME on
        // the pinned versions (PR 75), so this is the pair worth recording with animations on.
        rule.onNodeWithText(text(R.string.add_account_action)).performClick()
        rule.onNodeWithText(text(R.string.add_account_title)).assertExists()
        // Focus is a proxy for what this lane actually needs, which is the keyboard: it is chased
        // here but not asserted, because on the emulator the window can lose focus for reasons that
        // have nothing to do with the app. The assertion below is on the keyboard itself, and the
        // failure message still reports window focus so the two can be told apart.
        awaitFocus(required = false)
        rule.onAllNodes(hasSetTextAction()).onFirst().performClick()
        // The IME is polled rather than waited on once: on the emulator's software GPU it
        // intermittently reports "onFailed at PHASE_SERVER_UPDATE_CLIENT_VISIBILITY" and shows on the
        // next ask, which a single waitUntil turns into a timeout and a red lane.
        //
        // A retry here is counted and printed, never absorbed. The failure this lane actually sees is
        // the activity losing window focus to something the emulator put in front of it - the Settings
        // app, the keyguard - after which no amount of asking shows the keyboard. Each retry brings the
        // app back to the front and asks again, and the run says how many it needed, so a first-attempt
        // pass and a fourth-attempt pass do not read the same in the log.
        val imm = rule.activity.getSystemService(InputMethodManager::class.java)
        fun askForTheKeyboard() {
            rule.activity.runOnUiThread { imm.showSoftInput(rule.activity.currentFocus, 0) }
        }
        askForTheKeyboard()
        // The deadline is a clock, not a count of sleeps. It used to be `waited`, a number the loop
        // incremented by 250 for each poll, so the time spent inside a retry - bringing the app back
        // to the front, waiting for focus, asking again, and `waitForIdle` - was outside the budget
        // and a pass could run far past the deadline it claimed to keep. The retry is now measured
        // against the same clock, and the number the run reports is the real elapsed time
        // (issue 120, item 50).
        val keyboardStartedAt = SystemClock.uptimeMillis()
        val keyboardDeadline = keyboardStartedAt + 45_000
        var retries = 0
        var lastRetryAt = 0L
        while (!imeVisible() && SystemClock.uptimeMillis() < keyboardDeadline) {
            val elapsed = SystemClock.uptimeMillis() - keyboardStartedAt
            if (elapsed - lastRetryAt >= 10_000L) {
                retries++
                lastRetryAt = elapsed
                println(
                    "motion lane: keyboard retry $retries after ${elapsed}ms " +
                        "(window focus: ${rule.activity.hasWindowFocus()}, ${focusedWindow()})",
                )
                bringAppToFront()
                rule.onAllNodes(hasSetTextAction()).onFirst().performClick()
                askForTheKeyboard()
            }
            rule.waitForIdle()
            Thread.sleep(250)
        }
        val waited = SystemClock.uptimeMillis() - keyboardStartedAt
        println("motion lane: keyboard visible after ${waited}ms, retries: $retries")
        assertTrue(
            "the keyboard must be visible before the form is measured against it " +
                "(activity window focus: ${rule.activity.hasWindowFocus()}, ${focusedWindow()})",
            imeVisible(),
        )
        note("keyboard-retries.txt", "retries=$retries waited=${waited}ms\n")
        shot("02-form-ime")

        // The keyboard must not sit on the form's own Add button: that is what imePadding is for, and
        // at 360dp x 780dp there is little room to hide it.
        val addButton = rule.onNodeWithText(text(R.string.account_add)).fetchSemanticsNode()
        // The keyboard's top edge, in the same coordinates as the node's bounds, with no tolerance.
        // The old check added 100px to that edge, so a button under the keyboard by up to a hundred
        // pixels passed: the tolerance was there for the difference between the compose root's origin
        // and the window's, and it swallowed the overlap this assertion exists to catch (issue 120,
        // item 43). The offset is measured instead of guessed: the compose root's position inside the
        // decor view, taken from the two views themselves.
        val keyboardTop = keyboardTopInRoot()
        assertTrue(
            "the Add button (bottom ${addButton.boundsInRoot.bottom}px) must sit above the keyboard " +
                "(top ${keyboardTop}px) with the IME visible",
            addButton.boundsInRoot.bottom <= keyboardTop,
        )

        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput(accountName)
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("150")
        dismissKeyboard()
        rule.onNodeWithText(text(R.string.account_add)).performScrollTo().performClick()

        // The form closing is what makes the next assertion mean the row and not the kind chip.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(text(R.string.add_account_title)).fetchSemanticsNodes().isEmpty()
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(accountName).fetchSemanticsNodes().isNotEmpty()
        }
        shot("03-after-save")

        // A tab change: the navigation bar item's press and the destination swap, in this direction.
        rule.onNode(hasText(text(R.string.nav_statements)) and isSelectable()).performClick()
        rule.waitForIdle()
        shot("04-statements")
        assertCadenceAndArchive()
        rule.onNode(hasText(text(R.string.nav_accounts)) and isSelectable()).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(accountName).fetchSemanticsNodes().isNotEmpty()
        }
        // Any row, not exactly one: this asserts the account survived the round trip through the
        // other destination, not how many rows the database happens to hold.
        assertTrue(
            "the created account must still be listed after the round trip",
            rule.onAllNodesWithText(accountName).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
