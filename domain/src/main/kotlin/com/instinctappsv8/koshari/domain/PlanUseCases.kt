package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.FeeMode
import com.instinctappsv8.koshari.plans.InstalmentPlan
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.LoanInterest
import com.instinctappsv8.koshari.plans.createInstalmentPlan
import com.instinctappsv8.koshari.plans.disburseLoan
import com.instinctappsv8.koshari.plans.payInstalment
import com.instinctappsv8.koshari.plans.payLoan
import com.instinctappsv8.koshari.plans.payoffLoan
import com.instinctappsv8.koshari.plans.recogniseInstalmentFee
import com.instinctappsv8.koshari.plans.recogniseLoanInterest
import java.time.Instant
import java.time.LocalDate

/**
 * Plan use cases (docs/03 3.2, layer 4). Each loads the ledger and the plan
 * from the repository, applies the core-plans operation (so every policy
 * guard and the snapshot staleness check apply), and commits the posting and
 * the updated plan in ONE transaction through the repository port.
 *
 * Plans are value snapshots: the loaded plan's snapshotVersion must match the
 * ledger's, and the returned plan carries the bumped version, so a use case
 * always works from a fresh repository read, never a caller-held copy.
 */

private val Ledger.planWatermark: Int get() = events.size - 1

class DisburseLoan(private val repo: LedgerRepository) {
    operator fun invoke(
        loanAccountId: String,
        fundingAccountId: String,
        interestCategoryId: String,
        principal: Money,
        interest: LoanInterest,
        timing: InterestTiming,
        count: Int,
        firstDueDate: LocalDate,
        date: LocalDate,
        createdAt: Instant,
        loanId: String = com.instinctappsv8.koshari.ledger.newId(),
    ): Loan {
        val ledger = repo.readStored()
        val watermark = ledger.planWatermark
        val loan = ledger.disburseLoan(
            loanAccountId, fundingAccountId, interestCategoryId, principal,
            interest, timing, count, firstDueDate, date, createdAt, loanId,
        )
        repo.savePostingWithLoan(ledger, watermark, loan, expectedVersion = 0)
        return loan
    }
}

class PayLoan(private val repo: LedgerRepository) {
    operator fun invoke(
        loanId: String,
        amount: Money,
        fundingAccountId: String,
        date: LocalDate,
        createdAt: Instant,
        /** The payment's own id, so a retry of the same attempt cannot move the money twice. */
        paymentId: String = com.instinctappsv8.koshari.ledger.newId(),
    ): Loan {
        val ledger = repo.readStored()
        val loan = repo.loadLoans().firstOrNull { it.id == loanId }
            ?: throw IllegalArgumentException("unknown loan $loanId")
        // The ledger already holds this payment: the first attempt landed and its acknowledgement
        // never reached the screen, so the person is retrying something that is recorded. Nothing is
        // posted and the loan comes back as it now stands, rather than reporting an error for
        // tapping Save twice.
        //
        // Only the payment this attempt actually made counts. The same id arriving with another
        // loan, another amount or another account is a different payment wearing a used id, and
        // acknowledging that would tell the person their money moved when it did not.
        when (repo.answerPaymentAttempt(paymentId, loan.loanAccountId, fundingAccountId, amount, loan.id)) {
            // The payment is in the ledger, so the loan is re-read rather than returned as it was
            // read before the answer: the copy in hand predates the payment it is acknowledging, and
            // handing it back would tell the caller the money is recorded while showing the balance
            // from before it moved.
            is PaymentAttemptAnswer.Recorded ->
                return repo.loadLoans().firstOrNull { it.id == loanId } ?: loan
            is PaymentAttemptAnswer.HeldByAnotherPayment -> throw PaymentIdTakenByAnotherPayment(paymentId)
            PaymentAttemptAnswer.NotRecorded -> Unit
        }
        val watermark = ledger.planWatermark
        val updated = ledger.payLoan(loan, amount, fundingAccountId, date, createdAt, paymentId)
        repo.savePostingWithLoan(ledger, watermark, updated, expectedVersion = loan.snapshotVersion)
        return updated
    }
}

class PayoffLoan(private val repo: LedgerRepository) {
    operator fun invoke(
        loanId: String,
        quotedAmount: Money,
        fundingAccountId: String,
        date: LocalDate,
        createdAt: Instant,
    ): Loan {
        val ledger = repo.readStored()
        val loan = repo.loadLoans().firstOrNull { it.id == loanId }
            ?: throw IllegalArgumentException("unknown loan $loanId")
        val watermark = ledger.planWatermark
        val updated = ledger.payoffLoan(loan, quotedAmount, fundingAccountId, date, createdAt)
        repo.savePostingWithLoan(ledger, watermark, updated, expectedVersion = loan.snapshotVersion)
        return updated
    }
}

/** What the ledger says about an attempt that may or may not have landed. */
sealed interface LoanPaymentReconciliation {
    /** The payment is recorded: the loan is as the ledger holds it, and the attempt is finished. */
    data class Recorded(val loan: Loan) : LoanPaymentReconciliation

    /** Nothing was recorded under that id, so the attempt is simply abandoned. */
    data class NotRecorded(val loan: Loan) : LoanPaymentReconciliation

    /**
     * The ledger holds that id for a different payment. This attempt can never settle under it: the
     * id is occupied, so it has to move to a new one rather than be reused.
     */
    data class IdTakenByAnotherPayment(val loan: Loan) : LoanPaymentReconciliation
}

