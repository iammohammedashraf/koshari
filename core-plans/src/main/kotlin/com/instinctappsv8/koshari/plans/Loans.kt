@file:OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)

package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** Flat loan interest, the way these loans are quoted (P-06). */
sealed interface LoanInterest {
    /** principal x rate x years. */
    data class FlatRate(val rate: BigDecimal, val years: BigDecimal) : LoanInterest

    /** A fixed interest amount. */
    data class Fixed(val amount: Money) : LoanInterest
}

/** Where the interest lands in the schedule (P-06 keeps the three timings). */
enum class InterestTiming { SPREAD_EVENLY, ALL_FIRST, ALL_LAST }

/**
 * One stored schedule row with a stable id (P-06): the schedule is generated
 * once and kept, never recomputed from dates.
 */
/** Upper bound on schedule rows (100 years monthly); stops runaway row/split counts. */
const val MAX_SCHEDULE_ROWS = 1200

data class LoanRow(
    val id: String,
    val dueDate: LocalDate,
    val principalDue: Money,
    val interestDue: Money,
    val feesDue: Money,
    val interestRecognised: Boolean = false,
    val paidPrincipal: Money,
    val paidInterest: Money,
    val paidFees: Money,
) {
    val complete: Boolean get() =
        (principalDue - paidPrincipal).isZero() &&
            (interestDue - paidInterest).isZero() &&
            (feesDue - paidFees).isZero()
}

data class Loan(
    val id: String,
    val loanAccountId: String,
    val interestCategoryId: String,
    val principal: Money,
    val interestTotal: Money,
    val rows: List<LoanRow>,
    val closed: Boolean = false,
    /** Ledger-assigned monotonic version of this row state (0 = never posted). */
    val snapshotVersion: Int = 0,
)

/**
 * Interest on rows that are not due yet and have not been recognised (P-11's "commitment").
 *
 * A row whose due date has passed is not a future commitment, it is owed now: it used to be counted
 * here and skipped by [Ledger.loanOutstanding] at the same time, so an overdue interest charge was
 * reported as something that had not happened and left out of what the loan owes (issue 119, item 9).
 */
fun Loan.futureInterestCommitment(today: LocalDate): Money =
    if (closed) Money.zero(principal.currency)
    else rows.filter { !it.interestRecognised && it.dueDate > today }
        .fold(Money.zero(principal.currency)) { acc, r -> acc + (r.interestDue - r.paidInterest) }

/**
 * Disburse a loan: cash in, liability up by the principal. Interest is not
 * recognised yet; each row's interest becomes an expense on its due date (the
 * same commitment model as P-05, see P-11).
 */
