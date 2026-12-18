package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * F-104's figures. The point of these tests is that each denominator is the one the doc comment
 * claims: months averaged over, months medianed over, and income as the rate's whole.
 */
class ReportingStatsTest {
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)
    private val t0: Instant = Instant.parse("2027-01-01T10:00:00Z")
    private var tick = 0L
    private fun t(): Instant = t0.plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private fun ledger(): Ledger {
        val l = Ledger(listOf(cash, bank).associateBy { it.id }, listOf(opening, food, salary).associateBy { it.id })
        l.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 12, 1), t())
        return l
    }

    private val jan = YearMonth.of(2027, 1)
    private val feb = YearMonth.of(2027, 2)
    private val mar = YearMonth.of(2027, 3)

    @Test fun `the average and the median month are both over the months asked for`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2027, 1, 5), t())
        l.postExpense(cash.id, food.id, egp("200.00"), LocalDate.of(2027, 2, 5), t())
        l.postExpense(cash.id, food.id, egp("600.00"), LocalDate.of(2027, 3, 5), t())
        val stats = l.spendingStats(listOf(jan, feb, mar))
        assertEquals(3, stats.months)
        assertEquals(egp("900.00"), stats.spending)
        assertEquals(egp("300.00"), stats.averagePerMonth)
        // The expensive month moves the average and not the median, which is the whole point of both.
        assertEquals(egp("200.00"), stats.medianPerMonth)
    }

    @Test fun `a month with nothing recorded counts as a zero rather than being skipped`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("300.00"), LocalDate.of(2027, 1, 5), t())
        val stats = l.spendingStats(listOf(jan, feb, mar))
        assertEquals(egp("100.00"), stats.averagePerMonth)
        assertEquals(egp("0.00"), stats.medianPerMonth)
    }

    @Test fun `an even count medians the two middle months and rounds half up`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2027, 1, 5), t())
        l.postExpense(cash.id, food.id, egp("201.00"), LocalDate.of(2027, 2, 5), t())
        val stats = l.spendingStats(listOf(jan, feb))
        assertEquals(egp("150.50"), stats.medianPerMonth)
        assertEquals(egp("150.50"), stats.averagePerMonth)
    }

    @Test fun `averages round half up to whole piastres`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.01"), LocalDate.of(2027, 1, 5), t())
        val stats = l.spendingStats(listOf(jan, feb, mar))
        // 100.01 over three months is 33.3366..., which is 33.34 and not 33.33.
        assertEquals(egp("33.34"), stats.averagePerMonth)
    }

    @Test fun `the savings rate divides by the income recorded, and is absent when there is none`() {
        val l = ledger()
        l.postIncome(bank.id, salary.id, egp("5000.00"), LocalDate.of(2027, 1, 1), t())
        l.postExpense(cash.id, food.id, egp("900.00"), LocalDate.of(2027, 1, 5), t())
        val stats = l.spendingStats(listOf(jan))
        assertEquals(egp("5000.00"), stats.income)
        assertEquals(egp("4100.00"), stats.savings)
        assertEquals(82, stats.savingsRatePercent)
        assertNull(l.spendingStats(listOf(feb)).savingsRatePercent)
    }

    @Test fun `spending more than came in is a negative rate, not a floor at zero`() {
        val l = ledger()
        l.postIncome(bank.id, salary.id, egp("100.00"), LocalDate.of(2027, 1, 1), t())
        l.postExpense(cash.id, food.id, egp("150.00"), LocalDate.of(2027, 1, 5), t())
        assertEquals(-50, l.spendingStats(listOf(jan)).savingsRatePercent)
    }

    /**
     * Issue 119, item 31: a month whose income nets below zero gets a rate, not null. A reversal
     * dated inside the period can leave income negative while spending stays positive, and the
     * division is defined there; null said "not computable" about a figure the app can compute.
     */
    @Test fun `a month whose income nets below zero reports a signed rate rather than none`() {
        val l = ledger()
        l.postIncome(bank.id, salary.id, egp("100.00"), LocalDate.of(2027, 1, 1), t())
        l.postExpense(cash.id, food.id, egp("50.00"), LocalDate.of(2027, 2, 5), t())
        // The reversal lands in February, so February's own income is -100.00 with 50.00 spent:
        // (-100 - 50) / -100 is 150%, and the sign is the honest part of it, not a reason for null.
        l.reverse(l.events.first { it.kind == com.instinctappsv8.koshari.ledger.EventKind.INCOME }.id,
            LocalDate.of(2027, 2, 20), t())
        val stats = l.spendingStats(listOf(feb))
        assertEquals(egp("-100.00"), stats.income)
        assertEquals(egp("50.00"), stats.spending)
        assertEquals(150, stats.savingsRatePercent)
    }

    @Test fun `a transfer is neither income nor spending and does not move the rate`() {
        val l = ledger()
        l.postIncome(bank.id, salary.id, egp("1000.00"), LocalDate.of(2027, 1, 1), t())
        l.postExpense(cash.id, food.id, egp("400.00"), LocalDate.of(2027, 1, 5), t())
        val before = l.spendingStats(listOf(jan))
        l.postTransfer(bank.id, cash.id, egp("500.00"), LocalDate.of(2027, 1, 6), t())
        val after = l.spendingStats(listOf(jan))
        assertEquals(before, after)
        assertEquals(60, after.savingsRatePercent)
    }

    /**
     * Issue 119, item 32: the rate was computed as `part.minor * 100`, which wraps for an income
     * large enough to overflow a Long and turns a saving into a loss. The amount here is absurd for
     * a household and ordinary for the arithmetic: what is under test is the multiplication, not the
     * size of anyone's salary.
     */
    @Test fun `a rate over an income large enough to overflow does not change sign`() {
        val l = ledger()
        // 930 trillion EGP in minor units: multiplied by 100 it passes Long.MAX_VALUE (9.22e18).
        val huge = Money(93_000_000_000_000_000L, Currency.EGP)
        l.postIncome(bank.id, salary.id, huge, LocalDate.of(2027, 1, 2), t())
        val stats = l.spendingStats(listOf(jan))
        assertEquals(huge, stats.income)
        assertEquals(Money.zero(Currency.EGP), stats.spending)
        // Every pound came in and none went out, so the rate is a full hundred rather than negative.
        assertEquals(100, stats.savingsRatePercent)
    }

    @Test fun `the totals agree with the per-month reports and an empty list is refused`() {
        val l = ledger()
        l.postIncome(bank.id, salary.id, egp("700.00"), LocalDate.of(2027, 2, 1), t())
        l.postExpense(cash.id, food.id, egp("120.00"), LocalDate.of(2027, 2, 5), t())
        l.postExpense(cash.id, food.id, egp("80.00"), LocalDate.of(2027, 3, 5), t())
        val months = listOf(jan, feb, mar)
        val stats = l.spendingStats(months)
        val sum = months.fold(Money.zero(Currency.EGP)) { acc, m -> acc + l.spendingReport(ReportPeriod.ofMonth(m)).spending }
        assertEquals(sum, stats.spending)
        assertEquals(egp("700.00"), stats.income)
        assertFailsWith<IllegalArgumentException> { l.spendingStats(emptyList()) }
    }
}
