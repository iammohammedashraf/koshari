package com.instinctappsv8.koshari

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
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
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun fresh_install_seeds_an_account_creates_one_and_navigates() {
        // Launched, and the database opened on a fresh install: the seeded cash account appears.
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Cash").fetchSemanticsNodes().isNotEmpty()
        }
        // The accounts destination is showing (title and bottom-bar label share the word).
        rule.onAllNodesWithText("Accounts").onFirst().assertExists()

        // Create a second account through the screen the user actually uses.
        rule.onNodeWithText("Add account").performClick()
        rule.onNodeWithText("New account").assertExists()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Wallet")
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("150")
        rule.onNodeWithText("Add").performClick()

        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Wallet").fetchSemanticsNodes().isNotEmpty()
        }

        // Navigate to the other destination and back. The accounts list loads its rows off the main
        // thread, so coming back means waiting for the row to appear in this composition rather than
        // for the main thread to be idle: waitForIdle does not cover that reload, which is exactly
        // how the first run of this lane failed.
        rule.onNodeWithText("Statements").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("Accounts").onFirst().performClick()
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Wallet").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Wallet").assertExists()
    }
}
