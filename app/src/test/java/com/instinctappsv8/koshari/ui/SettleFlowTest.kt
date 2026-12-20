package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.ArchiveAccount
import com.instinctappsv8.koshari.domain.GetCardStatement
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-070 settle flow (P-04) as the screen drives it: which accounts may pay a card, what a typed
 * amount means, and what actually lands in the ledger when the user confirms.
 *
 * The policy worked example is P-04's: buy 2,500 on the card, pay 2,000 from the bank. The bank
 * falls by 2,000, the card's liability falls by 2,000, no expense is created, and net worth is
 * unchanged at the payment (it fell once, on the purchase day).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SettleFlowTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        return s
    }

    private val t = Instant.parse("2027-01-01T08:00:00Z")
    private val closing = LocalDate.of(2027, 1, 15)

    /** CIB bank 10,000, Cash 500, Visa card (limit 20,000, closes 15th, due 5th), 2,500 spent. */
    private fun seeded(s: LedgerStore): Triple<String, String, String> {
        val bank = AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val cash = AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(s)(
            "Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )
        AddExpense(s)(card.id, "f", egp("2500"), LocalDate.of(2027, 1, 10), t)
        return Triple(card.id, bank.id, cash.id)
    }

    @Test
    fun funding_accounts_are_every_unarchived_account_that_is_not_a_liability() {
        val s = store()
        val (_, bankId, cashId) = seeded(s)
        val wallet = AddAccount(s)("Vodafone Cash", AccountKind.WALLET, egp("0"), "o", LocalDate.of(2026, 12, 1), t)
        ArchiveAccount(s)(wallet.id)

        val names = SettleFlow.fundingAccounts(s.readStored()).map { it.name }
        assertEquals(listOf("CIB", "Cash"), names)
        assertEquals(setOf(bankId, cashId), SettleFlow.fundingAccounts(s.readStored()).map { it.id }.toSet())
    }

    @Test
    fun paying_the_card_moves_money_and_creates_no_expense() {
        val s = store()
        val (cardId, bankId, _) = seeded(s)
        val before = s.readStored()
        val spendingBefore = before.totalSpending()
        val netBefore = before.netWorth()
        assertEquals(egp("2500"), GetCardStatement(s)(cardId, closing, LocalDate.of(2027, 1, 20)).remainingDue)

        val outcome = SettleFlow.submit(s, cardId, bankId, "2,000.00", LocalDate.of(2027, 1, 20), t.plusSeconds(5))
        assertTrue(outcome is SettleOutcome.Posted)
        assertEquals(egp("2000"), (outcome as SettleOutcome.Posted).amount)
        assertEquals(1, outcome.events.size)

        val after = s.readStored()
        // P-04: the payment is a transfer. No expense, net worth unchanged at the payment.
        assertEquals(spendingBefore, after.totalSpending())
        assertEquals(netBefore, after.netWorth())
        assertEquals(egp("8000"), after.balanceOf(bankId))
        assertEquals(egp("-500"), after.balanceOf(cardId))
        // The statement reads the payment: paid since closing 2,000, remaining due 500.
        val statement = GetCardStatement(s)(cardId, closing, LocalDate.of(2027, 1, 20))
        assertEquals(egp("2000"), statement.paidSinceClosing)
        assertEquals(egp("500"), statement.remainingDue)
        assertEquals(emptyList<String>(), after.integrityCheck())
    }

    @Test
    fun paying_more_than_is_owed_is_allowed_and_leaves_a_credit() {
        val s = store()
        val (cardId, bankId, _) = seeded(s)

        val outcome = SettleFlow.submit(s, cardId, bankId, "3000", LocalDate.of(2027, 1, 20), t.plusSeconds(5))
        assertTrue(outcome is SettleOutcome.Posted)

        val after = s.readStored()
        assertEquals(egp("500"), after.balanceOf(cardId)) // a credit, not an error
        assertEquals(egp("0"), GetCardStatement(s)(cardId, closing, LocalDate.of(2027, 1, 20)).remainingDue)
    }

    @Test
    fun a_typed_amount_is_read_as_egp_or_refused() {
        assertEquals(egp("2500"), SettleFlow.parseAmount("2,500.00"))
        assertEquals(egp("2500"), SettleFlow.parseAmount(" 2500 "))
        assertEquals(egp("1250.5"), SettleFlow.parseAmount("1250.50"))
        assertNull(SettleFlow.parseAmount(""))
        assertNull(SettleFlow.parseAmount("abc"))
        assertNull(SettleFlow.parseAmount("12.3.4"))
        assertNull(SettleFlow.parseAmount("1,2,3.4.5"))
    }

    @Test
    fun a_refused_payment_posts_nothing_and_keeps_the_ledger_exactly_as_it_was() {
        val s = store()
        val (cardId, bankId, _) = seeded(s)
        val eventsBefore = s.readStored().events.size
        val date = LocalDate.of(2027, 1, 20)

        fun refused(outcome: SettleOutcome): SettleError {
            assertTrue("expected a refusal, got $outcome", outcome is SettleOutcome.Refused)
            return (outcome as SettleOutcome.Refused).error
        }

        assertEquals(SettleError.AMOUNT_BLANK, refused(SettleFlow.submit(s, cardId, bankId, "  ", date, t)))
        assertEquals(SettleError.AMOUNT_INVALID, refused(SettleFlow.submit(s, cardId, bankId, "abc", date, t)))
        assertEquals(SettleError.AMOUNT_NOT_POSITIVE, refused(SettleFlow.submit(s, cardId, bankId, "0", date, t)))
        assertEquals(SettleError.AMOUNT_NOT_POSITIVE, refused(SettleFlow.submit(s, cardId, bankId, "-25", date, t)))
        assertEquals(SettleError.NO_FUNDING_ACCOUNT, refused(SettleFlow.submit(s, cardId, null, "100", date, t)))
        // A card cannot pay a card, and an unknown account cannot pay at all: both are named.
        assertEquals(SettleError.FUNDING_UNAVAILABLE, refused(SettleFlow.submit(s, cardId, cardId, "100", date, t)))
        assertEquals(SettleError.FUNDING_UNAVAILABLE, refused(SettleFlow.submit(s, cardId, "missing", "100", date, t)))

        assertEquals(eventsBefore, s.readStored().events.size)
    }

    @Test
    fun an_account_archived_after_the_panel_opened_is_named_not_folded_into_a_generic_failure() {
        val s = store()
        val (cardId, bankId, _) = seeded(s)
        val date = LocalDate.of(2027, 1, 20)
        // The panel was opened when CIB could pay; the user archives it before confirming.
        ArchiveAccount(s)(bankId)
        val eventsBefore = s.readStored().events.size

        val outcome = SettleFlow.submit(s, cardId, bankId, "100", date, t)
        assertTrue(outcome is SettleOutcome.Refused)
        assertEquals(SettleError.FUNDING_UNAVAILABLE, (outcome as SettleOutcome.Refused).error)
        assertEquals(eventsBefore, s.readStored().events.size)

        // The same for a card archived before the payment lands.
        val s2 = store()
        val (card2, bank2, _) = seeded(s2)
        ArchiveAccount(s2)(card2)
        val outcome2 = SettleFlow.submit(s2, card2, bank2, "100", date, t)
        assertEquals(SettleError.CARD_UNAVAILABLE, (outcome2 as SettleOutcome.Refused).error)
    }
}
