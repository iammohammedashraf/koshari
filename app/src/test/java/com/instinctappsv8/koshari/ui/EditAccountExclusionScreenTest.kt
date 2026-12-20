package com.instinctappsv8.koshari.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
 *
 * The control sits below the fold of the test viewport, so it is scrolled to before it is clicked,
 * the way BackupScreenTest drives its switch. Without that scroll the click is injected outside the
 * window and no handler ever runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditAccountExclusionScreenTest {

    @get:Rule
    // The screen installs a BackHandler, which needs a dispatcher owner, so the rule hosts an activity
    // rather than composing into a bare harness.
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val t = Instant.parse("2027-01-01T08:00:00Z")

    /**
     * The store, with the read that follows a write made to fail once. A device can fail either
     * half, and the screen has to survive the combination that used to lie.
     */
    private class FlakyRepo(private val inner: LedgerStore) : LedgerRepository by inner {
        var failLoadsAfterWrite = 0
        var failWrites = 0

        override fun readStored(): Ledger {
            if (failLoadsAfterWrite > 0) {
                failLoadsAfterWrite--
                throw IllegalStateException("the store could not be read")
            }
            return inner.readStored()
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

    private fun storeWithCash(): Pair<LedgerStore, String> {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, egp("500.00"), "o",
            LocalDate.of(2026, 12, 1), t,
        )
        return store to cash.id
    }

    private fun draw(repo: LedgerRepository, accountId: String) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    EditAccountScreen(
                        repo = repo,
                        accountId = accountId,
                        onSaved = {},
                        onCancel = {},
                    )
                }
            }
        }
        rule.waitUntil(UI_WAIT_MILLIS) {
            rule.onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** The exclusion switch, scrolled into view and clicked the way a person reaches it. */
    private fun clickExclusionSwitch() {
        rule.onAllNodes(isToggleable())[0].performScrollTo().performClick()
    }

    /** True once the composed switch carries the state asked for, read from the semantics tree. */
    private fun switchReads(state: ToggleableState): Boolean =
        rule.onAllNodes(isToggleable()).fetchSemanticsNodes().any {
            it.config.getOrNull(SemanticsProperties.ToggleableState) == state
        }

    private fun waitForSwitch(state: ToggleableState) {
        rule.waitUntil(UI_WAIT_MILLIS) { switchReads(state) }
    }

    private fun waitForText(text: String) {
        rule.waitUntil(UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun a_committed_exclusion_whose_read_back_failed_shows_the_switch_on_and_never_says_nothing_changed() {
        val (store, accountId) = storeWithCash()
        val repo = FlakyRepo(store)

        draw(repo, accountId)
        clickExclusionSwitch()

        // The write committed, so the switch has to end up on even though the first read after it
        // failed: the screen re-read and drew what is stored.
        waitForSwitch(ToggleableState.On)
        rule.onAllNodes(isToggleable())[0].assertIsOn()

        // The two messages that would be wrong here: the write did land, and it is known to have
        // landed, so neither "nothing was changed" nor "could not be confirmed" belongs on screen.
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_storage)).assertCountEquals(0)
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_unconfirmed)).assertCountEquals(0)

        // The failed read-back released the screen. A `busy` left set by that path would draw the
        // control enabled in the tree only if the flag were cleared, so the control is used again and
        // the store is asked what it holds: the second toggle has to land, and land as off.
        rule.onAllNodes(isToggleable())[0].assertIsEnabled()
        clickExclusionSwitch()
        waitForSwitch(ToggleableState.Off)
        assertFalse(store.readStored().accounts.getValue(accountId).excluded)
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun a_write_that_does_not_commit_says_nothing_changed_and_the_switch_is_still_there_to_try_again() {
        val (store, accountId) = storeWithCash()
        val repo = FlakyRepo(store)
        repo.failWrites = 1

        draw(repo, accountId)
        clickExclusionSwitch()

        // Nothing was stored and the screen could read the store, so "nothing was changed" is true
        // here and the switch shows the stored flag rather than the one that was asked for.
        waitForText(ctx.getString(R.string.edit_account_err_storage))
        assertFalse(store.readStored().accounts.getValue(accountId).excluded)
        rule.onAllNodes(isToggleable())[0].assertIsOff()
        rule.onAllNodes(isToggleable())[0].assertIsEnabled()
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_unconfirmed)).assertCountEquals(0)

        // The failure released the screen: the same control, tried again, now stores the flag.
        clickExclusionSwitch()
        waitForSwitch(ToggleableState.On)
        assertTrue(store.readStored().accounts.getValue(accountId).excluded)
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_storage)).assertCountEquals(0)
    }
}
