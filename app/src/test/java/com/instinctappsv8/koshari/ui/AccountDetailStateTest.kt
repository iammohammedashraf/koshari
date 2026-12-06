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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * How often the account detail reads the ledger, asserted without a device.
 *
 * The screen looked right while it restored the whole ledger on every keystroke, so the rule that
 * a narrowing edit must not re-read the data is tested here rather than left to the screen.
 */
class AccountDetailStateTest {

    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val today = LocalDate.of(2026, 12, 15)

    private fun t(): Instant = Instant.parse("2026-12-02T10:00:00Z")

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, food, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t(), note = "Lunch")
        l.postIncome(cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 12, 3), t())
        return l
    }

    @Test
    fun `typing in the search narrows the snapshot instead of reading the ledger again`() {
        var reads = 0
        val state = AccountDetailState { reads += 1; ledger() }

        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "l", today)
        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "lu", today)
        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "lun", today)

        assertEquals("the ledger is read once for four keystrokes", 1, reads)
        assertEquals("the state counts the same reads", 1, state.loads)
        assertEquals("the last query is the one shown", 1, state.view?.rows?.size)
        assertEquals("Lunch", state.view?.rows?.single()?.note)
    }

    @Test
    fun `a period or filter change narrows the same snapshot`() {
        var reads = 0
        val state = AccountDetailState { reads += 1; ledger() }

        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.SPENDING, "", today)
        state.apply("acc-cash", 0, HistoryPeriod.LAST_MONTH, RowFilter.ALL, "", today)

        assertEquals("the ledger is read once for three views", 1, reads)
    }

    @Test
    fun `a refresh or another account reads the ledger again`() {
        var reads = 0
        val state = AccountDetailState { reads += 1; ledger() }

        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        state.apply("acc-cash", 1, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        state.apply("acc-cash", 1, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)

        assertEquals("a new refresh key reads once, and only once", 2, reads)
    }

    @Test
    fun `an account that is not in the ledger gives no view and does not throw`() {
        val state = AccountDetailState { ledger() }
        state.apply("acc-missing", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        assertNull("no view for an unknown account", state.view)
        assertEquals("the read still happened", 1, state.loads)
    }
}
