package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Milestone 2.1: P-01 split, P-11 net worth history, F-028 duplicates. Amounts are EGP. */
class SplitsTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val opening = Category("cat-open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val home = Category("cat-home", "Home", CategoryKind.EXPENSE)
    private val pay = Category("cat-pay", "Pay", CategoryKind.INCOME)
    private val cash = Account("cash", "Cash", AccountKind.CASH)
    private val bank = Account("bank", "Bank", AccountKind.BANK)
    private val d1 = LocalDate.of(2026, 12, 1)
    private val d2 = LocalDate.of(2026, 12, 2)
    private val d3 = LocalDate.of(2026, 12, 3)
    private val t = Instant.parse("2026-12-01T10:00:00Z")

    private fun ledger(): Ledger {
        val l = Ledger(listOf(cash, bank).associateBy { it.id }, listOf(opening, food, home, pay).associateBy { it.id })
        l.postOpeningBalance("cash", egp("1000.00"), "cat-open", d1, t)
        l.postOpeningBalance("bank", egp("5000.00"), "cat-open", d1, t.plusSeconds(1))
        return l
    }

    @Test fun `1000 split into three equal parts is 333_34 + 333_33 + 333_33 and adds back exactly`() {
        val l = ledger()
        val parts = egp("1000.00").split(3).mapIndexed { i, m -> SplitPart(listOf("cat-food", "cat-home", "cat-food")[i], m) }
        // two parts share a category: legs are separate, spending is summed per category
        val e = l.postSplitExpense(listOf(SplitPart("cash", egp("1000.00"))), parts, d2, t.plusSeconds(5))
        assertEquals(listOf(egp("333.34"), egp("333.33"), egp("333.33")), e.legs.filter { it.categoryId != null }.map { it.amount })
        assertEquals(egp("0.00") , e.legs.fold(Money.zero(Currency.EGP)) { a, x -> a + x.amount })
        assertEquals(egp("0.00"), l.balanceOf("cash"))
        assertEquals(egp("666.67"), l.spendingByCategory().getValue("cat-food"))
        assertEquals(egp("333.33"), l.spendingByCategory().getValue("cat-home"))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test fun `a split that does not add up is rejected and posts nothing`() {
        val l = ledger()
        val before = l.events.size
        val e = assertFailsWith<IllegalArgumentException> {
            l.postSplitExpense(listOf(SplitPart("cash", egp("100.00"))),
                listOf(SplitPart("cat-food", egp("60.00")), SplitPart("cat-home", egp("39.99"))), d2, t.plusSeconds(5))
        }
        assertTrue(e.message!!.contains("add up exactly"))
        assertEquals(before, l.events.size)
        assertEquals(egp("1000.00"), l.balanceOf("cash"))
    }

    @Test fun `zero negative and duplicate account parts are rejected`() {
        val l = ledger()
        val cat = listOf(SplitPart("cat-food", egp("10.00")))
        assertFailsWith<IllegalArgumentException> { l.postSplitExpense(listOf(SplitPart("cash", Money.zero(Currency.EGP))), cat, d2, t) }
        assertFailsWith<IllegalArgumentException> { l.postSplitExpense(listOf(SplitPart("cash", egp("-10.00"))), cat, d2, t) }
        assertFailsWith<IllegalArgumentException> {
            l.postSplitExpense(listOf(SplitPart("cash", egp("5.00")), SplitPart("cash", egp("5.00"))), cat, d2, t)
        }
        assertFailsWith<IllegalArgumentException> { l.postSplitExpense(emptyList(), cat, d2, t) }
        assertEquals(2, l.events.size)
    }

    @Test fun `a payment split across two accounts reverses as one event`() {
        val l = ledger()
        val e = l.postSplitExpense(
            listOf(SplitPart("cash", egp("200.00")), SplitPart("bank", egp("300.00"))),
            listOf(SplitPart("cat-food", egp("500.00"))), d2, t.plusSeconds(5),
        )
        assertEquals(egp("800.00"), l.balanceOf("cash"))
        assertEquals(egp("4700.00"), l.balanceOf("bank"))
        l.reverse(e.id, d3, t.plusSeconds(9))
        assertEquals(egp("1000.00"), l.balanceOf("cash"))
        assertEquals(egp("5000.00"), l.balanceOf("bank"))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test fun `a split with an income category is rejected`() {
        val l = ledger()
        assertFailsWith<IllegalArgumentException> {
            l.postSplitExpense(listOf(SplitPart("cash", egp("10.00"))), listOf(SplitPart("cat-pay", egp("10.00"))), d2, t)
        }
    }

    @Test fun `net worth history is derived from events and matches netWorth at the end`() {
        val l = ledger()
        l.postExpense("cash", "cat-food", egp("100.00"), d2, t.plusSeconds(5))
        val inc = l.postIncome("bank", "cat-pay", egp("250.00"), d3, t.plusSeconds(6))
        val series = l.netWorthSeries(d1, d3)
        assertEquals(listOf(egp("6000.00"), egp("5900.00"), egp("6150.00")), series.map { it.second })
        assertEquals(l.netWorth(), series.last().second)
        // a reversal dated later cancels from its own date, not retroactively
        l.reverse(inc.id, LocalDate.of(2026, 12, 4), t.plusSeconds(9))
        assertEquals(egp("6150.00"), l.netWorthOn(d3))
        assertEquals(egp("5900.00"), l.netWorthOn(LocalDate.of(2026, 12, 4)))
        assertEquals(egp("6000.00"), l.netWorthOn(d1))
        assertEquals(egp("0.00"), l.netWorthOn(LocalDate.of(2025, 1, 1)))
        assertFailsWith<IllegalArgumentException> { l.netWorthSeries(d3, d1) }
    }

    @Test fun `duplicate warning matches same account amount category within a day and ignores reversed`() {
        val l = ledger()
        val e = l.postExpense("cash", "cat-food", egp("45.00"), d2, t.plusSeconds(5))
        assertEquals(listOf(e.id), l.possibleDuplicates(EventKind.EXPENSE, "cash", "cat-food", egp("45.00"), d3).map { it.id })
        assertTrue(l.possibleDuplicates(EventKind.EXPENSE, "cash", "cat-food", egp("45.00"), LocalDate.of(2026, 12, 5)).isEmpty())
        assertTrue(l.possibleDuplicates(EventKind.EXPENSE, "cash", "cat-food", egp("45.01"), d2).isEmpty())
        assertTrue(l.possibleDuplicates(EventKind.EXPENSE, "bank", "cat-food", egp("45.00"), d2).isEmpty())
        assertTrue(l.possibleDuplicates(EventKind.EXPENSE, "cash", "cat-home", egp("45.00"), d2).isEmpty())
        l.reverse(e.id, d2, t.plusSeconds(9))
        assertTrue(l.possibleDuplicates(EventKind.EXPENSE, "cash", "cat-food", egp("45.00"), d2).isEmpty())
        assertFailsWith<IllegalArgumentException> { l.possibleDuplicates(EventKind.TRANSFER, "cash", "cat-food", egp("1.00"), d2) }
    }

    @Test fun `series equals per-day netWorthOn over a busy range and the span is capped`() {
        val l = ledger()
        l.postExpense("cash", "cat-food", egp("10.00"), d2, t.plusSeconds(5))
        val back = l.postIncome("bank", "cat-pay", egp("7.00"), d1.minusDays(3), t.plusSeconds(6))
        l.reverse(back.id, d3, t.plusSeconds(7))
        val from = d1.minusDays(5); val to = d1.plusDays(10)
        val series = l.netWorthSeries(from, to)
        assertEquals(16, series.size)
        series.forEach { (day, nw) -> assertEquals(l.netWorthOn(day), nw, "day $day") }
        assertFailsWith<IllegalArgumentException> { l.netWorthSeries(d1, d1.plusDays(MAX_NET_WORTH_SPAN_DAYS)) }
        assertEquals(1, l.netWorthSeries(d1, d1).size)
    }

    @Test fun `duplicate check validates window and amount`() {
        val l = ledger()
        assertFailsWith<IllegalArgumentException> { l.possibleDuplicates(EventKind.EXPENSE, "cash", "cat-food", egp("1.00"), d2, windowDays = -1) }
        assertFailsWith<IllegalArgumentException> { l.possibleDuplicates(EventKind.EXPENSE, "cash", "cat-food", Money.zero(Currency.EGP), d2) }
    }

    @Test fun `an archived account refuses every new posting kind but keeps balance in net worth`() {
        val l = Ledger(
            listOf(cash.copy(archived = true), bank).associateBy { it.id },
            listOf(opening, food, home, pay).associateBy { it.id },
        )
        l.postOpeningBalance("bank", egp("100.00"), "cat-open", d1, t)
        assertFailsWith<IllegalArgumentException> { l.postExpense("cash", "cat-food", egp("1.00"), d2, t) }
        assertFailsWith<IllegalArgumentException> { l.postIncome("cash", "cat-pay", egp("1.00"), d2, t) }
        assertFailsWith<IllegalArgumentException> { l.postTransfer("bank", "cash", egp("1.00"), d2, t) }
        assertFailsWith<IllegalArgumentException> { l.postOpeningBalance("cash", egp("1.00"), "cat-open", d2, t) }
        assertFailsWith<IllegalArgumentException> {
            l.postSplitExpense(listOf(SplitPart("bank", egp("1.00")), SplitPart("cash", egp("1.00"))), listOf(SplitPart("cat-food", egp("2.00"))), d2, t)
        }
        assertEquals(1, l.events.size)
        assertEquals(egp("100.00"), l.balanceOf("bank"))
    }
}
