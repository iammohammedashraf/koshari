package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createComposeRule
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
import com.instinctappsv8.koshari.domain.ListTrash
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * D-048 (F-026): delete from the transaction list, and the snackbar undo that is the shortcut into
 * the same restore the Trash screen offers.
 *
 * The domain tests prove what a delete and a restore do to the ledger. This proves the two things
 * only the screen can show: that deleting a row takes it out of the balance and puts it in the
 * trash, and that Undo in the snackbar puts it back through the same operation rather than through a
 * second write of its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AccountDetailDeleteTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = RuntimeEnvironment.getApplication()
    private val today: LocalDate = LocalDate.now()
    private val t: Instant = Instant.parse("2027-01-15T09:00:00Z")

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun seeded(): Pair<LedgerStore, String> {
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
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("1000"), "o", today, t)
        // Dated today so it falls inside the month the detail page opens on.
        AddExpense(store)(cash.id, "f", egp("250"), today, t, null)
        return store to cash.id
    }

    @Test
    fun deleting_a_row_trashes_it_and_the_snackbar_undo_restores_it() {
        val (store, accountId) = seeded()
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = store, accountId = accountId)
                }
            }
        }
        val deleteLabel = ctx.getString(R.string.detail_delete)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().isNotEmpty()
        }
        val rowsBefore = rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().size
        assertTrue("nothing to delete", rowsBefore > 0)

        rule.onAllNodesWithText(deleteLabel)[0].performClick()

        // The delete takes the row off the list and leaves the entry in the trash, which is the
        // durable route back.
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_deleted)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, ListTrash(store)().size)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().size == rowsBefore - 1
        }

        rule.onNodeWithText(ctx.getString(R.string.detail_undo)).performClick()

        // Undo goes through the same restore the trash screen uses: the trash entry is gone and the
        // row is back on the list.
        rule.waitUntil(timeoutMillis = 10_000) { ListTrash(store)().isEmpty() }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().size == rowsBefore
        }
        assertTrue("the trash entry was not restored", ListTrash(store)().isEmpty())
    }
}
