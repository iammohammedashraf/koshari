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
    /** The ledger event this settlement posted, for traceability and P-18 audit. */
    val eventId: String,
) {
    init {
        require(id.isNotBlank()) { "settlement id is required" }
        Koshari10.requireEgp(amount)
        require(amount.minor > 0) { "settlement amount must be positive, got ${amount.format()}" }
        require(eventId.isNotBlank()) { "a settlement must reference its ledger event" }
    }
}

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
    init {
        require(id.isNotBlank()) { "debt id is required" }
        require(counterparty.isNotBlank()) { "counterparty is required" }
        Koshari10.requireEgp(principal)
        require(principal.minor > 0) { "debt principal must be positive" }
        require(settlements.all { it.date >= date }) { "a settlement cannot be dated before the debt" }
        require(settlements.fold(Money.zero(principal.currency)) { a, x -> a + x.amount } <= principal) {
            "settlements exceed the principal"
        }
    }

    /** Settlements in date order (ties by creation time, then id). */
    val ordered: List<Settlement> get() =
        settlements.sortedWith(compareBy({ it.date }, { it.createdAt }, { it.id }))

    val settled: Money get() = settlements.fold(Money.zero(principal.currency)) { a, s -> a + s.amount }

    val outstanding: Money get() = principal - settled

    val closed: Boolean get() = outstanding.isZero()

    /** The terms a ledger binds at issue time; a forged copy cannot match them. */
    val fingerprint: String get() = "$direction|${principal.minor}|$date|$trackingAccountId"

    /** Outstanding on [asOf], counting only settlements dated on or before it. */
    fun outstandingOn(asOf: LocalDate): Money {
        if (asOf < date) return Money.zero(principal.currency)
        return settlements.filter { it.date <= asOf }
            .fold(principal) { a, s -> a - s.amount }
    }
}

/**
 * Fail closed: the debt's tracking account must hold exactly its outstanding
 * (receivable positive, liability negative). A Debt whose numbers do not match
 * the ledger (forged, stale content, or an account shared with other money)
 * cannot post anything.
 */
private fun Ledger.requireTrackingMatches(debt: Debt) {
    requireEntityBinding(debt.id, debt.trackingAccountId, debt.fingerprint)
    val expected = if (debt.direction == DebtDirection.LENT) debt.outstanding else -debt.outstanding
    val actual = balanceOf(debt.trackingAccountId)
    require(actual == expected) {
        "debt with ${debt.counterparty} does not match its account: ledger ${actual.format()}, debt says ${expected.format()}"
    }
}

/** A debt's tracking account is dedicated to it: it starts at zero and has the right nature. */
private fun Ledger.requireFreshTrackingAccount(accountId: String, direction: DebtDirection) {
    val account = requireNotNull(accounts[accountId]) { "unknown account $accountId" }
    when (direction) {
        DebtDirection.LENT -> require(!account.isLiability) { "a receivable cannot sit on a card or pay-later account" }
        DebtDirection.BORROWED -> require(account.isLiability) { "borrowed money needs a liability account" }
    }
    require(!isAccountBound(accountId)) { "account ${account.name} already belongs to a debt" }
    require(balanceOf(accountId).isZero()) {
        "account ${account.name} already holds money; each debt needs its own tracking account"
    }
}

private fun Debt.withSettlement(s: Settlement, version: Int): Debt =
    copy(settlements = (settlements + s).sortedWith(compareBy({ it.date }, { it.createdAt }, { it.id })),
        snapshotVersion = version)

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
    requireFreshTrackingAccount(receivableAccountId, DebtDirection.LENT)
    postTransfer(fundingAccountId, receivableAccountId, amount, date, createdAt, note = "Lent to $counterparty")
        .forEach { protectFromReversal(it.id) }
    val debt = Debt(newId(), DebtDirection.LENT, counterparty, receivableAccountId, amount, date)
    bindEntityAccount(debt.id, receivableAccountId, debt.fingerprint)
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
    requireFreshTrackingAccount(liabilityAccountId, DebtDirection.BORROWED)
    postTransfer(liabilityAccountId, receivingAccountId, amount, date, createdAt, note = "Borrowed from $counterparty")
        .forEach { protectFromReversal(it.id) }
    val debt = Debt(newId(), DebtDirection.BORROWED, counterparty, liabilityAccountId, amount, date)
    bindEntityAccount(debt.id, liabilityAccountId, debt.fingerprint)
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
    requireTrackingMatches(debt)
    val (from, to) = when (debt.direction) {
        DebtDirection.LENT -> debt.trackingAccountId to cashAccountId
        DebtDirection.BORROWED -> cashAccountId to debt.trackingAccountId
    }
    // Validate and post before touching the snapshot: a failed post leaves it untouched.
    val posted = postTransfer(from, to, amount, date, createdAt, note = "Debt payment: ${debt.counterparty}")
    posted.forEach { protectFromReversal(it.id) }
    val s = Settlement(newId(), date, createdAt, SettlementKind.PAYMENT, amount, posted.first().id)
    return debt.withSettlement(s, nextSnapshotVersion(debt.id))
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
    requireTrackingMatches(debt)
    val posted = postExpense(debt.trackingAccountId, writeOffCategoryId, amount, date, createdAt,
        note = "Written off: ${debt.counterparty}")
    protectFromReversal(posted.id)
    val s = Settlement(newId(), date, createdAt, SettlementKind.WRITE_OFF, amount, posted.id)
    return debt.withSettlement(s, nextSnapshotVersion(debt.id))
}
