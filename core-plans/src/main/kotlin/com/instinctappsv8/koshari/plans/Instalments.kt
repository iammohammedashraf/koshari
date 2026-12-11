@file:OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)

package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** How an instalment plan's finance fee is quoted (P-05). */
sealed interface FeeMode {
    /** Flat percentage of the purchase price (the common Egyptian quoting). */
    data class Percent(val rate: BigDecimal) : FeeMode

    /** A fixed fee added once. */
    data class Fixed(val fee: Money) : FeeMode
}

/**
 * One scheduled instalment row (docs/03-architecture.md 3.3 instalment_row).
 * [feeRecognised] flips when the row's fee is expensed on its due date (P-05
 * option B): from that moment the fee is part of the outstanding liability,
 * whether or not the user pays on time.
 */
data class InstalmentRow(
    val id: String,
    val dueDate: LocalDate,
    val principalDue: Money,
    val feeDue: Money,
    val feeRecognised: Boolean = false,
    val paidFee: Money,
    val paidPrincipal: Money,
) {
    val totalDue: Money get() = principalDue + feeDue
    val outstanding: Money get() = (principalDue - paidPrincipal) + (feeDue - paidFee)
    val settled: Boolean get() = outstanding.isZero()
}

/**
 * P-05 option B: the purchase price is an expense on the purchase date, the
 * fee is a separate finance-charge expense recognised in equal shares as each
 * instalment falls due, and the unpaid total is a liability on the plan's
 * pay-later account.
 */
data class InstalmentPlan(
    val id: String,
    val paylaterAccountId: String,
    val financeChargeCategoryId: String,
    val price: Money,
    val fee: Money,
    val rows: List<InstalmentRow>,
    /** Ledger-assigned monotonic version of this row state (0 = never posted). */
    val snapshotVersion: Int = 0,
) {
    val totalCost: Money get() = price + fee
}

/** Total expense a plan creates over its life: price + fee, never more (P-05). */
fun InstalmentPlan.totalExpense(): Money = price + fee

/**
 * Create the plan and post the purchase: expense [price] against the pay-later
 * account on the purchase date. The fee is NOT recognised yet.
 */
fun Ledger.createInstalmentPlan(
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
    require(count in 1..MAX_SCHEDULE_ROWS) { "an instalment plan needs 1..$MAX_SCHEDULE_ROWS rows, got $count" }
    Koshari10.requireEgp(price)
    val purchaseCategory = categories[purchaseCategoryId]
        ?: throw IllegalArgumentException("unknown category $purchaseCategoryId")
    require(purchaseCategory.kind == CategoryKind.EXPENSE) {
        "the purchase category must be an expense category"
    }
    require(price > Money.zero(price.currency)) { "price must be positive, got ${price.format()}" }
    require(downPayment >= Money.zero(price.currency) && downPayment <= price) {
        "down payment must be between zero and the price"
    }
    val paylater = accounts[paylaterAccountId]
        ?: throw IllegalArgumentException("unknown account $paylaterAccountId")
    require(paylater.isLiability) {
        "instalment plans post to a card or pay-later account"
    }
    val financeCategory = categories[financeChargeCategoryId]
        ?: throw IllegalArgumentException("unknown finance charge category $financeChargeCategoryId")
    require(financeCategory.kind == CategoryKind.EXPENSE) {
        "finance charge category must be EXPENSE, got ${financeCategory.kind}"
    }
    if (!downPayment.isZero()) {
        requireNotNull(downPaymentAccountId) { "a down payment needs its funding account" }
        require(downPaymentAccountId in accounts) { "unknown down payment account $downPaymentAccountId" }
        require(downPaymentAccountId != paylaterAccountId) {
            "the down payment must come from another account"
        }
    }
    val fee = when (feeMode) {
        is FeeMode.Percent -> price.times(feeMode.rate)
        is FeeMode.Fixed -> feeMode.fee
    }
    require(fee.currency == price.currency) { "fixed fee currency must match the price currency" }
    require(fee >= Money.zero(price.currency)) {
        "a finance charge cannot be negative, got ${fee.format()}"
    }

    // Build the schedule BEFORE posting anything (P-18): a failure here must
    // leave the ledger unchanged.
    val principalParts = (price - downPayment).split(count)
    val feeParts = fee.split(count)
    val rows = (0 until count).map { i ->
        InstalmentRow(
            id = newId(),
            dueDate = firstDueDate.plusMonths(i.toLong()),
            principalDue = principalParts[i],
            feeDue = feeParts[i],
            paidFee = Money.zero(price.currency),
            paidPrincipal = Money.zero(price.currency),
        )
    }
    val plan = InstalmentPlan(newId(), paylaterAccountId, financeChargeCategoryId, price, fee, rows)
    require(plan.id !in persistedSnapshotVersions) { "id ${plan.id} already belongs to another ledger record" }

    // Commit the purchase expense and the down payment as one atomic unit
    // (P-18): postAll validates every event before any is recorded, so a
    // failing down payment cannot leave an orphaned purchase liability.
    val purchaseEvent = LedgerEvent(
        id = newId(),
        effectiveDate = purchaseDate,
        createdAt = createdAt,
        kind = EventKind.EXPENSE,
        groupId = newId(),
        note = "Instalment purchase",
        source = EventSource.MANUAL,
        legs = listOf(
            LedgerLeg(id = newId(), accountId = paylaterAccountId, amount = -price),
            LedgerLeg(id = newId(), categoryId = purchaseCategoryId, amount = price),
        ),
    )
    // The schedule already excludes the down payment (principal parts are
    // price - downPayment), so this is a plain liability-reducing transfer:
    // allocating it against the rows would subtract it twice.
    val downPaymentEvent = if (downPayment.isZero()) null else LedgerEvent(
        id = newId(),
        effectiveDate = purchaseDate,
        createdAt = createdAt,
        kind = EventKind.TRANSFER,
        groupId = newId(),
        note = "Instalment down payment",
        legs = listOf(
            LedgerLeg(id = newId(), accountId = downPaymentAccountId!!, amount = -downPayment),
            LedgerLeg(id = newId(), accountId = paylaterAccountId, amount = downPayment),
        ),
    )
    val posted = postAll(listOfNotNull(purchaseEvent, downPaymentEvent))
    // Plan-owned events: reversing or editing them would drift the ledger
    // from the schedule rows, so both are protected, not only the payment.
    posted.forEach { protectFromReversal(it.id) }
    return plan.copy(snapshotVersion = issueSnapshot(plan.id, plan.copy(snapshotVersion = 0, rows = plan.rows.toList())))
}

