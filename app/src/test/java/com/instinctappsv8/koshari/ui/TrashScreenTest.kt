package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.DeleteTransaction
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.ListTrash
import com.instinctappsv8.koshari.domain.TrashRetention
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.Digits
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * D-048 (F-026): the trash screen shows what was deleted, when it goes for good, and offers both
 * routes out of the trash.
 *
 * The domain tests prove what restore and purge do to the ledger. What this checks is the part a
 * person sees: the purge date the ruling requires on every entry, that an entry past its window is
 * gone before it is drawn rather than offered and then refused, and that the restore button restores
 * through the same operation the snackbar undo uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TrashScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = RuntimeEnvironment.getApplication()
    private val now: Instant = Instant.parse("2027-01-15T09:00:00Z")
    private val day = LocalDate.of(2027, 1, 10)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun seeded(): LedgerStore {
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        return store
    }

    // The screen draws its dates through the app's own helper, so the test asks that helper for the
    // expected text instead of repeating a pattern that could drift away from it.
    private fun formatted(instant: Instant): String =
        EntryFlow.dateLabel(localDate(instant), Locale(Locale.getDefault().language), false)

    @Test
    fun a_deleted_expense_is_listed_with_its_purge_date_and_restores() {
        val store = seeded()
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("1000"), "o", day, now.minusSeconds(600))
        val spent = AddExpense(store)(cash.id, "f", egp("250"), day, now.minusSeconds(500))
        val entry = DeleteTransaction(store)(spent.id, day.plusDays(1), now.minusSeconds(60))
        rule.setContent {
            MaterialTheme { Surface { TrashScreen(repo = store, onClose = {}, clock = { now }) } }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_kind_expense)).fetchSemanticsNodes().isNotEmpty()
        }

        // What it was, and the date it stops being restorable: 90 days after the delete.
        rule.onNodeWithText(ctx.getString(R.string.trash_kind_expense)).assertIsDisplayed()
        val purgeDate = formatted(TrashRetention.purgeAt(entry.deletedAt))
        rule.onNodeWithText(ctx.getString(R.string.trash_purge_on, purgeDate)).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.trash_deleted_on, formatted(entry.deletedAt))).assertIsDisplayed()

        rule.onNodeWithText(ctx.getString(R.string.trash_restore)).performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        // Restored through the same operation the snackbar undo calls: the money is back and the
        // trash is empty.
        assertEquals(egp("750"), store.readStored().balanceOf(cash.id))
        assertEquals(emptyList<String>(), ListTrash(store)().map { it.id })
    }

    @Test
    fun an_entry_past_its_purge_date_is_gone_before_the_screen_draws_it() {
        val store = seeded()
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("1000"), "o", day, now.minusSeconds(600))
        val spent = AddExpense(store)(cash.id, "f", egp("250"), day, now.minusSeconds(500))
        // Deleted 91 days before "now": one day past the window.
        val deletedAt = now.minusSeconds(91L * 24 * 60 * 60)
        DeleteTransaction(store)(spent.id, day, deletedAt)

        // The purge is held after it starts, so the screen can be asked what it draws while the
        // expired entry is still in storage. Waiting only for the end state would pass a screen
        // that listed the entry first and purged it afterwards.
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val held = object : LedgerRepository by store {
            override fun deleteTrashEntry(trashId: String) {
                started.countDown()
                // A hold that timed out would let the end-state assertions stand in for the
                // mid-purge ones, so a timeout fails the test instead of quietly deleting.
                check(release.await(5, TimeUnit.SECONDS)) { "the purge hold was never released" }
                store.deleteTrashEntry(trashId)
            }
        }

        rule.setContent {
            MaterialTheme { Surface { TrashScreen(repo = held, onClose = {}, clock = { now }) } }
        }

        assertTrue("the purge never started", started.await(5, TimeUnit.SECONDS))
        try {
            // Mid-purge, the expired entry must already be absent: it is past its window, so no row
            // of it may be drawn and no Restore may be offered for it.
            assertTrue(
                "an expired entry was drawn before the purge finished",
                rule.onAllNodesWithText(ctx.getString(R.string.trash_kind_expense)).fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "an expired entry offered a restore",
                rule.onAllNodesWithText(ctx.getString(R.string.trash_restore)).fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            release.countDown()
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        // Purged on open. The purge removed the trash entry only: the delete's reversal still
        // stands, so the account reads what it read before the expense was ever posted.
        assertEquals(emptyList<String>(), ListTrash(store)().map { it.id })
        assertEquals(egp("1000"), store.readStored().balanceOf(cash.id))
    }

    // The sweep and the read answer different questions. A purge that stops on one refused row is
    // not a trash that cannot be read, and the entries still in it stay reachable.
    @Test
    fun a_refused_purge_still_lists_the_trash_and_reports_itself() {
        val store = seeded()
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("1000"), "o", day, now.minusSeconds(600))
        val spent = AddExpense(store)(cash.id, "f", egp("250"), day, now.minusSeconds(500))
        // Deleted moments ago: still inside the window, so it is the row that must stay reachable.
        val recent = DeleteTransaction(store)(spent.id, day, now.minusSeconds(400))
        val old = AddExpense(store)(cash.id, "f", egp("100"), day, now.minusSeconds(300))
        // Deleted 91 days before "now": one day past the window, and its purge is refused below.
        DeleteTransaction(store)(old.id, day, now.minusSeconds(91L * 24 * 60 * 60))

        val refusing = object : LedgerRepository by store {
            override fun deleteTrashEntry(trashId: String) {
                throw IllegalStateException("the trash entry could not be removed")
            }
        }

        rule.setContent {
            MaterialTheme { Surface { TrashScreen(repo = refusing, onClose = {}, clock = { now }) } }
        }

        // Both in one condition: the failure line is set before the list is read, so waiting on it
        // alone could finish while the list is still empty and assert about a screen that has not
        // finished loading.
        val restoreLabel = ctx.getString(R.string.trash_restore)
        val recentRow = hasAnyAncestor(hasTestTag(TrashTags.row(recent.id)))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_purge_failed))
                .fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodes(hasText(restoreLabel) and recentRow, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        // The recent entry itself, by its own row, with its own Restore: not merely some row with a
        // button, which the expired entry alone would satisfy.
        assertTrue(
            "the refused purge took the recent entry with it",
            rule.onAllNodes(hasText(restoreLabel) and recentRow, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "a read failure was reported for a sweep that failed",
            rule.onAllNodesWithText(ctx.getString(R.string.trash_load_failed)).fetchSemanticsNodes().isEmpty(),
        )
    }

    // The language is pinned to English for this test: with an Arabic configuration the digits
    // setting would not be what put Arabic-Indic numerals on the screen, so the test would pass
    // even if the screen ignored the setting entirely.
    @Test
    @Config(sdk = [29], qualifiers = "en-rUS")
    fun the_dates_follow_the_digit_setting_the_user_chose() {
        val store = seeded()
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("1000"), "o", day, now.minusSeconds(600))
        val spent = AddExpense(store)(cash.id, "f", egp("250"), day, now.minusSeconds(500))
        val entry = DeleteTransaction(store)(spent.id, day.plusDays(1), now.minusSeconds(60))

        rule.setContent {
            CompositionLocalProvider(LocalSettings provides AppSettings(digits = Digits.ARABIC_INDIC)) {
                MaterialTheme { Surface { TrashScreen(repo = store, onClose = {}, clock = { now }) } }
            }
        }

        // The date is not the amount, but a reader who asked for Arabic-Indic digits must not see
        // one kind of numeral in the date and another beside the money. Both dates the row draws are
        // checked, in the English configuration the screen is running in.
        val english = Locale("en")
        val purgeDate = EntryFlow.dateLabel(localDate(TrashRetention.purgeAt(entry.deletedAt)), english, true)
        val deletedOn = EntryFlow.dateLabel(localDate(entry.deletedAt), english, true)
        assertTrue("the purge date kept western digits: $purgeDate", purgeDate.any { it in '\u0660'..'\u0669' })
        assertTrue("the delete date kept western digits: $deletedOn", deletedOn.any { it in '\u0660'..'\u0669' })
        val expectedPurge = ctx.getString(R.string.trash_purge_on, purgeDate)
        val expectedDeleted = ctx.getString(R.string.trash_deleted_on, deletedOn)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(expectedPurge).fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodesWithText(expectedDeleted).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(expectedPurge).assertIsDisplayed()
        rule.onNodeWithText(expectedDeleted).assertIsDisplayed()
    }
}
