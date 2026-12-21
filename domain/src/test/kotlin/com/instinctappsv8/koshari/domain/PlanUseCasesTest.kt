@file:OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)

package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.IssuedState
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.FeeMode
import com.instinctappsv8.koshari.plans.InstalmentPlan
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.LoanInterest
import com.instinctappsv8.koshari.plans.loanOutstanding
import com.instinctappsv8.koshari.plans.payLoan
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The plan-twin of UseCasesTest's fake: an in-memory LedgerRepository that
 * mirrors LedgerStore's plan contract. load() restores through Ledger.restore
 * WITH the persisted snapshot versions, the plan saves enforce the caller
 * watermark, and a save that fails before its commit point leaves the store
 * untouched. Records calls so tests can prove failure atomicity.
 */
private class FakePlanRepository : LedgerRepository {
    val accounts = mutableMapOf<String, Account>()
    val categories = mutableMapOf<String, Category>()
    private val events = mutableListOf<LedgerEvent>()
    private val reversed = mutableSetOf<String>()
    private val protectedIds = mutableSetOf<String>()
    private val loans = mutableMapOf<String, Loan>()
    private val plans = mutableMapOf<String, InstalmentPlan>()
    private val snapshotVersions = mutableMapOf<String, Int>()
    val openingEventIds = mutableMapOf<String, String>()
    var saveWithLoanCalls = 0
        private set
    var saveWithPlanCalls = 0
        private set
    var lastWatermark: Int? = null
        private set

    /** One-shot test hook: the next plan save throws after the watermark
     * check, before the commit point (Room would roll the transaction back). */
    var failNextPlanSave = false

    override fun readStored(): Ledger = Ledger.restoreWithIssuedStates(
        accounts, categories, events.toList(), reversed.toSet(), protectedIds.toSet(),
        snapshotVersions.toMap(),
        // Mirrors LedgerStore.load: the stored loan/plan rows are the issued state.
        (loans.values.map { it.id to IssuedState(it.snapshotVersion, it.copy(snapshotVersion = 0)) } +
            plans.values.map { it.id to IssuedState(it.snapshotVersion, it.copy(snapshotVersion = 0)) }).toMap(),
        emptyMap(),
    )

    override fun savePosting(ledger: Ledger, fromSeqExclusive: Int) {
        lastWatermark = fromSeqExclusive
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        commit(ledger)
    }

    /**
     * The fake commits everything at once anyway, but it mirrors the contract: the categories are
     * part of the same write, so a rejected watermark leaves none of them behind.
     */
    override fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
        newCategories: Collection<Category>,
    ) {
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        saveCategories(newCategories)
        saveAccountWithOpening(account, openingEventId, ledger, fromSeqExclusive)
    }

    override fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
    ) {
        accounts[account.id] = account
        if (openingEventId != null) openingEventIds[account.id] = openingEventId
        savePosting(ledger, fromSeqExclusive)
    }

    override fun saveAccounts(accounts: Collection<Account>, openingEventIds: Map<String, String>) {
        accounts.forEach { this.accounts[it.id] = it }
        this.openingEventIds.putAll(openingEventIds)
    }

    override fun saveCategories(categories: Collection<Category>) {
        categories.forEach { this.categories[it.id] = it }
    }

    override fun loadLoans(): List<Loan> = loans.values.toList()

    override fun loadInstalmentPlans(): List<InstalmentPlan> = plans.values.toList()

    override fun savePostingWithLoan(
        ledger: Ledger,
        fromSeqExclusive: Int,
        loan: Loan,
        expectedVersion: Int?,
    ) {
        lastWatermark = fromSeqExclusive
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        if (failNextPlanSave) {
            failNextPlanSave = false
            throw IllegalStateException("simulated mid-transaction failure")
        }
        commit(ledger)
        loans[loan.id] = loan
        snapshotVersions[loan.id] = loan.snapshotVersion
        saveWithLoanCalls++
    }

    override fun savePostingWithInstalmentPlan(
        ledger: Ledger,
        fromSeqExclusive: Int,
        plan: InstalmentPlan,
        expectedVersion: Int?,
    ) {
        lastWatermark = fromSeqExclusive
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        if (failNextPlanSave) {
            failNextPlanSave = false
            throw IllegalStateException("simulated mid-transaction failure")
        }
        commit(ledger)
        plans[plan.id] = plan
        snapshotVersions[plan.id] = plan.snapshotVersion
        saveWithPlanCalls++
    }

    /** The commit point: everything before this line is rolled back by a failure. */
    private fun commit(ledger: Ledger) {
        events.clear()
        events.addAll(ledger.events)
        reversed.clear()
        reversed.addAll(ledger.persistedReversedEventIds)
        protectedIds.clear()
        protectedIds.addAll(ledger.persistedProtectedEventIds)
    }

    fun eventCount(): Int = events.size
}

