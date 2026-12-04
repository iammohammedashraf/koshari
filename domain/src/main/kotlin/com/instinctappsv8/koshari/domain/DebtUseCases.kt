package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.CorrectionPreview
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.borrow
import com.instinctappsv8.koshari.plans.correctSettlement
import com.instinctappsv8.koshari.plans.lend
import com.instinctappsv8.koshari.plans.previewCorrection
import com.instinctappsv8.koshari.plans.settleDebt
import com.instinctappsv8.koshari.plans.writeOffDebt
import java.time.Instant
import java.time.LocalDate

/**
 * Debt use cases (P-08, Step 2.2b). Each loads the ledger and the debt from the repository,
 * applies the core-ledger operation (every policy guard and the snapshot staleness check apply)
 * and commits the posting and the updated debt in ONE transaction. A debt is never taken from
 * a caller-held copy: the use case always reads it fresh by id.
 */

private val Ledger.debtWatermark: Int get() = events.size - 1

private fun LedgerRepository.debtById(debtId: String): Debt =
    loadDebts().firstOrNull { it.id == debtId } ?: throw IllegalArgumentException("unknown debt $debtId")

/** Lend [amount] to [counterparty] from [fundingAccountId]; [receivableAccountId] must be a fresh, empty, non-liability account. */
class LendMoney(private val repo: LedgerRepository) {
    operator fun invoke(
        counterparty: String,
        receivableAccountId: String,
        fundingAccountId: String,
        amount: Money,
        date: LocalDate,
        createdAt: Instant,
    ): Debt {
        val ledger = repo.load()
        val watermark = ledger.debtWatermark
        val debt = ledger.lend(counterparty, receivableAccountId, fundingAccountId, amount, date, createdAt)
        repo.savePostingWithDebt(ledger, watermark, debt)
        return debt
    }
}

/** Borrow [amount] from [counterparty] into [receivingAccountId]; [liabilityAccountId] must be a fresh, empty liability account. */
class BorrowMoney(private val repo: LedgerRepository) {
    operator fun invoke(
        counterparty: String,
        liabilityAccountId: String,
        receivingAccountId: String,
        amount: Money,
        date: LocalDate,
        createdAt: Instant,
    ): Debt {
        val ledger = repo.load()
        val watermark = ledger.debtWatermark
        val debt = ledger.borrow(counterparty, liabilityAccountId, receivingAccountId, amount, date, createdAt)
        repo.savePostingWithDebt(ledger, watermark, debt)
        return debt
    }
}

/** A collection (lent) or repayment (borrowed) through an ordinary cash account. Never income or expense. */
class SettleDebt(private val repo: LedgerRepository) {
    operator fun invoke(debtId: String, amount: Money, cashAccountId: String, date: LocalDate, createdAt: Instant): Debt {
        val ledger = repo.load()
        val debt = repo.debtById(debtId)
        val watermark = ledger.debtWatermark
        val updated = ledger.settleDebt(debt, amount, cashAccountId, date, createdAt)
        repo.savePostingWithDebt(ledger, watermark, updated)
        return updated
    }
}

/** Write off part or all of money owed to the user as an expense in [writeOffCategoryId]. Lent debts only. */
class WriteOffDebt(private val repo: LedgerRepository) {
    operator fun invoke(debtId: String, amount: Money, writeOffCategoryId: String, date: LocalDate, createdAt: Instant): Debt {
        val ledger = repo.load()
        val debt = repo.debtById(debtId)
        val watermark = ledger.debtWatermark
        val updated = ledger.writeOffDebt(debt, amount, writeOffCategoryId, date, createdAt)
        repo.savePostingWithDebt(ledger, watermark, updated)
        return updated
    }
}

/** What a correction would do, for the user to read before confirming. Posts nothing. */
class PreviewDebtCorrection(private val repo: LedgerRepository) {
    operator fun invoke(debtId: String, settlementId: String, date: LocalDate, reason: String): CorrectionPreview =
        repo.load().previewCorrection(repo.debtById(debtId), settlementId, date, reason)
}

/**
 * Correct a settlement by a ledger reversal on [shown].date. [shown] is the preview the user
 * confirmed: it is rebuilt from the current state and must be identical (same amounts, later
 * settlements and snapshot version), so a correction never applies to a state the user did not see.
 */
class CorrectDebtSettlement(private val repo: LedgerRepository) {
    operator fun invoke(shown: CorrectionPreview, createdAt: Instant): Debt {
        val ledger = repo.load()
        val debt = repo.debtById(shown.debtId)
        val watermark = ledger.debtWatermark
        val fresh = ledger.previewCorrection(debt, shown.settlementId, shown.date, shown.reason)
        require(fresh == shown) { "the debt changed since the preview; show the correction again" }
        val updated = ledger.correctSettlement(debt, shown, createdAt)
        repo.savePostingWithDebt(ledger, watermark, updated)
        return updated
    }
}

/** One debt as the debts screen needs it. No due date exists in P-08, so there is no overdue state. */
data class DebtSummary(
    val debt: Debt,
    val outstanding: Money,
    val closed: Boolean,
)

class ListDebts(private val repo: LedgerRepository) {
    /** [direction] filters when given; [includeClosed] false hides fully settled debts. Newest first. */
    operator fun invoke(direction: DebtDirection? = null, includeClosed: Boolean = true): List<DebtSummary> =
        repo.loadDebts()
            .filter { direction == null || it.direction == direction }
            .map { DebtSummary(it, it.outstanding, it.outstanding.isZero()) }
            .filter { includeClosed || !it.closed }
            .sortedWith(compareByDescending<DebtSummary> { it.debt.date }.thenBy { it.debt.id })
}
