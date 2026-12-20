package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-080 under D-039: the balance the reconcile screen shows is the one the adjustment will be
 * computed against, read as of the date the reconciliation is for. A payment or expense dated after
 * that day has not happened on it and must not move the figure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class ReconcileAsOfBalanceTest {

    @get:Rule
    val rule = createComposeRule()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun seededStore(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("adj", "Reconciliation", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 12, 1), Instant.now())
        // 300.00 spent on 20 January, after the day being reconciled.
        AddExpense(store)(cash.id, "f", egp("300"), LocalDate.of(2027, 1, 20), Instant.now())
        return store
    }

    private fun show(repo: LedgerRepository, initialDate: LocalDate) {
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ReconcileScreen(repo = repo, onSaved = {}, onCancel = {}, initialDate = initialDate)
                }
            }
        }
    }

    /** A figure that differs from the balance, and a reason: what the form needs before a save. */
    private fun fillForm() {
        rule.onNode(hasText("The real figure") and hasSetTextAction()).performTextInput("900")
        rule.onNode(hasText("Reason") and hasSetTextAction()).performTextInput("Counted the drawer")
    }

    private fun shown(text: String) =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Opens the date button and picks [day] on the picker's calendar grid. */
    private fun pickDate(current: LocalDate, day: LocalDate) {
        rule.onNodeWithText(EntryFlow.dateLabel(current, Locale.ENGLISH, false)).performClick()
        val dayLabel = "%s, %s %d, %d".format(
            day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH),
            day.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH),
            day.dayOfMonth,
            day.year,
        )
        rule.onNodeWithText(dayLabel).performClick()
        rule.onNode(hasText("Save") and hasAnyAncestor(isDialog())).performClick()
        rule.waitForIdle()
    }

    @Test
    fun the_balance_shown_is_the_one_as_of_the_reconciliation_date() {
        show(seededStore(), LocalDate.of(2027, 1, 5))

        // 1,000.00 on 5 January, not the 700.00 the all-event balance holds.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("1,000") }
        assertTrue(
            "the all-event figure must not be the one shown",
            !shown("700"),
        )
    }

    /**
     * CodeRabbit 4895698918: the first test only ever sees the screen's first load, so a screen that
     * read the balance once and never again would pass it. This one changes the date on the screen
     * and requires the figure to be re-read for the new day.
     */
    @Test
    fun the_balance_is_re_read_when_the_reconciliation_date_changes() {
        show(seededStore(), LocalDate.of(2027, 1, 5))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("1,000") }

        pickDate(LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 20))

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("700") }
        assertTrue(
            "the figure for the day left behind must be gone",
            !shown("1,000"),
        )
    }

    /**
     * CodeRabbit 4895698910: while a new date's figures are still being read, the screen held the
     * previous date's balance and kept Save enabled, so a save in that window posted against a
     * figure the user could no longer see the date of. Both must wait for the load.
     */
    @Test
    fun the_stale_balance_and_save_wait_for_the_new_date_to_load() {
        val store = seededStore()
        val loads = AtomicInteger(0)
        val secondLoadStarted = CountDownLatch(1)
        val releaseSecondLoad = CountDownLatch(1)
        val slowRepo = object : LedgerRepository by store {
            override fun readStored(): Ledger {
                if (loads.incrementAndGet() >= 2) {
                    secondLoadStarted.countDown()
                    releaseSecondLoad.await(UI_WAIT_MILLIS, TimeUnit.MILLISECONDS)
                }
                return store.readStored()
            }
        }
        show(slowRepo, LocalDate.of(2027, 1, 5))

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("1,000") }
        rule.onNodeWithText("Save").assertIsEnabled()

        pickDate(LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 20))
        assertTrue("the second load must have been asked for", secondLoadStarted.await(UI_WAIT_MILLIS, TimeUnit.MILLISECONDS))

        // The new day's figures are not in yet: the old day's must not stand in for them.
        rule.waitForIdle()
        assertTrue(
            "the balance for 5 January must not be shown while 20 January is loading",
            !shown("1,000"),
        )
        rule.onNodeWithText("Save").assertIsNotEnabled()

        releaseSecondLoad.countDown()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("700") }
        rule.onNodeWithText("Save").assertIsEnabled()
    }

    /**
     * CodeRabbit 4895698914: a failed read left the screen's error up for good, so a date whose
     * figures loaded fine still told the user nothing had been recorded.
     */
    @Test
    fun a_failed_load_is_cleared_by_a_reload_that_succeeds() {
        val store = seededStore()
        val loads = AtomicInteger(0)
        val flaky = object : LedgerRepository by store {
            override fun readStored(): Ledger {
                if (loads.incrementAndGet() == 1) throw IllegalStateException("read failed")
                return store.readStored()
            }
        }
        show(flaky, LocalDate.of(2027, 1, 5))

        val failure = "That could not be saved"
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown(failure) }

        pickDate(LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 20))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("700") }

        assertTrue("a read that answered must clear the earlier failure", !shown(failure))
        rule.onNodeWithText("Save").assertIsEnabled()
    }

    /**
     * CodeRabbit 4895825072: a write that failed is not a read that failed. Clearing both on a date
     * reload hid a save that never landed and re-enabled Save without the posting having happened.
     */
    @Test
    fun a_failed_write_is_not_cleared_by_a_date_change() {
        val store = seededStore()
        val failing = object : LedgerRepository by store {
            override fun savePosting(ledger: Ledger, fromSeqExclusive: Int) {
                throw IllegalStateException("write failed")
            }
        }
        show(failing, LocalDate.of(2027, 1, 5))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("1,000") }
        fillForm()
        rule.onNodeWithText("Save").performClick()
        val failure = "That could not be saved"
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown(failure) }

        pickDate(LocalDate.of(2027, 1, 5), LocalDate.of(2027, 1, 20))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("700") }

        assertTrue(
            "a read that answered must not speak for a write that failed",
            shown(failure),
        )
    }

    /**
     * CodeRabbit 4895989966: with Save disabled after a failed write, the only way out was to cancel
     * and type the form again. Save is the retry now, and this holds it to that.
     */
    @Test
    fun a_failed_write_can_be_retried_without_closing_the_form() {
        val store = seededStore()
        val attempts = AtomicInteger(0)
        val failOnce = object : LedgerRepository by store {
            override fun savePosting(ledger: Ledger, fromSeqExclusive: Int) {
                if (attempts.incrementAndGet() == 1) throw IllegalStateException("write failed")
                store.savePosting(ledger, fromSeqExclusive)
            }
        }
        val saved = java.util.concurrent.atomic.AtomicBoolean(false)
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ReconcileScreen(
                        repo = failOnce,
                        onSaved = { saved.set(true) },
                        onCancel = {},
                        initialDate = LocalDate.of(2027, 1, 5),
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("1,000") }
        fillForm()

        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("That could not be saved") }

        // The failure is still up, and the same Save is the way out of it.
        rule.onNodeWithText("Save").assertIsEnabled()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { saved.get() }
        assertTrue("the retry must reach the store", attempts.get() == 2)
    }

    /**
     * CodeRabbit 4895989955: the guard that stops the date moving under a save in flight needs a test
     * that fails when the guard is removed. Submission is held inside its own read, then the date
     * control must be disabled.
     */
    @Test
    fun the_date_cannot_change_while_a_save_is_in_flight() {
        val store = seededStore()
        val loads = AtomicInteger(0)
        val submitStarted = CountDownLatch(1)
        val releaseSubmit = CountDownLatch(1)
        val slowSubmit = object : LedgerRepository by store {
            override fun readStored(): Ledger {
                if (loads.incrementAndGet() >= 2) {
                    submitStarted.countDown()
                    releaseSubmit.await(UI_WAIT_MILLIS, TimeUnit.MILLISECONDS)
                }
                return store.readStored()
            }
        }
        show(slowSubmit, LocalDate.of(2027, 1, 5))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { shown("1,000") }
        fillForm()

        rule.onNodeWithText("Save").performClick()
        // Pump the test loop until the submission has actually reached its read: a raw latch await
        // blocks the test thread and the effect never starts.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { submitStarted.count == 0L }
        rule.waitForIdle()

        // Every control the submission was built from is locked, not just the date: a late answer
        // must not describe a form the user has since edited.
        rule.onNodeWithText(EntryFlow.dateLabel(LocalDate.of(2027, 1, 5), Locale.ENGLISH, false))
            .assertIsNotEnabled()
        rule.onNodeWithText("Cash", substring = true).assertIsNotEnabled()
        // A disabled field has no SetText action, so these two are found by their text alone.
        rule.onNode(hasText("900", substring = true)).assertIsNotEnabled()
        rule.onNodeWithText("Reconciliation").assertIsNotEnabled()
        rule.onNode(hasText("Counted the drawer", substring = true)).assertIsNotEnabled()

        releaseSubmit.countDown()
        rule.waitForIdle()
    }
}
