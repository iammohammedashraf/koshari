package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.TransactionSearch
import com.instinctappsv8.koshari.ledger.AccountHistory
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.OtherSide
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.accountHistory
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.CardCycle
import java.time.LocalDate
import java.time.YearMonth

/**
 * F-011 account detail, the read side of it: which period the strip is showing, what each row
 * says, and what the header adds up to.
 *
 * The ledger decides what a row is (one event with a leg on the account, its own signed side, the
 * period inclusive at both ends, newest first). This decides only what a person reads: the name of
 * the category or the other account instead of its id, how a split reads, and what the totals line
 * says. Nothing here reads or writes anything else, and nothing here is Compose, so the rules can be
 * tested without a screen.
 */
enum class HistoryPeriod {
    THIS_MONTH,
    LAST_MONTH,
    THIS_YEAR,
    ALL,
}

/**
 * The ledger period a strip choice means on [today].
 *
 * A null period is the whole trail, which is what "all" means. The others are calendar periods
 * rather than rolling ones, because a person reading a month expects the month, and because a
 * calendar period has the same ends whoever opens it.
 */
fun periodFor(choice: HistoryPeriod, today: LocalDate): ReportPeriod? = when (choice) {
    HistoryPeriod.THIS_MONTH -> ReportPeriod.ofMonth(YearMonth.from(today))
    HistoryPeriod.LAST_MONTH -> ReportPeriod.ofMonth(YearMonth.from(today).minusMonths(1))
    HistoryPeriod.THIS_YEAR -> ReportPeriod.ofYear(today.year)
    HistoryPeriod.ALL -> null
}

/**
 * What the list is narrowed to.
 *
 * A filter narrows what is shown, not what the account did: the balance at the end of the period and
 * the movement in it stay the period's, because they are facts about the account rather than about
 * the subset on screen. The screen says how many of the period's rows are showing, so a narrowed
 * list cannot be mistaken for a quiet month.
 */
enum class RowFilter {
    ALL,
    SPENDING,
    INCOME,
    TRANSFERS,
    ADJUSTMENTS,
}

/** What a row says on its other side, already named. */
sealed interface Counterpart {
    /** An expense or income against one category. */
    data class Category(val name: String) : Counterpart

    /** A transfer to or from another account. */
    data class Account(val name: String) : Counterpart

    /** One event spread over several categories; the screen says how many. */
    data class Split(val count: Int) : Counterpart

    /** An adjustment, which moves this account and nothing else. */
    data object None : Counterpart
}

/**
 * One line on the screen.
 *
 * [reversed] and [isReversal] are carried through rather than folded into the amount, because a
 * person has to be able to see that a row no longer moves the balance and that its reversal is the
 * row above it. The amount itself stays the ledger's own side of the event.
 */
data class HistoryRow(
    val eventId: String,
    val date: LocalDate,
    val kind: EventKind,
    val amount: Money,
    val counterpart: Counterpart,
    val note: String?,
    val reversed: Boolean,
    val isReversal: Boolean,
    /** The group the event belongs to, carried from the ledger (issue 393). */
    val groupId: String = "",
    /** This row is the fee on a transfer that is also in this list (issue 393). */
    val feeOnTransfer: Boolean = false,
)

data class AccountDetailView(
    val accountId: String,
    val accountName: String,
    /**
     * F-002 (D-046): the debit card linked to this account, or null when it has none. The card is a
     * view of the account, so the page states it beside the account rather than drawing a second
     * row with a balance of its own.
     */
    val debitCard: DebitCard?,
    val period: ReportPeriod?,
    /** The rows the filter and the search let through, newest first. */
    val rows: List<HistoryRow>,
    /** How many rows the period holds before the filter and the search, so the screen can say. */
    val periodRowCount: Int,
    /** The period's total, or null when it is not representable and the screen says so (D-045). */
    val netMovement: Money?,
    /** D-082: null when the period's closing balance is not representable; the rows stay. */
    val closingBalance: Money?,
    /**
     * D-078: available credit, shown only for a card that carries a credit limit. The figure is read
     * as of the day the page is showing, from the events that are effective by then, so a payment
     * dated in the future does not raise it before its date.
     */
    val availableCredit: Money? = null,
    /**
     * D-082: true when the card has a limit and the available-credit arithmetic could not be
     * represented. The figure is unavailable, not zero, and the rest of the page is unaffected.
     */
    val availableCreditUnavailable: Boolean = false,
    /**
     * D-078: the latest issued statement's remaining due, shown beside the available figure as
     * information. It never enters the available-credit arithmetic.
     */
    val statementRemainingDue: Money? = null,
) {
    val isEmpty: Boolean get() = rows.isEmpty()

    /** True when the period holds rows but none of them survives the filter or the search. */
    val isNarrowedToNothing: Boolean get() = rows.isEmpty() && periodRowCount > 0

    /** True when the filter or the search is doing anything at all. */
    val isNarrowed: Boolean get() = rows.size != periodRowCount
}

