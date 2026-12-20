package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.ListTrash
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.TrashEntry
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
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
 * The domain tests prove what a delete and a restore do to the ledger. This proves the screen's own
 * claim: that deleting the seeded expense takes that event out of the balance and puts it in the
 * trash, that the row stops offering the action, and that Undo puts the same event back and returns
 * the balance to what it was.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AccountDetailDeleteTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = RuntimeEnvironment.getApplication()
    private lateinit var deviceZone: TimeZone

    /**
     * The delete dates its reversal in the app's own calendar (Africa/Cairo) while the page picks the
     * month it opens on from the device zone. On a runner whose zone is UTC, a delete in the last two
     * hours of the last day of a month puts the reversal in the next month, so the closing balance the
     * page draws never returns to the restored figure and the wait below times out on the runner's
     * clock rather than on anything the screen does. Pinning the zone to the app's calendar, as
     * EffectiveDateTest does, puts the fixture and the screen on the same calendar at every hour.
     */
    @Before
    fun cairoDevice() {
        deviceZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Africa/Cairo"))
    }

    @After
    fun restoreDeviceZone() {
        TimeZone.setDefault(deviceZone)
    }

    // Read after the zone is pinned, not at construction: the field is built before @Before runs.
    private val today: LocalDate get() = LocalDate.now()
    private val t: Instant = Instant.parse("2027-01-15T09:00:00Z")

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private class Seeded(val store: LedgerStore, val accountId: String, val expenseId: String)

    private fun seeded(): Seeded {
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
        // The opening balance is dated in a previous month, so the month the page opens on holds
        // one deletable row and the row this test deletes is that row, named by its own id.
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, egp("1000"), "o", today.minusMonths(1),
            Instant.parse("2026-12-01T08:00:00Z"),
        )
        val expense = AddExpense(store)(cash.id, "f", egp("250"), today, t, null)
        return Seeded(store, cash.id, expense.id)
    }

    // The stored balance, not a period view of it: the assertion is about what the delete did to
    // the ledger, so it must not depend on which calendar period the test happens to run in.
    private fun balance(store: LedgerStore, accountId: String): Money =
        store.readStored().balanceOf(accountId)

    /** The page's history scroller: the list the rows live in. */
    private fun historyList() = rule.onNode(
        SemanticsMatcher("a history scroller") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)
                ?.startsWith(AccountDetailTags.historyPrefix) == true
        },
    )

    /** How many history rows the page says it drew, read from the tag the scroller carries. */
    private fun drawnRows(): Int =
        rule.onAllNodes(
            SemanticsMatcher("a history scroller") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)
                    ?.startsWith(AccountDetailTags.historyPrefix) == true
            },
        ).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag)?.substringAfterLast(':')?.toIntOrNull() }
            .maxOrNull() ?: 0

    @Test
    fun deleting_a_row_trashes_it_and_the_snackbar_undo_restores_it() {
        val (store, accountId, expenseId) = seeded().let { Triple(it.store, it.accountId, it.expenseId) }
        assertEquals(egp("750"), balance(store, accountId))
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = store, accountId = accountId)
                }
            }
        }
        val deleteLabel = ctx.getString(R.string.detail_delete)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().size == 1
        }
        // The balance the page draws, before anything is deleted: the 1,000 opening minus the 250
        // seeded expense. Asserted on screen, not only in storage, because the screen is what the
        // delete is supposed to change.
        assertTrue(
            "the page did not draw the 750 balance before the delete",
            rule.onAllNodesWithText("750", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )

        rule.onAllNodesWithText(deleteLabel)[0].performClick()

        // The event itself is what moves: it leaves the balance and lands in the trash.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_deleted)).fetchSemanticsNodes().isNotEmpty()
        }
        val trashed = ListTrash(store)()
        assertEquals(1, trashed.size)
        // The seeded 250 EGP expense itself, by id, not merely something of the right size: the row
        // the test clicked is the row that moved.
        assertEquals(listOf(expenseId), trashed.single().events.map { it.id })
        assertEquals(egp("1000"), balance(store, accountId))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("1,000", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the page still drew the deleted balance",
            rule.onAllNodesWithText("750", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        // And the row it came from no longer offers the action that would only be refused.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().isEmpty()
        }
        val rowsAfterDelete = drawnRows()
        assertTrue("the page drew no history after the delete", rowsAfterDelete > 0)

        rule.onNodeWithText(ctx.getString(R.string.detail_undo)).performClick()

        // Undo goes through the same restore the trash screen uses: the entry is gone and the same
        // expense counts again.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { ListTrash(store)().isEmpty() }
        assertEquals(egp("750"), balance(store, accountId))
        // The page re-read the ledger and the history grew by the restored copy: the undo is not
        // only a change in storage, it is a row on the screen again.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { drawnRows() > rowsAfterDelete }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("750", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the page still drew the deleted balance after the undo",
            rule.onAllNodesWithText("1,000", substring = true).fetchSemanticsNodes().isEmpty(),
        )

        // The undo leaves two rows: the restored copy, which is a live transaction, and the reversal
        // that deleted the original. Only the restored one may offer Delete; a screen that offered it
        // on the reversal too would be offering an action the ledger refuses. Both rows are checked,
        // not only the reversed original: a single Delete on the reversal would satisfy a check that
        // only looked at the reversed row and counted one control.
        val reversedLabel = ctx.getString(R.string.detail_reversed)
        val reversalLabel = ctx.getString(R.string.detail_reversal)
        val rows = drawnRows()
        var reversedRows = 0
        var reversalRows = 0
        var deletingRows = 0
        // The list is a LazyColumn: a row below the fold is not composed, so each row is scrolled
        // to before it is asked about. Without that the walk would report on whichever rows happen
        // to fit on screen rather than on the rows the page drew.
        for (i in 0 until rows) {
            val tag = AccountDetailTags.historyRow(i)
            historyList().performScrollToNode(hasTestTag(tag))
            // Unmerged: the row merges its children, so in the merged tree the row itself carries
            // the Delete text and no ancestor of it does. The unmerged tree is where the control and
            // the row it belongs to are separate nodes.
            val offersDelete = rule.onAllNodes(
                hasText(deleteLabel) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isNotEmpty()
            val isReversed = rule.onAllNodes(
                hasText(reversedLabel) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isNotEmpty()
            val isReversal = rule.onAllNodes(
                hasText(reversalLabel) and hasAnyAncestor(hasTestTag(tag)),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isNotEmpty()
            if (isReversed) {
                reversedRows++
                assertTrue("the reversed row $i offered Delete", !offersDelete)
            }
            if (isReversal) {
                reversalRows++
                assertTrue("the reversal row $i offered Delete", !offersDelete)
            }
            if (offersDelete) deletingRows++
        }
        assertEquals("the reversed original was not drawn", 1, reversedRows)
        assertEquals("the reversal was not drawn", 1, reversalRows)
        // With both of those drawn and neither offering Delete, the one row that does offer it is the
        // restored copy: the live row the action belongs on.
        assertEquals("rows offering Delete", 1, deletingRows)
    }

    /**
     * A delete that fails says so, changes nothing, and leaves the row offering the action it just
     * refused. The happy path proves the event moves; this proves the failure is not silent.
     */
    @Test
    fun a_refused_delete_is_reported_and_changes_nothing() {
        val seeded = seeded()
        val store = seeded.store
        val failing = object : LedgerRepository by store {
            override fun savePostingWithTrashEntry(ledger: Ledger, fromSeqExclusive: Int, entry: TrashEntry) {
                throw IllegalStateException("the row could not be written")
            }
        }
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = failing, accountId = seeded.accountId)
                }
            }
        }
        val deleteLabel = ctx.getString(R.string.detail_delete)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().size == 1
        }
        rule.onAllNodesWithText(deleteLabel)[0].performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_delete_failed)).fetchSemanticsNodes().isNotEmpty()
        }
        // Nothing moved: the balance is what it was, the trash is empty, and the row still offers the
        // action, because refusing it again is the honest answer rather than removing the control.
        assertEquals(egp("750"), balance(store, seeded.accountId))
        assertEquals(emptyList<String>(), ListTrash(store)().map { it.id })
        assertEquals(1, rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().size)
    }

    /**
     * A restore that fails says so and leaves the entry in the trash. The undo is the same restore
     * the trash screen offers, so losing it must not look like the delete never happened.
     */
    @Test
    fun a_refused_undo_is_reported_and_leaves_the_entry_in_the_trash() {
        val seeded = seeded()
        val store = seeded.store
        // The delete itself succeeds; only the way back is refused.
        val failing = object : LedgerRepository by store {
            override fun savePostingWithTrashRemoval(ledger: Ledger, fromSeqExclusive: Int, trashId: String) {
                throw IllegalStateException("the row could not be written")
            }
        }
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = failing, accountId = seeded.accountId)
                }
            }
        }
        val deleteLabel = ctx.getString(R.string.detail_delete)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(deleteLabel).fetchSemanticsNodes().size == 1
        }
        rule.onAllNodesWithText(deleteLabel)[0].performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_deleted)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, ListTrash(store)().size)

        rule.onNodeWithText(ctx.getString(R.string.detail_undo)).performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_restore_failed)).fetchSemanticsNodes().isNotEmpty()
        }
        // The entry is still restorable from the trash screen, and the money is still out of the
        // balance: a refused undo is a refusal, not a partial restore.
        assertEquals(1, ListTrash(store)().size)
        assertEquals(egp("1000"), balance(store, seeded.accountId))
    }
}
