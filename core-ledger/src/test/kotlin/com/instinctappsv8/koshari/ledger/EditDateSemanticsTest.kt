package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * P-11 (Director ruling 57858594): an edit reverses the original on the ORIGINAL event's date and
 * posts the replacement on the replacement's date, so net worth as of any day stays correct whether
 * the date moves earlier, later or not at all.
 */
class EditDateSemanticsTest {
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val fuel = Category("cat-fuel", "Fuel", CategoryKind.EXPENSE)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)
    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private var tick = 0L
    private fun t() = t0.plusSeconds(++tick * 60)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)
    private val d1 = LocalDate.of(2026, 12, 1)
    private val d2 = LocalDate.of(2026, 12, 2)
    private val d3 = LocalDate.of(2026, 12, 3)
    private val d4 = LocalDate.of(2026, 12, 4)
    private val d5 = LocalDate.of(2026, 12, 5)

    private fun ledger(): Ledger {
        val l = Ledger(listOf(cash, bank).associateBy { it.id }, listOf(opening, food, fuel).associateBy { it.id })
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        return l
    }

    private fun repl(date: LocalDate, amount: String = "100.00", account: Account = cash, cat: Category = food) =
        LedgerEvent(
            newId(), date, t(), EventKind.EXPENSE, newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = account.id, amount = -egp(amount)),
                LedgerLeg(id = newId(), categoryId = cat.id, amount = egp(amount)),
            ),
        )

    @Test fun moving_an_expense_earlier_keeps_as_of_history_right() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), d3, t())
        val r = l.edit(e.id, repl(d2), t())
        assertEquals(egp("6000.00"), l.netWorthOn(d1))
        assertEquals(egp("5900.00"), l.netWorthOn(d2)) // the replacement counts from its own date
        assertEquals(egp("5900.00"), l.netWorthOn(d3)) // original and its reversal cancel on d3
        assertEquals(egp("5900.00"), l.netWorthOn(d4))
        assertEquals(d3, l.events.single { it.reversesEventId == e.id }.effectiveDate)
        assertEquals(d2, r.effectiveDate)
        assertEquals(egp("5900.00"), l.balanceOf(cash.id))
        assertEquals(l.netWorth(), l.netWorthOn(d5))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test fun moving_an_expense_later_keeps_as_of_history_right() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), d2, t())
        val r = l.edit(e.id, repl(d4), t())
        assertEquals(egp("6000.00"), l.netWorthOn(d1))
        assertEquals(egp("6000.00"), l.netWorthOn(d2)) // the original is cancelled on its own date
        assertEquals(egp("6000.00"), l.netWorthOn(d3))
        assertEquals(egp("5900.00"), l.netWorthOn(d4))
        assertEquals(d2, l.events.single { it.reversesEventId == e.id }.effectiveDate)
        assertEquals(d4, r.effectiveDate)
        assertEquals(egp("5900.00"), l.balanceOf(cash.id))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test fun amount_edit_with_unchanged_date_is_unchanged_in_history() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), d2, t())
        l.edit(e.id, repl(d2, "250.00"), t())
        assertEquals(egp("6000.00"), l.netWorthOn(d1))
        assertEquals(egp("5750.00"), l.netWorthOn(d2))
        assertEquals(egp("5750.00"), l.netWorthOn(d4))
        assertEquals(egp("5750.00"), l.balanceOf(cash.id))
        assertEquals(egp("250.00"), l.totalSpending())
    }

    @Test fun category_edit_moves_spending_and_keeps_money() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), d2, t())
        l.edit(e.id, repl(d2, cat = fuel), t())
        assertEquals(egp("5900.00"), l.netWorthOn(d2))
        assertEquals(egp("100.00"), l.spendingByCategory().getValue(fuel.id))
        assertEquals(egp("0.00"), l.spendingByCategory()[food.id] ?: egp("0.00"))
    }

    @Test fun account_edit_with_moved_date_keeps_both_accounts_right() {
        val l = ledger()
        l.postTransfer(cash.id, bank.id, egp("1000.00"), d1, t())
        val e = l.postExpense(cash.id, food.id, egp("100.00"), d3, t())
        l.edit(e.id, repl(d2, account = bank), t())
        assertEquals(egp("5000.00"), l.balanceOf(cash.id))
        assertEquals(egp("900.00"), l.balanceOf(bank.id))
        assertEquals(egp("5900.00"), l.netWorthOn(d2))
        assertEquals(egp("5900.00"), l.netWorthOn(d3))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test fun repeated_edit_of_the_same_original_is_refused_and_the_chain_stays_correct() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), d3, t())
        val r1 = l.edit(e.id, repl(d2), t())
        val before = l.events.size
        assertFailsWith<IllegalArgumentException> { l.edit(e.id, repl(d4), t()) }
        assertEquals(before, l.events.size)
        // Editing the replacement works; its reversal is on the replacement's own date (d2).
        val r2 = l.edit(r1.id, repl(d5, "120.00"), t())
        assertEquals(d2, l.events.single { it.reversesEventId == r1.id }.effectiveDate)
        assertEquals(egp("6000.00"), l.netWorthOn(d4))
        assertEquals(egp("5880.00"), l.netWorthOn(d5))
        assertEquals(egp("5880.00"), l.balanceOf(cash.id))
        assertEquals(d5, r2.effectiveDate)
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test fun a_reversal_event_cannot_be_edited_and_reversal_protection_holds() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), d2, t())
        l.edit(e.id, repl(d3), t())
        val rev = l.events.single { it.reversesEventId == e.id }
        assertFailsWith<IllegalArgumentException> { l.edit(rev.id, repl(d4), t()) }
        assertFailsWith<IllegalArgumentException> { l.reverse(e.id, d4, t()) }
    }

    @Test fun a_rejected_edit_with_a_moved_date_changes_nothing() {
        val l = ledger()
        val e = l.postExpense(cash.id, food.id, egp("100.00"), d3, t())
        val before = l.events.size
        val bad = repl(d2).copy(reversesEventId = "x")
        assertFailsWith<IllegalArgumentException> { l.edit(e.id, bad, t()) }
        assertEquals(before, l.events.size)
        assertEquals(egp("5900.00"), l.netWorthOn(d3))
        assertEquals(egp("6000.00"), l.netWorthOn(d2))
    }
}
