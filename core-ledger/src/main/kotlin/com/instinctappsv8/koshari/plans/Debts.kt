package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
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

/**
 * The pack's `receivable.status` (docs/03-architecture.md 3.3), derived rather than stored: a debt
 * is closed when nothing is outstanding and open otherwise. A stored flag could disagree with the
 * money after a correction reopened a balance, and the money is the truth.
 */
enum class DebtStatus { OPEN, CLOSED }

data class Settlement(
    val id: String,
    val date: LocalDate,
    val createdAt: Instant,
    val kind: SettlementKind,
    val amount: Money,
    /** The ledger event this settlement posted, for traceability and P-18 audit. */
    val eventId: String,
) {
    /** Kind, amount and date as the ledger registered them. */
    val meta: String get() = "$kind|${amount.minor}|$date"

    init {
        require(id.isNotBlank()) { "settlement id is required" }
        Koshari10.requireEgp(amount)
        require(amount.minor > 0) { "settlement amount must be positive, got ${amount.format()}" }
        require(eventId.isNotBlank()) { "a settlement must reference its ledger event" }
    }
}

/** A-01: the audit record of a corrected settlement. The settlement itself stays in the debt. */
data class Correction(
    val id: String,
    val settlementId: String,
    val date: LocalDate,
    val createdAt: Instant,
    val reason: String,
    /** The ledger reversal event this correction posted. */
    val reversalEventId: String,
) {
    init {
        require(id.isNotBlank() && settlementId.isNotBlank()) { "correction ids are required" }
        require(reason.isNotBlank()) { "a correction needs a reason" }
        require(reversalEventId.isNotBlank()) { "a correction must reference its ledger reversal" }
    }
}