class PlanUseCasesTest {
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val card = Account("acc-card", "Card", AccountKind.CARD)
    private val valu = Account("acc-valu", "ValU", AccountKind.PAYLATER)
    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val interest = Category("cat-int", "Loan interest", CategoryKind.EXPENSE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)

    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun seededRepo(): FakePlanRepository {
        val repo = FakePlanRepository()
        repo.saveAccounts(listOf(cash, card, valu, bank))
        repo.saveCategories(listOf(interest, food))
        return repo
    }

    /** The P-06 loan through the use case: 12,000.00, 12 months, fixed 1,200.00 spread evenly. */
    private fun disburseStandardLoan(repo: FakePlanRepository): Loan = DisburseLoan(repo)(
        loanAccountId = card.id,
        fundingAccountId = cash.id,
        interestCategoryId = interest.id,
        principal = egp("12000.00"),
        interest = LoanInterest.Fixed(egp("1200.00")),
        timing = InterestTiming.SPREAD_EVENLY,
        count = 12,
        firstDueDate = LocalDate.of(2026, 2, 1),
        date = LocalDate.of(2026, 1, 10),
        createdAt = tick(1),
    )

    @Test
    fun `disburse recognise and pay a loan through the use cases`() {
        val repo = seededRepo()

        val loan = disburseStandardLoan(repo)
        assertEquals(1, repo.saveWithLoanCalls)
        assertEquals(1, repo.loadLoans().single().snapshotVersion)
        assertEquals(12, loan.rows.size)
        assertEquals(egp("1000.00"), loan.rows[0].principalDue)

        RecogniseLoanInterest(repo)(loan.id, loan.rows[0].id, tick(10))
        val paid = PayLoan(repo)(loan.id, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(11))

        assertEquals(3, repo.saveWithLoanCalls)
        val persisted = repo.loadLoans().single()
        assertEquals(paid.snapshotVersion, persisted.snapshotVersion)
        assertEquals(egp("100.00"), persisted.rows[0].paidInterest)
        assertEquals(egp("1000.00"), persisted.rows[0].paidPrincipal)
        assertTrue(persisted.rows[0].complete)
        val ledger = repo.readStored()
        assertEquals(egp("12000.00") - egp("1100.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("100.00"), ledger.spendingByCategory()[interest.id])
    }

    /**
     * A payment retried under the id it already used is the same payment arriving twice: the first
     * attempt landed and the screen never heard, so nothing is posted again and the loan comes back
     * as it stands rather than reporting an error for tapping Save twice (issue 426).
     */
    @Test
    fun `a payment retried under the same id posts once and does not fail`() {
        val repo = seededRepo()
        val loan = disburseStandardLoan(repo)
        RecogniseLoanInterest(repo)(loan.id, loan.rows[0].id, tick(10))
        val paymentId = com.instinctappsv8.koshari.ledger.newId()

        val first = PayLoan(repo)(
            loan.id, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(11), paymentId,
        )
        val eventsAfterFirst = repo.readStored().events.size
        val callsAfterFirst = repo.saveWithLoanCalls

        // The retry, as a recreated screen would make it.
        val retried = PayLoan(repo)(
            loan.id, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(12), paymentId,
        )

        assertEquals(eventsAfterFirst, repo.readStored().events.size)
        assertEquals(callsAfterFirst, repo.saveWithLoanCalls)
        assertEquals(first.snapshotVersion, retried.snapshotVersion)
        assertEquals(egp("12000.00") - egp("1100.00"), repo.readStored().balanceOf(cash.id))
        assertTrue(repo.loadLoans().single().rows[0].complete)
    }

    /**
     * An attempt the ledger holds still settles when the loan can no longer absorb it: the limit that
     * refuses a new payment must not decide whether the app admits one that already left. After the
     * payment landed the loan owes less than the payment, which is exactly the state a screen that
     * lost its acknowledgement finds the loan in.
     */
    @Test
    fun `an attempt settles even when its amount exceeds what the loan now owes`() {
        val repo = seededRepo()
        // A loan one payment can settle, so the recorded payment is larger than what is left of it.
        val loan = DisburseLoan(repo)(
            loanAccountId = card.id,
            fundingAccountId = cash.id,
            interestCategoryId = interest.id,
            principal = egp("1000.00"),
            interest = LoanInterest.Fixed(egp("100.00")),
            timing = InterestTiming.SPREAD_EVENLY,
            count = 1,
            firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 10),
            createdAt = tick(1),
        )
        val paymentId = com.instinctappsv8.koshari.ledger.newId()
        val date = LocalDate.of(2026, 2, 1)
        PayLoan(repo)(loan.id, egp("1100.00"), cash.id, date, tick(11), paymentId)

        val outstanding = repo.readStored().loanOutstanding(repo.loadLoans().single(), date)
        assertTrue(egp("1100.00") > outstanding, "the payment must exceed what is left, or this proves nothing")

        assertTrue(ReconcileLoanPayment(repo)(loan.id, paymentId) is LoanPaymentReconciliation.Recorded)

        // The id belongs to this loan's payment and to nothing else: asked about another loan, the
        // same id is an id the ledger holds for a different payment.
        val otherLoan = DisburseLoan(repo)(
            loanAccountId = valu.id,
            fundingAccountId = cash.id,
            interestCategoryId = interest.id,
            principal = egp("500.00"),
            interest = LoanInterest.Fixed(egp("50.00")),
            timing = InterestTiming.SPREAD_EVENLY,
            count = 1,
            firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 10),
            createdAt = tick(12),
        )
        assertTrue(
            ReconcileLoanPayment(repo)(otherLoan.id, paymentId)
                is LoanPaymentReconciliation.IdTakenByAnotherPayment,
        )
    }

