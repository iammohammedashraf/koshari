package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postTransfer
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue 393: a transfer and its fee are one action, and the lists used to draw them as two unrelated
 * rows. The row models now carry the group the ledger already has, and a fee whose transfer is on
 * the same list is marked as that transfer's fee.
 */
class TransferFeeLinkTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2026-12-10T09:00:00Z")
    private val day = LocalDate.of(2026, 12, 10)

    private val cash = Account(id = "cash", name = "Cash", kind = AccountKind.CASH)
    private val bank = Account(id = "bank", name = "Bank", kind = AccountKind.CASH)
    private val opening = Category("o", "Opening", CategoryKind.OPENING_BALANCE)
    private val fees = Category("f", "Bank fees", CategoryKind.EXPENSE)

    private fun ledger(): Ledger {
        val ledger = Ledger(listOf(cash, bank).associateBy { it.id }, listOf(opening, fees).associateBy { it.id })
        ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 12, 1), t)
        ledger.postOpeningBalance(bank.id, egp("0.00"), opening.id, LocalDate.of(2026, 12, 1), t)
        ledger.postTransfer(
            fromAccountId = cash.id,
            toAccountId = bank.id,
            amount = egp("100.00"),
            date = day,
            createdAt = t,
            fee = egp("1.00"),
            feeAccountId = cash.id,
            feeCategoryId = fees.id,
        )
        return ledger
    }

    @Test
    fun the_fee_row_names_the_transfer_it_belongs_to_in_the_all_transactions_list() {
        val view = AllTransactionsViewBuilder.build(ledger())
        val transfer = view.rows.single { it.kind == EventKind.TRANSFER }
        val fee = view.rows.single { it.kind == EventKind.TRANSFER_FEE }

        assertTrue("the fee is marked as the fee on the transfer above it", fee.feeOnTransfer)
        assertFalse("the transfer itself is not marked as a fee", transfer.feeOnTransfer)
        assertEquals("both rows carry the group the ledger posted", transfer.groupId, fee.groupId)
        assertTrue("the group id is the ledger's, not empty", fee.groupId.isNotEmpty())
    }

    @Test
    fun the_fee_row_names_the_transfer_it_belongs_to_on_the_account_page() {
        val view = AccountDetailViewBuilder.build(
            ledger(), accountId = cash.id, choice = HistoryPeriod.ALL, today = day,
        )
        val transfer = view.rows.single { it.kind == EventKind.TRANSFER }
        val fee = view.rows.single { it.kind == EventKind.TRANSFER_FEE }

        assertTrue("the account page says the same as the list", fee.feeOnTransfer)
        assertFalse(transfer.feeOnTransfer)
        assertEquals(transfer.groupId, fee.groupId)
    }

    @Test
    fun a_fee_whose_transfer_is_not_on_the_list_is_not_called_the_transfer_above() {
        // The account page filtered to the bank account sees the fee's own account side but not the
        // transfer row... except it does see the transfer. So this case is built from a list that
        // holds the fee only: the same ledger, filtered to the fee's category.
        val view = AllTransactionsViewBuilder.build(
            ledger(),
            filter = TransactionFilter(categoryIds = setOf(fees.id)),
        )
        val fee = view.rows.single { it.kind == EventKind.TRANSFER_FEE }
        assertFalse(
            "with no transfer row on the list, the fee must not claim a row above it",
            fee.feeOnTransfer,
        )
    }
}
