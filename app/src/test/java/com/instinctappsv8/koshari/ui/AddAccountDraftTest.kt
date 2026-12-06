package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Audit items 35 and 36, on the add-account screen.
 *
 * 35: the route and the draft must survive a recreation. Before this, both were `remember`, so a
 * rotation put the user back on the account list with everything they had typed gone. These tests
 * restore the saved instance state and look at what the screen shows afterwards, because asserting
 * that the state variable is saveable would pass without proving the screen came back.
 *
 * 36: the six kind chips must all be reachable at 360dp in both locales. A `Row` pushed the later
 * kinds past the right edge, where they could not be scrolled to or tapped at all, so a card or
 * pay-later account could not be created on a narrow screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AddAccountDraftTest {

    @get:Rule
    val rule = createComposeRule()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    /** A ledger with one account, so the account list has something to draw. */
    private fun seeded(): LedgerStore {
        val s = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        s.saveCategories(
            listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)),
        )
        AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t)
        return s
    }

    @Test
    fun the_typed_draft_survives_recreation() {
        val repo = seeded()
        val tester = StateRestorationTester(rule)
        tester.setContent {
            MaterialTheme { Surface { AddAccountScreen(repo = repo, onCreated = {}, onCancel = {}) } }
        }
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("Wallet")
        rule.waitForIdle()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onAllNodes(hasSetTextAction())[0].assertTextContains("Wallet")
    }

    @Test
    fun an_open_form_survives_recreation() {
        val repo = seeded()
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val tester = StateRestorationTester(rule)
        tester.setContent {
            MaterialTheme { Surface { AccountsScreen(repo = repo) } }
        }
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.add_account_action)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.add_account_title)).assertIsDisplayed()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        // The form is still the screen, rather than the user landing back on the account list.
        rule.onNodeWithText(ctx.getString(R.string.add_account_title)).assertIsDisplayed()
    }

    @Test
    fun every_kind_chip_is_reachable_at_360dp() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h640dp-xhdpi")
        assertEveryKindChipIsDisplayed("en")
    }

    @Test
    fun every_kind_chip_is_reachable_at_360dp_in_arabic() {
        RuntimeEnvironment.setQualifiers("ar-rEG-w360dp-h640dp-xhdpi")
        assertEveryKindChipIsDisplayed("ar")
    }

    private fun assertEveryKindChipIsDisplayed(tag: String) {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val repo = seeded()
        rule.setContent {
            MaterialTheme { Surface { AddAccountScreen(repo = repo, onCreated = {}, onCancel = {}) } }
        }
        rule.waitForIdle()
        val offered = listOf(
            AccountKind.CASH, AccountKind.BANK, AccountKind.WALLET,
            AccountKind.SAVINGS, AccountKind.CARD, AccountKind.PAYLATER,
        )
        for (kind in offered) {
            rule.onNodeWithText(ctx.getString(kindLabel(kind)))
                .assertIsDisplayed()
        }
        println("CHIPS[$tag] all ${offered.size} kinds displayed")
    }
}
