package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.loadAsOf
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.room.Room
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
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
import com.instinctappsv8.koshari.plans.LoanInterest
import com.instinctappsv8.koshari.plans.disburseLoan
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Issue 430, at the surfaces that were wrong: a loan falls due while the person is on Accounts or in
 * Insights, and those read posted balances. The catch-up is the read boundary's now, so the figures
 * must be the same whether or not the Loans screen was ever composed - and opening it afterwards
 * must change nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h780dp-xhdpi")
class DueInterestSurfacesTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = RuntimeEnvironment.getApplication()
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private val due = LocalDate.of(2026, 2, 1)
    private val today = LocalDate.of(2026, 3, 1)
    private var db: KoshariDatabase? = null

    @After fun closeDatabase() { db?.close() }

    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val card = Account("acc-card", "Card", AccountKind.CARD)
    private val opening = Category("cat-open", "Opening", CategoryKind.OPENING_BALANCE)
    private val interest = Category("cat-int", "Interest", CategoryKind.EXPENSE)

    private fun seed(): LedgerStore {
        val store = LedgerStore(Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build().also { db = it })
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, interest))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), mapOf(opening.id to opening, interest.id to interest))
        val watermark = ledger.events.size - 1
        val loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = interest.id,
            principal = egp("1000.00"),
            interest = LoanInterest.Fixed(egp("100.00")),
            timing = InterestTiming.ALL_FIRST,
            count = 1, firstDueDate = due,
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.saveLoanWithPosting(ledger, loan, fromSeqExclusive = watermark)
        return store
    }

    private fun cardFigure(store: LedgerStore): Money? =
        AccountsViewBuilder.build(store.loadAsOf(today), today = today).liabilities.single { it.id == card.id }.amount

    private fun interestPosted(store: LedgerStore) = store.loadAsOf(today).events.count { it.note == "Loan interest" }

    @Test
    fun `accounts and insights carry the due interest without the loans screen, and opening it changes nothing`() {
        val store = seed()

        // Accounts, before the Loans screen has ever been composed: the liability carries the
        // principal and the interest that has come due.
        val accountsBefore = cardFigure(store)
        assertEquals(egp("1100.00"), accountsBefore)

        // Insights, same read: the interest is in the month it came due, not the month of the read.
        val insightsBefore = store.loadAsOf(today).spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 2))).spending
        assertEquals(egp("100.00"), insightsBefore)
        assertEquals(1, interestPosted(store))

        // Now the Loans screen is opened, which used to be the only place that caught up.
        rule.setContent { MaterialTheme { Surface { LoansScreen(store, onClose = {}, today = { today }, now = { tick(30) }) } } }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.loan_new)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("Card").fetchSemanticsNodes()

        // Nothing moved: the same figures, and no second expense.
        assertEquals(accountsBefore, cardFigure(store))
        assertEquals(insightsBefore, store.loadAsOf(today).spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 2))).spending)
        assertEquals(1, interestPosted(store))
    }
}
