package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-102's screen value. What the pie, the totals and the trend say is decided here, so the screen
 * itself only draws; these tests are the ones that would catch a wrong month, a missing category
 * name, a share that does not add up, or a drill-down that reads the wrong category.
 */
class InsightsViewTest {
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val fuel = Category("cat-fuel", "Fuel", CategoryKind.EXPENSE)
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
            listOf(opening, food, fuel, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 6, 1), t())
        return l
    }

    private fun fixture(): Ledger = ledger().apply {
        postExpense(cash.id, food.id, egp("300.00"), LocalDate.of(2026, 11, 10), t())
        postExpense(cash.id, fuel.id, egp("100.00"), LocalDate.of(2026, 11, 12), t())
        postExpense(bank.id, food.id, egp("50.00"), LocalDate.of(2026, 12, 2), t())
        postIncome(bank.id, salary.id, egp("5000.00"), LocalDate.of(2026, 12, 1), t())
    }

    @Test fun `a month names its categories with their amounts and shares`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 11), YearMonth.of(2026, 12))
        assertEquals(egp("400.00"), view.spending)
        assertEquals(egp("0.00"), view.income)
        assertEquals(listOf(food.id, fuel.id), view.slices.map { it.categoryId })
        assertEquals(listOf("Food", "Fuel"), view.slices.map { it.name })
        assertEquals(listOf(75, 25), view.slices.map { it.sharePercent })
        assertEquals(100, view.slices.sumOf { it.sharePercent })
        assertFalse(view.isEmpty)
    }

    @Test fun `income is shown beside spending and a month with nothing recorded says so`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12))
        assertEquals(egp("50.00"), view.spending)
        assertEquals(egp("5000.00"), view.income)
        val empty = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 9), YearMonth.of(2026, 12))
        assertTrue(empty.isEmpty)
        assertEquals(egp("0.00"), empty.spending)
    }

    @Test fun `the trend is six months ending at the month on screen and the bars are relative`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12))
        assertEquals(InsightsViewBuilder.TREND_MONTHS, view.trend.size)
        assertEquals(YearMonth.of(2026, 7), view.trend.first().month)
        assertEquals(YearMonth.of(2026, 12), view.trend.last().month)
        assertEquals(1f, view.trend.single { it.month == YearMonth.of(2026, 11) }.bar, 0.0001f)
        assertEquals(0f, view.trend.single { it.month == YearMonth.of(2026, 9) }.bar, 0.0001f)
    }

    @Test fun `the screen may not walk into a month that has not happened`() {
        val today = YearMonth.of(2026, 12)
        assertFalse(InsightsViewBuilder.build(fixture(), today, today).canGoForward)
        assertTrue(InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 11), today).canGoForward)
    }

    @Test fun `drilling into a category gives that category's own months`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12), food.id)
        val drill = view.drillDown!!
        assertEquals(food.id, drill.categoryId)
        assertEquals("Food", drill.name)
        assertEquals(egp("300.00"), drill.months.single { it.month == YearMonth.of(2026, 11) }.spending)
        assertEquals(egp("50.00"), drill.months.single { it.month == YearMonth.of(2026, 12) }.spending)
        assertEquals(egp("0.00"), drill.months.single { it.month == YearMonth.of(2026, 10) }.spending)
        assertEquals(1f, drill.months.single { it.month == YearMonth.of(2026, 11) }.bar, 0.0001f)
        assertNull(InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12), "cat-missing").drillDown)
        assertNull(InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12)).drillDown)
    }

    @Test fun `the month label follows the language and the digit setting`() {
        assertEquals("December 2026", monthLabel(YearMonth.of(2026, 12), Locale.ENGLISH, arabicDigits = false))
        assertEquals("December ٢٠٢٦", monthLabel(YearMonth.of(2026, 12), Locale.ENGLISH, arabicDigits = true))
        val arabic = monthLabel(YearMonth.of(2026, 12), Locale("ar"), arabicDigits = true)
        assertTrue(arabic.contains("٢٠٢٦"))
        assertEquals("ديسمبر 2026", monthLabel(YearMonth.of(2026, 12), Locale("ar"), arabicDigits = false))
    }
}
