package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/**
 * P-08 debts and receivables.
 *
 * LENT: lending moves cash into a receivable account (an asset): net worth 0,
 * not an expense. A collection moves it back: not income. Forgiving an amount
 * is an explicit write-off EXPENSE.
 * BORROWED: borrowing moves cash in from a liability account; repaying moves it
 * back. Net worth is unchanged by both. There is no write-off for borrowed
 * money in 1.0: being forgiven a debt is income and is not covered by P-08.
 *
 * Each debt owns its tracking account, so the account balance is the
 * outstanding amount. Settlements are kept in a list ordered by date, so a
 * backdated payment lands in its date order.
 */
enum class DebtDirection { LENT, BORROWED }

enum class SettlementKind { PAYMENT, WRITE_OFF }

data class Settlement(
    val id: String,
    val date: LocalDate,
    val createdAt: Instant,
    val kind: SettlementKind,
    val amount: Money,
)

data class Debt(
    val id: String,
    val direction: DebtDirection,
    val counterparty: String,
    /** Receivable (LENT) or liability (BORROWED) account that holds this debt only. */
    val trackingAccountId: String,
    val principal: Money,
    val date: LocalDate,
    val settlements: List<Settlement> = emptyList(),
    val snapshotVersion: Int = 0,
) {
    /** Settlements in date order (ties by creation time, then id). */
    val ordered: List<Settlement> get() =
        settlements.sortedWith(compareBy({ it.date }, { it.createdAt }, { it.id }))

    val settled: Money get() = settlements.fold(Money.zero(principal.currency)) { a, s -> a + s.amount }

    val outstanding: Money get() = principal - settled

    val closed: Boolean get() = outstanding.isZero()

    /** Outstanding on [asOf], counting only settlements dated on or before it. */
    fun outstandingOn(asOf: LocalDate): Money {
        if (asOf < date) return Money.zero(principal.currency)
        return settlements.filter { it.date <= asOf }
            .fold(principal) { a, s -> a - s.amount }
    }
}

private fun requirePositiveEgp(amount: Money, what: String) {
    Koshari10.requireEgp(amount)
    require(amount.minor > 0) { "$what must be positive, got ${amount.format()}" }
}

/** Lend [amount] from [fundingAccountId] to [counterparty]. Cash down, receivable up, net worth 0. */
fun Ledger.lend(
    counterparty: String,
    receivableAccountId: String,
    fundingAccountId: String,
    amount: Money,
    date: LocalDate,
    createdAt: Instant,
): Debt {
    require(counterparty.isNotBlank()) { "counterparty is required" }
    requirePositiveEgp(amount, "loan amount")
    postTransfer(fundingAccountId, receivableAccountId, amount, date, createdAt, note = "Lent to $counterparty")
        .forEach { protectFromReversal(it.id) }
    val debt = Debt(newId(), DebtDirection.LENT, counterparty, receivableAccountId, amount, date)
    return debt.copy(snapshotVersion = nextSnapshotVersion(debt.id))
}

/** Borrow [amount]: cash up, liability up, net worth 0. */
fun Ledger.borrow(
    counterparty: String,
    liabilityAccountId: String,
    receivingAccountId: String,
    amount: Money,
    date: LocalDate,
    createdAt: Instant,
): Debt {
    require(counterparty.isNotBlank()) { "counterparty is required" }
    requirePositiveEgp(amount, "borrowed amount")
    postTransfer(liabilityAccountId, receivingAccountId, amount, date, createdAt, note = "Borrowed from $counterparty")
        .forEach { protectFromReversal(it.id) }
    val debt = Debt(newId(), DebtDirection.BORROWED, counterparty, liabilityAccountId, amount, date)
    return debt.copy(snapshotVersion = nextSnapshotVersion(debt.id))
}

/**
 * A collection (LENT) or a repayment (BORROWED) of [amount] through
 * [cashAccountId]. Never income or expense. May be backdated to any date on or
 * after the debt date; overpaying the outstanding is rejected.
 */
fun Ledger.settleDebt(
    debt: Debt,
    amount: Money,
    cashAccountId: String,
    date: LocalDate,
    createdAt: Instant,
): Debt {
    requirePositiveEgp(amount, "payment")
    requireCurrentSnapshot(debt.id, debt.snapshotVersion)
    require(!debt.closed) { "debt with ${debt.counterparty} is already settled" }
    require(date >= debt.date) { "a payment cannot be dated before the debt (${debt.date})" }
    require(amount <= debt.outstanding) {
        "payment ${amount.format()} exceeds the outstanding ${debt.outstanding.format()}"
    }
    val (from, to) = when (debt.direction) {
        DebtDirection.LENT -> debt.trackingAccountId to cashAccountId
        DebtDirection.BORROWED -> cashAccountId to debt.trackingAccountId
    }
    // Validate and post before touching the snapshot: a failed post leaves it untouched.
    postTransfer(from, to, amount, date, createdAt, note = "Debt payment: ${debt.counterparty}")
        .forEach { protectFromReversal(it.id) }
    val s = Settlement(newId(), date, createdAt, SettlementKind.PAYMENT, amount)
    return debt.copy(settlements = debt.settlements + s, snapshotVersion = nextSnapshotVersion(debt.id))
}

/**
 * Forgive [amount] of money owed to you: the receivable falls and an explicit
 * write-off expense appears in [writeOffCategoryId] (EXPENSE kind). LENT only.
 */
fun Ledger.writeOffDebt(
    debt: Debt,
    amount: Money,
    writeOffCategoryId: String,
    date: LocalDate,
    createdAt: Instant,
): Debt {
    require(debt.direction == DebtDirection.LENT) { "only money owed to you can be written off" }
    requirePositiveEgp(amount, "write-off")
    requireCurrentSnapshot(debt.id, debt.snapshotVersion)
    require(!debt.closed) { "debt with ${debt.counterparty} is already settled" }
    require(date >= debt.date) { "a write-off cannot be dated before the debt (${debt.date})" }
    require(amount <= debt.outstanding) {
        "write-off ${amount.format()} exceeds the outstanding ${debt.outstanding.format()}"
    }
    require(categories[writeOffCategoryId]?.kind == CategoryKind.EXPENSE) {
        "a write-off needs an expense category"
    }
    val posted = postExpense(debt.trackingAccountId, writeOffCategoryId, amount, date, createdAt,
        note = "Written off: ${debt.counterparty}")
    protectFromReversal(posted.id)
    val s = Settlement(newId(), date, createdAt, SettlementKind.WRITE_OFF, amount)
    return debt.copy(settlements = debt.settlements + s, snapshotVersion = nextSnapshotVersion(debt.id))
}
