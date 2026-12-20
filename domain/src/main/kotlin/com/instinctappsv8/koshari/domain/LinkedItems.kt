package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.InstalmentPlan
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.loanOutstanding
import java.time.LocalDate
import com.instinctappsv8.koshari.plans.payableOutstanding

/**
 * F-011, the fourth acceptance item: one record that hangs off an account.
 *
 * These are not transactions. A debt, an instalment plan and a loan are plans that own a ledger
 * account of their own, and a person looking at a bank account has to be able to see that the
 * account is not simply quiet: something is attached to it and it has a figure.
 *
 * What each item carries is the stored record and the figure that record stands at today, never a
 * pre-formatted line. Naming them is the screen's job, because the name depends on the user's
 * language and the figure depends on their digit setting.
 */
sealed interface LinkedItem {
    /** The figure this record stands at, for a screen that wants one number per row. */
    val figure: Money

    /** A debt tracked on this account (F-061). */
    data class DebtItem(val debt: Debt) : LinkedItem {
        override val figure: Money get() = debt.outstanding
    }

    /** An instalment plan whose pay-later account is this one (F-068). */
    data class InstalmentPlanItem(val plan: InstalmentPlan) : LinkedItem {
        override val figure: Money get() = plan.payableOutstanding()
    }

    /** A loan held on this account (F-064). */
    data class LoanItem(val loan: Loan, override val figure: Money) : LinkedItem
}

/**
 * The records attached to one account, newest first within each kind.
 *
 * Only the three kinds the repository can enumerate today are listed. Goals earmark an account
 * through a book the caller holds rather than through a stored link, and Gam3ya and recurring
 * series are stored without a repository reader, so none of the three can be listed here yet; the
 * screen says what it shows rather than implying the list is everything.
 *
 * An account that does not exist is not an error here: an empty list is the honest answer, and the
 * screen is already refusing to draw an account the ledger does not know.
 */
class ListLinkedItems(private val repo: LedgerRepository) {

    /**
     * @param today the app's date, which decides whether an unrecognised interest charge is still
     *   ahead of the person or already owed by them (issue 119, item 9).
     */
    operator fun invoke(accountId: String, today: LocalDate): List<LinkedItem> {
        val ledger = repo.readStored()
        val debts = repo.loadDebts()
            .filter { it.trackingAccountId == accountId }
            .sortedWith(compareByDescending<Debt> { it.date }.thenBy { it.id })
            .map { LinkedItem.DebtItem(it) }
        val plans = repo.loadInstalmentPlans()
            .filter { it.paylaterAccountId == accountId }
            .sortedBy { it.id }
            .map { LinkedItem.InstalmentPlanItem(it) }
        val loans = repo.loadLoans()
            .filter { it.loanAccountId == accountId }
            .sortedBy { it.id }
            .map { LinkedItem.LoanItem(it, ledger.loanOutstanding(it, today)) }
        return debts + plans + loans
    }
}
