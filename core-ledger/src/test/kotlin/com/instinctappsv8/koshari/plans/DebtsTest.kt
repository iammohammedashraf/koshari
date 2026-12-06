package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DebtsTest {
    private val cash = Account("cash", "Cash", AccountKind.CASH)
    private val recv = Account("recv-ahmed", "Owed by Ahmed", AccountKind.WALLET)
    private val payable = Account("pay-sara", "Owed to Sara", AccountKind.PAYLATER)
    private val opening = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
    private val writtenOff = Category("wo", "Written off", CategoryKind.EXPENSE)
    private val income = Category("inc", "Salary", CategoryKind.INCOME)
    private val ledger = Ledger(
        accounts = listOf(cash, recv, payable).associateBy { it.id },
        categories = listOf(opening, writtenOff, income).associateBy { it.id },
    )
    private val t0: Instant = Instant.parse("2026-03-01T10:00:00Z")
    private fun tick(m: Long) = t0.plusSeconds(m * 60)
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun d(day: Int) = LocalDate.of(2026, 3, day)

    private fun start() = ledger.postOpeningBalance(cash.id, egp("10000.00"), opening.id, d(1), t0)

    @Test
    fun `P-08 worked example lend 3000 collect 1000 forgive 2000`() {
        start()
        val nw0 = ledger.netWorth()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("3000.00"), d(2), tick(1))
        assertEquals(egp("7000.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("3000.00"), ledger.balanceOf(recv.id))
        assertEquals(nw0, ledger.netWorth())
        assertEquals(egp("0.00"), ledger.totalSpending())

        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(5), tick(2))
        assertEquals(egp("8000.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("2000.00"), ledger.balanceOf(recv.id))
        assertEquals(nw0, ledger.netWorth())

        debt = ledger.writeOffDebt(debt, egp("2000.00"), writtenOff.id, d(9), tick(3))
        assertEquals(egp("0.00"), ledger.balanceOf(recv.id))
        assertEquals(egp("2000.00"), ledger.spendingByCategory()[writtenOff.id])
        assertEquals(nw0 - egp("2000.00"), ledger.netWorth())
        assertTrue(debt.closed)
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `borrowing and repaying never change net worth`() {
        start()
        val nw0 = ledger.netWorth()
        var debt = ledger.borrow("Sara", payable.id, cash.id, egp("500.00"), d(2), tick(1))
        assertEquals(egp("10500.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("-500.00"), ledger.balanceOf(payable.id))
        assertEquals(nw0, ledger.netWorth())
        debt = ledger.settleDebt(debt, egp("200.00"), cash.id, d(4), tick(2))
        assertEquals(egp("300.00"), debt.outstanding)
        assertEquals(egp("-300.00"), ledger.balanceOf(payable.id))
        assertEquals(nw0, ledger.netWorth())
        assertFailsWith<IllegalArgumentException> {
            ledger.writeOffDebt(debt, egp("100.00"), writtenOff.id, d(5), tick(3))
        }
    }

    @Test
    fun `backdated payments are ordered by date and outstanding is as of a date`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("3000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("500.00"), cash.id, d(10), tick(2))
        debt = ledger.settleDebt(debt, egp("700.00"), cash.id, d(4), tick(3))
        assertEquals(listOf(d(4), d(10)), debt.ordered.map { it.date })
        assertEquals(egp("2300.00"), debt.outstandingOn(d(4)))
        assertEquals(egp("1800.00"), debt.outstanding)
        assertEquals(egp("0.00"), debt.outstandingOn(d(1)))
    }

    @Test
    fun `overpayment and over-write-off are rejected with nothing posted`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        val before = ledger.balanceOf(cash.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt, egp("1000.01"), cash.id, d(3), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.writeOffDebt(debt, egp("1000.01"), writtenOff.id, d(3), tick(2))
        }
        assertEquals(before, ledger.balanceOf(cash.id))
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(3), tick(3))
        assertTrue(debt.closed)
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt, egp("1.00"), cash.id, d(4), tick(4))
        }
    }

    @Test
    fun `payment before the debt date, bad amounts and wrong category are rejected`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(5), tick(1))
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt, egp("100.00"), cash.id, d(4), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt, egp("0.00"), cash.id, d(6), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.writeOffDebt(debt, egp("100.00"), income.id, d(6), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.lend(" ", recv.id, cash.id, egp("10.00"), d(6), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.lend("Ahmed", recv.id, cash.id, egp("-10.00"), d(6), tick(2))
        }
    }

    @Test
    fun `a stale debt snapshot cannot double-collect`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(3))
        }
        assertEquals(egp("400.00"), ledger.balanceOf(cash.id) - egp("9000.00"))
        assertFalse(debt.closed)
    }

    @Test
    fun `DeepSeek 2 a forged debt state cannot over-collect`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("500.00"), cash.id, d(3), tick(2))
        val forged = debt.copy(settlements = emptyList())
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(forged, egp("1000.00"), cash.id, d(4), tick(3))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.writeOffDebt(forged, egp("1000.00"), writtenOff.id, d(4), tick(3))
        }
        assertEquals(egp("500.00"), ledger.balanceOf(recv.id))
        assertEquals(egp("9500.00"), ledger.balanceOf(cash.id))
    }

    @Test
    fun `DeepSeek 4 a tracking account is dedicated and of the right kind`() {
        start()
        ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        assertFailsWith<IllegalArgumentException> {
            ledger.lend("Omar", recv.id, cash.id, egp("10.00"), d(3), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.lend("Omar", payable.id, cash.id, egp("10.00"), d(3), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.borrow("Sara", cash.id, cash.id, egp("10.00"), d(3), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.borrow("Sara", recv.id, cash.id, egp("10.00"), d(3), tick(2))
        }
    }

    @Test
    fun `DeepSeek 5 settlements are stored in date order and carry their ledger event`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("3000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("500.00"), cash.id, d(10), tick(2))
        debt = ledger.settleDebt(debt, egp("700.00"), cash.id, d(4), tick(3))
        assertEquals(listOf(d(4), d(10)), debt.settlements.map { it.date })
        val ids = ledger.events.map { it.id }.toSet()
        assertTrue(debt.settlements.all { it.eventId in ids })
    }

    @Test
    fun `Gemini LOW debt and settlement constructors validate`() {
        val s = Settlement("s", d(3), tick(1), SettlementKind.PAYMENT, egp("1.00"), "e")
        assertFailsWith<IllegalArgumentException> { Debt("a", DebtDirection.LENT, " ", "t", egp("10.00"), d(2)) }
        assertFailsWith<IllegalArgumentException> { Debt("a", DebtDirection.LENT, "A", "t", egp("0.00"), d(2)) }
        assertFailsWith<IllegalArgumentException> { Debt("a", DebtDirection.LENT, "A", "t", egp("10.00"), d(5), listOf(s)) }
        assertFailsWith<IllegalArgumentException> { Debt("a", DebtDirection.LENT, "A", "t", egp("0.50"), d(2), listOf(s)) }
        assertFailsWith<IllegalArgumentException> { Settlement("s", d(3), tick(1), SettlementKind.PAYMENT, egp("0.00"), "e") }
        assertFailsWith<IllegalArgumentException> { Settlement("s", d(3), tick(1), SettlementKind.PAYMENT, egp("1.00"), " ") }
    }

    @Test
    fun `DeepSeek 4 other money in the tracking account fails the debt closed`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        ledger.allowBoundPosting { ledger.postTransfer(cash.id, recv.id, egp("50.00"), d(3), tick(2)) }
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt, egp("100.00"), cash.id, d(4), tick(3))
        }
    }

    @Test
    fun `DeepSeek16 F1 a forged debt on another account cannot drain it`() {
        start()
        val forged = Debt("fake", DebtDirection.LENT, "X", cash.id, egp("10000.00"), d(1))
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(forged, egp("10000.00"), recv.id, d(2), tick(1)) }
        assertFailsWith<IllegalArgumentException> { ledger.writeOffDebt(forged, egp("10000.00"), writtenOff.id, d(2), tick(1)) }
        assertEquals(egp("10000.00"), ledger.balanceOf(cash.id))
        // a real id pointed at a different account is also rejected
        val real = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(2))
        val redirected = real.copy(trackingAccountId = cash.id)
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(redirected, egp("1.00"), recv.id, d(3), tick(3)) }
    }

    @Test
    fun `DeepSeek16 F2 forged principal and settlements with the right outstanding fail`() {
        start()
        val real = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        val paid = ledger.settleDebt(real, egp("500.00"), cash.id, d(3), tick(2))
        val s = Settlement("s9", d(3), tick(1), SettlementKind.PAYMENT, egp("1000.00"), "x")
        val forged = paid.copy(principal = egp("1500.00"), settlements = listOf(s))
        assertEquals(paid.outstanding, forged.outstanding)
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(forged, egp("500.00"), cash.id, d(4), tick(3)) }
    }

    @Test
    fun `DeepSeek16 F6 a settled debt's account cannot be reused`() {
        start()
        val real = ledger.lend("Ahmed", recv.id, cash.id, egp("100.00"), d(2), tick(1))
        ledger.settleDebt(real, egp("100.00"), cash.id, d(3), tick(2))
        assertFailsWith<IllegalArgumentException> { ledger.lend("Omar", recv.id, cash.id, egp("50.00"), d(4), tick(3)) }
    }

    @Test
    fun `DeepSeek16 F8 blank ids are rejected`() {
        assertFailsWith<IllegalArgumentException> { Debt(" ", DebtDirection.LENT, "A", "t", egp("10.00"), d(2)) }
        assertFailsWith<IllegalArgumentException> { Settlement(" ", d(3), tick(1), SettlementKind.PAYMENT, egp("1.00"), "e") }
    }

    // ---- A-01 debt corrections ----
    private fun confirm(debt: Debt, settlementId: String, date: LocalDate, reason: String) =
        ledger.previewCorrection(debt, settlementId, date, reason)

    @Test
    fun `A1 correcting a partial collection restores receivable and cash and keeps history`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        val sid = debt.settlements.single().id
        val before = ledger.events.size
        debt = ledger.correctSettlement(debt, confirm(debt, sid, d(4), "wrong amount"), tick(3))
        assertEquals(egp("1000.00"), ledger.balanceOf(recv.id))
        assertEquals(egp("9000.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("1000.00"), debt.outstanding)
        assertEquals(1, debt.settlements.size)
        assertTrue(debt.isCorrected(sid))
        assertEquals(1, debt.corrections.size)
        assertTrue(ledger.events.size > before)
        assertEquals(egp("10000.00"), ledger.netWorth())
    }

    @Test
    fun `A2 correcting a full settlement reopens the debt and it can be settled again`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(3), tick(2))
        assertTrue(debt.closed)
        debt = ledger.correctSettlement(debt, confirm(debt, debt.settlements.single().id, d(4), "not paid"), tick(3))
        assertFalse(debt.closed)
        assertEquals(egp("1000.00"), debt.outstanding)
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(5), tick(4))
        assertTrue(debt.closed)
        assertEquals(egp("10000.00"), ledger.balanceOf(cash.id))
    }

    @Test
    fun `A3 correcting a write-off cancels the expense and restores the receivable`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("3000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(3), tick(2))
        val nwBefore = ledger.netWorth()
        debt = ledger.writeOffDebt(debt, egp("2000.00"), writtenOff.id, d(4), tick(3))
        assertEquals(nwBefore - egp("2000.00"), ledger.netWorth())
        val wo = debt.settlements.first { it.kind == SettlementKind.WRITE_OFF }
        debt = ledger.correctSettlement(debt, confirm(debt, wo.id, d(5), "he did not owe it"), tick(4))
        assertEquals(nwBefore, ledger.netWorth())
        assertEquals(egp("2000.00"), ledger.balanceOf(recv.id))
        assertEquals(egp("2000.00"), debt.outstanding)
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `A4 correcting an earlier payment keeps later payments and stays consistent`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("300.00"), cash.id, d(3), tick(2))
        debt = ledger.settleDebt(debt, egp("200.00"), cash.id, d(5), tick(3))
        val first = debt.settlements.first { it.amount == egp("300.00") }
        val preview = confirm(debt, first.id, d(6), "duplicate entry")
        assertEquals(1, preview.laterSettlementsKept)
        debt = ledger.correctSettlement(debt, preview, tick(4))
        assertEquals(egp("800.00"), debt.outstanding)
        assertEquals(egp("800.00"), ledger.balanceOf(recv.id))
        // Reports as of a date before the correction keep showing what was known then.
        assertEquals(egp("700.00"), debt.outstandingOn(d(4)))
        assertEquals(egp("500.00"), debt.outstandingOn(d(5)))
        assertEquals(egp("800.00"), debt.outstandingOn(d(6)))
        debt = ledger.settleDebt(debt, egp("800.00"), cash.id, d(7), tick(5))
        assertTrue(debt.closed)
    }

    @Test
    fun `A5 double, stale, forged and mismatched corrections are rejected with nothing posted`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        val sid = debt.settlements.single().id
        val preview = confirm(debt, sid, d(4), "ok")
        val events = ledger.events.size
        assertFailsWith<IllegalArgumentException> { ledger.correctSettlement(debt, preview.copy(amount = egp("1.00")), tick(3)) }
        assertFailsWith<IllegalArgumentException> { confirm(debt, sid, d(4), " ") }
        assertFailsWith<IllegalArgumentException> { confirm(debt, sid, d(2), "before settlement") }
        assertFailsWith<IllegalArgumentException> { confirm(debt.copy(trackingAccountId = cash.id), sid, d(4), "forged") }
        assertEquals(events, ledger.events.size)
        val corrected = ledger.correctSettlement(debt, preview, tick(3))
        assertFailsWith<IllegalArgumentException> { ledger.correctSettlement(debt, preview, tick(4)) }
        assertFailsWith<IllegalArgumentException> { confirm(corrected, sid, d(5), "again") }
    }

    @Test
    fun `DeepSeek17 B1 a protected event outside the registry cannot be reversed by a correction`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        val principalEvent = ledger.events.first { it.note == "Lent to Ahmed" }
        assertFailsWith<IllegalArgumentException> { ledger.reverse(principalEvent.id, d(4), tick(3)) }
        assertFailsWith<IllegalArgumentException> { ledger.correctChildEvent(debt.id, "not-a-settlement", d(4), tick(3), "x", "t") }
        assertEquals(egp("600.00"), ledger.balanceOf(recv.id))
    }

    @Test
    fun `DeepSeek17 B2 a forged settlement event id cannot redirect a correction`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        val principalEvent = ledger.events.first { it.note == "Lent to Ahmed" }
        val forged = debt.copy(settlements = listOf(debt.settlements.single().copy(eventId = principalEvent.id)))
        assertEquals(debt.outstanding, forged.outstanding)
        assertFailsWith<IllegalArgumentException> { confirm(forged, forged.settlements.single().id, d(4), "forged") }
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(forged, egp("100.00"), cash.id, d(4), tick(3)) }
        assertEquals(egp("600.00"), ledger.balanceOf(recv.id))
    }

    private fun asOfBalance(accountId: String, asOf: LocalDate): Money =
        ledger.events.flatMap { e -> e.legs.filter { it.accountId == accountId && e.effectiveDate <= asOf } }
            .fold(Money.zero(Currency.EGP)) { a, l -> a + l.amount }

    @Test
    fun `DeepSeek17 H3 dated ledger balances agree with outstandingOn after a correction`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("300.00"), cash.id, d(3), tick(2))
        debt = ledger.settleDebt(debt, egp("200.00"), cash.id, d(5), tick(3))
        val first = debt.settlements.first { it.amount == egp("300.00") }
        debt = ledger.correctSettlement(debt, confirm(debt, first.id, d(6), "dup"), tick(4))
        for (day in 1..8) {
            assertEquals(debt.outstandingOn(d(day)), asOfBalance(recv.id, d(day)), "day $day")
        }
    }

    @Test
    fun `DeepSeek17 M4 preview counts later settlements in order`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("100.00"), cash.id, d(3), tick(2))
        debt = ledger.settleDebt(debt, egp("100.00"), cash.id, d(3), tick(2))
        debt = ledger.settleDebt(debt, egp("100.00"), cash.id, d(3), tick(2))
        val counts = debt.ordered.map { confirm(debt, it.id, d(4), "r").laterSettlementsKept }
        assertEquals(listOf(2, 1, 0), counts)
    }

    @Test
    fun `A7 correcting a borrowed repayment restores the liability`() {
        start()
        var debt = ledger.borrow("Sara", payable.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("600.00"), cash.id, d(3), tick(2))
        assertEquals(egp("-400.00"), ledger.balanceOf(payable.id))
        debt = ledger.correctSettlement(debt, confirm(debt, debt.settlements.single().id, d(4), "wrong"), tick(3))
        assertEquals(egp("-1000.00"), ledger.balanceOf(payable.id))
        assertEquals(egp("1000.00"), debt.outstanding)
        assertEquals(egp("11000.00"), ledger.balanceOf(cash.id))
    }

    @Test
    fun `A8 Gemini LOW notes blank tracking account and counterparty in fingerprint`() {
        assertFailsWith<IllegalArgumentException> { Debt("a", DebtDirection.LENT, "A", " ", egp("10.00"), d(2)) }
        val a = Debt("a", DebtDirection.LENT, "A", "t", egp("10.00"), d(2))
        assertTrue(a.fingerprint != a.copy(counterparty = "B").fingerprint)
        assertFailsWith<IllegalArgumentException> { ledger.bindEntityAccount(" ", recv.id, "f") }
    }

    @Test
    fun `DeepSeek17r2 registry and confirmation cannot be bypassed`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        val principal = ledger.events.first { it.note == "Lent to Ahmed" }
        // B1: the principal predates the binding; arbitrary registration is refused
        assertFailsWith<IllegalArgumentException> { ledger.registerChildEvent(debt.id, "evil", principal.id, "PAYMENT|1|d") }
        debt = ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        val sid = debt.settlements.single().id
        // H2: a changed date/reason is not what the user was shown
        val shown = confirm(debt, sid, d(4), "wrong amount")
        assertFailsWith<IllegalArgumentException> { ledger.correctSettlement(debt, shown.copy(date = d(5)), tick(3)) }
        assertFailsWith<IllegalArgumentException> { ledger.correctSettlement(debt, shown.copy(reason = "other"), tick(3)) }
        // H4: a direct ledger call without the shown token is refused
        assertFailsWith<IllegalArgumentException> { ledger.correctChildEvent(debt.id, sid, d(4), tick(3), "x", "guess") }
        // H3: swapped amount in a forged settlement does not match the ledger's record
        val forged = debt.copy(settlements = listOf(debt.settlements.single().copy(amount = egp("300.00"))), principal = egp("1000.00"))
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(forged, egp("1.00"), cash.id, d(5), tick(3)) }
        assertEquals(egp("600.00"), ledger.balanceOf(recv.id))
        // the genuine confirmation still works
        ledger.correctSettlement(debt, shown, tick(3))
        assertEquals(egp("1000.00"), ledger.balanceOf(recv.id))
    }

    @Test
    fun `DeepSeek17r2 H6 a backdated re-settle cannot make a dated outstanding negative`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(3), tick(2))
        debt = ledger.correctSettlement(debt, confirm(debt, debt.settlements.single().id, d(6), "dup"), tick(3))
        // outstanding is 1000 now, but on d5 the corrected payment still counts: a d4 payment of 1000 would go negative
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(debt, egp("1000.00"), cash.id, d(4), tick(4)) }
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(7), tick(5))
        assertTrue(debt.closed)
        for (day in 1..9) assertTrue(debt.outstandingOn(d(day)).minor >= 0)
    }

    @Test
    fun `CodeRabbit17 a forged correction date or reversal reference is rejected`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(3), tick(2))
        val sid = debt.settlements.single().id
        debt = ledger.correctSettlement(debt, confirm(debt, sid, d(6), "dup"), tick(3))
        val c = debt.corrections.single()
        val forgedDate = debt.copy(corrections = listOf(c.copy(date = d(3))))
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(forgedDate, egp("1000.00"), cash.id, d(4), tick(4)) }
        val forgedRef = debt.copy(corrections = listOf(c.copy(reversalEventId = debt.settlements.single().eventId)))
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(forgedRef, egp("1.00"), cash.id, d(7), tick(4)) }
        // the genuine debt still works
        assertTrue(ledger.settleDebt(debt, egp("1000.00"), cash.id, d(7), tick(5)).closed)
    }

    @Test
    fun `CodeRabbit17 ledger refuses a correction dated before the settlement`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(5), tick(2))
        val sid = debt.settlements.single().id
        val preview = ledger.previewCorrection(debt, sid, d(6), "dup")
        ledger.issueConfirmation(debt.id, sid, "tok")
        assertFailsWith<IllegalArgumentException> { ledger.correctChildEvent(debt.id, sid, d(3), tick(3), "x", "tok") }
        assertFalse(ledger.isChildCorrected(debt.id, sid))
        assertTrue(preview.date == d(6))
    }

    @Test
    fun `DeepSeek17r3 a manually registered settlement cannot make dated outstanding negative`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(3), tick(2))
        debt = ledger.correctSettlement(debt, confirm(debt, debt.settlements.single().id, d(10), "dup"), tick(3))
        val posted = ledger.allowBoundPosting { ledger.postTransfer(debt.trackingAccountId, cash.id, egp("500.00"), d(5), tick(4), note = "manual") }
        ledger.protectFromReversal(posted.single().id)
        val s = Settlement("evil", d(5), tick(4), SettlementKind.PAYMENT, egp("500.00"), posted.single().id)
        ledger.registerChildEvent(debt.id, s.id, s.eventId, s.meta)
        val forged = debt.copy(settlements = debt.settlements + s)
        assertFailsWith<IllegalArgumentException> { ledger.previewCorrection(forged, "evil", d(11), "x") }
    }

    @Test
    fun `DeepSeek17r3 forged correction reason or time is rejected`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        debt = ledger.correctSettlement(debt, confirm(debt, debt.settlements.single().id, d(6), "dup"), tick(3))
        val c = debt.corrections.single()
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt.copy(corrections = listOf(c.copy(reason = "forged"))), egp("1.00"), cash.id, d(7), tick(4))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt.copy(corrections = listOf(c.copy(createdAt = tick(99)))), egp("1.00"), cash.id, d(7), tick(4))
        }
    }

    @Test
    fun `DeepSeek17r4 registering an event with a claimed amount or date that the event does not show is refused`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        val posted = ledger.allowBoundPosting { ledger.postTransfer(debt.trackingAccountId, cash.id, egp("100.00"), d(4), tick(2), note = "manual") }
        ledger.protectFromReversal(posted.single().id)
        val eid = posted.single().id
        assertFailsWith<IllegalArgumentException> { ledger.registerChildEvent(debt.id, "a", eid, "PAYMENT|20000|${d(4)}") }
        assertFailsWith<IllegalArgumentException> { ledger.registerChildEvent(debt.id, "b", eid, "PAYMENT|10000|${d(5)}") }
        assertFailsWith<IllegalArgumentException> { ledger.registerChildEvent(debt.id, "c", eid, "garbage") }
        ledger.registerChildEvent(debt.id, "d", eid, "PAYMENT|10000|${d(4)}")
    }

    @Test
    fun `DeepSeek17r5 raw postings on a debt tracking account are refused`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        assertFailsWith<IllegalArgumentException> { ledger.postTransfer(debt.trackingAccountId, cash.id, egp("1000.00"), d(3), tick(2)) }
        assertFailsWith<IllegalArgumentException> { ledger.postTransfer(cash.id, debt.trackingAccountId, egp("5.00"), d(3), tick(2)) }
        assertTrue(ledger.balanceOf(debt.trackingAccountId) == egp("1000.00"))
    }

    @Test
    fun `DeepSeek17r5 a debt payment cannot use the tracking account as the cash account`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        val before = ledger.events.size
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(debt, egp("10.00"), debt.trackingAccountId, d(3), tick(2)) }
        assertTrue(ledger.events.size == before)
    }

    @Test
    fun `DeepSeek17r6 a fake debt cannot be bound over an account that already holds history`() {
        start()
        // bindEntityAccount is internal to the ledger module; the only public way to create a debt is lend/borrow,
        // which demand a fresh zero-balance tracking account.
        val used = ledger.accounts.values.first { it.id == cash.id }
        assertFailsWith<IllegalArgumentException> { ledger.lend("Ahmed", cash.id, recv.id, egp("10.00"), d(2), tick(1)) }
        assertTrue(used.id == cash.id)
    }

    @Test
    fun `CodeRabbit17 a rejected edit onto a debt account leaves the original active`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        val ordinary = ledger.postExpense(cash.id, writtenOff.id, egp("5.00"), d(3), tick(2))
        val before = ledger.events.size
        val cashBefore = ledger.balanceOf(cash.id)
        val bad = ordinary.copy(id = "replacement-x", legs = ordinary.legs.map { it.copy(id = it.id + "x", accountId = if (it.accountId == cash.id) debt.trackingAccountId else it.accountId) })
        assertFailsWith<IllegalArgumentException> { ledger.edit(ordinary.id, bad, tick(3)) }
        assertTrue(ledger.events.size == before)
        assertTrue(ledger.balanceOf(cash.id) == cashBefore)
    }

    @Test
    fun `CodeRabbit17 a settlement with a changed creation time is rejected`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("100.00"), cash.id, d(3), tick(2))
        val forged = debt.copy(settlements = listOf(debt.settlements.single().copy(createdAt = tick(50))))
        assertFailsWith<IllegalArgumentException> { ledger.settleDebt(forged, egp("1.00"), cash.id, d(4), tick(3)) }
    }
    @Test
    fun `a debt carries its person and due date, and the money rules are unchanged`() {
        start()
        val nw0 = ledger.netWorth()
        val debt = ledger.lend(
            "Ahmed", recv.id, cash.id, egp("3000.00"), d(2), tick(1),
            personId = "person-ahmed", dueDate = d(20),
        )
        assertEquals("person-ahmed", debt.personId)
        assertEquals(d(20), debt.dueDate)
        assertEquals(egp("7000.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("3000.00"), ledger.balanceOf(recv.id))
        assertEquals(nw0, ledger.netWorth())
    }

    @Test
    fun `status is derived from the balance, never stored`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1), dueDate = d(10))
        assertEquals(DebtStatus.OPEN, debt.status)
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(5), tick(2))
        assertEquals(DebtStatus.CLOSED, debt.status)
        assertTrue(debt.closed)
    }

    @Test
    fun `overdue needs money owed and a due date that has passed`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1), dueDate = d(10))
        assertTrue(debt.isOverdue(d(11)))
        assertFalse(debt.isOverdue(d(10)), "a debt due today is due, not overdue")
        assertTrue(debt.isDueToday(d(10)))
        assertFalse(debt.isOverdue(d(9)))
    }

    @Test
    fun `a closed debt is never overdue however old its due date is`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1), dueDate = d(5))
        debt = ledger.settleDebt(debt, egp("1000.00"), cash.id, d(6), tick(2))
        assertTrue(debt.closed)
        assertFalse(debt.isOverdue(d(31)))
        assertFalse(debt.isDueToday(d(5)))
    }

    @Test
    fun `a debt with no due date is never overdue`() {
        start()
        val debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        assertEquals(null, debt.dueDate)
        assertFalse(debt.isOverdue(d(31)))
    }

    @Test
    fun `a due date before the debt is refused`() {
        start()
        assertFailsWith<IllegalArgumentException> {
            ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1), dueDate = d(1))
        }
    }

    @Test
    fun `a person is a name and an optional folder`() {
        val person = Person("p1", "Ahmed", folder = "Family")
        assertEquals("Family", person.folder)
        assertEquals(null, Person("p2", "Sara").folder)
        assertFailsWith<IllegalArgumentException> { Person("p3", "   ") }
        assertFailsWith<IllegalArgumentException> { Person("p4", "Ahmed", folder = "  ") }
    }

}
