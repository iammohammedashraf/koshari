package com.instinctappsv8.koshari.data

import com.instinctappsv8.koshari.domain.loadAsOf
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.spendingReport
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.disburseLoan
import com.instinctappsv8.koshari.plans.payLoan
import com.instinctappsv8.koshari.plans.payoffLoan
import com.instinctappsv8.koshari.plans.LoanInterest
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Issue 430: a loan's interest is an expense from the row's due date whether or not money moves and
 * whether or not anyone opens the Loans screen. The catch-up therefore belongs at the read every
 * financial snapshot passes through, and these tests are the evidence: the raw read does not catch
 * up, the boundary does, and what it posts is dated the schedule's due date so the month it lands in
 * is the month the loan started owing it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DueInterestReadBoundaryTest {
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val card = Account("acc-card", "Card", AccountKind.CARD)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val categories = mapOf(opening.id to opening, food.id to food)

    private fun newStore(): Pair<KoshariDatabase, LedgerStore> {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        return db to LedgerStore(db)
    }

    /** One loan, one row, 100.00 of interest due on 2026-02-01. */
    private fun seedLoan(store: LedgerStore, count: Int = 1): String {
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val watermark = ledger.events.size - 1
        val disbursed = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("1000.00"),
            interest = LoanInterest.Fixed(egp("100.00")),
            timing = InterestTiming.ALL_FIRST,
            count = count, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.saveLoanWithPosting(ledger, disbursed, fromSeqExclusive = watermark)
        return disbursed.id
    }

    private fun interestEvents(ledger: Ledger) = ledger.events.filter { it.note == "Loan interest" }

    @Test
    fun `the raw read does not catch up, the boundary does, and it is dated the due date`() {
        val (db, store) = newStore()
        seedLoan(store)

        // The stored ledger, with nothing caught up: this is what the boundary exists to stop a
        // snapshot being built from.
        assertEquals(0, interestEvents(store.readStored()).size)

        val read = store.loadAsOf(LocalDate.of(2026, 3, 1))
        val posted = interestEvents(read)
        assertEquals(1, posted.size)
        // Dated the schedule's due date, not the day of the read: the expense lands in the month the
        // loan started owing it.
        assertEquals(LocalDate.of(2026, 2, 1), posted.single().effectiveDate)

        // The figures a snapshot is built from carry it.
        // The loan account carries the principal it was opened with and the interest that has
        // come due: the figure a balance row would show before anyone opened Loans.
        assertEquals(egp("-1100.00"), read.balanceOf(card.id))
        val report = read.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 2)))
        assertEquals(egp("100.00"), report.spending)
        // And nothing was posted into the month of the read.
        assertEquals(egp("0.00"), read.spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 3))).spending)
        db.close()
    }

    @Test
    fun `a row that has not come due is not recognised`() {
        val (db, store) = newStore()
        seedLoan(store)
        val read = store.loadAsOf(LocalDate.of(2026, 1, 20))
        assertEquals(0, interestEvents(read).size)
        db.close()
    }

    @Test
    fun `reading again recognises nothing new`() {
        val (db, store) = newStore()
        seedLoan(store)
        val first = interestEvents(store.loadAsOf(LocalDate.of(2026, 3, 1))).size
        val second = interestEvents(store.loadAsOf(LocalDate.of(2026, 3, 1))).size
        assertEquals(1, first)
        assertEquals(1, second)
        db.close()
    }
}