/** What the user is shown before confirming a correction; the correction call needs it back. */
data class CorrectionPreview(
    val debtId: String,
    val settlementId: String,
    val kind: SettlementKind,
    val amount: Money,
    val outstandingBefore: Money,
    val outstandingAfter: Money,
    val laterSettlementsKept: Int,
    val snapshotVersion: Int,
    /** The correction date and reason the user is confirming. */
    val date: LocalDate,
    val reason: String,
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
    val corrections: List<Correction> = emptyList(),
    /** F-060: the person this debt is with. Null on debts written before people existed. */
    val personId: String? = null,
    /** F-061: the day it is due. Null means no due date was given, so it can never be overdue. */
    val dueDate: LocalDate? = null,
) {
    init {
        require(id.isNotBlank()) { "debt id is required" }
        require(counterparty.isNotBlank()) { "counterparty is required" }
        Koshari10.requireEgp(principal)
        require(principal.minor > 0) { "debt principal must be positive" }
        require(settlements.all { it.date >= date }) { "a settlement cannot be dated before the debt" }
        require(trackingAccountId.isNotBlank()) { "tracking account id is required" }
        require(settlements.map { it.id }.toSet().size == settlements.size) { "duplicate settlement id" }
        require(corrections.map { it.settlementId }.toSet().size == corrections.size) { "a settlement is corrected once" }
        require(corrections.all { c -> settlements.any { it.id == c.settlementId && c.date >= it.date } }) {
            "a correction must refer to a settlement of this debt and not predate it"
        }
        require(active.fold(Money.zero(principal.currency)) { a, x -> a + x.amount } <= principal) {
            "settlements exceed the principal"
        }
        require(personId == null || personId.isNotBlank()) { "a person id is a value or nothing, never blank" }
        require(dueDate == null || dueDate >= date) { "a debt cannot be due before it was made" }
    }

    private val correctedIds: Set<String> get() = corrections.map { it.settlementId }.toSet()

    /** Settlements still in force (not corrected). The full list stays in [settlements]. */
    val active: List<Settlement> get() = settlements.filter { it.id !in correctedIds }

    fun isCorrected(settlementId: String): Boolean = settlementId in correctedIds

    /** Settlements in date order (ties by creation time, then id). */
    val ordered: List<Settlement> get() =
        settlements.sortedWith(compareBy({ it.date }, { it.createdAt }, { it.id }))

    val settled: Money get() = active.fold(Money.zero(principal.currency)) { a, s -> a + s.amount }

    val outstanding: Money get() = principal - settled

    val closed: Boolean get() = outstanding.isZero()

    /** The pack's status column, derived from the balance so it can never disagree with it. */
    val status: DebtStatus get() = if (closed) DebtStatus.CLOSED else DebtStatus.OPEN

    /**
     * F-062: overdue means money is still owed and the due date has passed. A debt due today is due,
     * not overdue, and a closed debt is never overdue however old its due date is.
     */
    fun isOverdue(today: LocalDate): Boolean = !closed && dueDate != null && dueDate < today

    /** Due today: the state the overdue rule must not confuse with overdue. */
    fun isDueToday(today: LocalDate): Boolean = !closed && dueDate == today

    /**
     * The lowest outstanding this debt shows on [from] or any later settlement or
     * correction date. A new settlement dated [from] must fit under it, so no
     * dated report ever shows a negative outstanding.
     */
    fun minOutstandingFrom(from: LocalDate): Money {
        val dates = (listOf(from) + settlements.map { it.date } + corrections.map { it.date }).filter { it >= from }
        return dates.map { outstandingOn(it) }.minByOrNull { it.minor } ?: outstanding
    }

    /** The terms a ledger binds at issue time; a forged copy cannot match them. */
    val fingerprint: String
        get() = "$direction|$counterparty|${principal.minor}|$date|$trackingAccountId|${personId ?: ""}|${dueDate ?: ""}"

    /** Outstanding on [asOf], counting only settlements dated on or before it. */
    fun outstandingOn(asOf: LocalDate): Money {
        if (asOf < date) return Money.zero(principal.currency)
        // A settlement counts on [asOf] if it was dated by then and its correction (if any) was not yet in effect.
        return settlements
            .filter { st -> st.date <= asOf && corrections.none { it.settlementId == st.id && it.date <= asOf } }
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
    // The ledger's own record of which event is which settlement must match the object we were handed.
    require(childIds(debt.id) == debt.settlements.map { it.id }.toSet()) { "the debt's settlements do not match the ledger" }
    debt.settlements.forEach { st ->
        require(childEventId(debt.id, st.id) == st.eventId && childMeta(debt.id, st.id) == st.meta) {
            "settlement ${st.id} does not match the ledger"
        }
        require(events.firstOrNull { it.id == st.eventId }?.createdAt == st.createdAt) {
            "settlement ${st.id} time does not match the ledger event"
        }
        require(isChildCorrected(debt.id, st.id) == debt.isCorrected(st.id)) {
            "settlement ${st.id} correction state does not match the ledger"
        }
    }
    require(debt.corrections.map { it.id }.toSet().size == debt.corrections.size) { "correction ids must be unique" }
    // Each correction must be the ledger's own reversal of that settlement's event, on the same date.
    debt.corrections.forEach { c ->
        val st = debt.settlements.firstOrNull { it.id == c.settlementId }
        val rev = events.firstOrNull { it.id == c.reversalEventId }
        require(st != null && rev != null && rev.kind == EventKind.REVERSAL &&
            rev.reversesEventId == st.eventId && rev.effectiveDate == c.date) {
            "correction ${c.id} does not match the ledger reversal"
        }
        require(rev!!.createdAt == c.createdAt && rev.note == "Correction of ${debt.counterparty}: ${c.reason}") {
            "correction ${c.id} reason or time does not match the ledger reversal"
        }
    }
    // The dated outstanding must never go negative on any day that matters.
    val days = (debt.settlements.map { it.date } + debt.corrections.map { it.date } + debt.date).toSortedSet()
    days.forEach { day ->
        require(debt.outstandingOn(day).minor >= 0) { "debt with ${debt.counterparty} would owe a negative amount on $day" }
    }
    val expected = if (debt.direction == DebtDirection.LENT) debt.outstanding else -debt.outstanding
    val actual = balanceOf(debt.trackingAccountId)
    require(actual == expected) {
        "debt with ${debt.counterparty} does not match its account: ledger ${actual.format()}, debt says ${expected.format()}"
    }
}

/**
 * Data layer, on load: runs the same fail-closed checks every posting runs
 * (binding, settlements, corrections, dated outstanding, account balance) over a
 * restored debt. Throws IllegalArgumentException when the debt does not match the ledger.
 */
@com.instinctappsv8.koshari.ledger.LedgerInternalApi
fun Ledger.verifyRestoredDebt(debt: Debt) {
    requireTrackingMatches(debt)
    // The origin event is the one just before the bind position: it must be this debt's
    // lend/borrow (direction, counterparty, date and principal), so the stored descriptive
    // fields cannot drift from the money that actually moved.
    val seq = persistedEntityBoundAt.getValue(debt.id)
    require(seq >= 1) { "the debt has no origin event" }
    val origin = events[seq - 1]
    val note = if (debt.direction == DebtDirection.LENT) "Lent to ${debt.counterparty}" else "Borrowed from ${debt.counterparty}"
    val leg = origin.legs.singleOrNull { it.accountId == debt.trackingAccountId }
    val expectedLeg = if (debt.direction == DebtDirection.LENT) debt.principal else -debt.principal
    require(origin.note == note && origin.effectiveDate == debt.date && leg?.amount == expectedLeg) {
        "the debt does not match its origin event"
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
    personId: String? = null,
    dueDate: LocalDate? = null,
): Debt {
    require(counterparty.isNotBlank()) { "counterparty is required" }
    require(!isAccountBound(fundingAccountId)) { "the other account of a debt cannot be another debt's tracking account" }
    requirePositiveEgp(amount, "loan amount")
    requireFreshTrackingAccount(receivableAccountId, DebtDirection.LENT)
    postTransferBound(fundingAccountId, receivableAccountId, amount, date, createdAt, note = "Lent to $counterparty")
        .forEach { protectFromReversal(it.id) }
    val debt = Debt(newId(), DebtDirection.LENT, counterparty, receivableAccountId, amount, date,
        personId = personId, dueDate = dueDate)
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
    personId: String? = null,
    dueDate: LocalDate? = null,
): Debt {
    require(counterparty.isNotBlank()) { "counterparty is required" }
    require(!isAccountBound(receivingAccountId)) { "the other account of a debt cannot be another debt's tracking account" }
    requirePositiveEgp(amount, "borrowed amount")
    requireFreshTrackingAccount(liabilityAccountId, DebtDirection.BORROWED)
    postTransferBound(liabilityAccountId, receivingAccountId, amount, date, createdAt, note = "Borrowed from $counterparty")
        .forEach { protectFromReversal(it.id) }
    val debt = Debt(newId(), DebtDirection.BORROWED, counterparty, liabilityAccountId, amount, date,
        personId = personId, dueDate = dueDate)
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
    require(!isAccountBound(cashAccountId)) { "a debt payment must use an ordinary cash account, not a debt tracking account" }
    requireCurrentSnapshot(debt.id, debt.snapshotVersion)
    require(!debt.closed) { "debt with ${debt.counterparty} is already settled" }
    require(date >= debt.date) { "a payment cannot be dated before the debt (${debt.date})" }
    require(amount <= debt.outstanding && amount <= debt.minOutstandingFrom(date)) {
        "payment ${amount.format()} exceeds the outstanding ${debt.minOutstandingFrom(date).format()}"
    }
    requireTrackingMatches(debt)
    val (from, to) = when (debt.direction) {
        DebtDirection.LENT -> debt.trackingAccountId to cashAccountId
        DebtDirection.BORROWED -> cashAccountId to debt.trackingAccountId
    }
    // Validate and post before touching the snapshot: a failed post leaves it untouched.
    val posted = postTransferBound(from, to, amount, date, createdAt, note = "Debt payment: ${debt.counterparty}")
    check(posted.size == 1) { "a debt payment must post exactly one event" }
    posted.forEach { protectFromReversal(it.id) }
    val s = Settlement(newId(), date, createdAt, SettlementKind.PAYMENT, amount, posted.single().id)
    registerChildEvent(debt.id, s.id, s.eventId, s.meta)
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
    require(amount <= debt.outstanding && amount <= debt.minOutstandingFrom(date)) {
        "write-off ${amount.format()} exceeds the outstanding ${debt.minOutstandingFrom(date).format()}"
    }
    require(categories[writeOffCategoryId]?.kind == CategoryKind.EXPENSE) {
        "a write-off needs an expense category"
    }
    requireTrackingMatches(debt)
    val posted = postExpenseBound(debt.trackingAccountId, writeOffCategoryId, amount, date, createdAt,
        note = "Written off: ${debt.counterparty}")
    protectFromReversal(posted.id)
    val s = Settlement(newId(), date, createdAt, SettlementKind.WRITE_OFF, amount, posted.id)
    registerChildEvent(debt.id, s.id, s.eventId, s.meta)
    return debt.withSettlement(s, nextSnapshotVersion(debt.id))
}

/** Show the user what a correction would do. Posts nothing. The date and reason are part of what is confirmed. */
fun Ledger.previewCorrection(debt: Debt, settlementId: String, date: LocalDate, reason: String): CorrectionPreview {
    val preview = buildCorrectionPreview(debt, settlementId, date, reason)
    issueConfirmation(debt.id, settlementId, preview.toString())
    return preview
}

private fun Ledger.buildCorrectionPreview(debt: Debt, settlementId: String, date: LocalDate, reason: String): CorrectionPreview {
    require(reason.isNotBlank()) { "a correction needs a reason" }
    requireTrackingMatches(debt)
    requireCurrentSnapshot(debt.id, debt.snapshotVersion)
    val s = requireNotNull(debt.settlements.firstOrNull { it.id == settlementId }) { "unknown settlement $settlementId" }
    require(!debt.isCorrected(settlementId)) { "settlement $settlementId is already corrected" }
    require(date >= s.date) { "a correction cannot be dated before the settlement (${s.date})" }
    val order = debt.ordered.filter { !debt.isCorrected(it.id) }
    val later = order.size - 1 - order.indexOfFirst { it.id == s.id }
    val preview = CorrectionPreview(
        debtId = debt.id,
        settlementId = s.id,
        kind = s.kind,
        amount = s.amount,
        outstandingBefore = debt.outstanding,
        outstandingAfter = debt.outstanding + s.amount,
        laterSettlementsKept = later,
        snapshotVersion = debt.snapshotVersion,
        date = date,
        reason = reason,
    )
    return preview
}

/**
 * A-01: correct a settlement or write-off after the user confirmed [confirmation]
 * (from [previewCorrection], which carries the date and reason). The ledger finds
 * the event from its own record, never from the caller's object, reverses it
 * (the reversal is dated [CorrectionPreview.date], so earlier reports keep
 * showing what was known then), and the debt records the correction. Original
 * settlement, event, reversal and correction all stay. Later settlements are
 * untouched. If the ledger refuses the reversal nothing changes.
 */
fun Ledger.correctSettlement(debt: Debt, confirmation: CorrectionPreview, createdAt: Instant): Debt {
    val fresh = buildCorrectionPreview(debt, confirmation.settlementId, confirmation.date, confirmation.reason)
    require(fresh == confirmation) { "the confirmation does not match this correction; show the preview again" }
    val s = debt.settlements.first { it.id == confirmation.settlementId }
    val reversal = correctChildEvent(
        debt.id, s.id, confirmation.date, createdAt,
        note = "Correction of ${debt.counterparty}: ${confirmation.reason}",
        confirmationToken = confirmation.toString(),
    )
    val c = Correction(newId(), s.id, confirmation.date, createdAt, confirmation.reason, reversal.id)
    return debt.copy(corrections = debt.corrections + c, snapshotVersion = nextSnapshotVersion(debt.id))
}

// The only places that may post on a debt's tracking account (the ledger refuses everyone else).
private fun Ledger.postTransferBound(from: String, to: String, amount: Money, date: LocalDate, createdAt: Instant, note: String) =
    allowBoundPosting { postTransfer(from, to, amount, date, createdAt, note = note) }

private fun Ledger.postExpenseBound(account: String, category: String, amount: Money, date: LocalDate, createdAt: Instant, note: String) =
    allowBoundPosting { postExpense(account, category, amount, date, createdAt, note = note) }
