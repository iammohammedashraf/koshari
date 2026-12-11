package com.instinctappsv8.koshari

import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.instinctappsv8.koshari.ui.UI_WAIT_MILLIS
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The emulator smoke lane (Director Entry 017, item 2).
 *
 * This is deliberately small: it proves the app installs, launches, opens and initialises a fresh
 * database, seeds the one default cash account (D-019), creates a second account through the real
 * screen, and moves between the two destinations that exist today. It does not claim to cover
 * feature behaviour - the unit and Robolectric suites own that - and it asserts nothing about
 * money formatting or ledger arithmetic.
 *
 * Two things this lane learned the hard way, both worth keeping for whoever writes the next one:
 *
 * - "Wallet" is a kind chip on the new-account form as well as an account name, so a bare
 *   `onAllNodesWithText("Wallet")` can be satisfied by the chip and would hide a submission that
 *   never happened. The form's own title has to be gone before the row assertion means anything.
 * - The keyboard can cover the bottom bar and the form's own Add button. It is dismissed after
 *   typing, and the button is scrolled into view, so neither click depends on where the IME sits.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {

    /**
     * Issue 116: the v2 rule, not the deprecated one. The v1 rule creates its environment with an
     * UnconfinedTestDispatcher, which runs composition and effect work eagerly on the thread that
     * triggers it, so a recomposition could be applied on the instrumentation thread while the
     * activity's view hierarchy belongs to the main thread. That is the CalledFromWrongThreadException
     * this lane used to fail with, inside Compose's own focus invalidation, and on a slow
     * software-rendered emulator it also stalled the waits. v2 uses StandardTestDispatcher, which
     * queues that work instead. The rule type is the same, so the test body is unchanged.
     */
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private fun text(id: Int) = rule.activity.getString(id)

    private fun dismissKeyboard() {
        val imm = rule.activity.getSystemService(InputMethodManager::class.java)
        rule.activity.runOnUiThread {
            imm.hideSoftInputFromWindow(rule.activity.window.decorView.windowToken, 0)
        }
        rule.waitForIdle()
    }

    /**
     * F-125: a fresh install opens on the onboarding, so the lane walks through it the way a user
     * does. Clicking Start is also the only on-device proof that the button records the flag.
     */
    private fun passOnboardingIfShown() {
        val start = text(R.string.onboarding_start)
        if (rule.onAllNodesWithText(start).fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithText(start).performScrollTo().performClick()
            rule.waitForIdle()
        }
    }

    @Test
    fun fresh_install_seeds_an_account_creates_one_and_navigates() {
        passOnboardingIfShown()
        // Launched, and the database opened on a fresh install: the seeded cash account appears.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Cash").fetchSemanticsNodes().isNotEmpty()
        }
        // The accounts destination is showing. Its title shares the word "Accounts" with the
        // bottom-bar label, so the destination is identified by the filter chip only it carries.
        rule.onNodeWithText(text(R.string.accounts_show_archived)).assertExists()

        // Create a second account through the screen the user actually uses.
        rule.onNodeWithText(text(R.string.add_account_action)).performClick()
        rule.onNodeWithText(text(R.string.add_account_title)).assertExists()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Wallet")
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("150")
        dismissKeyboard()
        rule.onNodeWithText(text(R.string.account_add)).performScrollTo().performClick()

        // The form closing is what makes the next assertion mean the row, not the kind chip.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(text(R.string.add_account_title)).fetchSemanticsNodes().isEmpty()
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Wallet").fetchSemanticsNodes().isNotEmpty()
        }

        // Navigate to the other destination and back, clicking the tabs by role rather than by bare
        // text: the accounts title carries the same word as its own tab. The accounts list loads its
        // rows off the main thread, so coming back means waiting for the row to appear in this
        // composition rather than for the main thread to be idle: waitForIdle does not cover that
        // reload, which is exactly how the first run of this lane failed.
        rule.onNode(hasText(text(R.string.nav_statements)) and isSelectable()).performClick()
        rule.waitForIdle()
        rule.onNode(hasText(text(R.string.nav_accounts)) and isSelectable()).performClick()
        // Back on the accounts destination: its title and its tab are both on screen again.
        rule.onAllNodesWithText(text(R.string.accounts_title)).assertCountEquals(2)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Wallet").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Wallet").assertExists()
    }
}
