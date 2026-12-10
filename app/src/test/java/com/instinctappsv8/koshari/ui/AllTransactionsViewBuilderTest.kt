package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.SplitPart
import com.instinctappsv8.koshari.ledger.postAdjustment
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postSplitExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-029 filters, as the screen reads them.
 *
 * The ledger's own rules are tested where they live. This tests what the list adds on top: one row
 * per event rather than one per leg, the figure that belongs to the action, the four filters, and
 * the counts the screen uses to say what it is showing.
 */
class AllTransactionsViewBuilderTest {

    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val foodOut = Category("cat-food-out", "Eating out", CategoryKind.EXPENSE, parentId = food.id)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)
    private val adjust = Category("cat-adjust", "Adjustment", CategoryKind.ADJUSTMENT)

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)

    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private var tick = 0L
    private fun t(): Instant = t0.plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private val openingDay = LocalDate.of(2026, 11, 30)
    private val expenseDay = LocalDate.of(2026, 12, 2)
    private val incomeDay = LocalDate.of(2026, 12, 3)
    private val transferDay = LocalDate.of(2026, 12, 4)
    private val splitDay = LocalDate.of(2026, 12, 5)
    private val adjustDay = LocalDate.of(2026, 12, 6)

    /** Seven events: two openings, an expense, an income, a transfer, a split and an adjustment. */
    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, food, foodOut, salary, adjust).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, openingDay, t())
        l.postOpeningBalance(bank.id, egp("1000.00"), opening.id, openingDay, t())
        l.postExpense(cash.id, food.id, egp("120.00"), expenseDay, t())
        l.postIncome(bank.id, salary.id, egp("3000.00"), incomeDay, t())
        l.postTransfer(cash.id, bank.id, egp("250.00"), transferDay, t())
        l.postSplitExpense(
            accountParts = listOf(SplitPart(cash.id, egp("300.00"))),
            categoryParts = listOf(SplitPart(food.id, egp("200.00")), SplitPart(foodOut.id, egp("100.00"))),
            date = splitDay,
            createdAt = t(),
        )
        l.postAdjustment(cash.id, egp("5000.00"), adjust.id, adjustDay, t(), "Counted the drawer")
        return l
    }

    private fun view(filter: TransactionFilter = TransactionFilter(), limit: Int = AllTransactionsViewBuilder.DEFAULT_LIMIT) =
        AllTransactionsViewBuilder.build(ledger(), filter, limit)

    @Test
    fun `every event is drawn once, and a transfer names both accounts on one row`() {
        val view = view()
        assertEquals(7, view.rows.size)
        assertEquals(7, view.matchingCount)
        assertEquals(7, view.totalCount)
        assertFalse(view.truncated)

        val transferRows = view.rows.filter { it.kind == EventKind.TRANSFER }
        assertEquals("a transfer is one action, not one row per account", 1, transferRows.size)
        val transfer = transferRows.single()
        assertEquals(listOf(cash.id, bank.id), transfer.accountIds)
        assertEquals(listOf("Cash", "Bank"), transfer.accounts)
        assertEquals(egp("-250.00"), transfer.amount)
        assertEquals(CategorySummary.None, transfer.category)
        assertEquals(transferDay, transfer.date)
    }

    @Test
    fun `a split names how many categories it carried, and an expense names the one`() {
        val view = view()
        val split = view.rows.single { it.date == splitDay }
        assertEquals(CategorySummary.Many(2), split.category)
        assertEquals(egp("-300.00"), split.amount)
        val expense = view.rows.single { it.date == expenseDay }
        assertEquals(CategorySummary.One("Food"), expense.category)
        assertEquals(egp("-120.00"), expense.amount)
    }

    @Test
    fun `the type filter narrows to spending, income, transfers or adjustments`() {
        assertEquals(7, view(TransactionFilter(type = TransactionTypeFilter.ALL)).rows.size)
        assertEquals(
            listOf(splitDay, expenseDay),
            view(TransactionFilter(type = TransactionTypeFilter.SPENDING)).rows.map { it.date },
        )
        assertEquals(
            listOf(incomeDay),
            view(TransactionFilter(type = TransactionTypeFilter.INCOME)).rows.map { it.date },
        )
        assertEquals(
            listOf(transferDay),
            view(TransactionFilter(type = TransactionTypeFilter.TRANSFERS)).rows.map { it.date },
        )
        assertEquals(
            listOf(adjustDay),
            view(TransactionFilter(type = TransactionTypeFilter.ADJUSTMENTS)).rows.map { it.date },
        )
    }

    @Test
    fun `the account filter keeps every event that touches any selected account`() {
        val bankOnly = view(TransactionFilter(accountIds = setOf(bank.id)))
        assertEquals(
            listOf(transferDay, incomeDay, openingDay),
            bankOnly.rows.map { it.date },
        )
        assertEquals(3, bankOnly.matchingCount)
        // The cash account is on four events of its own: two of them are the same transfer.
        val cashOnly = view(TransactionFilter(accountIds = setOf(cash.id)))
        assertEquals(5, cashOnly.matchingCount)
        assertEquals(7, view(TransactionFilter(accountIds = setOf(cash.id, bank.id))).matchingCount)
    }

    @Test
    fun `a parent category keeps everything filed underneath it`() {
        val parent = view(TransactionFilter(categoryIds = setOf(food.id)))
        assertEquals("picking Food has to bring the sub-categories with it", 2, parent.matchingCount)
        assertEquals(listOf(splitDay, expenseDay), parent.rows.map { it.date })

        val child = view(TransactionFilter(categoryIds = setOf(foodOut.id)))
        assertEquals("picking a child does not pull in its parent", 1, child.matchingCount)
        assertEquals(splitDay, child.rows.single().date)

        // Both events above carry a food.id leg already, so exact-id matching finds them without
        // reading the tree. This event is filed only under the child: only the walk reaches it from
        // the parent, and only the child selection reaches it at all.
        val l = ledger()
        val childOnlyDay = LocalDate.of(2026, 12, 7)
        l.postExpense(cash.id, foodOut.id, egp("40.00"), childOnlyDay, t())
        val walk = AllTransactionsViewBuilder.build(l, TransactionFilter(categoryIds = setOf(food.id)))
        assertEquals("a parent has to reach an event filed only under its child", 3, walk.matchingCount)
        assertTrue(walk.rows.any { it.date == childOnlyDay })
        val childSelection = AllTransactionsViewBuilder.build(l, TransactionFilter(categoryIds = setOf(foodOut.id)))
        assertEquals(2, childSelection.matchingCount)
        assertFalse(
            "picking the child still does not pull in the parent's own expense",
            childSelection.rows.any { it.date == expenseDay },
        )
    }

    @Test
    fun `the search finds a word in the category, in the account or in the note`() {
        assertEquals(
            "a word in a category's name finds the event filed under it",
            listOf(splitDay),
            view(TransactionFilter(query = "eating")).rows.map { it.date },
        )
        assertEquals(
            "a word in the note finds the event that carries it",
            listOf(adjustDay),
            view(TransactionFilter(query = "drawer")).rows.map { it.date },
        )
        assertEquals(
            "a word in an account's name finds every event that touches it",
            5,
            view(TransactionFilter(query = "cash")).matchingCount,
        )
        assertEquals(
            "case and surrounding space do not matter",
            listOf(adjustDay),
            view(TransactionFilter(query = "  COUNTED ")).rows.map { it.date },
        )
    }

    @Test
    fun `the search takes two words in either order, from either text`() {
        assertEquals(
            listOf(adjustDay),
            view(TransactionFilter(query = "counted drawer")).rows.map { it.date },
        )
        assertEquals(
            listOf(adjustDay),
            view(TransactionFilter(query = "drawer counted")).rows.map { it.date },
        )
        assertEquals(
            "one word from the category and one from the note",
            listOf(adjustDay),
            view(TransactionFilter(query = "adjustment drawer")).rows.map { it.date },
        )
        assertEquals(0, view(TransactionFilter(query = "counted petrol")).matchingCount)
    }

    @Test
    fun `the search narrows with the other filters, and matching nothing is not an empty ledger`() {
        val narrowed = view(TransactionFilter(type = TransactionTypeFilter.INCOME, query = "drawer"))
        assertEquals(0, narrowed.matchingCount)
        assertTrue(narrowed.isNarrowedToNothing)
        assertFalse(narrowed.isEmptyLedger)
        assertTrue(TransactionFilter(query = "coffee").isActive)
        assertFalse(TransactionFilter(query = "   ").isActive)
    }

    @Test
    fun `both ends of the date range are included`() {
        val bounded = view(
            TransactionFilter(from = expenseDay, to = transferDay),
        )
        assertEquals(listOf(transferDay, incomeDay, expenseDay), bounded.rows.map { it.date })
        val openEnded = view(TransactionFilter(from = adjustDay))
        assertEquals(1, openEnded.matchingCount)
        assertEquals(adjustDay, openEnded.rows.single().date)
    }

    @Test
    fun `an empty filter shows the whole trail and is not narrowing anything`() {
        val view = view()
        assertFalse(TransactionFilter().isActive)
        assertFalse(view.isNarrowedToNothing)
        assertFalse(view.isEmptyLedger)
        assertTrue(view.rows.none { it.reversed })
        // The panel is drawn from the same read, so it cannot offer an account the ledger lacks.
        assertEquals(listOf("Bank", "Cash"), view.accounts.map { it.name })
        assertEquals(
            // Every category the ledger holds is offered, the opening one included: the panel draws
            // from the same read, so it cannot invent an option or hide one the trail can carry.
            listOf("cat-adjust", "cat-food", "cat-food-out", "cat-open", "cat-salary"),
            view.categories.map { it.id }.sorted(),
        )
        assertEquals("cat-food", view.categories.single { it.id == "cat-food-out" }.parentId)
    }

    @Test
    fun `the panel offers each parent before its own children`() {
        assertEquals(
            "a child is drawn under the parent it hangs from, not under the alphabet",
            listOf("cat-adjust", "cat-food", "cat-food-out", "cat-open", "cat-salary"),
            view().categories.map { it.id },
        )
    }

    @Test
    fun `two accounts with one name are two accounts, and two categories with one name are two`() {
        val visaA = Account("acc-visa-a", "Visa", AccountKind.CARD)
        val visaB = Account("acc-visa-b", "Visa", AccountKind.CARD)
        val foodA = Category("cat-food-a", "Food", CategoryKind.EXPENSE)
        val foodB = Category("cat-food-b", "Food", CategoryKind.EXPENSE)
        val l = Ledger(
            listOf(visaA, visaB).associateBy { it.id },
            listOf(foodA, foodB).associateBy { it.id },
        )
        l.postTransfer(visaA.id, visaB.id, egp("50.00"), transferDay, t())
        l.postSplitExpense(
            accountParts = listOf(SplitPart(visaA.id, egp("80.00"))),
            categoryParts = listOf(SplitPart(foodA.id, egp("40.00")), SplitPart(foodB.id, egp("40.00"))),
            date = splitDay,
            createdAt = t(),
        )

        val built = AllTransactionsViewBuilder.build(l)
        val transfer = built.rows.single { it.kind == EventKind.TRANSFER }
        assertEquals("both accounts are named, even though they share a name", 2, transfer.accountIds.size)
        assertEquals(listOf("Visa", "Visa"), transfer.accounts)
        val split = built.rows.single { it.date == splitDay }
        assertEquals("two categories that share a name are still two", CategorySummary.Many(2), split.category)
    }

    @Test
    fun `a category whose parent is missing is offered as a parent, with its own children under it`() {
        val orphan = Category("cat-orphan", "Orphaned", CategoryKind.EXPENSE, parentId = "cat-gone")
        val orphanChild = Category(
            "cat-orphan-child", "Orphaned child", CategoryKind.EXPENSE, parentId = orphan.id,
        )
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, food, orphan, orphanChild).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, openingDay, t())
        l.postExpense(cash.id, orphanChild.id, egp("10.00"), expenseDay, t())

        val options = AllTransactionsViewBuilder.build(l).categories
        assertEquals(
            "an option that cannot hang from its parent is still offered, and its children with it",
            listOf("cat-food", "cat-open", "cat-orphan", "cat-orphan-child"),
            options.map { it.id },
        )
        assertNull(
            "drawn as a parent, because there is nothing to hang it from",
            options.single { it.id == "cat-orphan" }.parentId,
        )
    }

    @Test
    fun `a category whose parents lead in a circle is offered once, as a parent`() {
        val selfParent = Category("cat-loop", "Loop", CategoryKind.EXPENSE, parentId = "cat-loop")
        val a = Category("cat-a", "Ring a", CategoryKind.EXPENSE, parentId = "cat-b")
        val b = Category("cat-b", "Ring b", CategoryKind.EXPENSE, parentId = "cat-a")
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, food, selfParent, a, b).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, openingDay, t())
        l.postExpense(cash.id, selfParent.id, egp("10.00"), expenseDay, t())

        val options = AllTransactionsViewBuilder.build(l).categories
        assertEquals(
            "every category is offered exactly once, even the ones no root reaches",
            listOf("cat-food", "cat-open", "cat-loop", "cat-a", "cat-b"),
            options.map { it.id },
        )
        assertNull(
            "a category that is its own parent is drawn as a parent",
            options.single { it.id == "cat-loop" }.parentId,
        )
        assertNull(
            "the ring is drawn from its first name, because there is nothing to hang it from",
            options.single { it.id == "cat-a" }.parentId,
        )
        assertEquals(
            "and its partner hangs from it rather than vanishing",
            "cat-a",
            options.single { it.id == "cat-b" }.parentId,
        )
    }

    @Test
    fun `a category tree deeper than the call stack is still offered in full`() {
        val depth = 20_000
        val chain = (0 until depth).map { i ->
            Category(
                "cat-$i",
                "Category $i",
                CategoryKind.EXPENSE,
                parentId = if (i == 0) null else "cat-${i - 1}",
            )
        }
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            (chain + opening).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, openingDay, t())

        val options = AllTransactionsViewBuilder.build(l).categories
        assertEquals("every category in the chain is offered", depth + 1, options.size)
        assertEquals(
            "and in the tree's own order",
            listOf("cat-0", "cat-1", "cat-2"),
            options.take(3).map { it.id },
        )
        assertEquals("cat-open", options.last().id)
    }

    @Test
    fun `a reversal and its original are both drawn, and the original says it was reversed`() {
        val l = ledger()
        // The fixture holds two EXPENSE events, the plain one and the split, so the original is
        // named by its day rather than by its kind alone.
        val expense = l.events.first { it.kind == EventKind.EXPENSE && it.effectiveDate == expenseDay }
        l.reverse(expense.id, LocalDate.of(2026, 12, 7), t())

        val view = AllTransactionsViewBuilder.build(l)
        assertEquals(8, view.rows.size)
        val original = view.rows.single { it.eventId == expense.id }
        assertTrue(original.reversed)
        assertFalse(original.isReversal)
        val reversal = view.rows.single { it.isReversal }
        assertEquals(egp("120.00"), reversal.amount)
        assertEquals(LocalDate.of(2026, 12, 7), reversal.date)
        assertFalse("a reversal is not itself reversed", reversal.reversed)
    }

    @Test
    fun `newest first on the effective date`() {
        assertEquals(
            listOf(adjustDay, splitDay, transferDay, incomeDay, expenseDay, openingDay, openingDay),
            view().rows.map { it.date },
        )
    }

    @Test
    fun `the cap draws a prefix and says it stopped`() {
        // One ledger for both reads: the ids are per-ledger, so two fixtures cannot be compared.
        val l = ledger()
        val all = AllTransactionsViewBuilder.build(l)
        val view = AllTransactionsViewBuilder.build(l, limit = 3)
        assertEquals(3, view.rows.size)
        assertEquals(7, view.matchingCount)
        assertEquals(7, view.totalCount)
        assertTrue(view.truncated)
        // The newest three, not the oldest three: take(limit) and takeLast(limit) agree on every
        // count above, and only the identities tell them apart.
        assertEquals(
            "the cap keeps the newest rows and drops the rest",
            all.rows.take(3).map { it.eventId },
            view.rows.map { it.eventId },
        )
    }

    @Test
    fun `an empty ledger is not the same as a filter that matched nothing`() {
        val empty = AllTransactionsViewBuilder.build(Ledger(emptyMap(), emptyMap()))
        assertTrue(empty.isEmptyLedger)
        assertFalse(empty.isNarrowedToNothing)

        val nothing = view(TransactionFilter(from = LocalDate.of(2027, 1, 1)))
        assertFalse(nothing.isEmptyLedger)
        assertTrue(nothing.isNarrowedToNothing)
        assertEquals(7, nothing.totalCount)
        assertEquals(0, nothing.matchingCount)
    }
}
