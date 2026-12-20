package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.AddIncome
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.ReconcileAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-081: one account whose as-of figure for a date cannot be represented is that account's state,
 * not the screen's. It stays visible with no number, it cannot be reconciled for that date, and the
 * other accounts stay usable. A ledger that cannot be loaded at all is still the screen's failure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class ReconcileUnavailableBalanceTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val t = Instant.parse("2027-01-01T08:00:00Z")
    private val day = LocalDate.of(2027, 1, 5)

    private fun piastres(v: Long) = Money.ofMinor(v, Currency.EGP)

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("i", "Salary", CategoryKind.INCOME),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("adj", "Adjustment", CategoryKind.ADJUSTMENT),
            ),
        )
        return s
    }

    /**
     * One representable account and one whose fold for 5 January overflows: the later-dated expense
     * is skipped by the cutoff while the backdated adjustment posted after it is counted, so the
     * running sum passes the money type's limit even though the account's all-event balance is small.
     */
    private fun storeWithOneUnrepresentableAccount(): Pair<LedgerStore, String> {
        val s = store()
        AddAccount(s)("Cash", AccountKind.CASH, piastres(100_000), "o", LocalDate.of(2027, 1, 1), t)
        val big = AddAccount(s)("Overflowing", AccountKind.CASH, piastres(0), "o", LocalDate.of(2027, 1, 1), t)
        AddIncome(s)(big.id, "i", piastres(Long.MAX_VALUE - 2), LocalDate.of(2027, 1, 2), t.plusSeconds(1))
        AddExpense(s)(big.id, "f", piastres(Long.MAX_VALUE - 100), LocalDate.of(2027, 1, 9), t.plusSeconds(2))
        // Posted last, dated 1 January: counted by the 5 January cutoff, after the running sum has
        // already reached the top of the range.
        ReconcileAccount(s)(big.id, piastres(100), "adj", LocalDate.of(2027, 1, 1), t.plusSeconds(3), "counted the drawer")
        return s to big.id
    }

    private fun show(repo: LedgerRepository, date: LocalDate = day) {
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ReconcileScreen(repo = repo, onSaved = {}, onCancel = {}, initialDate = date)
                }
            }
        }
    }

    private fun shown(text: String) =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /**
     * D-081 case (a): only the account whose figure is unrepresentable shows the unavailable state;
     * the representable one keeps its number and can be reconciled.
     */
    @Test
    fun only_the_unrepresentable_account_loses_its_balance() {
        val (s, _) = storeWithOneUnrepresentableAccount()
        val cashId = s.readStored().accounts.values.first { it.name == "Cash" }.id
        show(s)

        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.reconcile_balance_unavailable)) }
        assertTrue("the representable account keeps its figure", shown("1,000"))

        // The unavailable row carries its name and the message and nothing else: no zero, no cached
        // balance, no saturated amount standing in for the figure.
        val message = ctx.getString(R.string.reconcile_balance_unavailable)
        rule.onNodeWithText("Overflowing  " + message).assertExists()
        // 1.98 is the account's all-event balance: the figure a fallback would put on that row.
        assertTrue("no stand-in figure is shown for it", !shown("1.98"))

        // The representable account is selected by default and can actually be reconciled.
        rule.onNode(hasText("The real figure") and hasSetTextAction()).performTextInput("900")
        rule.onNode(hasText("Reason") and hasSetTextAction()).performTextInput("Counted the drawer")
        rule.onNodeWithText(ctx.getString(R.string.entry_save)).assertIsEnabled()
        rule.onNodeWithText(ctx.getString(R.string.entry_save)).performClick()

        rule.waitUntil(timeoutMillis = 60_000) { s.readStored().balanceAsOf(cashId, day) == piastres(90_000) }
        val ledger = s.readStored()
        assertEquals("the counted figure is what the account holds for that day", piastres(90_000), ledger.balanceOf(cashId))
        assertEquals(piastres(90_000), ledger.balanceAsOf(cashId, day))

        // And what was written is exactly one adjustment on that day, moving the account by -100.00:
        // the same balance could be reached by a different event or by several.
        val adjustments = ledger.events.filter { event ->
            event.kind == EventKind.ADJUSTMENT &&
                event.legs.any { it.accountId == cashId } &&
                event.effectiveDate == day
        }
        assertEquals("one adjustment is posted for the day", 1, adjustments.size)
        val leg = adjustments.single().legs.single { it.accountId == cashId }
        assertEquals("the adjustment moves the account by the difference counted", piastres(-10_000), leg.amount)
    }

    /**
     * D-081 case (b): the account whose figure is unavailable cannot be saved, and nothing is posted
     * while it is the selected account.
     */
    @Test
    fun the_unrepresentable_account_cannot_be_saved_and_posts_nothing() {
        val (s, _) = storeWithOneUnrepresentableAccount()
        val before = s.readStored()
        show(s)
        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.reconcile_balance_unavailable)) }

        rule.onNodeWithText("Overflowing", substring = true).performClick()
        rule.onNode(hasText("The real figure") and hasSetTextAction()).performTextInput("100")
        rule.onNode(hasText("Reason") and hasSetTextAction()).performTextInput("Counted the drawer")

        rule.onNodeWithText(ctx.getString(R.string.entry_save)).assertIsNotEnabled()
        assertEquals("nothing may be posted against an unavailable figure", before.events.size, s.readStored().events.size)

        // And the other account is still the way out of it.
        rule.onNodeWithText("Cash", substring = true).performClick()
        rule.onNodeWithText(ctx.getString(R.string.entry_save)).assertIsEnabled()
    }

    /**
     * D-081 case (c): a ledger that cannot be loaded is the screen's failure, not one account's, and
     * it is never dressed up as an unavailable balance.
     */
    @Test
    fun a_ledger_that_cannot_be_loaded_stays_a_screen_failure() {
        val s = store()
        val failing = object : LedgerRepository by s {
            override fun readStored(): Ledger = throw IllegalStateException("storage is unavailable")
        }
        show(failing)

        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.reconcile_err_storage)) }
        assertTrue(
            "an unloaded ledger is not one account's unrepresentable figure",
            !shown(ctx.getString(R.string.reconcile_balance_unavailable)),
        )
        rule.onNodeWithText(ctx.getString(R.string.entry_save)).assertIsNotEnabled()
    }

    /**
     * D-081: when no account's figure for the date can be represented, the screen says so and Save
     * stays shut, rather than leaving Save enabled beside a message that says nothing can be done.
     */
    @Test
    fun no_account_representable_leaves_save_shut() {
        val s = store()
        val big = AddAccount(s)("Overflowing", AccountKind.CASH, piastres(0), "o", LocalDate.of(2027, 1, 1), t)
        AddIncome(s)(big.id, "i", piastres(Long.MAX_VALUE - 2), LocalDate.of(2027, 1, 2), t.plusSeconds(1))
        AddExpense(s)(big.id, "f", piastres(Long.MAX_VALUE - 100), LocalDate.of(2027, 1, 9), t.plusSeconds(2))
        ReconcileAccount(s)(big.id, piastres(100), "adj", LocalDate.of(2027, 1, 1), t.plusSeconds(3), "counted the drawer")

        show(s)
        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.reconcile_no_account_reconcilable)) }
        rule.onNodeWithText(ctx.getString(R.string.entry_save)).assertIsNotEnabled()
    }

    /**
     * D-081: the unavailable state belongs to the date it was read for. While another date's figures
     * are being read, the screen must not carry the previous date's message, or the message and the
     * figure beside it would describe two different days.
     */
    @Test
    fun the_unavailable_state_is_not_carried_across_a_date_change() {
        val s = store()
        val big = AddAccount(s)("Overflowing", AccountKind.CASH, piastres(0), "o", LocalDate.of(2027, 1, 1), t)
        AddIncome(s)(big.id, "i", piastres(Long.MAX_VALUE - 2), LocalDate.of(2027, 1, 2), t.plusSeconds(1))
        AddExpense(s)(big.id, "f", piastres(Long.MAX_VALUE - 100), LocalDate.of(2027, 1, 9), t.plusSeconds(2))
        ReconcileAccount(s)(big.id, piastres(100), "adj", LocalDate.of(2027, 1, 1), t.plusSeconds(3), "counted the drawer")

        val loads = AtomicInteger(0)
        val secondLoadStarted = CountDownLatch(1)
        val releaseSecondLoad = CountDownLatch(1)
        val slow = object : LedgerRepository by s {
            override fun readStored(): Ledger {
                if (loads.incrementAndGet() >= 2) {
                    secondLoadStarted.countDown()
                    releaseSecondLoad.await(60, TimeUnit.SECONDS)
                }
                return s.readStored()
            }
        }
        show(slow)
        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.reconcile_balance_unavailable)) }
        // The only account is unrepresentable on this date, so the screen says so as well.
        assertTrue(shown(ctx.getString(R.string.reconcile_no_account_reconcilable)))

        // 10 January: the same account is representable there, but the read has not answered yet.
        rule.onNodeWithText(EntryFlow.dateLabel(day, Locale.ENGLISH, false)).performClick()
        rule.onNodeWithText("Sunday, January 10, 2027").performClick()
        rule.onNode(hasText("Save") and hasAnyAncestor(isDialog())).performClick()
        rule.waitUntil(timeoutMillis = 60_000) { secondLoadStarted.count == 0L }
        rule.waitForIdle()

        assertTrue(
            "the previous date's unavailable state must not describe this date",
            !shown(ctx.getString(R.string.reconcile_balance_unavailable)),
        )
        assertTrue(
            "nor the previous date's all-unavailable line",
            !shown(ctx.getString(R.string.reconcile_no_account_reconcilable)),
        )
        rule.onNodeWithText(ctx.getString(R.string.entry_save)).assertIsNotEnabled()

        releaseSecondLoad.countDown()
        rule.waitUntil(timeoutMillis = 60_000) { shown("1.98") }
    }
}
