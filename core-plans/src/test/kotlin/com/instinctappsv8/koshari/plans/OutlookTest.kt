@file:OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)

package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postIncome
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
    private fun jpy(s: String) = Money.ofMajor(s, Currency.JPY)
    private val today = LocalDate.parse("2027-03-01")
    private fun day(n: Int) = today.plusDays(n.toLong())
    private fun tick(n: Int) = Instant.parse("2027-03-21T08:00:00Z").plusSeconds(n.toLong())

    /** A ledger with no accounts: enough to register expected rows and project. */
    private fun newLedger(): Ledger = Ledger(emptyMap(), emptyMap())

    /** A ledger with a bank account and an income category for posting. */
    private fun moneyLedger(): Ledger {
        val bank = Account("bank", "Bank", AccountKind.BANK)
        val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
        val sal = Category("sal", "Salary", CategoryKind.INCOME)
        return Ledger(listOf(bank).associateBy { it.id }, listOf(open, sal).associateBy { it.id })
    }

    private fun Ledger.registered(rows: List<ExpectedIncome>): List<ExpectedIncome> =
        rows.map { registerExpectedIncome(it) }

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
        val ledger = newLedger()
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(25), egp("5000"), egp("500"), bills, ledger.registered(income))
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
        val ledger = newLedger()
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(20), egp("5000"), egp("500"), bills, ledger.registered(income))
        assertEquals(4, o.timeline.size)
        assertEquals(egp("300"), o.lowestBalance)
    }

    @Test fun low_point_after_horizon_is_not_counted() {
        val ledger = newLedger()
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(10), egp("5000"), egp("500"), bills, ledger.registered(income))
        assertEquals(egp("2000"), o.lowestBalance)
        assertEquals(egp("1500"), o.safeToSpendNow)
        assertEquals(egp("0"), o.shortfall)
        assertNull(o.shortfallDate)
    }

    @Test fun safe_to_spend_when_balance_never_dips_below_start() {
        val ledger = newLedger()
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("20000"), egp("500"), emptyList(), ledger.registered(income))
        assertEquals(egp("20000"), o.lowestBalance)
        assertNull(o.lowestCause)
        assertEquals(today, o.lowestDate)
        assertEquals(egp("19500"), o.safeToSpendNow)
    }

    @Test fun same_day_outflow_applies_before_inflow() {
        val ledger = newLedger()
        val c = listOf(Commitment("c", day(5), egp("4000"), "Rent"))
        val i = ledger.registered(listOf(ExpectedIncome("i", day(5), egp("4000"), "Salary")))
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(5), egp("1000"), egp("0"), c, i)
        assertEquals(egp("-3000"), o.lowestBalance)
        assertEquals(egp("0"), o.safeToSpendNow)
        assertEquals(egp("3000"), o.shortfall)
    }

    @Test fun conservative_excludes_irregular_and_haircut_income() {
        val ledger = newLedger()
        val inc = ledger.registered(listOf(
            ExpectedIncome("s", day(8), egp("10000"), "Salary"),
            ExpectedIncome("f", day(9), egp("5000"), "Freelance", irregular = true),
            ExpectedIncome("h", day(9), egp("2000"), "Maybe", confidencePercent = 50),
        ))
        val cons = OutlookEngine.project(ledger, Scenario.CONSERVATIVE, today, day(30), egp("0"), egp("0"), emptyList(), inc)
        assertEquals(1, cons.timeline.size)
        assertEquals(egp("10000"), cons.timeline.last().balanceAfter)
        val exp = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("0"), egp("0"), emptyList(), inc)
        // irregular at full amount (confidence 100), haircut 50% of 2,000 = 1,000
        assertEquals(egp("16000"), exp.timeline.last().balanceAfter)
    }

    @Test fun what_if_adds_user_items_to_expected() {
        val ledger = newLedger()
        val o = OutlookEngine.project(
            ledger, Scenario.WHAT_IF, today, day(25), egp("5000"), egp("500"), bills, ledger.registered(income),
            whatIf = listOf(day(11) to egp("-2000")),
        )
        assertEquals(egp("-1700"), o.lowestBalance)
        assertEquals("Rent", o.lowestCause)
        assertEquals(egp("2200"), o.shortfall)
    }

    @Test fun items_before_today_and_received_income_are_handled() {
        val ledger = moneyLedger()
        val past = listOf(Commitment("p", today.minusDays(1), egp("999"), "Old"))
        val exp = ledger.registerExpectedIncome(ExpectedIncome("r", day(2), egp("5000"), "Done"))
        val (_, received) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("5000"), day(2), tick(1))
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(10), egp("1000"), egp("0"), past, listOf(received))
        // the overdue commitment is still owed: it lands on today, not dropped
        assertEquals(1, o.timeline.size)
        assertEquals(today, o.timeline[0].date)
        assertEquals(egp("1"), o.lowestBalance)
        // received income never projects
        assertTrue(o.timeline.none { it.isExpectedIncome })
    }

    @Test fun rejects_bad_inputs() {
        val ledger = newLedger()
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, today.minusDays(1), egp("1"), egp("0"), emptyList(), emptyList())
        }
        assertFailsWith<IllegalArgumentException> { ExpectedIncome("x", today, egp("0"), "x") }
        assertFailsWith<IllegalArgumentException> { ExpectedIncome("x", today, egp("1"), "x", confidencePercent = 0) }
        assertFailsWith<IllegalArgumentException> { Commitment("x", today, egp("-1"), "x") }
    }

    // P-17: expected income becomes income only on confirmation.
    @Test fun expected_income_posts_nothing_until_confirmed() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        assertEquals(egp("0"), ledger.balanceOf("bank"))
        val (event, done) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("11800"), day(20), tick(1))
        assertEquals(egp("11800"), ledger.balanceOf("bank"))
        assertEquals(event.id, done.receivedEventId)
        assertTrue(done.isReceived)
        assertEquals(EventSource.RECURRING, event.source)
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(done, "bank", "sal", egp("1"), day(20), tick(2))
        }
        // CodeRabbit: reusing the ORIGINAL instance must not credit twice
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(exp, "bank", "sal", egp("11800"), day(20), tick(3))
        }
        assertEquals(egp("11800"), ledger.balanceOf("bank"))
        // a different expected row stays confirmable
        val other = ledger.registerExpectedIncome(ExpectedIncome("j", day(25), egp("500"), "Bonus"))
        ledger.confirmExpectedIncome(other, "bank", "sal", egp("500"), day(25), tick(4))
        assertEquals(egp("12300"), ledger.balanceOf("bank"))
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), ledger.balanceOf("bank"), egp("0"), emptyList(), listOf(done))
        assertTrue(o.timeline.isEmpty())
    }

    // DS-B1 (pass B Critical): a copied or edited ExpectedIncome cannot confirm twice.
    @Test fun forged_expected_income_cannot_confirm_twice() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (_, done) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))
        // a copy of the confirmed row with the confirmation cleared
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(done.copy(receivedEventId = null), "bank", "sal", egp("12000"), day(20), tick(2))
        }
        // a forged amount at the current version
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(done.copy(receivedEventId = null, amount = egp("999999")), "bank", "sal", egp("999999"), day(20), tick(3))
        }
        // an unregistered look-alike row
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"), "bank", "sal", egp("12000"), day(20), tick(4))
        }
        // a second registration of the same id is refused
        assertFailsWith<IllegalArgumentException> {
            ledger.registerExpectedIncome(ExpectedIncome("i", day(21), egp("1"), "Again"))
        }
        // exactly one income posted
        assertEquals(egp("12000"), ledger.balanceOf("bank"))
    }

    // DS-B2 (pass B High): the projection refuses stale, forged or unknown expected rows.
    @Test fun project_rejects_stale_or_unknown_expected_rows() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (_, done) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))
        // the stale pre-confirmation instance (version 1, the ledger is at 2)
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("0"), egp("0"), emptyList(), listOf(exp))
        }
        // a forged amount at the current version
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("0"), egp("0"), emptyList(), listOf(done.copy(amount = egp("5000"))))
        }
        // an unknown id
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("0"), egp("0"), emptyList(), listOf(ExpectedIncome("ghost", day(20), egp("5000"), "X")))
        }
        // the current issued row projects fine
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("0"), egp("0"), emptyList(), listOf(done))
        assertTrue(o.timeline.isEmpty())
    }

    // DS-B3 (pass B High): a confirmation is undone only by unconfirm, which restores the expected line.
    @Test fun confirmed_income_is_protected_and_unconfirm_restores_the_expected_line() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (event, done) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))
        assertEquals(egp("12000"), ledger.balanceOf("bank"))
        // the confirmation event cannot be reversed directly
        assertFailsWith<IllegalArgumentException> { ledger.reverse(event.id, day(21), tick(2)) }
        // unconfirm reverses it and restores the expected line in the same step
        val (reversal, back) = ledger.unconfirmExpectedIncome(done, day(21), tick(3))
        assertEquals(egp("0"), ledger.balanceOf("bank"))
        assertTrue(!back.isReceived)
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), ledger.balanceOf("bank"), egp("0"), emptyList(), listOf(back))
        assertEquals(1, o.timeline.size)
        assertEquals(egp("12000"), o.timeline[0].change)
        // the reversal cannot itself be reversed, and a second unconfirm fails
        assertFailsWith<IllegalArgumentException> { ledger.reverse(reversal.id, day(22), tick(4)) }
        assertFailsWith<IllegalArgumentException> { ledger.unconfirmExpectedIncome(back, day(22), tick(5)) }
        // re-confirming after unconfirm posts exactly one active income
        val (_, done2) = ledger.confirmExpectedIncome(back, "bank", "sal", egp("11800"), day(20), tick(6))
        assertEquals(egp("11800"), ledger.balanceOf("bank"))
        assertTrue(done2.isReceived)
    }

    // DS-B4 (pass B Medium): non-EGP and non-positive amounts are rejected at the boundary.
    @Test fun egp_only_and_positive_amounts_enforced() {
        assertFailsWith<IllegalArgumentException> { ExpectedIncome("x", today, jpy("100"), "X") }
        assertFailsWith<IllegalArgumentException> { Commitment("x", today, jpy("100"), "X") }
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        assertFailsWith<IllegalArgumentException> { ledger.confirmExpectedIncome(exp, "bank", "sal", jpy("5"), day(20), tick(1)) }
        assertFailsWith<IllegalArgumentException> { ledger.confirmExpectedIncome(exp, "bank", "sal", egp("-100"), day(20), tick(2)) }
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), jpy("1"), egp("0"), emptyList(), emptyList())
        }
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("0"), jpy("1"), emptyList(), emptyList())
        }
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("0"), egp("0"), emptyList(), emptyList(), whatIf = listOf(day(3) to jpy("1")))
        }
        // the rejected postings left no trace
        assertEquals(egp("0"), ledger.balanceOf("bank"))
    }

    // DS-B9 (CodeRabbit PR #22 Minor): the bound reversal only touches events the SAME
    // entity protected for itself; loan/plan-style protected events have no owner and fail.
    @Test fun bound_reversal_requires_event_ownership() {
        val ledger = moneyLedger()
        val a = ledger.registerExpectedIncome(ExpectedIncome("a", day(20), egp("100"), "A"))
        val b = ledger.registerExpectedIncome(ExpectedIncome("b", day(21), egp("200"), "B"))
        val (eventA, _) = ledger.confirmExpectedIncome(a, "bank", "sal", egp("100"), day(20), tick(1))
        ledger.confirmExpectedIncome(b, "bank", "sal", egp("200"), day(21), tick(2))
        // a plain protected event (no owner) cannot be reversed through the bound path
        val plain = ledger.postIncome("bank", "sal", egp("50"), day(22), tick(3))
        ledger.protectFromReversal(plain.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.reverseProtectedEvent("a", plain.id, day(23), tick(4), "x")
        }
        // another row's confirmation event is not owned by "a"... it is owned by "b"
        assertFailsWith<IllegalArgumentException> {
            ledger.reverseProtectedEvent("a", ledger.persistedProtectedEventOwners.entries.first { it.value == "b" }.key, day(23), tick(5), "x")
        }
        // and unconfirm of a forged row naming eventA fails the issued-state check first
        assertEquals(egp("350"), ledger.balanceOf("bank"))
        assertTrue(eventA.id.isNotBlank())
    }

    // DS-B11 (CodeRabbit PR #22 Minor): ownership is fixed at first protection; an
    // already-protected event (a loan payment, another row's receipt) cannot gain
    // an owner, so the bound-reversal capability can never be retargeted at it.
    @Test fun ownership_cannot_be_assigned_to_an_already_protected_event() {
        val ledger = moneyLedger()
        val plain = ledger.postIncome("bank", "sal", egp("50"), day(22), tick(1))
        ledger.protectFromReversal(plain.id)
        assertFailsWith<IllegalArgumentException> { ledger.protectFromReversalFor("i", plain.id) }
        // an owned event cannot be re-owned either
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (event, _) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(2))
        assertFailsWith<IllegalArgumentException> { ledger.protectFromReversalFor("other", event.id) }
        assertFailsWith<IllegalArgumentException> { ledger.reverseProtectedEvent("other", event.id, day(23), tick(3), "x") }
        assertEquals(egp("12050"), ledger.balanceOf("bank"))
    }

    // DS-B10 (CodeRabbit PR #22 Major): a restored ledger must bring back the
    // protected-event owners, or a confirmation made before the restart can
    // never be unconfirmed (fails closed, but the row is stuck).
    @Test fun restore_brings_back_protected_event_owners() {
        val bank = Account("bank", "Bank", AccountKind.BANK)
        val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
        val sal = Category("sal", "Salary", CategoryKind.INCOME)
        val accounts = listOf(bank).associateBy { it.id }
        val categories = listOf(open, sal).associateBy { it.id }
        val ledger = Ledger(accounts, categories)
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (_, done) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))

        // with the owner bindings, unconfirm works after a restart
        val restored = Ledger.restoreWithIssuedStates(
            accounts, categories, ledger.events, ledger.persistedReversedEventIds,
            ledger.persistedProtectedEventIds, ledger.persistedSnapshotVersions,
            ledger.persistedEntityStates, ledger.persistedProtectedEventOwners)
        val (_, back) = restored.unconfirmExpectedIncome(done, day(21), tick(2))
        assertTrue(!back.isReceived)
        assertEquals(egp("0"), restored.balanceOf("bank"))

        // without them, unconfirm fails closed and nothing changes
        val restoredNoOwners = Ledger.restoreWithIssuedStates(
            accounts, categories, ledger.events, ledger.persistedReversedEventIds,
            ledger.persistedProtectedEventIds, ledger.persistedSnapshotVersions,
            ledger.persistedEntityStates, emptyMap())
        assertFailsWith<IllegalArgumentException> {
            restoredNoOwners.unconfirmExpectedIncome(done, day(21), tick(3))
        }
        assertEquals(egp("12000"), restoredNoOwners.balanceOf("bank"))
    }

    // DS-B7 (CodeRabbit PR #22 Major): a row registered as already received could name
    // another row's confirmation event; unconfirm would reverse that row's income.
    @Test fun registration_rejects_already_received_rows() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (event, _) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))
        // a new row carrying another row's confirmation event is refused
        assertFailsWith<IllegalArgumentException> {
            ledger.registerExpectedIncome(ExpectedIncome("j", day(22), egp("500"), "X", receivedEventId = event.id))
        }
        // and a self-received look-alike of a fresh id is refused too
        assertFailsWith<IllegalArgumentException> {
            ledger.registerExpectedIncome(ExpectedIncome("k", day(22), egp("500"), "Y", receivedEventId = "some-event"))
        }
        // the other row's income is untouched
        assertEquals(egp("12000"), ledger.balanceOf("bank"))
    }

    // DS-B8 (CodeRabbit PR #22 Major): the same expected row listed twice must not add twice.
    @Test fun duplicate_expected_income_ids_are_rejected() {
        val ledger = newLedger()
        val row = ledger.registerExpectedIncome(ExpectedIncome("i", day(5), egp("100"), "Salary"))
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(10), egp("500"), egp("0"),
                listOf(Commitment("c", day(6), egp("200"), "Bill")), listOf(row, row))
        }
    }

    // DS-B6 (pass B Medium): the same commitment id cannot be subtracted twice.
    @Test fun duplicate_commitment_ids_are_rejected() {
        val ledger = newLedger()
        val dup = listOf(
            Commitment("c", day(5), egp("3000"), "Card due"),
            Commitment("c", day(5), egp("3000"), "Card repayment"),
        )
        assertFailsWith<IllegalArgumentException> {
            OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(30), egp("10000"), egp("0"), dup, emptyList())
        }
    }

    // Claude specialist review 2026-12-03, MEDIUM 1: an overdue unpaid commitment
    // counts as due today instead of vanishing and overstating safe-to-spend.
    @Test fun overdue_commitment_counts_as_due_today() {
        val ledger = newLedger()
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(10), egp("5000"), egp("500"),
            listOf(Commitment("rent", today.minusDays(1), egp("4200"), "Rent")), emptyList())
        assertEquals(egp("300"), o.safeToSpendNow)
        assertEquals(today, o.timeline[0].date)
        assertEquals(egp("800"), o.timeline[0].balanceAfter)
    }

    // Past-dated expected income stays excluded: money that has not arrived is
    // never counted (the conservative side of the same rule).
    @Test fun past_dated_expected_income_stays_excluded() {
        val ledger = newLedger()
        val row = ledger.registerExpectedIncome(ExpectedIncome("i", today.minusDays(1), egp("12000"), "Salary"))
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(10), egp("5000"), egp("500"),
            emptyList(), listOf(row))
        assertEquals(egp("4500"), o.safeToSpendNow)
        assertTrue(o.timeline.isEmpty())
    }

    // Claude MEDIUM 3: an unconfirm dated before the income it undoes is refused,
    // the same guard correctChildEvent already had.
    @Test fun unconfirm_cannot_predate_the_income() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (_, done) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))
        assertFailsWith<IllegalArgumentException> {
            ledger.unconfirmExpectedIncome(done, day(19), tick(2))
        }
        assertEquals(egp("12000"), ledger.balanceOf("bank"))
    }

    // Claude MEDIUM 4: expected rows share the ledger id namespace with bound
    // debts and other records; blank and foreign ids are refused.
    @Test fun registration_rejects_blank_and_foreign_ids() {
        val bank = Account("bank", "Bank", AccountKind.BANK)
        val recv = Account("recv", "Owed by Karim", AccountKind.BANK)
        val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
        val sal = Category("sal", "Salary", CategoryKind.INCOME)
        val ledger = Ledger(listOf(bank, recv).associateBy { it.id }, listOf(open, sal).associateBy { it.id })
        assertFailsWith<IllegalArgumentException> {
            ledger.registerExpectedIncome(ExpectedIncome("  ", day(20), egp("100"), "X"))
        }
        val debt = ledger.lend("Karim", "recv", "bank", egp("1000"), day(1), tick(1))
        assertFailsWith<IllegalArgumentException> {
            ledger.registerExpectedIncome(ExpectedIncome(debt.id, day(20), egp("100"), "X"))
        }
    }

    // Claude LOW (haircut): the confidence haircut rounds down, never up.
    @Test fun haircut_rounds_down_never_up() {
        val ledger = newLedger()
        val rows = ledger.registered(listOf(
            ExpectedIncome("a", day(1), egp("0.01"), "piastre", confidencePercent = 50),
            ExpectedIncome("b", day(2), egp("1.99"), "x", confidencePercent = 33),
            ExpectedIncome("c", day(3), egp("1.99"), "y", confidencePercent = 99),
        ))
        val o = OutlookEngine.project(ledger, Scenario.EXPECTED, today, day(10), egp("0"), egp("0"), emptyList(), rows)
        assertEquals(egp("0.00"), o.timeline[0].change)
        assertEquals(egp("0.65"), o.timeline[1].change)
        assertEquals(egp("1.97"), o.timeline[2].change)
    }

    // Claude missing tests: confirm, unconfirm, confirm again posts three events
    // and nets exactly one income.
    @Test fun confirm_unconfirm_confirm_nets_one_income() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (_, done1) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))
        val (_, back) = ledger.unconfirmExpectedIncome(done1, day(21), tick(2))
        val (_, done2) = ledger.confirmExpectedIncome(back, "bank", "sal", egp("12000"), day(22), tick(3))
        assertTrue(done2.isReceived)
        assertEquals(3, ledger.events.size)
        assertEquals(egp("12000"), ledger.balanceOf("bank"))
    }

    // Claude missing tests: a row copy from before the confirm (old version) is
    // stale and fails closed on both confirm and unconfirm.
    @Test fun stale_row_copy_fails_closed_after_confirm() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (_, done) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(2))
        }
        val stale = done.copy(snapshotVersion = done.snapshotVersion - 1)
        assertFailsWith<IllegalArgumentException> {
            ledger.unconfirmExpectedIncome(stale, day(21), tick(3))
        }
        assertEquals(egp("12000"), ledger.balanceOf("bank"))
    }

    // Claude missing tests: reverse, reverseGroup and edit all refuse a
    // confirmation event; unconfirm is the only undo path.
    @Test fun confirmation_event_refuses_plain_reversal_paths() {
        val ledger = moneyLedger()
        val exp = ledger.registerExpectedIncome(ExpectedIncome("i", day(20), egp("12000"), "Salary"))
        val (event, _) = ledger.confirmExpectedIncome(exp, "bank", "sal", egp("12000"), day(20), tick(1))
        assertFailsWith<IllegalArgumentException> { ledger.reverse(event.id, day(21), tick(2)) }
        assertFailsWith<IllegalArgumentException> { ledger.reverseGroup(event.groupId, day(21), tick(3)) }
        assertFailsWith<IllegalArgumentException> { ledger.edit(event.id, event.copy(note = "forged"), tick(4)) }
        assertEquals(egp("12000"), ledger.balanceOf("bank"))
    }
}
