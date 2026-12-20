package com.instinctappsv8.koshari.data

import com.instinctappsv8.koshari.domain.PayLoan
import com.instinctappsv8.koshari.domain.PayoffLoan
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
    private fun seedLoan(store: LedgerStore, count: Int = 1, interest: String = "100.00"): String {
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        // The ledger as it stands, so a second loan lands on the same trail rather than a fresh one.
        val ledger = store.readStored()
        val watermark = ledger.events.size - 1
        val disbursed = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("1000.00"),
            interest = LoanInterest.Fixed(egp(interest)),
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

    /**
     * A save the ledger refuses must not leave the read holding an expense that was never stored:
     * recognising mutates the ledger in memory before the save, so keeping that copy would hand the
     * next loan a watermark one ahead of what is persisted and refuse its save too. This is the
     * failure path the first version had, and it posted nothing at all while looking like it worked.
     */
    @Test
    fun `a rejected save is discarded, so the next loan still catches up`() {
        val (db, store) = newStore()
        seedLoan(store)
        seedLoan(store)
        assertEquals(2, store.readStored().events.count { it.note == "Loan disbursement" } + store.readStored().events.count { it.note == "Loan principal" })

        var rejectFirst = true
        val repo = object : com.instinctappsv8.koshari.domain.LedgerRepository by store {
            override fun savePostingWithLoan(
                ledger: com.instinctappsv8.koshari.ledger.Ledger,
                fromSeqExclusive: Int,
                loan: com.instinctappsv8.koshari.plans.Loan,
                expectedVersion: Int?,
            ) {
                if (rejectFirst) {
                    rejectFirst = false
                    throw IllegalStateException("the ledger refused this posting")
                }
                store.savePostingWithLoan(ledger, fromSeqExclusive, loan, expectedVersion)
            }
        }

        val read = repo.loadAsOf(LocalDate.of(2026, 3, 1))

        // One loan's interest was refused and one was written: the returned ledger carries exactly
        // what is stored, with no phantom expense for the refused row.
        val stored = store.readStored().events.count { it.note == "Loan interest" }
        assertEquals(1, stored)
        assertEquals(stored, read.events.count { it.note == "Loan interest" })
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

    /**
     * Issue 433, as the contract that can actually be asserted: a closed loan sitting beside an open
     * one is not caught up, the open one is, and the read does not throw.
     *
     * This is not a test of the `closed` branch in `loadAsOf` and must not be read as one. Deleting
     * that branch leaves this test green, because a loan closed through the public path has every
     * row's interest recognised already and `recogniseLoanInterest` refuses a closed loan anyway.
     * The branch is defence in depth for a state the public path cannot produce; the guard that does
     * the work is the refusal in `recogniseLoanInterest`, and this is the behaviour it produces.
     */
    @Test
    fun `a closed loan beside an open one is not caught up, the open one is, and the read does not throw`() {
        val (db, store) = newStore()

        // A loan whose one row is paid in full and whose interest was recognised on the way, then
        // closed at zero: the public path, no fixture poking at the closed flag.
        val closedId = seedLoan(store)
        // The interest is recognised first, through the boundary, so the payment has an expense to
        // allocate and the close is not refused for interest that was paid but never posted.
        store.loadAsOf(LocalDate.of(2026, 2, 1))
        PayLoan(store)(closedId, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(5))
        PayoffLoan(store)(closedId, Money.zero(Currency.EGP), cash.id, LocalDate.of(2026, 2, 1), tick(6))
        val closedLoan = store.loadLoans().single { it.id == closedId }
        assertTrue(closedLoan.closed)
        assertTrue(closedLoan.rows.all { it.interestRecognised }, "the fixture must leave nothing waiting")
        val afterClose = interestEvents(store.readStored()).size

        // An open loan beside it, due the same day, with twice the interest.
        val openId = seedLoan(store, interest = "200.00")
        assertEquals(afterClose, interestEvents(store.readStored()).size, "seeding posts nothing")

        // Read past both due dates: exactly one new expense, and it is the open loan's.
        val read = store.loadAsOf(LocalDate.of(2026, 3, 1))
        val posted = interestEvents(read)
        assertEquals(afterClose + 1, posted.size, "the closed loan must not be caught up, the open one must")
        assertEquals(
            20000L,
            posted.last().legs.filter { it.accountId == card.id }.sumOf { kotlin.math.abs(it.amount.minor) },
            "the expense that was posted is the open loan's 200.00, not the closed loan's 100.00",
        )
        assertTrue(store.loadLoans().single { it.id == openId }.rows.all { it.interestRecognised })

        // And a second read adds nothing: the catch-up is idempotent either way.
        assertEquals(posted.size, interestEvents(store.loadAsOf(LocalDate.of(2026, 3, 1))).size)
        db.close()
    }
}
