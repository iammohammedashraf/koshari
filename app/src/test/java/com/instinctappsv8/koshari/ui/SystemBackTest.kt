package com.instinctappsv8.koshari.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.instinctappsv8.koshari.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Audit item 25: system Back on the routes that open over the shell.
 *
 * Before this, the app installed no BackHandler at all, so Back on these three forms did nothing and
 * the only way out was the Cancel button. Each test presses Back through the real dispatcher rather
 * than calling the screen's callback, because the defect was that nothing was registered to receive
 * it.
 *
 * The handler stays enabled and swallows the press while a write is in flight. Disabling it instead
 * lets the press reach the host, which closes the screen mid-write, so the in-flight case is asserted
 * below rather than left to the Cancel button's own enabled state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SystemBackTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    private fun seeded(): Pair<LedgerStore, String> {
        val s = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        s.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("adj", "Adjustment", CategoryKind.ADJUSTMENT),
            ),
        )
        val day = LocalDate.of(2026, 12, 1)
        AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", day, t)
        AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", day, t)
        val card = AddAccount(s)("Visa", AccountKind.CARD, egp("0"), "o", day, t, creditLimit = egp("20000"))
        return s to card.id
    }

    /**
     * Draws [content] and lets the first composition settle.
     *
     * The handler is installed during composition, before either form has finished loading, so waiting
     * for the loaded ledger is neither needed nor safe: reconcile and edit-account do not render an
     * account name until their own load completes, and a wait on that text measures the load rather than
     * Back.
     */
    private fun show(content: @Composable () -> Unit) {
        rule.setContent {
            MaterialTheme { Surface { content() } }
        }
        rule.waitForIdle()
    }

    @Test
    fun back_on_transfer_cancels_it() {
        val (store, _) = seeded()
        var cancelled = 0
        show { TransferScreen(repo = store, onSaved = {}, onCancel = { cancelled++ }) }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, cancelled)
    }

    @Test
    fun back_on_reconcile_cancels_it() {
        val (store, _) = seeded()
        var cancelled = 0
        show { ReconcileScreen(repo = store, onSaved = {}, onCancel = { cancelled++ }) }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, cancelled)
    }

    /**
     * The defect in the first version of this fix: `BackHandler(enabled = !busy)` is skipped while a
     * write is in flight, and the press then reaches the host, which closes the screen mid-write. A
     * write in flight owns the screen until it resolves, so Back has to be swallowed, not disabled.
     *
     * The repository blocks inside the write so the press lands while `busy` is genuinely true, which
     * is the state the enabled-flag version got wrong.
     */
    @Test
    fun back_during_a_save_on_edit_account_is_swallowed() {
        val (store, cardId) = seeded()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        // The result of the await is kept rather than discarded (issue 221): a latch that never
        // releases would otherwise let the worker fall through and write, which is the opposite of
        // what this guard exists to prevent, and the test would go on to assert the wrong thing.
        val released = java.util.concurrent.atomic.AtomicBoolean(false)
        val slow = object : LedgerRepository by store {
            override fun setAccountName(accountId: String, name: String) {
                entered.countDown()
                released.set(release.await(10, TimeUnit.SECONDS))
                check(released.get()) { "the blocked write was never released, so nothing was held" }
                store.setAccountName(accountId, name)
            }
        }
        var cancelled = 0
        rule.setContent {
            MaterialTheme {
                Surface {
                    EditAccountScreen(repo = slow, accountId = cardId, onSaved = {}, onCancel = { cancelled++ })
                }
            }
        }
        rule.waitUntil(UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Visa").fetchSemanticsNodes().isNotEmpty()
        }
        // Renaming to the same name is not a write at all (RenameAccount returns before saving), so
        // the field is changed first: the press has to land while a write is genuinely in flight.
        rule.onNodeWithText("Visa").performTextReplacement("Visa card")
        rule.onNodeWithText(rule.activity.getString(R.string.entry_save)).performClick()
        rule.waitUntil(UI_WAIT_MILLIS) { entered.count == 0L }

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()

        assertEquals("Back left the screen while a save was in flight", 0, cancelled)
        rule.onNodeWithText(rule.activity.getString(R.string.edit_account_title)).assertIsDisplayed()

        release.countDown()
        rule.waitForIdle()
    }

    @Test
    fun back_on_edit_account_cancels_it() {
        val (store, cardId) = seeded()
        var cancelled = 0
        show {
            EditAccountScreen(
                repo = store,
                accountId = cardId,
                onSaved = {},
                onCancel = { cancelled++ },
            )
        }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, cancelled)
    }
}
