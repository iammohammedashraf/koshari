package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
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

/** F-003/F-070 statement view over P-04 (card is a liability, repayment is a transfer) and P-13 (cycles). */
class CardStatementsTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun d(s: String) = LocalDate.parse(s)
    private val t0 = Instant.parse("2027-01-01T10:00:00Z")
    private val cash = Account("cash", "CIB", AccountKind.BANK)
    private val card = Account("card", "Visa", AccountKind.CARD, creditLimit = egp("20000"), statementDay = 15, dueDay = 5)
    private val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("food", "Food", CategoryKind.EXPENSE)

    private fun ledger(): Ledger {
        val l = Ledger(listOf(cash, card).associateBy { it.id }, listOf(open, food).associateBy { it.id })
        l.postOpeningBalance("cash", egp("10000"), "open", d("2026-12-01"), t0)
        return l
    }

    @Test fun purchase_on_closing_day_is_in_that_statement_and_next_day_is_not() {
        val l = ledger()
        l.postExpense("card", "food", egp("2000"), d("2027-01-10"), t0)
        l.postExpense("card", "food", egp("500"), d("2027-01-15"), t0)
        l.postExpense("card", "food", egp("300"), d("2027-01-16"), t0)
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-15"))
        assertEquals(egp("2500"), s.purchases)
        assertEquals(egp("2500"), s.owedAtClosing)
        assertEquals(d("2026-12-16"), s.periodStart)
        val next = CardStatements.statementContaining(l, "card", d("2027-01-16"), d("2027-01-16"))
        assertEquals(d("2027-02-15"), next.closing)
        assertEquals(egp("300"), next.purchases)
        // Next statement owes everything outstanding at its closing, including the older 2,500.
        assertEquals(egp("2800"), next.owedAtClosing)
    }

    @Test fun an_issued_statement_keeps_the_amount_it_was_issued_with() {
        val l = ledger()
        l.postExpense("card", "food", egp("2000"), d("2027-01-10"), t0)
        val closing = d("2027-01-15")
        val atIssue = CardStatements.statementFor(l, "card", closing, closing)
        assertEquals(egp("2000"), atIssue.owedAtClosing)
        val issued = IssuedStatement(
            accountId = "card",
            closing = closing,
            statementDay = 15,
            dueDay = 5,
            dueDate = d("2027-02-05"),
            issuedAtUtcMs = 1L,
            owedAtClosing = atIssue.owedAtClosing,
        )
        // DIR-08: a later entry inside the closed period restates the ledger, not the statement.
        l.postExpense("card", "food", egp("700"), d("2027-01-12"), t0)
        val recomputed = CardStatements.statementFor(l, "card", closing, d("2027-02-01"))
        assertEquals(egp("2700"), recomputed.owedAtClosing, "the ledger figure moves")
        val frozen = CardStatements.statementFor(l, "card", closing, d("2027-02-01"), issued = issued)
        assertEquals(egp("2000"), frozen.owedAtClosing, "the issued amount does not")
        assertEquals(egp("2700"), frozen.remainingDue, "a correction inside the closed period moves what is still due")
        // A payment after closing reduces what is still due and leaves the issued amount alone.
        l.postTransfer("cash", "card", egp("500"), d("2027-01-20"), t0)
        val afterPayment = CardStatements.statementFor(l, "card", closing, d("2027-02-01"), issued = issued)
        assertEquals(egp("2000"), afterPayment.owedAtClosing)
        assertEquals(egp("500"), afterPayment.paidSinceClosing)
        assertEquals(egp("2200"), afterPayment.remainingDue)
    }

    @Test fun editing_a_pre_closing_purchase_moves_what_is_still_due() {
        val l = ledger()
        val original = l.postExpense("card", "food", egp("200"), d("2027-01-10"), t0)
        val closing = d("2027-01-15")
        val issued = IssuedStatement("card", closing, 15, 5, d("2027-02-05"), 1L, owedAtClosing = egp("200"))
        // An edit is a reversal plus a replacement, both dated on or before closing.
        l.edit(
            original.id,
            LedgerEvent(
                id = "ev-edit",
                effectiveDate = d("2027-01-10"),
                createdAt = t0,
                kind = EventKind.EXPENSE,
                groupId = "grp-edit",
                legs = listOf(
                    LedgerLeg(id = "leg-edit-1", accountId = "card", amount = egp("-100")),
                    LedgerLeg(id = "leg-edit-2", categoryId = "food", amount = egp("100")),
                ),
            ),
            t0,
        )
        val s = CardStatements.statementFor(l, "card", closing, d("2027-01-20"), issued = issued)
        assertEquals(egp("200"), s.owedAtClosing, "the issued amount stays frozen")
        assertEquals(egp("100"), s.remainingDue, "the correction moves what is still due")
    }

    @Test fun deleting_a_pre_closing_purchase_leaves_nothing_due() {
        val l = ledger()
        val original = l.postExpense("card", "food", egp("200"), d("2027-01-10"), t0)
        val closing = d("2027-01-15")
        val issued = IssuedStatement("card", closing, 15, 5, d("2027-02-05"), 1L, owedAtClosing = egp("200"))
        l.reverse(original.id, d("2027-01-10"), t0, note = "deleted by the user")
        val s = CardStatements.statementFor(l, "card", closing, d("2027-01-20"), issued = issued)
        assertEquals(egp("200"), s.owedAtClosing, "the issued amount stays frozen")
        assertEquals(egp("0"), s.remainingDue, "nothing is left to pay once the purchase is reversed")
    }

    @Test fun an_issued_statement_without_a_stored_amount_still_derives_one() {
        // A row issued before DIR-08 has no stored amount, and its figure stays derived.
        val l = ledger()
        l.postExpense("card", "food", egp("2000"), d("2027-01-10"), t0)
        val issued = IssuedStatement("card", d("2027-01-15"), 15, 5, d("2027-02-05"), 1L, owedAtClosing = null)
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-20"), issued = issued)
        assertEquals(egp("2000"), s.owedAtClosing)
    }

    @Test fun due_date_is_stated_date_with_weekend_note() {
        val l = ledger()
        l.postExpense("card", "food", egp("100"), d("2027-01-10"), t0)
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-15"))
        assertEquals(d("2027-02-05"), s.dueDate.date)
        assertTrue(s.dueDate.fallsOnWeekend) // Friday
        val c10 = Account("c10", "Card10", AccountKind.CARD, statementDay = 15, dueDay = 10)
        val l2 = Ledger(listOf(c10).associateBy { it.id }, emptyMap())
        val s2 = CardStatements.statementFor(l2, "c10", d("2027-01-15"), d("2027-01-15"))
        assertEquals(d("2027-02-10"), s2.dueDate.date)
        assertFalse(s2.dueDate.fallsOnWeekend) // Wednesday
    }

    // P-04 worked example: pay from CIB; card liability falls, expense stays, net worth unchanged at payment.
    @Test fun settling_is_a_transfer_that_reduces_remaining_due_without_new_expense() {
        val l = ledger()
        l.postExpense("card", "food", egp("2500"), d("2027-01-10"), t0)
        val netBefore = l.netWorth()
        val spendBefore = l.totalSpending()
        l.postTransfer("cash", "card", egp("1000"), d("2027-01-20"), t0)
        assertEquals(netBefore, l.netWorth())
        assertEquals(spendBefore, l.totalSpending())
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-25"))
        assertEquals(egp("2500"), s.owedAtClosing)
        assertEquals(egp("1000"), s.paidSinceClosing)
        assertEquals(egp("1500"), s.remainingDue)
        // As of before the payment, the full amount is still due.
        assertEquals(egp("2500"), CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-19")).remainingDue)
    }

    @Test fun overpayment_leaves_zero_due_never_negative() {
        val l = ledger()
        l.postExpense("card", "food", egp("500"), d("2027-01-10"), t0)
        l.postTransfer("cash", "card", egp("800"), d("2027-01-20"), t0)
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-25"))
        assertEquals(egp("0"), s.remainingDue)
        assertEquals(egp("300"), l.balanceOf("card"))
    }

    @Test fun payment_before_closing_reduces_owed_at_closing() {
        val l = ledger()
        l.postExpense("card", "food", egp("2000"), d("2027-01-02"), t0)
        l.postTransfer("cash", "card", egp("500"), d("2027-01-12"), t0)
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-15"))
        assertEquals(egp("2000"), s.purchases)
        assertEquals(egp("500"), s.paymentsInPeriod)
        assertEquals(egp("1500"), s.owedAtClosing)
        assertEquals(egp("0"), s.paidSinceClosing)
    }

    @Test fun closing_day_31_uses_last_day_of_short_month() {
        val c31 = Account("c31", "Card31", AccountKind.CARD, statementDay = 31, dueDay = 10)
        val l = Ledger(listOf(cash, c31).associateBy { it.id }, listOf(open, food).associateBy { it.id })
        l.postExpense("c31", "food", egp("100"), d("2027-02-28"), t0)
        val s = CardStatements.statementContaining(l, "c31", d("2027-02-28"), d("2027-02-28"))
        assertEquals(d("2027-02-28"), s.closing)
        assertEquals(egp("100"), s.purchases)
        assertEquals(d("2027-03-10"), s.dueDate.date)
    }

    @Test fun reversed_payment_after_closing_does_not_reduce_remaining_due() {
        val l = ledger()
        l.postExpense("card", "food", egp("2500"), d("2027-01-10"), t0)
        val payment = l.postTransfer("cash", "card", egp("1000"), d("2027-01-20"), t0)
        l.reverseGroup(payment.first().groupId, d("2027-01-21"), t0)
        assertEquals(egp("-2500"), l.balanceOf("card"))
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-25"))
        assertEquals(egp("2500"), s.owedAtClosing)
        assertEquals(egp("0"), s.paidSinceClosing)
        assertEquals(egp("2500"), s.remainingDue)
    }

    @Test fun reversed_purchase_in_period_is_not_counted_as_purchase_or_payment() {
        val l = ledger()
        val purchase = l.postExpense("card", "food", egp("500"), d("2027-01-05"), t0)
        l.reverse(purchase.id, d("2027-01-06"), t0)
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-15"))
        assertEquals(egp("0"), s.purchases)
        assertEquals(egp("0"), s.paymentsInPeriod)
        assertEquals(egp("0"), s.owedAtClosing)
    }

    @Test fun reversed_payment_in_period_is_not_counted_as_purchase() {
        val l = ledger()
        l.postExpense("card", "food", egp("2000"), d("2027-01-02"), t0)
        val pay = l.postTransfer("cash", "card", egp("500"), d("2027-01-12"), t0)
        l.reverseGroup(pay.first().groupId, d("2027-01-13"), t0)
        val s = CardStatements.statementFor(l, "card", d("2027-01-15"), d("2027-01-15"))
        assertEquals(egp("2000"), s.purchases)
        assertEquals(egp("0"), s.paymentsInPeriod)
        assertEquals(egp("2000"), s.owedAtClosing)
    }

    @Test fun cycle_days_are_set_together() {
        assertFailsWith<IllegalArgumentException> { Account("a", "A", AccountKind.CARD, statementDay = 5) }
        assertFailsWith<IllegalArgumentException> { Account("a", "A", AccountKind.CARD, dueDay = 5) }
    }

    @Test fun account_without_cycle_or_non_card_has_no_statement() {
        val l = ledger()
        assertFailsWith<IllegalArgumentException> { CardStatements.statementFor(l, "cash", d("2027-01-15"), d("2027-01-15")) }
        val bare = Account("bare", "Bare", AccountKind.CARD)
        val l2 = Ledger(listOf(bare).associateBy { it.id }, emptyMap())
        assertFailsWith<IllegalArgumentException> { CardStatements.statementFor(l2, "bare", d("2027-01-15"), d("2027-01-15")) }
    }

    @Test fun account_cycle_fields_are_validated() {
        assertFailsWith<IllegalArgumentException> { Account("a", "A", AccountKind.CARD, statementDay = 0) }
        assertFailsWith<IllegalArgumentException> { Account("a", "A", AccountKind.CARD, dueDay = 32) }
        assertFailsWith<IllegalArgumentException> { Account("a", "A", AccountKind.CASH, statementDay = 5, dueDay = 20) }
        Account("a", "A", AccountKind.PAYLATER, statementDay = 31, dueDay = 1)
    }
}