    /**
     * An id the ledger holds only acknowledges the payment it actually recorded. The same id with a
     * different amount, or from a different account, is a different payment wearing a used id:
     * acknowledging that would tell the person their money moved when it did not, so it is refused
     * instead (issue 426). Scoping an id to its loan is the screen's job - the pending id is kept
     * per loan - because two loans can share the account the payment touches.
     */
    @Test
    fun `a payment id used with different terms is refused rather than acknowledged`() {
        val repo = seededRepo()
        val loan = disburseStandardLoan(repo)
        RecogniseLoanInterest(repo)(loan.id, loan.rows[0].id, tick(10))
        val paymentId = com.instinctappsv8.koshari.ledger.newId()
        PayLoan(repo)(loan.id, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(11), paymentId)
        val eventsAfterFirst = repo.readStored().events.size

        // The same id for a different amount, and the same id from a different account. Both are
        // refused by type rather than by a message: the ledger says the id is held by another payment.
        assertFailsWith<PaymentIdTakenByAnotherPayment> {
            PayLoan(repo)(loan.id, egp("500.00"), cash.id, LocalDate.of(2026, 2, 1), tick(12), paymentId)
        }
        assertFailsWith<PaymentIdTakenByAnotherPayment> {
            PayLoan(repo)(loan.id, egp("1100.00"), bank.id, LocalDate.of(2026, 2, 1), tick(12), paymentId)
        }
        assertEquals(eventsAfterFirst, repo.readStored().events.size)
    }

