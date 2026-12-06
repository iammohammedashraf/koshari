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
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postSplitExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * F-011 account detail as the screen reads it: which calendar period a strip choice means, that a
 * row names its category or its other account instead of showing an id, how a split and an
 * adjustment read, and that a reversed row stays visible and flagged.
 *
 * The ledger's own rules are tested in AccountHistoryTest. This is only what the screen adds on
 * top: the period choice and the names.
 */
class AccountDetailViewBuilderTest {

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

    private val today = LocalDate.of(2026, 12, 15)

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, food, fuel, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postOpeningBalance(bank.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        return l
    }

    @Test
    fun `the strip reads calendar periods, and all of them means the whole trail`() {
        assertEquals(
            LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 31),
            periodFor(HistoryPeriod.THIS_MONTH, today)?.let { it.from to it.to },
        )
        assertEquals(
            LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 11, 30),
            periodFor(HistoryPeriod.LAST_MONTH, today)?.let { it.from to it.to },
        )
        assertEquals(
            LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 12, 31),
            periodFor(HistoryPeriod.THIS_YEAR, today)?.let { it.from to it.to },
        )
        assertNull("all is the whole trail, not a bounded period", periodFor(HistoryPeriod.ALL, today))
    }

    @Test
    fun `this month excludes what is outside it and names the counterpart instead of an id`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t(), note = "Lunch")
        l.postTransfer(cash.id, bank.id, egp("200.00"), LocalDate.of(2026, 12, 3), t())

        val view = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_MONTH, today)
        assertEquals("Cash", view.accountName)
        assertEquals(listOf(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 2)), view.rows.map { it.date })
        assertEquals(Counterpart.Account("Bank"), view.rows[0].counterpart)
        assertEquals(Counterpart.Category("Food"), view.rows[1].counterpart)
        assertEquals("Lunch", view.rows[1].note)
        assertEquals("the expense and the transfer out, and the opening balance is outside this month", egp("-300.00"), view.netMovement)
        assertEquals(egp("5700.00"), view.closingBalance)
    }

    @Test
    fun `last month holds the opening balance and this year holds everything so far`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())

        val lastMonth = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.LAST_MONTH, today)
        assertEquals(listOf(egp("6000.00")), lastMonth.rows.map { it.amount })
        assertEquals(Counterpart.Category("Opening balance"), lastMonth.rows.single().counterpart)

        val year = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_YEAR, today)
        assertEquals(2, year.rows.size)
        val all = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.ALL, today)
        assertEquals(2, all.rows.size)
        assertNull(all.period)
    }

    @Test
    fun `a split says how many categories it went to, and an adjustment says nothing`() {
        val l = ledger()
        l.postSplitExpense(
            accountParts = listOf(SplitPart(cash.id, egp("400.00"))),
            categoryParts = listOf(SplitPart(food.id, egp("150.00")), SplitPart(fuel.id, egp("250.00"))),
            date = LocalDate.of(2026, 12, 4),
            createdAt = t(),
        )
        l.postAdjustment(cash.id, egp("6100.00"), food.id, LocalDate.of(2026, 12, 5), t(), reason = "Counted the drawer")

        val view = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_MONTH, today)
        val adjustment = view.rows.first { it.kind == EventKind.ADJUSTMENT }
        assertEquals(Counterpart.None, adjustment.counterpart)
        assertEquals("Counted the drawer", adjustment.note)
        val split = view.rows.first { it.kind == EventKind.EXPENSE }
        assertEquals(Counterpart.Split(2), split.counterpart)
    }

    @Test
    fun `a reversed row stays on the screen and its reversal sits beside it`() {
        val l = ledger()
        val expense = l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.reverse(expense.id, LocalDate.of(2026, 12, 3), t(), note = "Wrong account")

        val view = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_MONTH, today)
        val original = view.rows.first { it.eventId == expense.id }
        assertTrue("the original stays visible and says it no longer moves the balance", original.reversed)
        val reversal = view.rows.first { it.isReversal }
        assertEquals("the reversal puts the money back", egp("100.00"), reversal.amount)
        assertEquals("the two rows cancel in the movement", egp("0.00"), view.netMovement)
    }

    @Test
    fun `an unknown account fails instead of drawing an empty screen`() {
        val l = ledger()
        assertThrows(IllegalArgumentException::class.java) {
            AccountDetailViewBuilder.build(l, "acc-ghost", HistoryPeriod.ALL, today)
        }
    }
}
