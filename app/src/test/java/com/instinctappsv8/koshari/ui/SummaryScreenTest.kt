package com.instinctappsv8.koshari.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.DeleteTransaction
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
import org.robolectric.annotation.Config

/**
 * F-102: what the summary screen actually draws and what a screen reader is told.
 *
 * The ledger test proves each posting is counted once; this checks the part a person reads. That a
 * container's card is its whole subtree while its sub's card is its own, that opening a card shows
 * its subs and opening a sub shows the postings behind it, that the card is a real expandable node
 * whose state is announced rather than a picture that changes, and that a month with nothing in it
 * says so instead of drawing a figure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SummaryScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val now: Instant = Instant.parse("2026-12-15T09:00:00Z")
    private val today = LocalDate.of(2026, 12, 15)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun store(): LedgerStore {
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE, colour = "#C05621", sortOrder = 0),
                Category("p", "Eating out", CategoryKind.EXPENSE, parentId = "f", sortOrder = 0),
                Category("c", "Cafe", CategoryKind.EXPENSE, parentId = "p", colour = "#8E2E5A", sortOrder = 0),
                Category("d", "Delivery", CategoryKind.EXPENSE, parentId = "p", sortOrder = 1),
                Category("g", "Groceries", CategoryKind.EXPENSE, parentId = "f", sortOrder = 1),
                Category("t", "Transport", CategoryKind.EXPENSE, colour = "#1B5E9E", sortOrder = 2),
                Category("s", "Salary", CategoryKind.INCOME, colour = "#0F6E6E", sortOrder = 3),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("20000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        AddExpense(store)(cash.id, "c", egp("30"), LocalDate.of(2026, 12, 5), now.minusSeconds(600), "Coffee")
        AddExpense(store)(cash.id, "d", egp("145.50"), LocalDate.of(2026, 12, 6), now.minusSeconds(500), "Dinner")
        AddExpense(store)(cash.id, "g", egp("1280.25"), LocalDate.of(2026, 12, 7), now.minusSeconds(400), "Weekly shop")
        AddExpense(store)(cash.id, "t", egp("75"), LocalDate.of(2026, 12, 8), now.minusSeconds(300), "Metro")
        return store
    }

    /** December nets to -150: a 100 food expense, and a trashed 250 transport expense from November. */
    private fun negativePeriodStore(): LedgerStore {
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE, colour = "#C05621", sortOrder = 0),
                Category("t", "Transport", CategoryKind.EXPENSE, colour = "#1B5E9E", sortOrder = 1),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("20000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        AddExpense(store)(cash.id, "f", egp("100"), LocalDate.of(2026, 12, 1), now.minusSeconds(600), "Lunch")
        val old = AddExpense(store)(cash.id, "t", egp("250"), LocalDate.of(2026, 11, 20), now.minusSeconds(500), "Metro")
        DeleteTransaction(store)(old.id, LocalDate.of(2026, 12, 5), now, "deleted")
        return store
    }

    /**
     * The card itself, not the builder: the percentage a person reads has to be the bounded one.
     * With the old ratio the Food card read -67% here, because December nets to -150.
     */
    @Test
    fun `a card in a period that nets below zero reads no share`() {
        open(negativePeriodStore())
        rule.onNodeWithContentDescription("Food").assertIsDisplayed()
        // A period with no positive total has no shares to rescale, so the card says what it counted
        // and no percentage at all rather than "0% of the month" (issue 121, item 57).
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("1 transaction").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(
            hasContentDescription("Food") and hasText("1 transaction"),
        ).assertIsDisplayed()
        rule.onAllNodesWithText("% of the month", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("67", substring = true).assertCountEquals(0)
    }

    /** A second ledger, as a restore would leave behind: one 777.00 expense under Eating out. */
    private fun restoredStore(): LedgerStore {
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE, colour = "#C05621", sortOrder = 0),
                Category("p", "Eating out", CategoryKind.EXPENSE, parentId = "f", sortOrder = 0),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("9000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        AddExpense(store)(cash.id, "p", egp("777"), LocalDate.of(2026, 12, 5), now.minusSeconds(600), "Restored")
        return store
    }

    /**
     * A restore replaces the store under the running app (MainActivity adopts the replacement after
     * a backup transition). A summary already on screen has to re-read, or it keeps showing the
     * previous ledger's figures: the restore path is exactly where a stale figure costs trust.
     */
    @Test
    fun `a summary on screen shows the restored ledger when the store is replaced`() {
        val first = store()
        val restored = restoredStore()
        val repo = androidx.compose.runtime.mutableStateOf<LedgerRepository>(first)
        rule.setContent {
            Surface { SummaryScreen(repo = repo.value, onClose = {}, today = { today }) }
        }
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("1,455.75", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()

        repo.value = restored

        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("777.00", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("777.00", substring = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText("1,455.75", substring = true).assertCountEquals(0)
    }

    private fun open(store: LedgerStore = store()) {
        rule.setContent {
            Surface { SummaryScreen(repo = store, onClose = {}, today = { today }) }
        }
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
    }

    private fun stateOf(name: String): String {
        val node = rule.onNodeWithContentDescription(name).fetchSemanticsNode()
        val states = node.config.getOrElse(
            androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
        ) { "" }
        return states
    }

    @Test
    fun `a container's card is its whole subtree and its sub's card is its own`() {
        open()
        // Food is Food's own 0 + Eating out (30 + 145.50) + Groceries 1280.25 = 1455.75, and the
        // three postings under it are counted once each.
        rule.onNodeWithContentDescription("Food").assertIsDisplayed()
        rule.onNodeWithText("1,455.75", substring = true).assertIsDisplayed()
        rule.onNodeWithText("3 transactions", substring = true).assertIsDisplayed()

        rule.onNodeWithContentDescription("Food").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Eating out").fetchSemanticsNodes().isNotEmpty()
        }
        // The sub carries its own subtree, not the parent's figure: 30 + 145.50.
        rule.onNodeWithText("175.50", substring = true).performScrollTo().assertIsDisplayed()
        // Nested, the share is read against the parent it opened under: Eating out is 175.50 of
        // Food's 1455.75, and it does not repeat the month's percentage above it.
        rule.onNodeWithText("12% of Food", substring = true).performScrollTo().assertIsDisplayed()
        // Groceries is a leaf and is drawn at the same level as Eating out.
        rule.onNodeWithText("Groceries").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the card is an expandable node whose state is announced`() {
        open()
        assertEquals("Collapsed", stateOf("Food"))
        rule.onNodeWithContentDescription("Food").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("Expanded", stateOf("Food"))
        rule.onNodeWithContentDescription("Food").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("Collapsed", stateOf("Food"))
    }

    @Test
    fun `opening a sub shows its children, and a leaf shows the postings`() {
        open()
        // Food > Eating out > Cafe. Three levels deep, so a sub opens to its child card and only
        // the leaf opens to the rows behind it.
        rule.onNodeWithContentDescription("Food").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Eating out").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Eating out").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Cafe").fetchSemanticsNodes().isNotEmpty()
        }
        // Cafe's share is read against the card it sits under, not against the month: 30 of the
        // 175.50 that Eating out carries.
        rule.onNodeWithText("17% of Eating out", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Cafe").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Coffee").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Coffee").performScrollTo().assertIsDisplayed()
        // A posting under another branch is not in this one.
        assertEquals(0, rule.onAllNodesWithText("Weekly shop").fetchSemanticsNodes().size)
    }

    @Test
    fun `a month with nothing in it says so and draws no figure`() {
        open()
        // December is the open month; step forward to January, which holds nothing.
        rule.onNodeWithContentDescription("Next month").performClick()
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Nothing was recorded in this month.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Nothing was recorded in this month.").assertIsDisplayed()
        rule.onAllNodesWithText("1,455.75", substring = true).fetchSemanticsNodes().let {
            assertEquals(0, it.size)
        }
    }

    @Test
    fun `income is not part of the spending the donut draws`() {
        val store = store()
        val ledger = store.readStored()
        val cash = ledger.accounts.values.first().id
        com.instinctappsv8.koshari.domain.AddIncome(store)(
            cash, "s", egp("9000"), LocalDate.of(2026, 12, 10), now.minusSeconds(100), "December pay",
        )
        open(store)
        // Spending stays 1455.75 + 75, and the income is nowhere in it. The figure is drawn twice
        // on purpose, in the ring's centre and in the line under it, so both nodes are expected.
        assertTrue(
            rule.onAllNodesWithText("1,530.75", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            rule.onAllNodesWithText("9,000", substring = true).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `a top-level leaf opens to its own postings`() {
        open()
        // Transport is a root with no subs: its card still has one posting to show, and it must be
        // able to show it rather than carrying a count with nothing behind it.
        assertEquals("Collapsed", stateOf("Transport"))
        rule.onNodeWithContentDescription("Transport").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Metro").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Metro").performScrollTo().assertIsDisplayed()
        assertEquals("Expanded", stateOf("Transport"))
    }

    @Test
    fun `a read that fails says so instead of drawing a figure`() {
        // A database that is closed under the screen: load() throws, which is the failure branch.
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        db.close()
        rule.setContent {
            Surface { SummaryScreen(repo = store, onClose = {}, today = { today }) }
        }
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("That month could not be read.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("That month could not be read.").assertIsDisplayed()
        // No figure is invented when the read failed.
        rule.onAllNodesWithText("EGP", substring = true).fetchSemanticsNodes().let {
            assertEquals(0, it.size)
        }
    }

    @Test
    fun `a negative category takes no arc and cannot push the others past a full circle`() {
        // 150, 50 and -100: the positive roots are 270 and 90 degrees, and the negative one is not
        // drawn. The old denominator (100) gave 540 and 180, which still "looked" like a ring.
        val roots = listOf(
            com.instinctappsv8.koshari.ledger.CategorySummaryNode(
                "a", null, com.instinctappsv8.koshari.ledger.CategoryKind.EXPENSE,
                egp("150"), egp("150"), 1, 0.0, 100,
            ),
            com.instinctappsv8.koshari.ledger.CategorySummaryNode(
                "b", null, com.instinctappsv8.koshari.ledger.CategoryKind.EXPENSE,
                egp("50"), egp("50"), 1, 0.0, 0,
            ),
            com.instinctappsv8.koshari.ledger.CategorySummaryNode(
                "c", null, com.instinctappsv8.koshari.ledger.CategoryKind.EXPENSE,
                egp("-100"), egp("-100"), 1, 0.0, 0,
            ),
        )
        val sweeps = donutSweeps(roots)
        assertEquals("the negative category is not drawn", 2, sweeps.size)
        assertEquals("a", sweeps[0].first)
        assertEquals(270.0, sweeps[0].second.toDouble(), 0.01)
        assertEquals("b", sweeps[1].first)
        assertEquals(90.0, sweeps[1].second.toDouble(), 0.01)
        assertTrue(sweeps.sumOf { it.second.toDouble() } <= 360.0 + 0.01)
    }

    @Test
    @Config(sdk = [29], qualifiers = "en")
    fun `a transaction date follows the digit setting`() {
        val store = store()
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalSettings provides com.instinctappsv8.koshari.settings.AppSettings(
                    digits = com.instinctappsv8.koshari.settings.Digits.ARABIC_INDIC,
                ),
            ) {
                Surface { SummaryScreen(repo = store, onClose = {}, today = { today }) }
            }
        }
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Food").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Eating out").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Eating out").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Cafe").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Cafe").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Coffee").fetchSemanticsNodes().isNotEmpty()
        }
        // The row's own date, not a digit anywhere on the screen: the month header already carries
        // shaped digits, so a screen-wide search would pass even if the row ignored the setting.
        rule.onNodeWithText("Dec \u0665, \u0662\u0660\u0662\u0666").performScrollTo().assertIsDisplayed()
        assertEquals(
            "the row does not fall back to Western digits",
            0,
            rule.onAllNodesWithText("Dec 5, 2026").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `a failed read does not leave the earlier month's figure on screen`() {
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
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900),
        )
        AddExpense(store)(cash.id, "f", egp("20"), LocalDate.of(2026, 12, 4), now.minusSeconds(600), "Lunch")
        rule.setContent {
            Surface { SummaryScreen(repo = store, onClose = {}, today = { today }) }
        }
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        // December loads, then every later read fails. Returning to December must not put the
        // figure it loaded earlier beside the failure line: what is on screen is the failed read,
        // not a figure the screen can no longer stand behind.
        db.close()
        rule.onNodeWithContentDescription("Next month").performClick()
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("That month could not be read.").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Previous month").performClick()
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("That month could not be read.").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(
            "no figure from the earlier read is left beside the failure",
            0,
            rule.onAllNodesWithText("EGP", substring = true).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `a month whose spending nets to zero is not called empty`() {
        // One category, one expense and its reversal in the same month: every figure nets to zero,
        // but the postings exist and the card counts them. Calling that month empty would
        // contradict the two transactions the same screen is showing.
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
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900),
        )
        val lunch = AddExpense(store)(cash.id, "f", egp("30"), LocalDate.of(2026, 12, 5), now.minusSeconds(600), "Lunch")
        com.instinctappsv8.koshari.domain.ReverseTransaction(store)(
            lunch.id, LocalDate.of(2026, 12, 6), now.minusSeconds(500), "duplicate",
        )
        open(store)
        // The figure is zero, and the card still counts the postings it can open to.
        // The whole label, not a numeric substring: "30.00" contains "0.00", so a substring
        // search would pass even if the reversal were missing.
        assertTrue(
            "the month's spending nets to zero",
            rule.onAllNodesWithText("Spent this month:", substring = true)
                .fetchSemanticsNodes()
                .any { node ->
                    node.config.getOrElse(
                        androidx.compose.ui.semantics.SemanticsProperties.Text,
                    ) { emptyList() }.any { it.text.contains("0.00") && !it.text.contains("30") }
                },
        )
        assertEquals(
            "a net-zero month is not an empty month",
            0,
            rule.onAllNodesWithText("Nothing was recorded in this month.").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `a category with children still opens to its own postings`() {
        // Food > Eating out, and a posting made straight to Food before Eating out existed. The
        // card counts it, so opening the card has to show it above the child it also opens to.
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("p", "Eating out", CategoryKind.EXPENSE, parentId = "f"),
            ),
        )
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900),
        )
        AddExpense(store)(cash.id, "f", egp("20"), LocalDate.of(2026, 12, 4), now.minusSeconds(600), "Market")
        AddExpense(store)(cash.id, "p", egp("45"), LocalDate.of(2026, 12, 5), now.minusSeconds(500), "Dinner")
        open(store)
        rule.onNodeWithContentDescription("Food").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Eating out").fetchSemanticsNodes().isNotEmpty()
        }
        // Both: the child card and Food's own row.
        rule.onNodeWithText("Eating out").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Market").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a row shows what posted to the card, while the card shows its whole subtree`() {
        // One event, 20 to Food and 30 to Eating out under it. The card counts 50; the row it draws
        // is the 20 that posted to Food. Selecting the subtree amount for the row would show 50.
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("p", "Eating out", CategoryKind.EXPENSE, parentId = "f"),
            ),
        )
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900),
        )
        com.instinctappsv8.koshari.domain.AddSplitExpense(store)(
            accountParts = listOf(com.instinctappsv8.koshari.ledger.SplitPart(cash.id, egp("50"))),
            categoryParts = listOf(
                com.instinctappsv8.koshari.ledger.SplitPart("f", egp("20")),
                com.instinctappsv8.koshari.ledger.SplitPart("p", egp("30")),
            ),
            date = LocalDate.of(2026, 12, 4),
            createdAt = now.minusSeconds(600),
            note = "Market and dinner",
        )
        open(store)
        rule.onNodeWithContentDescription("Food").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        // The card carries the whole subtree, and the row carries only the part that posted to it.
        assertTrue(
            "the row shows the 20 that posted to the card",
            rule.onAllNodesWithText("20.00", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "the card shows the subtree's 50",
            rule.onAllNodesWithText("50.00", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