    /**
     * The fourth finding, asserted rather than described: a reconcile that reads the ledger before a
     * payment commits, and the payment committing after that read, is answered as recorded with the
     * terms the ledger holds. It is never treated as abandoned, and it is never answered from the
     * terms the screen kept, because the screen no longer keeps any (issue 427, and the failure #430
     * exists for).
     */
    @Test
    fun `a payment that commits after the reconcile read is answered as recorded, never abandoned`() {
        val repo = seededRepo()
        val loan = disburseStandardLoan(repo)
        RecogniseLoanInterest(repo)(loan.id, loan.rows[0].id, tick(10))
        val paymentId = com.instinctappsv8.koshari.ledger.newId()
        // The reconcile runs while the commit is still in flight: the ledger holds nothing under the
        // id yet, so the attempt is not recorded - but its id is kept, not thrown away.
        assertTrue(ReconcileLoanPayment(repo)(loan.id, paymentId) is LoanPaymentReconciliation.NotRecorded)

        // The payment commits underneath the attempt.
        PayLoan(repo)(loan.id, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(11), paymentId)

        // Asked again, the ledger answers as recorded, and the terms are the ones it wrote itself.
        assertTrue(ReconcileLoanPayment(repo)(loan.id, paymentId) is LoanPaymentReconciliation.Recorded)
        val answer = repo.answerPaymentAttempt(paymentId, loan.loanAccountId, cash.id, egp("1100.00"))
        assertTrue(answer is PaymentAttemptAnswer.Recorded)
        assertEquals(egp("1100.00"), (answer as PaymentAttemptAnswer.Recorded).terms.amount)
        assertEquals(cash.id, answer.terms.debitedAccountId)
        assertEquals(LocalDate.of(2026, 2, 1), answer.terms.date)
    }

    /**
     * The answered attempt must hand back the loan as the ledger now holds it. A payment that
     * commits between the read and the answer is the case the reload exists for: returning the copy
     * read before the answer would tell the caller the money is recorded while showing the balance
     * from before it moved (issue 436, raised in review of #430).
     */
    @Test
    fun `an answered attempt returns the loan as the ledger holds it, not the copy read before the answer`() {
        val repo = seededRepo()
        val loan = disburseStandardLoan(repo)
        RecogniseLoanInterest(repo)(loan.id, loan.rows[0].id, tick(10))
        val paymentId = com.instinctappsv8.koshari.ledger.newId()
        val date = LocalDate.of(2026, 2, 1)
        // A partial payment lands and is recorded, and its acknowledgement never reaches the screen.
        PayLoan(repo)(loan.id, egp("300.00"), cash.id, date, tick(11), paymentId)

        // The retry reads the ledger, and a second payment commits underneath before the answer comes
        // back. The attempt is still recorded, so the retry acknowledges it rather than posting again.
        val later = object : LedgerRepository by repo {
            override fun answerPaymentAttempt(
                paymentId: String,
                loanAccountId: String,
                fundingAccountId: String,
                amount: com.instinctappsv8.koshari.money.Money,
                loanId: String?,
            ): PaymentAttemptAnswer {
                PayLoan(repo)(loan.id, egp("200.00"), cash.id, date, tick(12), com.instinctappsv8.koshari.ledger.newId())
                return repo.answerPaymentAttempt(paymentId, loanAccountId, fundingAccountId, amount, loanId)
            }
        }
        val answered = PayLoan(later)(loan.id, egp("300.00"), cash.id, date, tick(13), paymentId)

        // The loan that comes back is the one the ledger holds, and it carries the payment that
        // committed during the answer: the 12,000.00 principal and the 100.00 of interest owed on
        // the row that has come due, less the 300.00 and the 200.00 that were paid.
        val stored = repo.loadLoans().single { it.id == loan.id }
        assertEquals(stored.snapshotVersion, answered.snapshotVersion)
        assertEquals(egp("11600.00"), repo.readStored().loanOutstanding(answered, date))
        // And it is not the copy read before the answer, which still showed only the 300.00 paid.
        assertEquals(egp("12100.00"), repo.readStored().loanOutstanding(loan, date))
    }

