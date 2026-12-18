package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One bounded share rule for the whole app ([sharePercentOf]), and the case that broke the old one.
 *
 * The summary cards used to round the unbounded ratio `share` straight to a percentage while the
 * insights slices used a bounded rule, so the same figure could read two ways. The reachable case is
 * ordinary: trashing an expense from an earlier month dates its reversal today (A-01 rule 10), so a
 * period can net to zero or below while a category in it still holds a positive figure.
 */
class ShareBoundsTest {

    private val opening = Category("cat-open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val transport = Category("cat-transport", "Transport", CategoryKind.EXPENSE)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)

    private val t0: Instant = Instant.parse("2026-12-06T10:00:00Z")
    private var tick = 0L
    private fun t() = t0.plusSeconds(++tick * 60)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)

    private val december = ReportPeriod.ofMonth(YearMonth.of(2026, 12))

    /** December holds a 100 expense and the reversal of a 250 November expense: net -150. */
    private fun ledgerWithANegativePeriod(): Ledger {
        val l = Ledger(listOf(cash).associateBy { it.id }, listOf(opening, food, transport).associateBy { it.id })
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 1), t())
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 1), t())
        val old = l.postExpense(cash.id, transport.id, egp("250.00"), LocalDate.of(2026, 11, 20), t())
        l.reverse(old.id, LocalDate.of(2026, 12, 5), t())
        return l
    }

    @Test
    fun `a period whose spending nets below zero reports no share rather than a percentage past one hundred`() {
        val summary = ledgerWithANegativePeriod().categorySummary(december)

        assertEquals(egp("-150.00"), summary.spending)
        // The ratio itself is outside 0..1 here, which is why the screens must not read it directly.
        assertTrue(summary.node(food.id)!!.share < 0.0, "food's raw ratio is negative")
        assertTrue(summary.node(transport.id)!!.share > 1.0, "transport's raw ratio is past one")
        // A level with no positive total has no shares to rescale, and says so rather than printing
        // 0% for every node (Owner, 18 December 2026; issue 121, item 57).
        assertNull(summary.node(food.id)!!.sharePercent)
        assertNull(summary.node(transport.id)!!.sharePercent)
        assertTrue(summary.nodes.all { it.sharePercent == null })
    }

    @Test
    fun `the bounded rule never leaves its bounds`() {
        assertEquals(0, sharePercentOf(egp("250.00"), Money.zero(Currency.EGP)))
        assertEquals(0, sharePercentOf(egp("100.00"), egp("-150.00")))
        assertEquals(100, sharePercentOf(egp("250.00"), egp("100.00")))
        assertEquals(-100, sharePercentOf(egp("-250.00"), egp("100.00")))
        assertEquals(75, sharePercentOf(egp("75.00"), egp("100.00")))
        assertEquals(0, sharePercentOf(egp("0.00"), egp("100.00")))
    }

    @Test
    fun `a one-piastre total does not truncate a percentage past the integer range`() {
        // 429,496.73 of food against a -429,496.72 reversal leaves one piastre in the period. The
        // percentage is 4,294,967,300 before clamping, which is past Int: converting first would
        // read 4%, and the negative side would read positive.
        assertEquals(100, sharePercentOf(egp("429496.73"), egp("0.01")))
        assertEquals(-100, sharePercentOf(egp("-429496.72"), egp("0.01")))
    }

    @Test
    fun `the widest amounts Money accepts do not overflow the percentage`() {
        val biggest = Money.ofMinor(Long.MAX_VALUE / 2, Currency.EGP)
        assertEquals(100, sharePercentOf(biggest, biggest))
        assertEquals(0, sharePercentOf(Money.zero(Currency.EGP), biggest))
    }

    @Test
    fun `a normal period still divides the way it always did`() {
        val l = Ledger(listOf(cash).associateBy { it.id }, listOf(opening, food, transport).associateBy { it.id })
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 1), t())
        l.postExpense(cash.id, food.id, egp("75.00"), LocalDate.of(2026, 12, 1), t())
        l.postExpense(cash.id, transport.id, egp("25.00"), LocalDate.of(2026, 12, 2), t())
        val summary = l.categorySummary(december)
        assertEquals(75, summary.node(food.id)!!.sharePercent)
        assertEquals(25, summary.node(transport.id)!!.sharePercent)
        assertEquals(100, summary.nodes.sumOf { it.sharePercent ?: 0 })
    }
}
