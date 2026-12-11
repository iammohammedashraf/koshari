package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * D-078: the balance a screen shows "as of today" must not count what has not happened yet.
 *
 * The cached balance is unchanged and still counts a future-dated event, which is why the screen
 * reads [Ledger.balanceAsOf] instead. Both halves are asserted here so the difference is the point
 * of the test rather than a side effect of it.
 */
class BalanceAsOfTest {

    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)

    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private fun t(): Instant = t0.plusSeconds(60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    @Test
    fun `a payment dated after today is in the cached balance and not in the as-of one`() {
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, food).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postExpense(cash.id, food.id, egp("250.00"), LocalDate.of(2026, 12, 20), t())

        val today = LocalDate.of(2026, 12, 15)
        assertEquals(
            "the cache counts the future-dated expense, which is the gap D-078 records",
            egp("750.00"),
            l.balanceOf(cash.id),
        )
        assertEquals(
            "as of today the expense has not happened",
            egp("1000.00"),
            l.balanceAsOf(cash.id, today),
        )
    }

    @Test
    fun `as of a date after every event, it agrees with the cached balance`() {
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, food).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postExpense(cash.id, food.id, egp("250.00"), LocalDate.of(2026, 12, 20), t())

        assertEquals(egp("750.00"), l.balanceAsOf(cash.id, LocalDate.of(2026, 12, 20)))
        assertEquals(egp("750.00"), l.balanceAsOf(cash.id, LocalDate.of(2027, 1, 1)))
    }

    @Test
    fun `an unknown account is a programming error, as it is for the cached balance`() {
        val l = Ledger(listOf(cash).associateBy { it.id }, listOf(opening, food).associateBy { it.id })
        assertThrows(IllegalArgumentException::class.java) {
            l.balanceAsOf("acc-nope", LocalDate.of(2026, 12, 15))
        }
    }
}
