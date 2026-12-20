package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.DisburseLoan
import com.instinctappsv8.koshari.domain.GetCardStatement
import com.instinctappsv8.koshari.domain.IssueStatement
import com.instinctappsv8.koshari.domain.loadAsOf
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.LoanInterest
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Issue 435: a card statement is the figure owed at closing, and a loan drawn on the card posts its
 * interest dated the row's due date. So a statement whose closing date is on or after a due date
 * has to carry that interest, or it understates the balance and the minimum payment derived from
 * it. Recognition is pinned to the closing date, never to today: a statement that closes before a
 * due date must not pick it up, and an issued statement never moves.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CardStatementRecognitionTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    private val drawn = Instant.parse("2026-12-20T08:00:00Z")
    private val closing = LocalDate.of(2027, 1, 15)

    private class Seeded(val store: LedgerStore, val cardId: String, val bankId: String)

    private fun seed(dueDate: LocalDate): Seeded {
        val store = LedgerStore(newDb())
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("i", "Interest", CategoryKind.EXPENSE),
            ),
        )
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), drawn)
        val card = AddAccount(
            store,
        )("Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), drawn,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5)
        DisburseLoan(store)(
            loanAccountId = card.id,
            fundingAccountId = bank.id,
            interestCategoryId = "i",
            principal = egp("1000.00"),
            interest = LoanInterest.Fixed(egp("100.00")),
            timing = InterestTiming.ALL_FIRST,
            count = 1,
            firstDueDate = dueDate,
            date = LocalDate.of(2026, 12, 20),
            createdAt = drawn,
        )
        return Seeded(store, card.id, bank.id)
    }

    private fun interestPosted(store: LedgerStore) =
        store.readStored().events.count { it.note == "Loan interest" }

    @Test
    fun `a statement closing after the due date carries the interest that came due`() {
        val s = seed(dueDate = LocalDate.of(2027, 1, 10))
        assertEquals(0, interestPosted(s.store))

        // Read unissued, as the screen does: the closing figure is the principal and the interest
        // that was owed on the closing date, and the read is what recognises it.
        val read = GetCardStatement(s.store)(s.cardId, closing, LocalDate.of(2027, 1, 20))
        assertEquals(egp("1100.00"), read.owedAtClosing)
        assertEquals(1, interestPosted(s.store))

        // Issued, the same figure is frozen.
        val issued = IssueStatement(s.store)(s.cardId, closing, LocalDate.of(2027, 1, 20), 500L)
        assertEquals(egp("1100.00"), issued.owedAtClosing)
    }

    @Test
    fun `interest that comes due after the closing date is not in the closing figure`() {
        val s = seed(dueDate = LocalDate.of(2027, 2, 10))

        // Closing on 15 January, the interest due on 10 February was not owed on the closing date.
        val read = GetCardStatement(s.store)(s.cardId, closing, LocalDate.of(2027, 1, 20))
        assertEquals(egp("1000.00"), read.owedAtClosing)

        // The row comes due afterwards and something catches it up; the January statement does not
        // move, because the expense it posted is dated in February.
        s.store.loadAsOf(LocalDate.of(2027, 2, 11))
        assertEquals(1, interestPosted(s.store))
        assertEquals(egp("1000.00"), GetCardStatement(s.store)(s.cardId, closing, LocalDate.of(2027, 2, 11)).owedAtClosing)
    }

    @Test
    fun `an issued statement keeps its figure when interest comes due afterwards`() {
        val s = seed(dueDate = LocalDate.of(2027, 2, 10))
        val issued = IssueStatement(s.store)(s.cardId, closing, LocalDate.of(2027, 1, 20), 500L)
        assertEquals(egp("1000.00"), issued.owedAtClosing)

        // February arrives and the interest is recognised.
        s.store.loadAsOf(LocalDate.of(2027, 2, 11))
        assertEquals(1, interestPosted(s.store))

        // The frozen statement is the one it was issued with, and reading it posts nothing new.
        val after = GetCardStatement(s.store)(s.cardId, closing, LocalDate.of(2027, 2, 11))
        assertEquals(egp("1000.00"), after.owedAtClosing)
        assertEquals(1, interestPosted(s.store))
    }
}