object AccountDetailViewBuilder {

    /**
     * One account's detail for one strip choice.
     *
     * An unknown account throws rather than drawing an empty screen, because the ledger treats it
     * as a programming error and a blank list would look like an account with no history.
     */
    fun build(
        ledger: Ledger,
        accountId: String,
        choice: HistoryPeriod,
        today: LocalDate,
        filter: RowFilter = RowFilter.ALL,
        query: String = "",
    ): AccountDetailView {
        val account = ledger.accounts[accountId]
            ?: throw IllegalArgumentException("unknown account $accountId")
        val history: AccountHistory = ledger.accountHistory(accountId, periodFor(choice, today))
        // D-082: the available-credit calculation is contained on its own. Only an unrepresentable
        // figure is caught; anything else the read throws keeps its existing path.
        val hasCreditLimit = account.kind == AccountKind.CARD && account.creditLimit != null
        val availableCredit: Money? = account.creditLimit
            ?.takeIf { account.kind == AccountKind.CARD }
            ?.let { limit ->
                try {
                    CardCycle.available(limit, ledger.balanceAsOf(accountId, today))
                } catch (e: ArithmeticException) {
                    null
                }
            }
        val inPeriod = history.rows.map { row ->
            HistoryRow(
                eventId = row.eventId,
                date = row.date,
                kind = row.kind,
                amount = row.amount,
                counterpart = counterpart(ledger, row.other),
                note = row.note,
                reversed = row.reversed,
                isReversal = row.isReversal,
                groupId = row.groupId,
            )
        }
        // The fee of a transfer reads as part of it when both rows are on this page (issue 393).
        val transferGroups = inPeriod.filter { it.kind == EventKind.TRANSFER && it.groupId.isNotEmpty() }
            .map { it.groupId }.toSet()
        val linked = inPeriod.map { row ->
            if (row.kind == EventKind.TRANSFER_FEE && row.groupId in transferGroups) {
                row.copy(feeOnTransfer = true)
            } else {
                row
            }
        }
        return AccountDetailView(
            accountId = accountId,
            accountName = account.name,
            debitCard = account.debitCard,
            period = history.period,
            rows = linked.filter { matches(it, filter) && contains(it, query) },
            periodRowCount = inPeriod.size,
            netMovement = history.netMovement,
            closingBalance = history.closingBalance,
            // D-078: a card's available credit is the limit plus its balance as of today, floored at
            // zero and capped at the limit. The arithmetic is CardCycle's, already tested; this only
            // feeds it an as-of figure rather than the cached balance, which counts future-dated
            // events.
            availableCredit = availableCredit,
            availableCreditUnavailable = hasCreditLimit && availableCredit == null,
        )
    }

    /** Whether a row belongs to the filter's kind. */
    private fun matches(row: HistoryRow, filter: RowFilter): Boolean = when (filter) {
        RowFilter.ALL -> true
        RowFilter.SPENDING -> row.kind == EventKind.EXPENSE || row.kind == EventKind.TRANSFER_FEE
        RowFilter.INCOME -> row.kind == EventKind.INCOME
        RowFilter.TRANSFERS -> row.kind == EventKind.TRANSFER
        RowFilter.ADJUSTMENTS -> row.kind == EventKind.ADJUSTMENT
    }

    /**
     * Whether a row answers the search.
     *
     * Searched: the name on the other side and the note, because those are the two things a person
     * typed and can remember. What a query means is [TransactionSearch]'s, not this screen's: the
     * all-transactions list asks the same question, and two copies of the answer would drift.
     */
    private fun contains(row: HistoryRow, query: String): Boolean =
        TransactionSearch.matches(
            query,
            listOfNotNull(counterpartName(row.counterpart), row.note),
        )

    private fun counterpartName(counterpart: Counterpart): String? = when (counterpart) {
        is Counterpart.Category -> counterpart.name
        is Counterpart.Account -> counterpart.name
        is Counterpart.Split -> null
        Counterpart.None -> null
    }

    /**
     * The name behind an id.
     *
     * A leg can outlive its category or account only if the ledger was written badly, and the
     * integrity check exists to catch that. A screen must still draw something truthful in the
     * meantime, so an unresolved id falls back to the id itself rather than to a blank or to a
     * guessed name.
     */
    private fun counterpart(ledger: Ledger, other: OtherSide): Counterpart = when (other) {
        is OtherSide.Category -> Counterpart.Category(ledger.categories[other.id]?.name ?: other.id)
        is OtherSide.Account -> Counterpart.Account(ledger.accounts[other.id]?.name ?: other.id)
        is OtherSide.Split -> Counterpart.Split(other.count)
        OtherSide.None -> Counterpart.None
    }
}