fun Ledger.disburseLoan(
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
    /**
     * The id this loan will be stored under. A caller that can be asked to save the same entry twice
     * — a screen restored after a recreation, for instance — passes the same id both times, so the
     * second attempt is refused here instead of posting a second principal.
     */
    loanId: String = newId(),
): Loan {
    require(count in 1..MAX_SCHEDULE_ROWS) { "a loan needs 1..$MAX_SCHEDULE_ROWS schedule rows, got $count" }
    Koshari10.requireEgp(principal)
    require(principal > Money.zero(principal.currency)) { "principal must be positive" }
    val loanAccount = accounts[loanAccountId]
        ?: throw IllegalArgumentException("unknown account $loanAccountId")
    require(loanAccount.isLiability) {
        "loans post to a card or pay-later (liability) account"
    }
    val interestCategory = categories[interestCategoryId]
        ?: throw IllegalArgumentException("unknown interest category $interestCategoryId")
    require(interestCategory.kind == CategoryKind.EXPENSE) {
        "interest category must be EXPENSE, got ${interestCategory.kind}"
    }
    // P-20: interest posted to a category the spending report leaves out would be money the user
    // paid and never sees in a report, and nothing later repairs that. The form does not offer such
    // a leaf; this is the rule behind it, so a loan restored from a backup is refused too.
    require(interestCategory.countsAsSpending) {
        "interest category ${interestCategory.name} does not count as spending, so its interest would vanish from every report"
    }
    val interestTotal = when (interest) {
        is LoanInterest.FlatRate -> principal.times(interest.rate.multiply(interest.years))
        is LoanInterest.Fixed -> interest.amount
    }
    require(interestTotal.currency == principal.currency) {
        "fixed interest currency must match the principal currency"
    }
    require(interestTotal >= Money.zero(principal.currency)) {
        "interest must not be negative, got ${interestTotal.format()}"
    }

    val principalParts = principal.split(count)
    val interestParts = when (timing) {
        InterestTiming.SPREAD_EVENLY -> interestTotal.split(count)
        InterestTiming.ALL_FIRST -> listOf(interestTotal) + List(count - 1) { Money.zero(principal.currency) }
        InterestTiming.ALL_LAST -> List(count - 1) { Money.zero(principal.currency) } + listOf(interestTotal)
    }
    val zero = Money.zero(principal.currency)
    // Build the schedule BEFORE posting: if row construction throws (e.g. an
    // impossible due date), nothing has been committed to the ledger.
    val rows = (0 until count).map { i ->
        LoanRow(
            id = newId(),
            dueDate = firstDueDate.plusMonths(i.toLong()),
            principalDue = principalParts[i],
            interestDue = interestParts[i],
            feesDue = zero,
            paidPrincipal = zero,
            paidInterest = zero,
            paidFees = zero,
        )
    }
    // checked before anything posts, so a refused id leaves the ledger untouched
    require(loanId !in persistedSnapshotVersions) { "id $loanId already belongs to another ledger record" }
    val disbursed = postTransfer(loanAccountId, fundingAccountId, principal, date, createdAt,
        note = "Loan disbursement")
    // Reversing a disbursement would restore the funding account while the
    // loan rows keep the principal, drifting the rows from the ledger.
    disbursed.forEach { protectFromReversal(it.id) }
    val loan = Loan(loanId, loanAccountId, interestCategoryId, principal, interestTotal, rows)
    return loan.copy(snapshotVersion = issueSnapshot(loan.id, loan.copy(snapshotVersion = 0, rows = loan.rows.toList())))
}

/** A row's interest becomes an expense on its due date (P-06/P-20). */
fun Ledger.recogniseLoanInterest(loan: Loan, rowId: String, createdAt: Instant): Loan {
    require(!loan.closed) { "loan ${loan.id} is paid off; no more interest can be recognised" }
    val row = loan.rows.firstOrNull { it.id == rowId }
        ?: throw IllegalArgumentException("unknown loan row $rowId")
    require(!row.interestRecognised) { "row interest already recognised" }
    requireIssuedSnapshot(loan.id, loan.snapshotVersion, loan.copy(snapshotVersion = 0))
    // A zero-amount recognition posts no event, and a version advance with no event behind it is a
    // row state nothing can explain: the next caller would be handed a version for a change that
    // never happened. Refused rather than advanced silently (issue 119, item 39).
    require(!row.interestDue.isZero()) {
        "row $rowId has no interest to recognise; a recognition that posts nothing cannot advance the row state"
    }
    val posted = postExpense(loan.loanAccountId, loan.interestCategoryId, row.interestDue,
        row.dueDate, createdAt, note = "Loan interest", source = EventSource.RECURRING)
    // Reversing the expense would leave the row claiming recognised
    // interest the ledger no longer owes; correct with a new entry instead.
    protectFromReversal(posted.id)
    val updated = loan.copy(rows = loan.rows.map {
        if (it.id == rowId) it.copy(interestRecognised = true) else it
    })
    return updated.copy(snapshotVersion = issueSnapshot(loan.id, updated.copy(snapshotVersion = 0, rows = updated.rows.toList())))
}

/**
 * Outstanding liability derived from THIS loan's rows: principal remaining
 * plus recognised unpaid interest and fees. Several loans may share one
 * liability account, so the account balance is NOT a per-loan figure; a paid
 * off loan has no outstanding even while rows record its history.
 */
