package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.loadAsOf
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.PayLoan
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.loanOutstanding
import java.time.Instant
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** F-064: the form's rules and the list's order, without a screen in the way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class LoanFlowTest {
    private val issued = LocalDate.of(2026, 11, 1)
    private val now = Instant.parse("2026-12-19T08:00:00Z")
    private var db: KoshariDatabase? = null

    @After fun closeDatabase() { db?.close() }

    private fun egp(input: String) = Money.ofMajor(input, Currency.EGP)

    private data class Fixture(val store: LedgerStore, val ledger: Ledger, val cash: String, val card: String, val interest: String)

    private fun seed(): Fixture {
        val store = LedgerStore(Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build().also { db = it })
        store.saveCategories(listOf(
            Category("opening", "Opening", CategoryKind.OPENING_BALANCE),
            Category("interest", "Interest", CategoryKind.EXPENSE),
        ))
        val cash = AddAccount(store)("CIB", AccountKind.BANK, egp("5000"), "opening", issued, now).id
        val card = AddAccount(store)("Car loan", AccountKind.CARD, egp("0"), "opening", issued, now).id
        return Fixture(store, store.readStored(), cash, card, "interest")
    }

    private fun form(f: Fixture, overrides: LoanForm.() -> LoanForm = { this }) = LoanForm(
        loanAccountId = f.card,
        fundingAccountId = f.cash,
        interestCategoryId = f.interest,
        principalText = "1000",
        mode = LoanInterestMode.PERCENT,
        rateText = "10",
        yearsText = "1",
        timing = InterestTiming.SPREAD_EVENLY,
        countText = "12",
        firstDueDate = LocalDate.of(2026, 12, 1),
        date = issued,
    ).overrides()

    private fun accounts(f: Fixture) = f.ledger.accounts.values.toList()
    private fun categories(f: Fixture) = f.ledger.categories.values.toList()

    @Test
    fun `a complete form passes and every blank it leaves is named`() {
        val f = seed()
        assertEquals(emptyList<LoanError>(), LoanFlow.validate(form(f), accounts(f), categories(f)))

        val blank = LoanForm(date = issued)
        val errors = LoanFlow.validate(blank, accounts(f), categories(f))
        assertTrue(errors.contains(LoanError.LOAN_ACCOUNT_MISSING))
        assertTrue(errors.contains(LoanError.FUNDING_MISSING))
        assertTrue(errors.contains(LoanError.CATEGORY_MISSING))
        assertTrue(errors.contains(LoanError.PRINCIPAL_INVALID))
        assertTrue(errors.contains(LoanError.RATE_INVALID))
        assertTrue(errors.contains(LoanError.YEARS_INVALID))
        assertTrue(errors.contains(LoanError.COUNT_INVALID))
        assertTrue(errors.contains(LoanError.FIRST_DUE_MISSING))
    }

    @Test
    fun `a loan cannot arrive in its own account and the first row cannot precede the money`() {
        val f = seed()
        val sameAccount = form(f) { copy(fundingAccountId = f.card) }
        assertTrue(LoanFlow.validate(sameAccount, accounts(f), categories(f)).contains(LoanError.FUNDING_IS_LIABILITY))
        val early = form(f) { copy(firstDueDate = issued.minusDays(1)) }
        assertTrue(LoanFlow.validate(early, accounts(f), categories(f)).contains(LoanError.FIRST_DUE_BEFORE_DATE))
        val zeroPrincipal = form(f) { copy(principalText = "0") }
        assertTrue(LoanFlow.validate(zeroPrincipal, accounts(f), categories(f)).contains(LoanError.PRINCIPAL_NOT_POSITIVE))
        val tooManyRows = form(f) { copy(countText = "1201") }
        assertTrue(LoanFlow.validate(tooManyRows, accounts(f), categories(f)).contains(LoanError.COUNT_INVALID))
    }

    @Test
    fun `a saved loan posts the principal, opens the schedule and owes its principal until a row is due`() {
        val f = seed()
        val result = LoanFlow.create(f.store, form(f), now, com.instinctappsv8.koshari.ledger.newId())
        val loan = result.getOrNull() ?: error("the loan was refused: ${result.exceptionOrNull()}")
        assertEquals(egp("1000"), loan.principal)
        assertEquals(egp("100"), loan.interestTotal)
        assertEquals(12, loan.rows.size)
        assertEquals(LocalDate.of(2026, 12, 1), loan.rows.first().dueDate)
        assertEquals(egp("6000"), f.store.readStored().balanceOf(f.cash))
        // Nothing is due before the first row, so the interest is not owed yet: the principal is.
        assertEquals(egp("1000"), f.store.readStored().loanOutstanding(loan, issued))
        // Past the first row's date its interest is owed too, so the figure moves.
        assertTrue(f.store.readStored().loanOutstanding(loan, LocalDate.of(2026, 12, 2)) > egp("1000"))
    }

    @Test
    fun `the list puts an open loan before a settled one and orders by the next row due`() {
        val f = seed()
        val first = LoanFlow.create(f.store, form(f), now, com.instinctappsv8.koshari.ledger.newId()).getOrThrow()
        val second = LoanFlow.create(
            f.store,
            form(f) { copy(principalText = "500", firstDueDate = LocalDate.of(2027, 3, 1)) },
            now.plusSeconds(1),
            com.instinctappsv8.koshari.ledger.newId(),
        ).getOrThrow()
        val rows = LoansView.rows(f.store.readStored(), listOf(second, first), accounts(f), issued)
        assertEquals(listOf(first.id, second.id), rows.map { it.loan.id })
        assertEquals(LocalDate.of(2026, 12, 1), rows.first().next?.dueDate)
        assertEquals("Car loan", rows.first().accountName)
        // The settled loan is the one with the EARLIER due date, so the order can only stay this way
        // because it is closed. Settling the later loan proved nothing: it sorted last either way, so
        // the assertion passed whichever order the list actually used (issue 447).
        val settled = first.copy(closed = true)
        val withSettled = LoansView.rows(f.store.readStored(), listOf(settled, second), accounts(f), issued)
        assertEquals(listOf(second.id, settled.id), withSettled.map { it.loan.id })
        assertTrue(withSettled.last().loan.closed)
    }

    @Test
    fun `a fixed interest amount is carried as the loan's own interest`() {
        val f = seed()
        val fixed = form(f) { copy(mode = LoanInterestMode.FIXED, fixedText = "75", timing = InterestTiming.ALL_LAST) }
        assertEquals(emptyList<LoanError>(), LoanFlow.validate(fixed, accounts(f), categories(f)))
        val loan: Loan = LoanFlow.create(f.store, fixed, now, com.instinctappsv8.koshari.ledger.newId()).getOrThrow()
        assertEquals(egp("75"), loan.interestTotal)
        assertEquals(egp("75"), loan.rows.last().interestDue)
        assertEquals(egp("0"), loan.rows.first().interestDue)
    }

    @Test
    fun `a rate typed on an Arabic keyboard is the same rate`() {
        val f = seed()
        val arabic = form(f) { copy(rateText = "\u0661\u0660\u066B\u0665", yearsText = "\u0661") }
        assertEquals(emptyList<LoanError>(), LoanFlow.validate(arabic, accounts(f), categories(f)))
        val loan = LoanFlow.create(f.store, arabic, now, com.instinctappsv8.koshari.ledger.newId()).getOrThrow()
        // 10.5% of 1000 over one year is 105, whatever digits it was typed in.
        assertEquals(egp("105"), loan.interestTotal)
    }

    @Test
    fun `paying a row whose interest is due recognises the interest and leaves the card at zero`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, form(f) { copy(countText = "1") }, now, com.instinctappsv8.koshari.ledger.newId()).getOrThrow()
        // One row, due on 1 December: by the 19th its interest is owed, and the screen must post it
        // before the payment or the liability would be short by the interest and no expense at all.
        val due = LocalDate.of(2026, 12, 19)
        val owed = f.store.readStored().loanOutstanding(loan, due)
        assertEquals(egp("1100"), owed)
        val paid = LoanFlow.pay(f.store, loan.id, owed, f.cash, due, now).getOrThrow()
        // A loan paid to its last row is complete; only an early payoff marks it closed.
        assertTrue(paid.rows.all { it.complete })
        assertEquals(egp("0"), f.store.readStored().loanOutstanding(paid, due))
        assertEquals(egp("0"), f.store.readStored().balanceOf(f.card))
        val interestExpense = f.store.readStored().events
            .filter { it.kind == com.instinctappsv8.koshari.ledger.EventKind.EXPENSE }
            .flatMap { it.legs }
            .filter { leg -> leg.categoryId == "interest" }
            .fold(0L) { acc, leg -> acc + leg.amount.minor }
        assertEquals(10_000L, interestExpense)
    }

    @Test
    fun `a payoff settles against the quote the lender gave, not the schedule`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, form(f) { copy(countText = "1") }, now, com.instinctappsv8.koshari.ledger.newId()).getOrThrow()
        val due = LocalDate.of(2026, 12, 19)
        val quote = egp("1150")
        val settled = LoanFlow.payoff(f.store, loan.id, quote, f.cash, due, now).getOrThrow()
        assertTrue(settled.closed)
        assertEquals(egp("0"), f.store.readStored().balanceOf(f.card))
    }

    @Test
    fun `the interest due on a row is named once, and not again after it is recognised`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, form(f) { copy(countText = "2") }, now, com.instinctappsv8.koshari.ledger.newId()).getOrThrow()
        val due = LocalDate.of(2026, 12, 19)
        assertEquals(1, LoanFlow.dueInterestRows(loan, due).size)
        val after = LoanFlow.pay(f.store, loan.id, egp("100"), f.cash, due, now).getOrThrow()
        assertEquals(0, LoanFlow.dueInterestRows(after, due).size)
    }

    @Test
    fun `saving the same form twice is refused by the ledger, so one principal is posted`() {
        val f = seed()
        val id = com.instinctappsv8.koshari.ledger.newId()
        val first = LoanFlow.create(f.store, form(f), now, id).getOrThrow()
        assertEquals(id, first.id)
        val second = LoanFlow.create(f.store, form(f), now.plusSeconds(1), id)
        assertTrue(second.isFailure)
        assertEquals(1, f.store.loadLoans().size)
        assertEquals(egp("6000"), f.store.readStored().balanceOf(f.cash))
    }

    /**
     * A restored schedule can hold a row whose interest was paid but never posted, because the paid
     * amount and the recognition flag are stored separately. The payoff refuses to close a loan in
     * that state, so the catch-up has to post the missing expense first - and it does, so the loan
     * closes without another payment and the expense lands.
     */
    @Test
    fun `a payoff recognises interest that was paid but never posted, then closes the loan`() {
        val f = seed()
        val loan = LoanFlow.create(
            f.store, form(f) { copy(countText = "1") }, now, com.instinctappsv8.koshari.ledger.newId(),
        ).getOrThrow()
        val due = LocalDate.of(2026, 12, 1)
        // Paid in full on the due date without recognising the row's interest first.
        val paid = PayLoan(f.store)(loan.id, egp("1100"), f.cash, due, now.plusSeconds(60))
        assertTrue(paid.rows.single().complete)
        assertFalse(paid.rows.single().interestRecognised)

        val closed = LoanFlow.payoff(
            f.store, loan.id, Money.zero(Currency.EGP), f.cash, due, now.plusSeconds(120),
        ).getOrThrow()

        assertTrue(closed.closed)
        assertTrue(f.store.loadLoans().single().rows.single().interestRecognised)
        assertEquals(1, f.store.readStored().events.count { it.kind == EventKind.EXPENSE })
    }

    @Test
    fun `a category that holds others is not offered for interest and is refused if chosen`() {
        val f = seed()
        f.store.saveCategories(listOf(Category("car", "Car", CategoryKind.EXPENSE, parentId = "interest")))
        val all = f.store.readStored().categories.values.toList()
        assertTrue(LoanFlow.interestCategories(all).none { it.id == "interest" })
        assertTrue(LoanFlow.interestCategories(all).any { it.id == "car" })
        val container = form(f) { copy(interestCategoryId = "interest") }
        assertTrue(LoanFlow.validate(container, accounts(f), all).contains(LoanError.CATEGORY_IS_CONTAINER))
    }

    @Test
    fun `a category the spending report leaves out is not offered for interest and is refused if chosen`() {
        val f = seed()
        f.store.saveCategories(listOf(
            Category("transfer-fee", "Transfer fee", CategoryKind.EXPENSE, countsAsSpending = false),
        ))
        val all = f.store.readStored().categories.values.toList()
        // Offering it would take the interest out of every spending report while the loan still
        // owed it, and nothing the user does later repairs that.
        assertTrue(LoanFlow.interestCategories(all).none { it.id == "transfer-fee" })
        val refused = form(f) { copy(interestCategoryId = "transfer-fee") }
        assertTrue(LoanFlow.validate(refused, accounts(f), all).contains(LoanError.CATEGORY_NOT_SPENDING))
    }

    @Test
    fun `the pickers leave out the accounts a personal debt opened for itself`() {
        val f = seed()
        // A personal debt opens its own tracking account, and only that debt may post to it.
        val tracking = AddAccount(f.store)("Sara", AccountKind.CASH, egp("0"), "opening", issued, now).id
        val debt = com.instinctappsv8.koshari.domain.LendMoney(f.store)(
            "Sara", tracking, f.cash, egp("50"), issued, now,
        )
        val bound = LoanFlow.boundAccountIds(f.store.loadDebts())
        assertEquals(setOf(tracking), bound)
        val all = f.store.readStored().accounts.values.toList()
        assertTrue(LoanFlow.loanAccounts(all, bound).none { it.id == tracking })
        assertTrue(LoanFlow.fundingAccounts(all, bound).none { it.id == tracking })
        // Without the bound set both pickers would offer it, which is the defect this guards.
        assertTrue(LoanFlow.fundingAccounts(all).any { it.id == tracking })
    }

    @Test
    fun `reading the loans recognises the interest that has come due, once`() {
        val f = seed()
        LoanFlow.create(f.store, form(f) { copy(countText = "2") }, now, com.instinctappsv8.koshari.ledger.newId()).getOrThrow()
        // A date past every row, so the read has everything to catch up and nothing is left half done.
        val due = LocalDate.of(2027, 6, 1)
        // The catch-up is the read boundary's now, so reading the ledger is what recognises it.
        val interestAfterRead = f.store.loadAsOf(due).events.count { it.note == "Loan interest" }
        assertTrue(interestAfterRead > 0)
        assertEquals(0, LoanFlow.dueInterestRows(f.store.loadLoans().single(), due).size)
        // Reading again recognises nothing new: the rows are marked, so each expense is posted once.
        assertEquals(interestAfterRead, f.store.loadAsOf(due).events.count { it.note == "Loan interest" })
    }

    @Test
    fun `a schedule that is fully paid closes at no charge, and a loan that still owes refuses a zero quote`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, form(f) { copy(countText = "1") }, now, com.instinctappsv8.koshari.ledger.newId()).getOrThrow()
        val due = LocalDate.of(2026, 12, 19)
        // A zero quote while the loan still owes would forgive money: refused.
        assertTrue(LoanFlow.payoff(f.store, loan.id, Money.zero(Currency.EGP), f.cash, due, now).isFailure)
        val paid = LoanFlow.pay(f.store, loan.id, f.store.readStored().loanOutstanding(loan, due), f.cash, due, now).getOrThrow()
        assertTrue(paid.rows.all { it.complete })
        val adjustmentsBefore = f.store.readStored().events.count { it.kind == com.instinctappsv8.koshari.ledger.EventKind.ADJUSTMENT }
        val closed = LoanFlow.payoff(f.store, loan.id, Money.zero(Currency.EGP), f.cash, due, now).getOrThrow()
        assertTrue(closed.closed)
        // Nothing was posted to close it: no adjustment, no expense, no charge the lender never made.
        assertEquals(adjustmentsBefore, f.store.readStored().events.count { it.kind == com.instinctappsv8.koshari.ledger.EventKind.ADJUSTMENT })
        assertEquals(egp("0"), f.store.readStored().loanOutstanding(f.store.loadLoans().single(), due))
    }

    /** The list only offers what the ledger will accept: liability accounts for the loan, others for the money. */
    @Test
    fun `the form offers the right accounts on each side`() {
        val f = seed()
        val all: List<Account> = accounts(f)
        assertEquals(listOf(f.card), LoanFlow.loanAccounts(all).map { it.id })
        assertEquals(listOf(f.cash), LoanFlow.fundingAccounts(all).map { it.id })
        assertEquals(listOf("Interest"), LoanFlow.interestCategories(categories(f)).map { it.name })
    }
}