    @Test
    fun `P-07 payoff quote through the use cases expenses the difference and closes the loan`() {
        val repo = seededRepo()
        val loan = disburseStandardLoan(repo)

        // Pay rows 1-3 in full (recognise + pay 1,100.00 each).
        var minute = 10L
        var current = loan
        repeat(3) { i ->
            RecogniseLoanInterest(repo)(current.id, current.rows[i].id, tick(minute++))
            current = PayLoan(repo)(
                current.id, egp("1100.00"), cash.id, current.rows[i].dueDate, tick(minute++),
            )
        }
        assertEquals(egp("-9000.00"), repo.readStored().balanceOf(card.id))

        // Lender quotes 9,300.00 to close: interest expense 300.00 on top of the 300.00 recognised.
        val closed = PayoffLoan(repo)(current.id, egp("9300.00"), cash.id, LocalDate.of(2026, 5, 1), tick(minute))

        assertTrue(closed.closed)
        assertTrue(repo.loadLoans().single().closed)
        val ledger = repo.readStored()
        assertEquals(egp("0.00"), ledger.balanceOf(card.id))
        assertEquals(egp("600.00"), ledger.spendingByCategory()[interest.id])
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `create recognise and pay an instalment plan through the use cases`() {
        val repo = seededRepo()

        val plan = CreateInstalmentPlan(repo)(
            paylaterAccountId = valu.id,
            purchaseCategoryId = food.id,
            financeChargeCategoryId = interest.id,
            price = egp("6000.00"),
            feeMode = FeeMode.Fixed(egp("600.00")),
            count = 6,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 1),
            createdAt = t0,
        )
        assertEquals(1, repo.saveWithPlanCalls)
        assertEquals(6, plan.rows.size)

        RecogniseInstalmentFee(repo)(plan.id, plan.rows[0].id, tick(1))
        val paid = PayInstalment(repo)(
            plan.id, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(2),
        )

        assertEquals(3, repo.saveWithPlanCalls)
        val persisted = repo.loadInstalmentPlans().single()
        assertEquals(paid.snapshotVersion, persisted.snapshotVersion)
        assertTrue(persisted.rows[0].feeRecognised)
        assertEquals(egp("100.00"), persisted.rows[0].paidFee)
        assertEquals(egp("1000.00"), persisted.rows[0].paidPrincipal)
        assertTrue(persisted.rows[0].settled)
        val ledger = repo.readStored()
        assertEquals(egp("6000.00") + egp("100.00"), ledger.spendingByCategory().values.fold(Money.zero(Currency.EGP)) { acc, m -> acc + m })
        assertEquals(egp("-5000.00"), ledger.balanceOf(valu.id))
    }

    @Test
    fun `a stale plan copy cannot pay after a reload through the repository`() {
        val repo = seededRepo()
        val stale = disburseStandardLoan(repo)

        // The restart scenario: the use case always works from a fresh read.
        val paid = PayLoan(repo)(stale.id, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1))
        assertEquals(egp("1000.00"), repo.loadLoans().single().rows[0].paidPrincipal)

        // The pre-payment copy is now stale: posting from it is rejected.
        val ledger = repo.readStored()
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(stale, egp("100.00"), cash.id, LocalDate.of(2026, 3, 1), tick(2))
        }
        assertEquals(paid.snapshotVersion, repo.loadLoans().single().snapshotVersion)
    }

    @Test
    fun `a failing plan save leaves the store untouched`() {
        val repo = seededRepo()
        val loan = disburseStandardLoan(repo)
        val eventsBefore = repo.eventCount()
        val savesBefore = repo.saveWithLoanCalls

        repo.failNextPlanSave = true
        assertFailsWith<IllegalStateException> {
            PayLoan(repo)(loan.id, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1))
        }

        assertEquals(eventsBefore, repo.eventCount())
        assertEquals(savesBefore, repo.saveWithLoanCalls)
        assertEquals(egp("0.00"), repo.loadLoans().single().rows[0].paidPrincipal)
        assertEquals(egp("-12000.00"), repo.readStored().balanceOf(card.id))
    }

    /** FINDING-10.2: unknown ids fail with the ledger's error contract, not NoSuchElementException. */
    @Test
    fun `unknown loan or plan id throws IllegalArgumentException`() {
        val repo = seededRepo()

        val loanError = assertFailsWith<IllegalArgumentException> {
            PayLoan(repo)("loan-nope", egp("100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1))
        }
        assertTrue(loanError.message!!.contains("unknown loan loan-nope"))
        val planError = assertFailsWith<IllegalArgumentException> {
            PayInstalment(repo)("plan-nope", egp("100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(2))
        }
        assertTrue(planError.message!!.contains("unknown instalment plan plan-nope"))
    }
}