fun Ledger.loanOutstanding(loan: Loan, today: LocalDate): Money {
    if (loan.closed) return Money.zero(loan.principal.currency)
    return loan.rows.fold(Money.zero(loan.principal.currency)) { acc, r ->
        // Interest counts once it is owed: recognised on its due date, or simply past it. A row the
        // app has not got round to recognising is still money the lender is owed, and leaving it out
        // understated the loan and let a payment cover less than the person saw (issue 119, item 9).
        val interestOwed = if (r.interestRecognised || r.dueDate <= today) r.interestDue - r.paidInterest
            else Money.zero(loan.principal.currency)
        acc + (r.principalDue - r.paidPrincipal) + interestOwed +
            (r.feesDue - r.paidFees)
    }
}

/**
 * A scheduled payment. Allocation order is fixed by P-06: fees, then interest,
 * then principal, oldest due row first. A partial payment never marks a row
 * complete. A payment above the total remaining is rejected with the remaining
 * figure (P-07).
 */
fun Ledger.payLoan(
    loan: Loan,
    amount: Money,
    fundingAccountId: String,
    date: LocalDate,
    createdAt: Instant,
    /**
     * The id this payment is recorded under. A caller that can be asked to save the same payment
     * twice - a screen recreated before it heard that the first save landed - passes the same id
     * both times, so the second attempt is refused here rather than moving the money again.
     */
    paymentId: String = newId(),
): Loan {
    require(!loan.closed) { "loan is closed" }
    require(amount > Money.zero(amount.currency)) { "payment must be positive" }
    Koshari10.requireEgp(amount)
    requireIssuedSnapshot(loan.id, loan.snapshotVersion, loan.copy(snapshotVersion = 0))
    val remaining = loanOutstanding(loan, date)
    require(amount <= remaining) {
        "payment ${amount.format()} exceeds the remaining ${remaining.format()}"
    }
    // Allocate BEFORE posting: a payment that the schedule cannot absorb
    // must leave no transfer behind.
    var left = amount
    val zero = Money.zero(amount.currency)
    val rows = loan.rows.map { row ->
        if (left.isZero() || row.complete) return@map row
        val toFees = minOf(row.feesDue - row.paidFees, left)
        left -= toFees
        // Payable interest is the same set the outstanding figure counts: recognised, or overdue.
        val recognisedInterestLeft =
            if (row.interestRecognised || row.dueDate <= date) row.interestDue - row.paidInterest else zero
        val toInterest = minOf(recognisedInterestLeft, left)
        left -= toInterest
        val toPrincipal = minOf(row.principalDue - row.paidPrincipal, left)
        left -= toPrincipal
        row.copy(
            paidFees = row.paidFees + toFees,
            paidInterest = row.paidInterest + toInterest,
            paidPrincipal = row.paidPrincipal + toPrincipal,
        )
    }
    check(left.isZero()) { "payment allocated beyond the schedule" }
    val posted = postTransfer(fundingAccountId, loan.loanAccountId, amount, date, createdAt,
        note = "Loan payment", eventId = paymentId,
        // The payment names the loan it pays. One account can carry several loans, so an account
        // leg cannot say which one a payment settled; the group id can, and it is written by the
        // only code that knows.
        groupId = loan.id)
    // Reversal policy (consistent with instalment payments): loan-payment
    // events are protected from reversal so the rows and the ledger can
    // never disagree; a mistaken payment gets a correcting entry instead.
    posted.forEach { protectFromReversal(it.id) }
    val updated = loan.copy(rows = rows)
    return updated.copy(snapshotVersion = issueSnapshot(loan.id, updated.copy(snapshotVersion = 0, rows = updated.rows.toList())))
}

/**
 * P-07 early payoff: you enter the amount your lender quoted. The remaining
 * principal is cleared; the difference to the quote is an explicit interest
 * expense line (a rebate posts as a negative expense). Future interest not yet
 * due is written off as a commitment that ends - the app never invents a rebate.
 */
