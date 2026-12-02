package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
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
        ledger.postTransfer(cash.id, recv.id, egp("50.00"), d(3), tick(2))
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
    private fun confirm(debt: Debt, settlementId: String) = ledger.previewCorrection(debt, settlementId)

    @Test
    fun `A1 correcting a partial collection restores receivable and cash and keeps history`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        val sid = debt.settlements.single().id
        val before = ledger.events.size
        debt = ledger.correctSettlement(debt, confirm(debt, sid), d(4), tick(3), "wrong amount")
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
        debt = ledger.correctSettlement(debt, confirm(debt, debt.settlements.single().id), d(4), tick(3), "not paid")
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
        debt = ledger.correctSettlement(debt, confirm(debt, wo.id), d(5), tick(4), "he did not owe it")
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
        val preview = confirm(debt, first.id)
        assertEquals(1, preview.laterSettlementsKept)
        debt = ledger.correctSettlement(debt, preview, d(6), tick(4), "duplicate entry")
        assertEquals(egp("800.00"), debt.outstanding)
        assertEquals(egp("800.00"), ledger.balanceOf(recv.id))
        assertEquals(egp("1000.00"), debt.outstandingOn(d(4)))
        assertEquals(egp("800.00"), debt.outstandingOn(d(5)))
        debt = ledger.settleDebt(debt, egp("800.00"), cash.id, d(7), tick(5))
        assertTrue(debt.closed)
    }

    @Test
    fun `A5 double, stale, forged and mismatched corrections are rejected with nothing posted`() {
        start()
        var debt = ledger.lend("Ahmed", recv.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("400.00"), cash.id, d(3), tick(2))
        val sid = debt.settlements.single().id
        val preview = confirm(debt, sid)
        val events = ledger.events.size
        assertFailsWith<IllegalArgumentException> { ledger.correctSettlement(debt, preview.copy(amount = egp("1.00")), d(4), tick(3), "x") }
        assertFailsWith<IllegalArgumentException> { ledger.correctSettlement(debt, preview, d(4), tick(3), " ") }
        assertFailsWith<IllegalArgumentException> { ledger.correctSettlement(debt, preview, d(2), tick(3), "before settlement") }
        val forged = debt.copy(trackingAccountId = cash.id)
        assertFailsWith<IllegalArgumentException> { ledger.previewCorrection(forged, sid) }
        assertEquals(events, ledger.events.size)
        val corrected = ledger.correctSettlement(debt, preview, d(4), tick(3), "ok")
        assertFailsWith<IllegalArgumentException> { ledger.correctSettlement(debt, preview, d(4), tick(4), "stale") }
        assertFailsWith<IllegalArgumentException> { ledger.previewCorrection(corrected, sid) }
    }

    @Test
    fun `A7 correcting a borrowed repayment restores the liability`() {
        start()
        var debt = ledger.borrow("Sara", payable.id, cash.id, egp("1000.00"), d(2), tick(1))
        debt = ledger.settleDebt(debt, egp("600.00"), cash.id, d(3), tick(2))
        assertEquals(egp("-400.00"), ledger.balanceOf(payable.id))
        debt = ledger.correctSettlement(debt, confirm(debt, debt.settlements.single().id), d(4), tick(3), "wrong")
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
}
