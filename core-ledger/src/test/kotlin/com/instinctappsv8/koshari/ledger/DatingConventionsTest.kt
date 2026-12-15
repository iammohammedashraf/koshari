package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * F-002: the ledger keeps two dating conventions for a correction, and both are pinned here so a later
 * change cannot unify them without failing a test and saying so.
 *
 * - An EDIT (D-010, P-11) reverses the original on the original's own effective date. The pair stays
 *   inside the period the entry belonged to, so a corrected entry reads as corrected. Already pinned
 *   from the balance side by [EditDateSemanticsTest]; the period side is pinned here.
 * - A REMOVAL or a correction taken as a decision now (A-01 rule 10) reverses on the date the decision
 *   is taken, so a report read as of an earlier date keeps showing what was known then.
 *
 * The owner ruled on 15 December 2026 that both stay for 1.0, documented in `docs/ledger-dating.md`
 * and pinned by replay, with unification deferred to 1.1 (D-091).
 */
class DatingConventionsTest {

    private val opening = Category("cat-open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)

    private val t0: Instant = Instant.parse("2026-12-06T10:00:00Z")
    private var tick = 0L
    private fun t() = t0.plusSeconds(++tick * 60)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)

    private val nov30 = LocalDate.of(2026, 11, 30)
    private val dec1 = LocalDate.of(2026, 12, 1)
    private val dec2 = LocalDate.of(2026, 12, 2)
    private val dec5 = LocalDate.of(2026, 12, 5)
    private val november = ReportPeriod.ofMonth(YearMonth.of(2026, 11))
    private val december = ReportPeriod.ofMonth(YearMonth.of(2026, 12))

    private fun ledger(): Ledger {
        val l = Ledger(listOf(cash).associateBy { it.id }, listOf(opening, food).associateBy { it.id })
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 1), t())
        return l
    }

    private fun repl(date: LocalDate, amount: String = "100.00") = LedgerEvent(
        newId(), date, t(), EventKind.EXPENSE, newId(),
        legs = listOf(
            LedgerLeg(id = newId(), accountId = cash.id, amount = -egp(amount)),
            LedgerLeg(id = newId(), categoryId = food.id, amount = egp(amount)),
        ),
    )

    @Test
    fun `a removal reverses on the date the removal is taken, not the original date`() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), nov30, t())
        val rev = l.reverse(e.id, dec5, t())

        assertEquals(dec5, rev.effectiveDate)
        assertEquals(e.id, rev.reversesEventId)
        // November still reads as it was read at the time: the 100 is there.
        assertEquals(egp("100.00"), l.spendingReport(november).spending)
        // December carries the correction, and the money is back to where it started.
        assertEquals(egp("-100.00"), l.spendingReport(december).spending)
        assertEquals(egp("6000.00"), l.balanceOf(cash.id))
        // The correction does not reach backwards: on 30 November the money was still spent.
        assertEquals(egp("5900.00"), l.netWorthOn(nov30))
        assertEquals(egp("6000.00"), l.netWorthOn(dec5))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `an edit reverses on the original date and leaves both periods as they were`() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), nov30, t())
        // The replacement moves to December, so the two conventions would disagree about the reversal:
        // this is the case that tells D-010 apart from the removal rule.
        val r = l.edit(e.id, repl(dec2, "250.00"), t())
        val rev = l.events.single { it.reversesEventId == e.id }

        assertEquals(nov30, rev.effectiveDate)
        assertEquals(dec2, r.effectiveDate)
        // November nets to nothing: the original and its reversal cancel inside the period.
        assertEquals(egp("0.00"), l.spendingReport(november).spending)
        // December carries only the replacement, never a reversal of something it did not hold.
        assertEquals(egp("250.00"), l.spendingReport(december).spending)
        assertEquals(egp("6000.00"), l.netWorthOn(nov30))
        assertEquals(egp("6000.00"), l.netWorthOn(dec1))
        assertEquals(egp("5750.00"), l.netWorthOn(dec2))
        assertEquals(egp("5750.00"), l.balanceOf(cash.id))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `the two conventions hold side by side in one ledger and are not the same rule`() {
        val l = ledger()
        val edited = l.postExpense(cash.id, food.id, egp("100.00"), nov30, t())
        val removed = l.postExpense(cash.id, food.id, egp("200.00"), nov30, t())

        val replacement = l.edit(edited.id, repl(dec2, "150.00"), t())
        val removedReversal = l.reverse(removed.id, dec5, t())

        assertEquals(nov30, l.events.single { it.reversesEventId == edited.id }.effectiveDate)
        assertEquals(dec5, removedReversal.effectiveDate)
        assertEquals(dec2, replacement.effectiveDate)
        // The unification guard: one rule for both corrections would put the two reversal dates on the
        // same day, whichever day it chose.
        assertEquals(
            setOf(nov30, dec5),
            l.events.filter { it.reversesEventId != null }.map { it.effectiveDate }.toSet(),
            "an edit and a removal must reverse on different dates",
        )
        // November: the edit's pair cancels there, and the removed 200 is still counted there because
        // its reversal belongs to December.
        assertEquals(egp("200.00"), l.spendingReport(november).spending)
        // December: the 150 replacement, and the 200 the removal took back on the day it was taken.
        assertEquals(egp("-50.00"), l.spendingReport(december).spending)
        // Today: the edit left 150 spent, the removal took its 200 back.
        assertEquals(egp("5850.00"), l.balanceOf(cash.id))
        assertTrue(l.integrityCheck().isEmpty())
    }
}
