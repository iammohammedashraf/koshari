package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.LendMoney
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-022 transfer as the screen drives it, against P-03's worked example: move 5,000.00 from CIB to
 * Cash with a 5.00 fee paid from CIB.
 *
 * What must hold: the source falls by the amount and the fee (5,005.00), the destination rises by
 * the amount only (5,000.00), the fee is one expense of 5.00 filed under the category the user
 * chose, and net worth falls by exactly the fee, because a transfer between the user's own accounts
 * is not spending.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TransferFlowTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")
    private val day = LocalDate.of(2027, 1, 2)

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("adj", "Adjustment", CategoryKind.ADJUSTMENT),
            ),
        )
        return s
    }

    /** CIB bank 10,000.00 and Cash 500.00, so the figures below are unambiguous. */
    private fun seeded(s: LedgerStore): Pair<String, String> {
        val cib = AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val cash = AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t)
        return cib.id to cash.id
    }

    private fun form(
        from: String?,
        to: String?,
        amount: String = "5,000.00",
        fee: String = "",
        feeAccount: String? = null,
        feeCategory: String? = null,
    ) = TransferForm(
        amountText = amount,
        fromAccountId = from,
        toAccountId = to,
        feeText = fee,
        feeAccountId = feeAccount,
        feeCategoryId = feeCategory,
        date = day,
    )

    @Test
    fun the_fee_moves_with_the_transfer_and_only_the_fee_leaves_net_worth() {
        val s = store()
        val (cib, cash) = seeded(s)
        val before = s.load().netWorth()

        val outcome = TransferFlow.submit(
            s,
            form(from = cib, to = cash, fee = "5.00", feeAccount = cib, feeCategory = "f"),
            t,
        )
        assertTrue(outcome is TransferOutcome.Posted)

        val ledger = s.load()
        assertEquals(egp("4995"), ledger.balanceOf(cib))
        assertEquals(egp("5500"), ledger.balanceOf(cash))
        assertEquals(before - egp("5"), ledger.netWorth())

        // One fee event, an expense of 5.00 under the chosen category.
        val fees = ledger.events.filter { it.kind == EventKind.TRANSFER_FEE }
        assertEquals(1, fees.size)
        val fee = fees.single()
        assertEquals("f", fee.legs.first { it.categoryId != null }.categoryId)
        assertEquals(egp("5"), fee.legs.first { it.categoryId != null }.amount)
        // The transfer and its fee share one group, which is what lets a delete take both (P-18).
        val transfer = ledger.events.first { it.kind == EventKind.TRANSFER }
        assertEquals(transfer.groupId, fee.groupId)
    }

    @Test
    fun a_transfer_without_a_fee_is_one_event_with_two_legs_and_no_expense() {
        val s = store()
        val (cib, cash) = seeded(s)

        val outcome = TransferFlow.submit(s, form(from = cib, to = cash), t)
        assertTrue(outcome is TransferOutcome.Posted)
        // A transfer is ONE event with two legs (out of the source, into the destination), which is
        // what keeps it a move rather than two independent postings.
        val events = (outcome as TransferOutcome.Posted).events
        assertEquals(1, events.size)
        assertEquals(2, events.single().legs.count { it.accountId != null })

        val ledger = s.load()
        assertEquals(egp("5000"), ledger.balanceOf(cib))
        assertEquals(egp("5500"), ledger.balanceOf(cash))
        assertEquals(0, ledger.events.count { it.kind == EventKind.TRANSFER_FEE })
    }

    @Test
    fun a_transfer_to_the_same_account_is_refused_and_posts_nothing() {
        val s = store()
        val (cib, _) = seeded(s)
        val before = s.load().events.size

        val outcome = TransferFlow.submit(s, form(from = cib, to = cib), t)
        assertTrue(outcome is TransferOutcome.Refused)
        assertEquals(listOf(TransferError.SAME_ACCOUNT), (outcome as TransferOutcome.Refused).errors)
        assertEquals(before, s.load().events.size)
        assertEquals(egp("10000"), s.load().balanceOf(cib))
    }

    @Test
    fun a_fee_with_no_category_is_refused_rather_than_filed_anywhere() {
        val s = store()
        val (cib, cash) = seeded(s)
        val before = s.load().events.size

        val outcome = TransferFlow.submit(
            s,
            form(from = cib, to = cash, fee = "5.00", feeAccount = cib, feeCategory = null),
            t,
        )
        assertTrue(outcome is TransferOutcome.Refused)
        assertEquals(listOf(TransferError.FEE_CATEGORY_MISSING), (outcome as TransferOutcome.Refused).errors)
        assertEquals(before, s.load().events.size)
    }

    @Test
    fun a_non_expense_category_is_not_offered_for_a_fee_and_is_refused_if_forced() {
        val s = store()
        val (cib, cash) = seeded(s)
        assertEquals(listOf("f"), TransferFlow.feeCategories(s.load()).map { it.id })

        val outcome = TransferFlow.submit(
            s,
            form(from = cib, to = cash, fee = "5.00", feeAccount = cib, feeCategory = "adj"),
            t,
        )
        assertTrue(outcome is TransferOutcome.Refused)
        assertEquals(listOf(TransferError.FEE_CATEGORY_MISSING), (outcome as TransferOutcome.Refused).errors)
    }

    @Test
    fun a_zero_amount_is_refused_and_a_missing_end_says_which_one() {
        val s = store()
        val (cib, cash) = seeded(s)
        val ledger = s.load()

        assertEquals(
            listOf(TransferError.AMOUNT_NOT_POSITIVE),
            TransferFlow.validate(form(from = cib, to = cash, amount = "0"), ledger),
        )
        assertEquals(
            listOf(TransferError.AMOUNT_INVALID),
            TransferFlow.validate(form(from = cib, to = cash, amount = "five"), ledger),
        )
        assertEquals(
            listOf(TransferError.FROM_MISSING),
            TransferFlow.validate(form(from = null, to = cash), ledger),
        )
        assertEquals(
            listOf(TransferError.TO_MISSING),
            TransferFlow.validate(form(from = cib, to = null), ledger),
        )
    }

    @Test
    fun an_account_a_debt_tracks_is_not_offered_because_the_ledger_refuses_it() {
        val s = store()
        val (cib, _) = seeded(s)
        // A receivable account is bound to the debt that tracks it; only the debt operations may
        // post on it, so a transfer to it could never be saved.
        val receivable = AddAccount(s)("Ali owes me", AccountKind.BANK, egp("0"), "o", LocalDate.of(2026, 12, 1), t).id
        LendMoney(s)("Ali", receivable, cib, egp("100"), day, t)

        val ledger = s.load()
        assertEquals(true, ledger.isAccountBound(receivable))
        assertTrue(TransferFlow.selectableAccounts(ledger).none { it.id == receivable })
        assertEquals(2, TransferFlow.selectableAccounts(ledger).size)
        assertTrue(ReconcileFlow.selectableAccounts(ledger).none { it.id == receivable })
    }

    @Test
    fun the_form_opens_on_two_different_live_accounts() {
        val s = store()
        val (cib, cash) = seeded(s)
        val ledger = s.load()
        val from = requireNotNull(TransferFlow.defaultFrom(ledger))
        val to = requireNotNull(TransferFlow.defaultTo(ledger, from))
        assertTrue(from != to)
        assertEquals(listOf(cib, cash).sorted(), listOf(from, to).sorted())
        // The account list is what a transfer may move between, so nothing archived appears.
        assertEquals(2, TransferFlow.selectableAccounts(ledger).size)
    }
}
