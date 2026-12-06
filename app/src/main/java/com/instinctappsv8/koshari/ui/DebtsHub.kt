package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.DebtSummary
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.Person

/**
 * The four ways the debts hub can be read (F-063): everything, what is owed to the user, what the
 * user owes, and loans.
 *
 * Loans are their own model rather than debts (F-064), so they are read from the loans the ledger
 * holds instead of being filtered out of the debt list.
 */
enum class DebtFilter {
    ALL,
    OWED_TO_ME,
    I_OWE,
    LOANS,
}

/** One row of the hub: the debt as the list needs it, and whose it is, resolved for the heading. */
data class HubRow(
    val summary: DebtSummary,
    val personName: String?,
)

/**
 * F-063, the hub's side of it: which debts a filter shows, whose name goes on each row, and what the
 * rows add up to.
 *
 * The money rules stay in the ledger and [com.instinctappsv8.koshari.domain.ListDebts]; nothing here
 * decides what is owed. A row with no person is a debt written before people existed, and it keeps
 * its counterparty name rather than showing a blank.
 */
object DebtsHub {

    /** The debts a filter shows. Loans are not debts, so they are never in this list. */
    fun debts(filter: DebtFilter, summaries: List<DebtSummary>): List<DebtSummary> = when (filter) {
        DebtFilter.ALL -> summaries
        DebtFilter.OWED_TO_ME -> summaries.filter { it.debt.direction == DebtDirection.LENT }
        DebtFilter.I_OWE -> summaries.filter { it.debt.direction == DebtDirection.BORROWED }
        // A loan is not a debt, and mixing the two would double count what the user owes.
        DebtFilter.LOANS -> emptyList()
    }

    /** The rows for a filter, with each debt's person resolved by id. */
    fun rows(
        filter: DebtFilter,
        summaries: List<DebtSummary>,
        people: List<Person>,
    ): List<HubRow> {
        val byId = people.associateBy { it.id }
        return debts(filter, summaries).map { summary ->
            HubRow(
                summary = summary,
                personName = summary.debt.personId?.let { byId[it]?.name } ?: summary.debt.counterparty,
            )
        }
    }

    /**
     * What the rows still add up to, per currency. Closed debts are already zero outstanding, so
     * they change nothing; a written-off debt is zero too, because the money stopped being owed.
     */
    fun outstanding(rows: List<HubRow>): List<Money> {
        val byCurrency = LinkedHashMap<Currency, Money>()
        rows.forEach { row ->
            val money = row.summary.outstanding
            byCurrency[money.currency] = byCurrency[money.currency]?.plus(money) ?: money
        }
        return byCurrency.values.toList()
    }

    /** How many rows are past their due date, which is what the hub's flag counts. */
    fun overdueCount(rows: List<HubRow>): Int = rows.count { it.summary.overdue }
}