fun Ledger.payoffLoan(
    loan: Loan,
    quotedAmount: Money,
    fundingAccountId: String,
    date: LocalDate,
    createdAt: Instant,
): Loan {
    require(!loan.closed) { "loan is closed" }
    requireIssuedSnapshot(loan.id, loan.snapshotVersion, loan.copy(snapshotVersion = 0))
    Koshari10.requireEgp(quotedAmount)
    val principalRemaining = loan.rows.fold(Money.zero(loan.principal.currency)) { acc, r ->
        acc + (r.principalDue - r.paidPrincipal)
    }
    val recognisedUnpaid = loan.rows.fold(Money.zero(loan.principal.currency)) { acc, r ->
        acc + (if (r.interestRecognised) r.interestDue - r.paidInterest else Money.zero(loan.principal.currency)) +
            (r.feesDue - r.paidFees)
    }
    // A schedule whose every row is paid has already discharged the obligation, so it closes at no
    // charge: posting a figure there would invent an expense the lender never made. A zero quote is
    // refused everywhere else, because there it would silently forgive money that is still owed.
    val owed = principalRemaining + recognisedUnpaid
    val settled = loan.rows.all { it.complete } && owed.isZero()
    // A payment can allocate interest that was never posted - the base payment path could leave that
    // behind, and a restore keeps the paid amount and the recognition flag separately. Closing a
    // loan in that state locks the missing expense in, because a closed loan refuses the
    // recognition that would repair it, so the close waits for the recognition instead.
    val unpostedInterest = loan.rows.any { !it.interestRecognised && !it.paidInterest.isZero() }
    require(!unpostedInterest) {
        "a row's interest was paid but never posted; recognise it before paying the loan off"
    }
    val fullyPaid = settled
    // Exactly zero, never a signed figure: a negative quote would credit the funding account and
    // book a negative expense, inventing a payment the lender never made, so it is refused even on
    // a fully paid schedule.
    val zeroClose = fullyPaid && quotedAmount.isZero()
    require(quotedAmount > Money.zero(loan.principal.currency) || zeroClose) {
        "a payoff quote must be positive (a zero quote would silently forgive the loan), got ${quotedAmount.format()}"
    }
    if (zeroClose) {
        val closedAtZero = loan.copy(closed = true)
        return closedAtZero.copy(
            snapshotVersion = issueSnapshot(loan.id, closedAtZero.copy(snapshotVersion = 0, rows = closedAtZero.rows.toList())),
        )
    }
    // A charged payoff moves money out of another account, so that is where the funding account
    // becomes a requirement. The state-only close above posts nothing and never reads it.
    require(fundingAccountId != loan.loanAccountId) {
        "payoff must be funded from another account"
    }
    // The quote pays off principal plus any already-recognised unpaid interest/fees;
    // what remains of the quote is the explicit interest charge line.
    val charge = quotedAmount - principalRemaining - recognisedUnpaid
    val legs = mutableListOf(
        LedgerLeg(id = newId(), accountId = fundingAccountId, amount = -quotedAmount),
        LedgerLeg(id = newId(), accountId = loan.loanAccountId, amount = principalRemaining + recognisedUnpaid),
    )
    if (!charge.isZero()) {
        legs += LedgerLeg(id = newId(), categoryId = loan.interestCategoryId, amount = charge)
    }
    val payoff = post(
        LedgerEvent(
            id = newId(),
            effectiveDate = date,
            createdAt = createdAt,
            kind = EventKind.ADJUSTMENT,
            groupId = newId(),
            note = "Early payoff at lender quote",
            source = EventSource.MANUAL,
            legs = legs,
        ),
    )
    protectFromReversal(payoff.id)
    val updated = loan.copy(closed = true)
    return updated.copy(snapshotVersion = issueSnapshot(loan.id, updated.copy(snapshotVersion = 0, rows = updated.rows.toList())))
}