/**
 * The due-date event (P-05 confirmed 2026-12-02): the row's finance fee becomes
 * an expense on its scheduled due date, whether or not the user pays that day.
 * The unpaid fee stays outstanding in the liability.
 */
fun Ledger.recogniseInstalmentFee(
    plan: InstalmentPlan,
    rowId: String,
    createdAt: Instant,
): InstalmentPlan {
    val row = plan.rows.firstOrNull { it.id == rowId }
        ?: throw IllegalArgumentException("unknown instalment row $rowId")
    require(!row.feeRecognised) { "row fee already recognised" }
    requireIssuedSnapshot(plan.id, plan.snapshotVersion, plan.copy(snapshotVersion = 0))
    if (!row.feeDue.isZero()) {
        val posted = postExpense(
            plan.paylaterAccountId, plan.financeChargeCategoryId, row.feeDue,
            row.dueDate, createdAt,
            note = "Instalment finance charge", source = EventSource.RECURRING,
        )
        // Reversing the expense would leave the row claiming a recognised fee
        // the ledger no longer owes; correct with a new entry instead.
        protectFromReversal(posted.id)
    }
    val updated = plan.copy(rows = plan.rows.map {
        if (it.id == rowId) it.copy(feeRecognised = true) else it
    })
    return updated.copy(snapshotVersion = issueSnapshot(plan.id, updated.copy(snapshotVersion = 0, rows = updated.rows.toList())))
}

/** Outstanding liability posted on a pay-later ACCOUNT (account-wide: every
 * plan on the same account is included). For what one plan can still absorb,
 * use [InstalmentPlan.payableOutstanding] instead.
 *
 * D-080: it is the liability as of [today], not the cached all-event balance, so a payment dated
 * later does not reduce what is owed before its date. [today] is the app's Cairo date. */
fun Ledger.accountLiability(accountId: String, today: LocalDate): Money =
    -balanceAsOf(accountId, today)

/**
 * What a payment toward THIS plan can still absorb: unpaid scheduled
 * principal plus recognised unpaid fees (an unrecognised fee is not yet in
 * the liability, so it is not payable). Plans sharing one pay-later account
 * each get their own limit, so a payment can never exceed its own plan.
 */
fun InstalmentPlan.payableOutstanding(): Money = rows.fold(Money.zero(price.currency)) { acc, row ->
    acc + (row.principalDue - row.paidPrincipal) +
        (if (row.feeRecognised) row.feeDue - row.paidFee else Money.zero(price.currency))
}

/**
 * Pay toward the plan. A payment only reduces the liability: it is never a
 * second expense (P-05 late-payment rule). Paying more than the outstanding
 * liability is rejected with the remaining figure (P-07's rule applied here).
 * Allocation is bookkeeping only: oldest open row first, fee share then
 * principal share.
 */
fun Ledger.payInstalment(
    plan: InstalmentPlan,
    amount: Money,
    fundingAccountId: String,
    date: LocalDate,
    createdAt: Instant,
): InstalmentPlan {
    require(amount > Money.zero(amount.currency)) { "payment must be positive" }
    requireIssuedSnapshot(plan.id, plan.snapshotVersion, plan.copy(snapshotVersion = 0))
    // The limit is this plan's own rows, not the shared account balance:
    // two plans on one pay-later account cannot spend each other's liability.
    val outstanding = plan.payableOutstanding()
    require(amount <= outstanding) {
        "payment ${amount.format()} exceeds the remaining ${outstanding.format()}"
    }
    // Allocate BEFORE posting: a payment that the schedule cannot absorb
    // must leave no transfer behind.
    var left = amount
    val zero = Money.zero(amount.currency)
    // (see below: zero is used for unrecognised fees)
    val rows = plan.rows.map { row ->
        if (left.isZero() || row.settled) return@map row
        // Only a recognised fee is payable: an unrecognised fee is not yet in the liability.
        val feeLeft = if (row.feeRecognised) row.feeDue - row.paidFee else zero
        val toFee = minOf(feeLeft, left)
        left -= toFee
        val principalLeft = row.principalDue - row.paidPrincipal
        val toPrincipal = minOf(principalLeft, left)
        left -= toPrincipal
        row.copy(paidFee = row.paidFee + toFee, paidPrincipal = row.paidPrincipal + toPrincipal)
    }
    check(left.isZero()) { "payment allocated beyond scheduled rows" }
    val posted = postTransfer(fundingAccountId, plan.paylaterAccountId, amount, date, createdAt,
        note = "Instalment payment")
    // Reversing the transfer would restore the balance while the rows keep
    // the payment; a mistaken payment gets a correcting entry instead.
    posted.forEach { protectFromReversal(it.id) }
    val updated = plan.copy(rows = rows)
    return updated.copy(snapshotVersion = issueSnapshot(plan.id, updated.copy(snapshotVersion = 0, rows = updated.rows.toList())))
}
