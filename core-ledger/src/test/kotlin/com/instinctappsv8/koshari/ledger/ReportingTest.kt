package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * F-102's engine. These are the pack's reporting rules stated as behaviour: what
 * counts as spending, which period an event lands in, and what an edit and a
 * delete do to a month that has already been reported.
 */
class ReportingTest {
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val fuel = Category("cat-fuel", "Fuel", CategoryKind.EXPENSE)
    private val fees = Category("cat-fees", "Fees", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)
    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private var tick = 0L
    private fun t(): Instant = t0.plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, food, fuel, fees, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        return l
    }

    private fun expense(categoryId: String, amount: String, date: LocalDate, account: Account = cash) =
        LedgerEvent(
            newId(), date, t(), EventKind.EXPENSE, newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = account.id, amount = -egp(amount)),
                LedgerLeg(id = newId(), categoryId = categoryId, amount = egp(amount)),
            ),
        )

    @Test fun `a month splits spending by category and the slices add to the total`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.postExpense(cash.id, fuel.id, egp("300.00"), LocalDate.of(2026, 12, 3), t())
        l.postExpense(bank.id, food.id, egp("50.00"), LocalDate.of(2026, 12, 4), t())
        val r = l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12)))
        // Descending, so the pie is drawn largest first without the screen re-sorting.
        assertEquals(listOf(CategorySlice(fuel.id, egp("300.00")), CategorySlice(food.id, egp("150.00"))), r.slices)
        assertEquals(egp("450.00"), r.spending)
        assertEquals(egp("0.00"), r.income)
        assertEquals(r.spending, r.slices.fold(egp("0.00")) { acc, s -> acc + s.amount })
        // The opening balance is not spending, however large it is.
        assertEquals(egp("0.00"), l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 11))).spending)
    }

    @Test fun `a period includes both of its ends and nothing outside them`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("1.00"), LocalDate.of(2026, 11, 30), t())
        l.postExpense(cash.id, food.id, egp("2.00"), LocalDate.of(2026, 12, 1), t())
        l.postExpense(cash.id, food.id, egp("4.00"), LocalDate.of(2026, 12, 31), t())
        l.postExpense(cash.id, food.id, egp("8.00"), LocalDate.of(2027, 1, 1), t())
        assertEquals(egp("6.00"), l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12))).spending)
        assertEquals(
            egp("2.00"),
            l.spendingReport(ReportPeriod(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1))).spending,
        )
        // The year 2026 holds the 30 November expense as well as both December ones.
        assertEquals(egp("7.00"), l.spendingReport(ReportPeriod.ofYear(2026)).spending)
        assertFailsWith<IllegalArgumentException> {
            ReportPeriod(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 1))
        }
    }

    @Test fun `an edit is neutral in every period and the replacement counts where it landed`() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2027, 1, 10), t())
        l.edit(e.id, expense(food.id, "120.00", LocalDate.of(2027, 2, 5)), t())
        // P-11: the reversal sits on the original's date, so January is empty again.
        assertEquals(egp("0.00"), l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2027, 1))).spending)
        assertEquals(egp("120.00"), l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2027, 2))).spending)
        assertEquals(egp("120.00"), l.totalSpending())
    }

    @Test fun `a delete cancels from the day it was made`() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 1), t())
        l.reverse(e.id, LocalDate.of(2027, 1, 5), t())
        assertEquals(egp("100.00"), l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12))).spending)
        // The cancellation is a slice of its own month, not a silent rewrite of December.
        assertEquals(egp("-100.00"), l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2027, 1))).spending)
    }

    @Test fun `a transfer is not spending and its fee is`() {
        val l = ledger()
        l.postTransfer(
            cash.id, bank.id, egp("1000.00"), LocalDate.of(2026, 12, 2), t(),
            fee = egp("5.00"), feeAccountId = cash.id, feeCategoryId = fees.id,
        )
        val r = l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12)))
        assertEquals(listOf(CategorySlice(fees.id, egp("5.00"))), r.slices)
        assertEquals(egp("5.00"), r.spending)
    }

    @Test fun `income is reported beside spending and never inside the pie`() {
        val l = ledger()
        l.postIncome(bank.id, salary.id, egp("5000.00"), LocalDate.of(2026, 12, 1), t())
        val r = l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12)))
        assertTrue(r.slices.isEmpty())
        assertEquals(egp("0.00"), r.spending)
        assertEquals(egp("5000.00"), r.income)
    }

    @Test fun `a category that nets to zero is dropped and a refunded one keeps its negative slice`() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("40.00"), LocalDate.of(2026, 12, 2), t())
        l.reverse(e.id, LocalDate.of(2026, 12, 3), t())
        l.postExpense(cash.id, fuel.id, egp("10.00"), LocalDate.of(2026, 12, 4), t())
        assertEquals(
            listOf(CategorySlice(fuel.id, egp("10.00"))),
            l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12))).slices,
        )
        // Cancelling an earlier month's spending inside a later month is a real negative, not nothing.
        val later = l.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2027, 1)))
        assertTrue(later.slices.isEmpty())
        val jan = ledger()
        val f = jan.postExpense(cash.id, food.id, egp("40.00"), LocalDate.of(2026, 12, 2), t())
        jan.reverse(f.id, LocalDate.of(2027, 1, 3), t())
        assertEquals(listOf(CategorySlice(food.id, egp("-40.00"))), jan.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2027, 1))).slices)
    }

    @Test fun `a report over the whole trail agrees with the ledger's own total`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.postExpense(bank.id, fuel.id, egp("25.50"), LocalDate.of(2027, 1, 9), t())
        val e = l.postExpense(cash.id, food.id, egp("40.00"), LocalDate.of(2027, 2, 1), t())
        l.edit(e.id, expense(food.id, "45.00", LocalDate.of(2027, 2, 1)), t())
        l.reverse(l.events.first { it.kind == EventKind.EXPENSE && it.legs.any { leg -> leg.categoryId == fuel.id } }.id, LocalDate.of(2027, 3, 1), t())
        val whole = l.spendingReport(ReportPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31)))
        assertEquals(l.totalSpending(), whole.spending)
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test fun `the trend has one entry per month including empty ones and refuses bad ranges`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("10.00"), LocalDate.of(2026, 10, 5), t())
        l.postIncome(bank.id, salary.id, egp("100.00"), LocalDate.of(2026, 12, 1), t())
        val trend = l.monthlyTrend(YearMonth.of(2026, 10), YearMonth.of(2026, 12))
        assertEquals(
            listOf(YearMonth.of(2026, 10), YearMonth.of(2026, 11), YearMonth.of(2026, 12)),
            trend.map { it.month },
        )
        assertEquals(listOf(egp("10.00"), egp("0.00"), egp("0.00")), trend.map { it.spending })
        assertEquals(listOf(egp("0.00"), egp("0.00"), egp("100.00")), trend.map { it.income })
        assertFailsWith<IllegalArgumentException> { l.monthlyTrend(YearMonth.of(2026, 12), YearMonth.of(2026, 10)) }
        assertFailsWith<IllegalArgumentException> { l.monthlyTrend(YearMonth.of(2000, 1), YearMonth.of(2026, 12)) }
        assertEquals(1, l.monthlyTrend(YearMonth.of(2026, 10), YearMonth.of(2026, 10)).size)
    }

    @Test fun `a span too long for an Int is refused by the cap instead of wrapping under it`() {
        val l = ledger()
        // About twelve billion months. Counted in an Int before the cap, this wraps to a negative
        // number that satisfies the cap and builds a trend the cap exists to refuse (issue 119,
        // item 30). Counted as a Long, the cap refuses it like any other over-long range.
        assertFailsWith<IllegalArgumentException> {
            l.monthlyTrend(YearMonth.of(1, 1), YearMonth.of(999_999_999, 12))
        }
    }
}
