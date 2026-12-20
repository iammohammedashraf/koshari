package com.instinctappsv8.koshari.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SetDebitCard
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #274: what the edit screen says after a write whose outcome it cannot see.
 *
 * The archive path is the reproduction the issue names. A write that landed and a write that did not
 * are two different sentences, and the old screen said the second one for both because the catch
 * could not tell them apart. The stored state decides now, the way F-006's exclusion control does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditAccountArchiveReportScreenTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val t = Instant.parse("2027-01-01T08:00:00Z")

    /**
     * The store, with the read that follows an archive made to fail once, and the archive write
     * itself optionally made to fail. Either half can fail on a device.
     */
    private class FlakyRepo(private val inner: LedgerStore) : LedgerRepository by inner {
        var failReadsAfterWrite = 0
        var failWrites = 0
        /** Reads that were made to fail, so a test can prove the branch it names was reached. */
        var readsFailed = 0

        override fun readStored(): Ledger {
            if (failReadsAfterWrite > 0) {
                failReadsAfterWrite--
                readsFailed++
                throw IllegalStateException("the store could not be read")
            }
            return inner.readStored()
        }

        override fun setAccountDebitCard(accountId: String, card: DebitCard?) {
            inner.setAccountDebitCard(accountId, card)
            failReadsAfterWrite++
        }

        override fun setAccountArchived(accountId: String, archived: Boolean) {
            if (failWrites > 0) {
                failWrites--
                throw IllegalStateException("the store refused the write")
            }
            inner.setAccountArchived(accountId, archived)
            failReadsAfterWrite++
        }
    }

    /** A bank account, so the debit card controls are drawn as well as the archive action. */
    private fun storeWithBankCard(card: Boolean): Pair<LedgerStore, String> {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val bank = AddAccount(store)(
            "CIB", AccountKind.BANK, egp("500.00"), "o",
            LocalDate.of(2026, 12, 1), t,
        )
        if (card) {
            SetDebitCard(store)(bank.id, DebitCard(label = "Visa", last4 = "4242"))
        }
        return store to bank.id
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
                    EditAccountScreen(repo = repo, accountId = accountId, onSaved = {}, onCancel = {})
                }
            }
        }
        rule.waitUntil(UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.edit_account_archive)).fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    private fun clickArchive() {
        rule.onNodeWithText(ctx.getString(R.string.edit_account_archive)).performScrollTo().performClick()
    }

    private fun waitForText(text: String) {
        rule.waitUntil(UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun an_archive_that_landed_whose_read_back_failed_never_says_nothing_changed() {
        val (store, accountId) = storeWithCash()
        val repo = FlakyRepo(store)

        draw(repo, accountId)
        clickArchive()

        // The write committed. The screen re-read, drew what is stored, and the control now offers
        // the restore: the account is archived and the user can see it.
        waitForText(ctx.getString(R.string.edit_account_restore))
        assertTrue(store.readStored().accounts.getValue(accountId).archived)
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_storage)).assertCountEquals(0)
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_unconfirmed)).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun a_card_removal_that_landed_whose_read_back_failed_clears_the_fields() {
        val (store, accountId) = storeWithBankCard(card = true)
        val repo = FlakyRepo(store)

        draw(repo, accountId)
        val remove = ctx.getString(R.string.edit_account_debit_card_remove)
        rule.waitUntil(UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(remove).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(remove).performScrollTo().performClick()

        // The card is gone from the store, and the screen says nothing about a save it cannot
        // confirm: a card that is absent and a read that failed are different answers.
        rule.waitUntil(UI_WAIT_MILLIS) {
            store.readStored().accounts.getValue(accountId).debitCard == null && repo.readsFailed == 1
        }
        rule.waitForIdle()
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_unconfirmed)).assertCountEquals(0)
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_storage)).assertCountEquals(0)
        // The behaviour the test is named for: the card's fields are empty. The account name is the
        // only field that still holds text, which says the label and the last four were cleared
        // rather than replaced with something else.
        val filled = rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.EditableText)?.text ?: "" }
            .filter { it.isNotEmpty() }
        assertEquals(listOf("CIB"), filled)
    }

    /**
     * The reconciliation compares the stored value with what was SUBMITTED, not with what the field
     * holds when the catch runs. The fields stay editable while a write is in flight, so a user who
     * types during the write would otherwise have a write that landed reported as "nothing was
     * changed", because the stored name no longer matches the field.
     */
    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun a_rename_that_landed_is_not_reported_as_unchanged_when_the_field_changed_meanwhile() {
        val (store, accountId) = storeWithCash()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = object : LedgerRepository by store {

            override fun setAccountName(accountId: String, name: String) {
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
                // The write lands and then throws, which is the case the catch exists for: the
                // rename is committed and the screen cannot tell from the exception alone.
                store.setAccountName(accountId, name)
                throw IllegalStateException("the store refused the write after committing it")
            }

        }
        val saved = AtomicBoolean(false)
        rule.setContent {
            MaterialTheme {
                Surface {
                    EditAccountScreen(
                        repo = slow,
                        accountId = accountId,
                        onSaved = { saved.set(true) },
                        onCancel = {},
                    )
                }
            }
        }
        rule.waitUntil(UI_WAIT_MILLIS) {
            rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()
        }

        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Rent")
        rule.onNodeWithText(ctx.getString(R.string.entry_save)).performScrollTo().performClick()
        // The write is now in flight, and the user types over the field before it returns.
        org.junit.Assert.assertTrue(entered.await(10, TimeUnit.SECONDS))
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("Something else")
        release.countDown()

        // "Rent" is what was submitted and what the store holds, so the write landed and the screen
        // behaves as the success path does rather than claiming nothing changed.
        rule.waitUntil(UI_WAIT_MILLIS) { saved.get() }
        assertEquals("Rent", store.readStored().accounts.getValue(accountId).name)
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_storage)).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun an_archive_that_did_not_land_says_nothing_changed() {
        val (store, accountId) = storeWithCash()
        val repo = FlakyRepo(store)
        repo.failWrites = 1

        draw(repo, accountId)
        clickArchive()

        // Nothing was stored and the store could be read, so "nothing was changed" is true here.
        waitForText(ctx.getString(R.string.edit_account_err_storage))
        assertFalse(store.readStored().accounts.getValue(accountId).archived)
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_restore)).assertCountEquals(0)
        rule.onAllNodesWithText(ctx.getString(R.string.edit_account_err_unconfirmed)).assertCountEquals(0)
    }
}
