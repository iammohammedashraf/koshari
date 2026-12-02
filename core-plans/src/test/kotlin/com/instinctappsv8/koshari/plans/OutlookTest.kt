package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutlookTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val today = LocalDate.parse("2027-03-01")
    private fun day(n: Int) = today.plusDays(n.toLong())

    // P-16 worked example: cash 5,000, reserve 500. Day 3 bill -3,000, day 10 salary share +2,500,
    // day 12 rent -4,200, day 20 salary +12,000, day 25 bill -800.
    private val bills = listOf(
        Commitment("b1", day(3), egp("3000"), "Bill"),
        Commitment("b2", day(12), egp("4200"), "Rent"),
        Commitment("b3", day(25), egp("800"), "Bill 2"),
    )
    private val income = listOf(
        ExpectedIncome("i1", day(10), egp("2500"), "Salary share"),
        ExpectedIncome("i2", day(20), egp("12000"), "Salary"),
    )

    @Test fun worked_example_lowest_balance_beats_old_formula() {
        val o = OutlookEngine.project(Scenario.EXPECTED, today, day(25), egp("5000"), egp("500"), bills, income)
        assertEquals(egp("300"), o.lowestBalance)
        assertEquals(day(12), o.lowestDate)
        assertEquals("Rent", o.lowestCause)
        assertEquals(egp("0"), o.safeToSpendNow)
        assertEquals(egp("200"), o.shortfall)
        assertEquals(day(12), o.shortfallDate)
        assertEquals(egp("2000"), o.timeline[0].balanceAfter)
        assertEquals(egp("4500"), o.timeline[1].balanceAfter)
        assertEquals(egp("300"), o.timeline[2].balanceAfter)
        assertEquals(egp("12300"), o.timeline[3].balanceAfter)
        assertEquals(egp("11500"), o.timeline[4].balanceAfter)
    }

    @Test fun horizon_stops_at_next_payday() {
        val o = OutlookEngine.project(Scenario.EXPECTED, today, day(20), egp("5000"), egp("500"), bills, income)
        assertEquals(4, o.timeline.size)
        assertEquals(egp("300"), o.lowestBalance)
    }

    @Test fun low_point_after_horizon_is_not_counted() {
        val o = OutlookEngine.project(Scenario.EXPECTED, today, day(10), egp("5000"), egp("500"), bills, income)
        assertEquals(egp("2000"), o.lowestBalance)
        assertEquals(egp("1500"), o.safeToSpendNow)
        assertEquals(egp("0"), o.shortfall)
        assertNull(o.shortfallDate)
    }

    @Test fun safe_to_spend_when_balance_never_dips_below_start() {
        val o = OutlookEngine.project(Scenario.EXPECTED, today, day(30), egp("20000"), egp("500"), emptyList(), income)
        assertEquals(egp("20000"), o.lowestBalance)
        assertNull(o.lowestCause)
        assertEquals(today, o.lowestDate)
        assertEquals(egp("19500"), o.safeToSpendNow)
    }

    @Test fun same_day_outflow_applies_before_inflow() {
        val c = listOf(Commitment("c", day(5), egp("4000"), "Rent"))
        val i = listOf(ExpectedIncome("i", day(5), egp("4000"), "Salary"))
        val o = OutlookEngine.project(Scenario.EXPECTED, today, day(5), egp("1000"), egp("0"), c, i)
        assertEquals(egp("-3000"), o.lowestBalance)
        assertEquals(egp("0"), o.safeToSpendNow)
        assertEquals(egp("3000"), o.shortfall)
    }

    @Test fun conservative_excludes_irregular_and_haircut_income() {
        val inc = listOf(
            ExpectedIncome("s", day(8), egp("10000"), "Salary"),
            ExpectedIncome("f", day(9), egp("5000"), "Freelance", irregular = true),
            ExpectedIncome("h", day(9), egp("2000"), "Maybe", confidencePercent = 50),
        )
        val cons = OutlookEngine.project(Scenario.CONSERVATIVE, today, day(30), egp("0"), egp("0"), emptyList(), inc)
        assertEquals(1, cons.timeline.size)
        assertEquals(egp("10000"), cons.timeline.last().balanceAfter)
        val exp = OutlookEngine.project(Scenario.EXPECTED, today, day(30), egp("0"), egp("0"), emptyList(), inc)
        // irregular at full amount (confidence 100), haircut 50% of 2,000 = 1,000
        assertEquals(egp("16000"), exp.timeline.last().balanceAfter)
    }

    @Test fun what_if_adds_user_items_to_expected() {
        val o = OutlookEngine.project(
            Scenario.WHAT_IF, today, day(25), egp("5000"), egp("500"), bills, income,
            whatIf = listOf(day(11) to egp("-2000")),
        )
        assertEquals(egp("-1700"), o.lowestBalance)
        assertEquals("Rent", o.lowestCause)
        assertEquals(egp("2200"), o.shortfall)
    }

    @Test fun items_before_today_and_received_income_are_ignored() {
        val past = listOf(Commitment("p", today.minusDays(1), egp("999"), "Old"))
        val received = listOf(ExpectedIncome("r", day(2), egp("5000"), "Done", receivedEventId = "evt"))
        val o = OutlookEngine.project(Scenario.EXPECTED, today, day(10), egp("1000"), egp("0"), past, received)
        assertTrue(o.timeline.isEmpty())
        assertEquals(egp("1000"), o.lowestBalance)
    }

    @Test fun rejects_bad_inputs() {
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(Scenario.EXPECTED, today, today.minusDays(1), egp("1"), egp("0"), emptyList(), emptyList())
        }
        assertFailsWith<IllegalArgumentException> { ExpectedIncome("x", today, egp("0"), "x") }
        assertFailsWith<IllegalArgumentException> { ExpectedIncome("x", today, egp("1"), "x", confidencePercent = 0) }
        assertFailsWith<IllegalArgumentException> { Commitment("x", today, egp("-1"), "x") }
    }

    // P-17: expected income becomes income only on confirmation.
    @Test fun expected_income_posts_nothing_until_confirmed() {
        val bank = Account("bank", "Bank", AccountKind.BANK)
        val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
        val sal = Category("sal", "Salary", CategoryKind.INCOME)
        val ledger = Ledger(listOf(bank).associateBy { it.id }, listOf(open, sal).associateBy { it.id })
        val exp = ExpectedIncome("i", day(20), egp("12000"), "Salary")
        assertEquals(egp("0"), ledger.balanceOf("bank"))
        val (event, done) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("11800"), day(20), Instant.parse("2027-03-21T08:00:00Z"))
        assertEquals(egp("11800"), ledger.balanceOf("bank"))
        assertEquals(event.id, done.receivedEventId)
        assertTrue(done.isReceived)
        assertEquals(EventSource.RECURRING, event.source)
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(done, "bank", "sal", egp("1"), day(20), Instant.parse("2027-03-21T09:00:00Z"))
        }
        // CodeRabbit: reusing the ORIGINAL instance must not credit twice
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(exp, "bank", "sal", egp("11800"), day(20), Instant.parse("2027-03-21T10:00:00Z"))
        }
        assertEquals(egp("11800"), ledger.balanceOf("bank"))
        // a different expected row stays confirmable
        val other = ExpectedIncome("j", day(25), egp("500"), "Bonus")
        ledger.confirmExpectedIncome(other, "bank", "sal", egp("500"), day(25), Instant.parse("2027-03-26T10:00:00Z"))
        assertEquals(egp("12300"), ledger.balanceOf("bank"))
        val o = OutlookEngine.project(Scenario.EXPECTED, today, day(30), ledger.balanceOf("bank"), egp("0"), emptyList(), listOf(done))
        assertTrue(o.timeline.isEmpty())
    }
}
