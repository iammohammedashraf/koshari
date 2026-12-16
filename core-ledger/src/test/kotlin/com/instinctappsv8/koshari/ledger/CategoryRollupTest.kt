package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * F-040 (Owner, 16:50): a container's figure is the sum of everything under it, at any depth, and
 * every total counts each posting exactly once.
 *
 * The second half is the one worth pinning. A roll-up that added a container's children to the
 * container's own postings, and then added the container into a grand total, would count every
 * posting under it twice and quietly overstate what the user spent. So these tests assert both the
 * subtree sum and the "exactly once" property, including the case where a posting sits directly on a
 * container that also has children under it.
 */
class CategoryRollupTest {

    private val opening = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
    private val folder = Category("folder", "Food", CategoryKind.EXPENSE)
    private val parent = Category("parent", "Eating out", CategoryKind.EXPENSE, parentId = "folder")
    private val sub = Category("sub", "Cafe", CategoryKind.EXPENSE, parentId = "parent")
    private val subsub = Category("subsub", "Coffee", CategoryKind.EXPENSE, parentId = "sub")
    private val leaf = Category("leaf", "Groceries", CategoryKind.EXPENSE)
    private val salary = Category("salary", "Salary", CategoryKind.INCOME)
    private val salarySub = Category("salary-sub", "Freelance", CategoryKind.INCOME, parentId = "salary")
    private val cash = Account("cash", "Cash", AccountKind.CASH)
    private val bank = Account("bank", "Bank", AccountKind.BANK)
    private var tick = 0L
    private fun t(): Instant = Instant.parse("2026-12-01T10:00:00Z").plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, folder, parent, sub, subsub, leaf, salary, salarySub).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        return l
    }

    private val december = ReportPeriod.ofMonth(YearMonth.of(2026, 12))

    /**
     * Issue 304, finding 4915993960: income posts its category leg negative, so a figure summed
     * straight from the legs reads received income as money going out. The reversal case is what
     * separates a negation from an absolute value: undoing income has to take the figure down, and
     * an absolute value would put it back up.
     */
    @Test
    fun `income reads positive on a category figure and its reversal takes it back down`() {
        val l = ledger()
        l.postIncome(cash.id, salarySub.id, egp("100.00"), LocalDate.of(2026, 12, 6), t())

        val totals = l.categoryTotalsWithRollup(december)
        assertEquals(egp("100.00"), totals[salarySub.id], "received income must read positive, not negative")
        assertEquals(egp("100.00"), totals[salary.id], "and it rolls up to the category above it")

        val income = l.events.last { it.kind == EventKind.INCOME }
        l.reverse(income.id, LocalDate.of(2026, 12, 7), t())

        val after = l.categoryTotalsWithRollup(december)
        assertEquals(egp("0.00"), after[salarySub.id], "a reversal of income reduces the figure rather than raising it")
        assertEquals(egp("0.00"), after[salary.id])
    }

    @Test
    fun `a container's figure is the sum of everything under it at any depth`() {
        val l = ledger()
        l.postExpense(cash.id, leaf.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.postExpense(cash.id, subsub.id, egp("5.00"), LocalDate.of(2026, 12, 3), t())
        l.postExpense(cash.id, sub.id, egp("20.00"), LocalDate.of(2026, 12, 4), t())
        l.postExpense(cash.id, parent.id, egp("40.00"), LocalDate.of(2026, 12, 5), t())

        val totals = l.categoryTotalsWithRollup(december)
        assertEquals(egp("65.00"), totals[parent.id], "parent holds its own posting plus the whole subtree")
        assertEquals(egp("65.00"), totals[folder.id], "the folder is the whole tree under it")
        assertEquals(egp("25.00"), totals[sub.id])
        assertEquals(egp("5.00"), totals[subsub.id])
        assertEquals(egp("100.00"), totals[leaf.id], "a leaf is only its own postings")
    }

    @Test
    fun `every posting is counted exactly once, however deep it sits`() {
        val l = ledger()
        l.postExpense(cash.id, leaf.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.postExpense(bank.id, subsub.id, egp("5.00"), LocalDate.of(2026, 12, 3), t())
        l.postExpense(cash.id, sub.id, egp("20.00"), LocalDate.of(2026, 12, 4), t())
        l.postExpense(cash.id, parent.id, egp("40.00"), LocalDate.of(2026, 12, 5), t())

        val totals = l.categoryTotalsWithRollup(december)
        // What the user actually spent, from the report that counts each leg once.
        val spent = l.spendingReport(december).spending
        assertEquals(egp("165.00"), spent)
        // The leaves and the container's own postings add up to that same figure: nothing is counted
        // twice, and nothing is dropped.
        val leavesAndOwn = egp("100.00") + egp("5.00") + egp("20.00") + egp("40.00")
        assertEquals(spent, leavesAndOwn)
        // The folder's roll-up is its own subtree once, not twice, and what sits outside the
        // folder is counted on its own. The two together are the spending figure exactly.
        assertEquals(egp("65.00"), totals[folder.id])
        assertEquals(egp("65.00"), totals[parent.id])
        assertEquals(spent, totals.getValue(folder.id) + totals.getValue(leaf.id))
    }

    @Test
    fun `a posting that sits directly on a container is counted once in it and once in each ancestor`() {
        val l = ledger()
        l.postExpense(cash.id, parent.id, egp("40.00"), LocalDate.of(2026, 12, 5), t())

        val totals = l.categoryTotalsWithRollup(december)
        assertEquals(egp("40.00"), totals[parent.id])
        assertEquals(egp("40.00"), totals[folder.id])
        // Nothing below the parent saw it: a roll-up flows up, never down.
        assertEquals(null, totals[sub.id])
        assertEquals(null, totals[subsub.id])
    }

    @Test
    fun `a period's roll-up only counts that period`() {
        val l = ledger()
        l.postExpense(cash.id, sub.id, egp("20.00"), LocalDate.of(2026, 12, 4), t())
        l.postExpense(cash.id, sub.id, egp("7.00"), LocalDate.of(2027, 1, 4), t())

        assertEquals(egp("20.00"), l.categoryTotalsWithRollup(december)[folder.id])
        assertEquals(
            egp("7.00"),
            l.categoryTotalsWithRollup(ReportPeriod.ofMonth(YearMonth.of(2027, 1)))[folder.id],
        )
    }

    @Test
    fun `a container is a category that has children, whatever its depth`() {
        val categories = listOf(folder, parent, sub, subsub, leaf)
        assertEquals(setOf(folder.id, parent.id, sub.id), categories.containerIds())
    }
}
