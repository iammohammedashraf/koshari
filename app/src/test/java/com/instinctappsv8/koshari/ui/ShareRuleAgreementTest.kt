package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.categorySummary
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import org.junit.Assert.assertNull
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The two screens that show a category's share read one rule, so they cannot disagree.
 *
 * The summary cards used to round an unbounded ratio while the insights slices used a bounded one.
 * This compares the two screens' figures for the same categories and the same period, through the
 * builders each screen actually calls.
 */
class ShareRuleAgreementTest {

    private val opening = Category("cat-open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val transport = Category("cat-transport", "Transport", CategoryKind.EXPENSE)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)

    private val t0: Instant = Instant.parse("2026-12-06T10:00:00Z")
    private var tick = 0L
    private fun t() = t0.plusSeconds(++tick * 60)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)

    private fun ledger(): Ledger {
        val l = Ledger(listOf(cash).associateBy { it.id }, listOf(opening, food, transport).associateBy { it.id })
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 1), t())
        l.postExpense(cash.id, food.id, egp("75.00"), LocalDate.of(2026, 12, 1), t())
        l.postExpense(cash.id, transport.id, egp("25.00"), LocalDate.of(2026, 12, 2), t())
        return l
    }

    /** December nets to -150: a 100 expense, and the reversal of a 250 November expense. */
    private fun ledgerWithANegativePeriod(): Ledger {
        val l = Ledger(listOf(cash).associateBy { it.id }, listOf(opening, food, transport).associateBy { it.id })
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 1), t())
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 1), t())
        val old = l.postExpense(cash.id, transport.id, egp("250.00"), LocalDate.of(2026, 11, 20), t())
        l.reverse(old.id, LocalDate.of(2026, 12, 5), t())
        return l
    }

    /**
     * The case that tells a shared rule apart from two copies of it: here an unbounded ratio would
     * read -67% on the summary card and 0% on the year view for the same category, and this asserts
     * they read the same number.
     */
    @Test
    fun `both screens read the same share when the period nets below zero`() {
        val l = ledgerWithANegativePeriod()
        val month = YearMonth.of(2026, 12)
        val monthView = InsightsViewBuilder.build(l, month, month, null)
        val summary = l.categorySummary(ReportPeriod.ofMonth(month))

        val fromSlices = monthView.slices.associate { it.categoryId to it.sharePercent }
        val fromCards = summary.nodes.associate { it.categoryId to it.sharePercent }
        assertEquals(setOf(food.id, transport.id), fromSlices.keys)
        for ((categoryId, percent) in fromSlices) {
            assertEquals("share for $categoryId", percent, fromCards[categoryId])
            // A period that nets below zero has no shares at all, on either screen, rather than 0%.
            assertNull("share for $categoryId", percent)
        }
    }

    @Test
    fun `the year view and the summary cards give a category the same share`() {
        val l = ledger()
        val today = YearMonth.of(2026, 12)
        val year = InsightsViewBuilder.buildYear(l, 2026, today)
        val summary = l.categorySummary(ReportPeriod.ofYear(2026))

        val fromSlices = year.slices.associate { it.categoryId to it.sharePercent }
        val fromCards = summary.nodes.associate { it.categoryId to it.sharePercent }
        assertEquals(setOf(food.id, transport.id), fromSlices.keys)
        for ((categoryId, percent) in fromSlices) {
            assertEquals("share for $categoryId", percent, fromCards[categoryId])
        }
        assertEquals(75, fromSlices[food.id])
        assertEquals(25, fromSlices[transport.id])
    }
}
