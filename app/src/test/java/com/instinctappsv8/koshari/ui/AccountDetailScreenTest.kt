package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SetDebitCard
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.DebtDirection
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-011's account detail is one scroller. The linked records sit above the history and grow with
 * the account, so as fixed content they could take the room the history needs and leave a screen
 * that cannot be scrolled to reach it. This proves the page scrolls as one list: with a linked
 * section long enough to fill a short viewport, the records at the end of it and the history below
 * are both reachable by scrolling.
 */
/**
 * The page scroller, once the screen has drawn history rows into it.
 *
 * The history is read in the background, so the rows do not exist until that read answers, and a
 * scroll that runs before it has nothing to scroll to: the lazy list has no row to find, and the
 * scroll fails on a screen that is drawing correctly. Waiting on the drawn row count is also what
 * lets the test tell a right answer from a wrong one, because a screen that dropped the rows
 * leaves the count at zero.
 */
private val drewHistoryRows = SemanticsMatcher("the page scroller was drawn with history rows") { node ->
    val tag = node.config.getOrNull(SemanticsProperties.TestTag)
    tag != null && tag.startsWith(AccountDetailTags.historyPrefix) &&
        (tag.substringAfterLast(':').toIntOrNull() ?: 0) > 0
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountDetailScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        return store
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `a long linked section scrolls, and the history below it is reachable`() {
        val store = store()
        val today = LocalDate.now()
        AddAccount(store)(
            ctx.getString(R.string.default_cash_account), AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.readStored().accounts.values.first { it.kind == AccountKind.CASH }.id
        repeat(20) { i ->
            AddExpense(store)(
                cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z").plusSeconds(i.toLong()),
                null,
            )
        }
        // The linked section is what makes the page long: twelve records, each a row of its own.
        val repo = object : LedgerRepository by store {
            override fun loadDebts(): List<Debt> = (1..12).map { n ->
                Debt(
                    id = "d$n",
                    direction = DebtDirection.LENT,
                    counterparty = "Person $n",
                    trackingAccountId = cashId,
                    principal = egp("100.00"),
                    date = today,
                )
            }
        }

        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = cashId)
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_linked_title)).fetchSemanticsNodes().isNotEmpty()
        }

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isNotEmpty()
        }
        val scroller = rule.onNode(drewHistoryRows)
        // The last linked record is below the fold on a 400dp viewport, and scrolling has to reach it.
        // All fixture debts share a date, so the order is by id as a string: d1, d10, d11, d12, d2 ...
        // d9. Person 9 is therefore last, and a screen that drew only the first four would fail here.
        scroller.performScrollToNode(hasText("Debt with Person 9"))
        rule.onNodeWithText("Debt with Person 9").assertIsDisplayed()
        // And the history below it is reachable in the same scroller rather than buried under it.
        // The target is the row's own date line, which only a history row draws: the summary above
        // it draws the closing balance and the net movement, and the linked section draws names and
        // figures, so a matcher on 10.00 can be satisfied by the summary while every history row is
        // missing or unreachable. The date line is also the row itself rather than a count of rows,
        // which says what the screen was given and not what the list composed.
        val rowDate = today.format(
            java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("en-GB")),
        )
        scroller.performScrollToNode(hasText(rowDate))
        // The row itself, found by the tag only a history row carries, and asserted on its own
        // content: the date and the amount it draws, and that the row is actually on screen after
        // the scroll rather than only present in the semantics tree. The summary above draws 10.00
        // as well, so an assertion that is not scoped to the row can pass with every history row
        // missing.
        rule.onNodeWithTag(AccountDetailTags.historyRow(0))
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText(rowDate)))
            .assert(hasAnyDescendant(hasText("10.00", substring = true)))
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `a failed linked read is reported, and the screen keeps its history`() {
        val store = store()
        val today = LocalDate.now()
        AddAccount(store)(
            ctx.getString(R.string.default_cash_account), AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.readStored().accounts.values.first { it.kind == AccountKind.CASH }.id
        AddExpense(store)(
            cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null,
        )
        // The history read succeeds and the linked read fails, which is the case the screen has to
        // survive: before the handler existed the exception left the LaunchedEffect and took the
        // whole screen with it, so this test fails on that code.
        val repo = object : LedgerRepository by store {
            override fun loadDebts(): List<Debt> =
                throw IllegalStateException("the debt table could not be read")
        }

        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = cashId)
                }
            }
        }

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_linked_unavailable))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.detail_linked_unavailable)).assertIsDisplayed()
        // And the section does not pretend the account has nothing attached: the failure is what is
        // drawn, not an empty list.
        assertTrue(
            "a failed read was drawn as an empty section",
            rule.onAllNodesWithText(ctx.getString(R.string.detail_linked_title))
                .fetchSemanticsNodes().isNotEmpty(),
        )
        // The history is still there, so the page is standing rather than crashed. The row sits
        // below the fold at this viewport, and the summary also draws 10.00, so the assertion
        // scrolls to the row's own date line: an assertion on the amount would pass even if every
        // history row had been dropped, and one on the date without scrolling would fail because a
        // lazy list never composes the items below the fold.
        val rowDate = today.format(
            java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("en-GB")),
        )
        // The history read answers after the linked read, so the rows are not in the list yet when
        // the failure above is on screen: without this wait the scroll runs against a list that has
        // nothing to scroll to, which is the failure this test was filed for.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(drewHistoryRows)
            .performScrollToNode(hasTestTag(AccountDetailTags.historyRow(0)))
        rule.onNodeWithTag(AccountDetailTags.historyRow(0))
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText(rowDate)))
            .assert(hasAnyDescendant(hasText("10.00", substring = true)))
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `a ledger read that fails after a success does not keep the previous rows`() {
        val store = store()
        val today = LocalDate.now()
        AddAccount(store)(
            ctx.getString(R.string.default_cash_account), AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.readStored().accounts.values.first { it.kind == AccountKind.CASH }.id
        AddExpense(store)(
            cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null,
        )
        // The read is made to fail by the test, not by counting calls: a count also moves when the
        // page reads the linked records, which would make the test depend on that ordering.
        val failReads = AtomicBoolean(false)
        val repo = object : LedgerRepository by store {
            override fun readStored(): Ledger {
                if (failReads.get()) throw IllegalStateException("the ledger could not be read")
                return store.readStored()
            }
        }
        val rowDate = today.format(
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("en-GB")),
        )
        var refreshKey by mutableStateOf(0)
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = cashId, refreshKey = refreshKey)
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnIdle {
            failReads.set(true)
            refreshKey = 1
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_unavailable))
                .fetchSemanticsNodes().isNotEmpty()
        }
        // The rows of the read that succeeded must not still be on screen under the failed one.
        assertTrue(
            "a failed ledger read kept the previous rows on screen",
            rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `switching account does not keep the previous account's rows`() {
        val store = store()
        val today = LocalDate.now()
        AddAccount(store)(
            "Cash", AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.readStored().accounts.values.first { it.name == "Cash" }.id
        AddAccount(store)(
            "Wallet", AccountKind.CASH, egp("100.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T09:00:00Z"),
        )
        val walletId = store.readStored().accounts.values.first { it.name == "Wallet" }.id
        AddExpense(store)(
            cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null,
        )
        val rowDate = today.format(
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("en-GB")),
        )
        var accountId by mutableStateOf(cashId)
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = store, accountId = accountId)
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnIdle { accountId = walletId }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_empty))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the previous account's rows were drawn under the new account",
            rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `a refresh does not leave the previous list under the handle while it is pending`() {
        val store = store()
        val today = LocalDate.now()
        AddAccount(store)(
            ctx.getString(R.string.default_cash_account), AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.readStored().accounts.values.first { it.kind == AccountKind.CASH }.id
        AddExpense(store)(
            cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null,
        )
        val rowDate = today.format(
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("en-GB")),
        )
        val pending = CountDownLatch(1)
        val blockReads = AtomicBoolean(false)
        val repo = object : LedgerRepository by store {
            override fun readStored(): Ledger {
                // Held until the test has looked at the page, and released in a finally so a
                // failed assertion cannot leave this read blocked.
                if (blockReads.get()) pending.await()
                return store.readStored()
            }
        }
        var refreshKey by mutableStateOf(0)
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = cashId, refreshKey = refreshKey)
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isNotEmpty()
        }
        // The row is on screen before the refresh, so its absence below is a fact about the
        // refresh rather than about a page that never drew it.
        assertTrue(
            "the row was not on screen before the refresh, so the check below proves nothing",
            rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isNotEmpty(),
        )
        try {
            rule.runOnIdle {
                blockReads.set(true)
                refreshKey = 1
            }
            rule.waitForIdle()
            // While the new read is pending the page must not publish a handle over the old rows,
            // and it must not keep drawing them either: a regression that kept the rows and only
            // dropped the handle would pass a tag check on its own.
            assertTrue(
                "the old list kept its handle while the refresh was pending",
                rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isEmpty(),
            )
            assertTrue(
                "the previous account's row stayed on screen while the refresh was pending",
                rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            pending.countDown()
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `a read that a key change cancelled cannot publish`() {
        val store = store()
        val today = LocalDate.now()
        AddAccount(store)(
            "Cash", AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.readStored().accounts.values.first { it.name == "Cash" }.id
        AddAccount(store)(
            "Wallet", AccountKind.CASH, egp("100.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T09:00:00Z"),
        )
        val walletId = store.readStored().accounts.values.first { it.name == "Wallet" }.id
        AddExpense(store)(
            cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null,
        )
        val rowDate = today.format(
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("en-GB")),
        )
        // What this asserts, and what it does not. It asserts a user-visible property: the page
        // ends on the new account and never draws the previous account's rows when the switch
        // happens while a read is in flight. It does NOT catch the state race CodeRabbit found on
        // the reviewed head - the pre-fix screen passed this very test (run 48201014588). That
        // race needs the older read to finish after the newer one has published, and with the
        // monitor in `AccountDetailState.apply` that ordering cannot be constructed at all: a test
        // that forces it deadlocks instead of failing. The regression proof for the race is
        // `AccountDetailStateTest.a call cannot narrow a ledger another call replaced under it`,
        // which proves the two calls cannot overlap at the entry to `load()`.
        //
        // The ordering comes from latches inside the fixture, never from elapsed time: the test
        // waits for the old page's ledger read to be inside the fixture and switches account while
        // it is there, so the read that the switch cancels is still in flight when the new page's
        // read answers. The cancelled effect is released before the assertions, so a publish by it
        // would be on screen when they run.
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val ledgerCalls = AtomicInteger(0)
        val repo = object : LedgerRepository by store {
            override fun readStored(): Ledger {
                when (ledgerCalls.getAndIncrement()) {
                    0 -> {
                        firstEntered.countDown()
                        releaseFirst.await()
                    }
                    1 -> secondEntered.countDown()
                }
                return store.readStored()
            }
        }
        var accountId by mutableStateOf(cashId)
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = accountId)
                }
            }
        }
        try {
            // The first read is inside the ledger before the switch, so the overlap this test is
            // about is a fact it established rather than one it hopes for.
            assertTrue(
                "the first read never entered the ledger",
                firstEntered.await(10, TimeUnit.SECONDS),
            )
            rule.runOnIdle { accountId = walletId }
            rule.waitForIdle()
            // Let the old page's read finish; the new page's read starts behind it, and the old
            // page's effect goes on to its linked read, which is held.
            releaseFirst.countDown()
            assertTrue(
                "the switched-to account was never read",
                secondEntered.await(10, TimeUnit.SECONDS),
            )
        } finally {
            releaseFirst.countDown()
        }
        // The new account has no rows of its own: the empty period is what a correct page draws.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_empty))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the cancelled read published the previous account's rows",
            rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isEmpty(),
        )
        rule.waitForIdle()
        assertTrue(
            "the cancelled read published the previous account's rows",
            rule.onAllNodesWithText(rowDate).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "the cancelled read published a list of its own",
            rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isEmpty(),
        )
    }

    /**
     * Issue 197: a restore replaces the active ledger under a screen that is still open. The account
     * id and the refresh key do not change, so a linked read keyed only on those kept the previous
     * ledger's records on screen while the history above them came from the new one. The store here
     * is swapped for a second one holding the same account and different records, which is what the
     * restore leaves behind.
     */
    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `replacing the repository reloads the linked records instead of keeping the old ledger's`() {
        val store = store()
        val today = localDate(Instant.now())
        AddAccount(store)(
            "Cash", AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.readStored().accounts.values.first { it.name == "Cash" }.id
        AddExpense(store)(
            cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null,
        )
        val before = object : LedgerRepository by store {
            override fun loadDebts(): List<Debt> = listOf(
                Debt(
                    id = "d-old",
                    direction = DebtDirection.LENT,
                    counterparty = "Person Old",
                    trackingAccountId = cashId,
                    principal = egp("100.00"),
                    date = today,
                ),
            )
        }
        // The restored ledger carries the same account, because that is the page that stays open,
        // and different records attached to it.
        val restoredDb = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val restoredStore = LedgerStore(restoredDb)
        restoredStore.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        restoredStore.saveAccounts(listOf(store.readStored().accounts.getValue(cashId)), emptyMap())
        val after = object : LedgerRepository by restoredStore {
            override fun loadDebts(): List<Debt> = listOf(
                Debt(
                    id = "d-new",
                    direction = DebtDirection.LENT,
                    counterparty = "Person New",
                    trackingAccountId = cashId,
                    principal = egp("250.00"),
                    date = today,
                ),
            )
        }
        val oldLabel = ctx.getString(R.string.detail_linked_debt, "Person Old")
        val newLabel = ctx.getString(R.string.detail_linked_debt, "Person New")

        var repo by mutableStateOf<LedgerRepository>(before)
        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = cashId)
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(oldLabel).fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnIdle { repo = after }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(newLabel).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the previous ledger's record stayed on screen after the ledger was replaced",
            rule.onAllNodesWithText(oldLabel).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "the restored ledger's figure was not drawn",
            rule.onAllNodesWithText("250.00", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    /**
     * Issue 207, item 1: the history rows are keyed with a prefix, so a stored event id that equals
     * a control key cannot collide with it and fail the whole list at draw time. The id here is
     * exactly "title", which is the key the page title item carries: with the prefix removed the
     * lazy list is handed the same key twice and throws while composing, so this test fails on that
     * code rather than passing on it.
     */
    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `a history row whose event id equals a control key draws beside that control`() {
        val store = store()
        // The screen selects history by the app's Cairo date, so a UTC date taken near midnight
        // would put this fixture outside the period the page asks for and time out on a correct
        // screen.
        val today = localDate(Instant.now())
        AddAccount(store)(
            "Cash", AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val before = store.readStored()
        val cashId = before.accounts.values.first { it.name == "Cash" }.id
        // Posted through the ledger with a chosen id, because AddExpense generates a UUID and an id
        // that collides with a control key is what this test is about.
        // The store's watermark is the persisted trail position, read before the event is added.
        val watermark = before.events.size - 1
        before.post(
            LedgerEvent(
                id = "title",
                effectiveDate = today,
                createdAt = Instant.parse("2026-12-05T07:00:00Z"),
                kind = EventKind.EXPENSE,
                groupId = "grp-control-key",
                legs = listOf(
                    LedgerLeg(id = "leg-control-key-account", accountId = cashId, amount = egp("-10.00")),
                    LedgerLeg(id = "leg-control-key-category", categoryId = "f", amount = egp("10.00")),
                ),
            ),
        )
        store.savePosting(before, watermark)

        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = store, accountId = cashId)
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isNotEmpty()
        }
        // Both the control and the row are on the page: the list drew the row instead of throwing.
        rule.onNodeWithText("Cash").assertIsDisplayed()
        rule.onNodeWithTag(AccountDetailTags.historyRow(0))
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("10.00", substring = true)))
    }

    /**
     * Issue 207, item 2: the linked label takes what is left after the amount is measured, so a
     * counterparty name wider than the viewport shortens the name and never the figure. The
     * fixtures elsewhere use "Person 1" to "Person 9", none of which is wide enough to exercise
     * it; this name is wider than a 360dp page on its own. With the weight removed the label takes
     * the width, the figure is laid out past the row and the assertion fails.
     */
    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `a counterparty name wider than the page does not push the figure out of the row`() {
        val store = store()
        val today = localDate(Instant.now())
        AddAccount(store)(
            "Cash", AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.readStored().accounts.values.first { it.name == "Cash" }.id
        AddExpense(store)(
            cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null,
        )
        val longName =
            "Abdelrahman Mohamed Ashraf Ibrahim Hassan Mostafa Abdelwahab El-Sayed Abdelaziz Hussein"
        val repo = object : LedgerRepository by store {
            override fun loadDebts(): List<Debt> = listOf(
                Debt(
                    id = "d-long",
                    direction = DebtDirection.LENT,
                    counterparty = longName,
                    trackingAccountId = cashId,
                    principal = egp("100.00"),
                    date = today,
                ),
            )
        }

        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = cashId)
                }
            }
        }
        val label = ctx.getString(R.string.detail_linked_debt, longName)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
        // The label is drawn shortened rather than taking the row: one line, and no wider than the
        // page it sits on.
        val page = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val labelNode = rule.onNodeWithText(label).fetchSemanticsNode()
        assertTrue(
            "the label was laid out wider than the page: ${labelNode.boundsInRoot} against $page",
            labelNode.boundsInRoot.right <= page.right + 0.5f,
        )
        // And the figure it stands at is inside the row that draws it, not merely inside the page.
        // A figure laid out beyond the row is clipped to nothing, so its width is the first thing
        // to check: a node with no width is not on screen however far inside its bounds are.
        val row = rule.onNodeWithTag(AccountDetailTags.linkedRow(0)).fetchSemanticsNode().boundsInRoot
        val figures = rule.onAllNodesWithText("100.00", substring = true).fetchSemanticsNodes()
        assertTrue("the linked figure was not drawn at all", figures.isNotEmpty())
        assertTrue(
            "the figure was pushed out of the row and clipped: ${figures.map { it.boundsInRoot }} against the row $row",
            figures.any { it.boundsInRoot.width > 0f && it.boundsInRoot.right <= row.right + 0.5f },
        )
        // The whole amount is drawn, not a few digits of it: a figure narrowed inside the row still
        // matches its text, so the row assertion above is not enough on its own.
        assertTrue(
            "the figure was narrowed inside the row: ${figures.map { it.boundsInRoot }} against the row $row",
            figures.any { it.boundsInRoot.width >= row.width * 0.25f },
        )
    }
}

/**
 * F-002 (D-046): a bank account with a debit card draws the card on the account's own page, as a
 * view of that account. A builder test cannot see this: the card item is composed inside the
 * scroller, so the assertion is made on what the screen actually drew.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountDetailDebitCardDrawTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun `a bank account with a debit card draws the card and says it shares the balance`() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val today = LocalDate.now()
        val bankId = AddAccount(store)(
            "CIB", AccountKind.BANK, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        ).id
        SetDebitCard(store)(bankId, DebitCard("Salary card", "4242"))

        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = store, accountId = bankId)
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_debit_card_title))
                .fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithText("Salary card").assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.detail_debit_card_ending, "4242")).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.detail_debit_card_shares)).assertIsDisplayed()
    }
}