/**
 * Settles an unresolved payment attempt against the ledger.
 *
 * It resolves by id and by the terms the attempt was made for, and it never applies the limit that
 * governs a *new* payment: that limit exists to stop money leaving, not to stop the app admitting a
 * payment that already left. A committed payment whose amount is now above what the loan still owes
 * must still reconcile, or the person is left holding a payment the screen cannot acknowledge.
 */
class ReconcileLoanPayment(private val repo: LedgerRepository) {
    /**
     * Settles the attempt made under [paymentId] against the ledger.
     *
     * The caller supplies the id and nothing else. It used to supply the terms too, which meant the
     * screen had to keep them in a file it also wrote and compare them here; the terms now come from
     * the event the ledger wrote, so an attempt is settled from one authority instead of two
     * (issue 427). A payment recorded on this loan is the attempt: it is acknowledged rather than
     * abandoned, which is what the reconcile read that runs before the commit must not undo.
     */
    operator fun invoke(loanId: String, paymentId: String): LoanPaymentReconciliation {
        val loan = repo.loadLoans().firstOrNull { it.id == loanId }
            ?: throw IllegalArgumentException("unknown loan $loanId")
        val recorded = repo.recordedPayment(paymentId)
            ?: return LoanPaymentReconciliation.NotRecorded(loan)
        return when {
            // A transfer that credited this loan is this payment, whatever the screen was showing
            // when it asked: the amount and the source are the ledger's own record of them.
            // The terms must also state an amount: the ledger reads both legs, and a payment whose
            // credit and debit do not agree - another currency, or a leg this build cannot read -
            // states none. Nothing settles on terms that do not state what moved.
            recorded.kind == com.instinctappsv8.koshari.ledger.EventKind.TRANSFER &&
                recorded.terms.creditedAccountId == loan.loanAccountId &&
                recorded.terms.amount != null &&
                // The account is not enough to name the loan: one account can carry several, so the
                // loan the payment was recorded for is compared too (issue 434).
                loanIdAgrees(recorded.terms.loanId, loanId, repo.loadLoans().map { it.id }.toSet()) ->
                // The loan as the ledger holds it now, not the copy read before the payment: the
                // caller is told the attempt is recorded, so it must not be handed a balance from
                // before the money moved (issue 434).
                LoanPaymentReconciliation.Recorded(
                    repo.loadLoans().firstOrNull { it.id == loanId } ?: loan,
                )
            // The id is in use by something that is not this payment: reusing it would let a later
            // payment of the same amount be acknowledged without posting.
            else -> LoanPaymentReconciliation.IdTakenByAnotherPayment(loan)
        }
    }
}

class RecogniseLoanInterest(private val repo: LedgerRepository) {
    operator fun invoke(loanId: String, rowId: String, createdAt: Instant): Loan {
        val ledger = repo.readStored()
        val loan = repo.loadLoans().firstOrNull { it.id == loanId }
            ?: throw IllegalArgumentException("unknown loan $loanId")
        val watermark = ledger.planWatermark
        val updated = ledger.recogniseLoanInterest(loan, rowId, createdAt)
        repo.savePostingWithLoan(ledger, watermark, updated, expectedVersion = loan.snapshotVersion)
        return updated
    }
}

class CreateInstalmentPlan(private val repo: LedgerRepository) {
    operator fun invoke(
        paylaterAccountId: String,
        purchaseCategoryId: String,
        financeChargeCategoryId: String,
        price: Money,
        feeMode: FeeMode,
        count: Int,
        firstDueDate: LocalDate,
        purchaseDate: LocalDate,
        createdAt: Instant,
        downPayment: Money = Money.zero(price.currency),
        downPaymentAccountId: String? = null,
    ): InstalmentPlan {
        val ledger = repo.readStored()
        val watermark = ledger.planWatermark
        val plan = ledger.createInstalmentPlan(
            paylaterAccountId, purchaseCategoryId, financeChargeCategoryId,
            price, feeMode, count, firstDueDate, purchaseDate, createdAt,
            downPayment, downPaymentAccountId,
        )
        repo.savePostingWithInstalmentPlan(ledger, watermark, plan, expectedVersion = 0)
        return plan
    }
}

class PayInstalment(private val repo: LedgerRepository) {
    operator fun invoke(
        planId: String,
        amount: Money,
        fundingAccountId: String,
        date: LocalDate,
        createdAt: Instant,
    ): InstalmentPlan {
        val ledger = repo.readStored()
        val plan = repo.loadInstalmentPlans().firstOrNull { it.id == planId }
            ?: throw IllegalArgumentException("unknown instalment plan $planId")
        val watermark = ledger.planWatermark
        val updated = ledger.payInstalment(plan, amount, fundingAccountId, date, createdAt)
        repo.savePostingWithInstalmentPlan(ledger, watermark, updated, expectedVersion = plan.snapshotVersion)
        return updated
    }
}

class RecogniseInstalmentFee(private val repo: LedgerRepository) {
    operator fun invoke(planId: String, rowId: String, createdAt: Instant): InstalmentPlan {
        val ledger = repo.readStored()
        val plan = repo.loadInstalmentPlans().firstOrNull { it.id == planId }
            ?: throw IllegalArgumentException("unknown instalment plan $planId")
        val watermark = ledger.planWatermark
        val updated = ledger.recogniseInstalmentFee(plan, rowId, createdAt)
        repo.savePostingWithInstalmentPlan(ledger, watermark, updated, expectedVersion = plan.snapshotVersion)
        return updated
    }
}
