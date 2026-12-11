package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-006 (D-047): what the edit screen actually draws after a write whose read-back failed.
 *
 * The flow test can prove the report helper and the store, and it cannot see the screen. This one
 * drives the switch the way a user does, with the write committing and the first reload after it
 * throwing, and asserts on the composed result: the switch is on because the flag is stored, and the
 * words "Nothing was changed" are nowhere on the screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditAccountExclusionScreenTest {

    @get:Rule
    // The screen installs a BackHandler, which needs a dispatcher owner, so the rule hosts an activity
    // rather than composing into a bare harness.
    val rule = createAndroidComposeRule<ComponentActivity>()


    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val t = Instant.parse("2027-01-01T08:00:00Z")

    /**
     * The store, with the read that follows a write made to fail once. A device can fail either
     * half, and the screen has to survive the combination that used to lie.
     */
    private class FlakyRepo(private val inner: LedgerStore) : LedgerRepository by inner {
        var failLoadsAfterWrite = 0
        var failWrites = 0

        override fun load(): Ledger {
            if (failLoadsAfterWrite > 0) {
                failLoadsAfterWrite--
                throw IllegalStateException("the store could not be read")
            }
            return inner.load()
        }

        override fun setAccountExcluded(accountId: String, excluded: Boolean) {
            if (failWrites > 0) {
                failWrites--
                throw IllegalStateException("the store refused the write")
            }
            inner.setAccountExcluded(accountId, excluded)
            failLoadsAfterWrite++
        }
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h400dp-xxhdpi")
    fun a_committed_exclusion_whose_read_back_failed_shows_the_switch_on_and_never_says_nothing_changed() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, egp("500.00"), "o",
            LocalDate.of(2026, 12, 1), t,
        )
        val repo = FlakyRepo(store)

        rule.setContent {
            MaterialTheme {
                Surface {
                    EditAccountScreen(
                        repo = repo,
                        accountId = cash.id,
                        onSaved = {},
                        onCancel = {},
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty()
        }

        rule.onAllNodes(isToggleable())[0].performClick()

        // The write committed, so the switch has to end up on even though the first read after it
        // failed: the screen re-read and drew what is stored.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            runCatching { rule.onAllNodes(isToggleable())[0].assertIsOn() }.isSuccess
        }
        rule.onAllNodes(isToggleable())[0].assertIsOn()

        // The two messages that would be wrong here: the write did land, and it is known to have
        // landed, so neither "nothing was changed" nor "could not be confirmed" belongs on screen.
        rule.onAllNodesWithText(rule.activity.getString(R.string.edit_account_err_storage))
            .assertCountEquals(0)
        rule.onAllNodesWithText(rule.activity.getString(R.string.edit_account_err_unconfirmed))
            .assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h400dp-xxhdpi")
    fun a_write_that_does_not_commit_says_nothing_changed_and_the_switch_is_still_there_to_try_again() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, egp("500.00"), "o",
            LocalDate.of(2026, 12, 1), t,
        )
        val repo = FlakyRepo(store)
        repo.failWrites = 1

        rule.setContent {
            MaterialTheme {
                Surface {
                    EditAccountScreen(
                        repo = repo,
                        accountId = cash.id,
                        onSaved = {},
                        onCancel = {},
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty()
        }

        rule.onAllNodes(isToggleable())[0].performClick()

        // Nothing was stored, the screen could read the store, so "nothing was changed" is true
        // here and the switch shows the stored flag rather than the one that was asked for.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(rule.activity.getString(R.string.edit_account_err_storage))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse(store.load().accounts.getValue(cash.id).excluded)
        rule.onAllNodes(isToggleable())[0].assertIsOff()
        rule.onAllNodes(isToggleable())[0].assertIsEnabled()
        rule.onAllNodesWithText(rule.activity.getString(R.string.edit_account_err_unconfirmed))
            .assertCountEquals(0)

        // The failure released the screen: the same control, tried again, now stores the flag.
        rule.onAllNodes(isToggleable())[0].performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            runCatching { rule.onAllNodes(isToggleable())[0].assertIsOn() }.isSuccess
        }
        assertTrue(store.load().accounts.getValue(cash.id).excluded)
        rule.onAllNodesWithText(rule.activity.getString(R.string.edit_account_err_storage))
            .assertCountEquals(0)
    }
}
