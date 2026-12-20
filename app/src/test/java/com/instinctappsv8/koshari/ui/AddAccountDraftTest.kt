package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    fun every_typed_field_survives_recreation() {
        val repo = seeded()
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val tester = StateRestorationTester(rule)
        // The second submission's completion is what the check keys on, not a sleep (issue 221): a
        // duplicate write slower than a fixed window would otherwise land after the assertions ran.
        val created = java.util.concurrent.atomic.AtomicInteger(0)
        tester.setContent {
            MaterialTheme {
                Surface {
                    AddAccountScreen(
                        repo = repo,
                        today = LocalDate.of(2027, 1, 1),
                        onCreated = { created.incrementAndGet() },
                        onCancel = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        // A card, so all six saved fields exist: name, opening balance, limit, statement day, due day
        // and the kind itself.
        rule.onNodeWithText(ctx.getString(kindLabel(AccountKind.CARD))).performClick()
        rule.waitForIdle()
        val fields = rule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Visa")
        fields[1].performTextInput("3000")
        fields[2].performTextInput("20000")
        fields[3].performTextInput("25")
        fields[4].performTextInput("10")
        rule.waitForIdle()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        // Every field, not just the name: reverting any one of them to `remember` has to fail here.
        val after = rule.onAllNodes(hasSetTextAction())
        after[0].assertTextContains("Visa")
        after[1].assertTextContains("3000")
        after[2].assertTextContains("20000")
        after[3].assertTextContains("25")
        after[4].assertTextContains("10")
        // And the kind, which decides which fields are on screen at all.
        rule.onNodeWithText(ctx.getString(kindLabel(AccountKind.CARD))).assertIsSelected()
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

    /**
     * F-005: the phone number is a mobile wallet's, so the field is on the wallet form and on no
     * other. A bank is the control: the same screen, one kind over, asks for no number.
     */
    @Test
    fun a_wallet_is_asked_for_a_phone_number_and_a_bank_is_not() {
        val repo = seeded()
        val ctx: Context = ApplicationProvider.getApplicationContext()
        rule.setContent {
            MaterialTheme { Surface { AddAccountScreen(repo = repo, today = LocalDate.of(2027, 1, 1), onCreated = {}, onCancel = {}) } }
        }
        rule.waitForIdle()
        val label = ctx.getString(R.string.account_phone_label)
        rule.onNodeWithText(label).assertDoesNotExist()

        rule.onNodeWithText(ctx.getString(kindLabel(AccountKind.WALLET))).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(label).assertIsDisplayed()

        rule.onNodeWithText(ctx.getString(kindLabel(AccountKind.BANK))).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(label).assertDoesNotExist()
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

    /**
     * The finding: a recreated form could create a second account from a draft that already
     * committed. The window needs recreation during the write, so the test drives the flow the way
     * the recreated screen does - the same draft, submitted twice - rather than trying to interrupt
     * a coroutine.
     *
     * Two different submission ids are what the screen used to send every time, and they do write two
     * accounts: that is the defect reproduced, kept as the control.
     */
    @Test
    fun two_submission_ids_write_two_accounts() {
        val repo = seeded()
        val first = AddAccountFlow.submit(
            repo = repo, name = "Visa", kind = AccountKind.CARD, openingBalanceText = "3000",
            creditLimitText = "", statementDayText = "", dueDayText = "",
            today = LocalDate.of(2027, 1, 1), createdAt = t,
        )
        val second = AddAccountFlow.submit(
            repo = repo, name = "Visa", kind = AccountKind.CARD, openingBalanceText = "3000",
            creditLimitText = "", statementDayText = "", dueDayText = "",
            today = LocalDate.of(2027, 1, 1), createdAt = t,
        )
        assertTrue(first is AddAccountOutcome.Created && second is AddAccountOutcome.Created)
        val visaLedger = repo.readStored()
        assertEquals(2, visaLedger.accounts.values.count { it.name == "Visa" })
    }

    /** The fix: the same submission id is answered with the account it already wrote. */
    @Test
    fun the_same_submission_id_writes_one_account_once() {
        val repo = seeded()
        val id = newId()
        fun submitOnce() = AddAccountFlow.submit(
            repo = repo, name = "Visa", kind = AccountKind.CARD, openingBalanceText = "3000",
            creditLimitText = "", statementDayText = "", dueDayText = "",
            today = LocalDate.of(2027, 1, 1), createdAt = t, accountId = id,
        )
        val first = submitOnce()
        val second = submitOnce()
        assertTrue(first is AddAccountOutcome.Created && second is AddAccountOutcome.Created)
        assertEquals(
            (first as AddAccountOutcome.Created).account.id,
            (second as AddAccountOutcome.Created).account.id,
        )
        val ledger = repo.readStored()
        assertEquals(1, ledger.accounts.values.count { it.name == "Visa" })
        // One opening posting for this account, not two: the balance is what the user typed once.
        // The seeded Cash account has its own, so the count is scoped to this account's legs.
        assertEquals(
            1,
            ledger.events.count { event ->
                event.kind == com.instinctappsv8.koshari.ledger.EventKind.OPENING_BALANCE &&
                    event.legs.any { it.accountId == id }
            },
        )
        assertEquals(egp("-3000.00"), ledger.balanceOf(id))
    }

    /** The screen writes on the IO dispatcher, so the store, not the idle screen, says it landed. */
    private fun waitForVisa(repo: LedgerStore) {
        rule.waitUntil(UI_WAIT_MILLIS) { repo.readStored().accounts.values.any { it.name == "Visa" } }
    }


    /**
     * The other half of the finding: the submission's id has to survive recreation, not only the
     * fields. The write commits, the recreated form still holds the draft, and the user taps Add
     * again. With the id back to `remember`, that second tap is a new submission and the ledger ends
     * up with two Visas and two opening balances.
     */
    @Test
    fun a_resubmitted_draft_after_recreation_writes_one_account() {
        val repo = seeded()
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val tester = StateRestorationTester(rule)
        // The second submission's completion is what the check keys on, not a sleep (issue 221): a
        // duplicate write slower than a fixed window would otherwise land after the assertions ran.
        val created = java.util.concurrent.atomic.AtomicInteger(0)
        tester.setContent {
            MaterialTheme {
                Surface {
                    AddAccountScreen(
                        repo = repo,
                        today = LocalDate.of(2027, 1, 1),
                        onCreated = { created.incrementAndGet() },
                        onCancel = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        val fields = rule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Visa")
        fields[1].performTextInput("3000")
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.account_add)).performClick()
        rule.waitForIdle()
        waitForVisa(repo)
        assertEquals(1, repo.readStored().accounts.values.count { it.name == "Visa" })

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.account_add)).performClick()
        // Wait for the second submission to be answered rather than for a window to pass: the answer
        // is the thing the ledger assertions follow, and a slow duplicate cannot outlive it.
        rule.waitUntil(UI_WAIT_MILLIS) { created.get() >= 2 }

        val ledger = repo.readStored()
        assertEquals("a resubmitted draft wrote a second account", 1, ledger.accounts.values.count { it.name == "Visa" })
        val visa = ledger.accounts.values.single { it.name == "Visa" }
        assertEquals(
            "the opening balance posted twice",
            1,
            ledger.events.count { event ->
                event.kind == com.instinctappsv8.koshari.ledger.EventKind.OPENING_BALANCE &&
                    event.legs.any { it.accountId == visa.id }
            },
        )
        assertEquals(egp("3000.00"), ledger.balanceOf(visa.id))
    }

    /**
     * A draft edited after its account was written. The opening balance posted on the first tap, so
     * a second one would double the account; the edit cannot be written, and reporting success would
     * close the form on a balance the ledger does not hold. It is refused, and the first write stands.
     */
    @Test
    fun a_changed_draft_is_refused_and_leaves_the_first_write_alone() {
        val repo = seeded()
        val id = newId()
        fun submitOnce(balance: String) = AddAccountFlow.submit(
            repo = repo, name = "Visa", kind = AccountKind.CARD, openingBalanceText = balance,
            creditLimitText = "", statementDayText = "", dueDayText = "",
            today = LocalDate.of(2027, 1, 1), createdAt = t, accountId = id,
        )
        assertTrue(submitOnce("3000") is AddAccountOutcome.Created)
        val second = submitOnce("6000")
        assertTrue("a changed draft must be refused, got $second", second is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.ALREADY_SAVED, (second as AddAccountOutcome.Refused).error)
        val ledger = repo.readStored()
        assertEquals(1, ledger.accounts.values.count { it.name == "Visa" })
        assertEquals(egp("-3000.00"), ledger.balanceOf(id))
    }

    /**
     * F-006 (D-047): the same refusal on the zero-balance path, where nothing was posted and the
     * stored row alone decides. A restored draft that was edited and resubmitted must not be
     * reported as saved: the row still holds the first submission's name, so the flow answers
     * ALREADY_SAVED and the screen keeps the form open with that message rather than closing on
     * values the ledger does not hold.
     */
    @Test
    fun a_changed_zero_balance_draft_is_refused_and_leaves_the_first_write_alone() {
        val repo = seeded()
        val id = newId()
        fun submitOnce(name: String) = AddAccountFlow.submit(
            repo = repo, name = name, kind = AccountKind.SAVINGS, openingBalanceText = "0",
            creditLimitText = "", statementDayText = "", dueDayText = "",
            today = LocalDate.of(2027, 1, 1), createdAt = t, accountId = id,
        )
        assertTrue(submitOnce("Savings") is AddAccountOutcome.Created)
        val second = submitOnce("Savings pot")
        assertTrue(
            "a changed zero-balance draft must be refused, got $second",
            second is AddAccountOutcome.Refused,
        )
        assertEquals(AddAccountError.ALREADY_SAVED, (second as AddAccountOutcome.Refused).error)
        assertEquals("Savings", repo.readStored().accounts.getValue(id).name)
    }

    private fun assertEveryKindChipIsDisplayed(tag: String) {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val repo = seeded()
        rule.setContent {
            MaterialTheme { Surface { AddAccountScreen(repo = repo, today = LocalDate.of(2027, 1, 1), onCreated = {}, onCancel = {}) } }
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
