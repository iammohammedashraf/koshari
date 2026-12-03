@file:OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)

package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate

/**
 * P-17 expected income. Salary is a recurring expected income. It becomes income
 * only when the user confirms it was received; until then it appears only in the
 * Outlook, labelled expected.
 *
 * @param irregular irregular income is excluded from the Conservative scenario.
 * @param confidencePercent optional haircut, 1..100, applied in the Expected
 *   scenario (P-16); 100 means no haircut. Anything below 100 is also treated as
 *   uncertain and left out of Conservative.
 */
data class ExpectedIncome(
    val id: String,
    val date: LocalDate,
    val amount: Money,
    val label: String,
    val irregular: Boolean = false,
    val confidencePercent: Int = 100,
    val receivedEventId: String? = null,
    /** Ledger-owned row-state version, same convention as loans and instalment plans. */
    val snapshotVersion: Int = 0,
) {
    init {
        Koshari10.requireEgp(amount)
        require(amount.minor > 0) { "expected income must be positive" }
        require(confidencePercent in 1..100) { "confidence must be 1..100, got $confidencePercent" }
    }

    val isReceived: Boolean get() = receivedEventId != null
    val isUncertain: Boolean get() = irregular || confidencePercent < 100
}

/**
 * Registers a new expected income with the ledger: the ledger records the exact
 * row state it issued, the same convention as loans and instalment plans.
 * Only a registered row can be confirmed or projected.
 */
fun Ledger.registerExpectedIncome(expected: ExpectedIncome): ExpectedIncome {
    require(expected.snapshotVersion == 0) { "expected income ${expected.id} is already registered" }
    // A row registered as already received could name another row's confirmation
    // event; unconfirm would then reverse that row's income while it still points
    // to it. Received rows only ever come from confirmExpectedIncome.
    require(!expected.isReceived) { "expected income ${expected.id} is already confirmed; only confirmExpectedIncome marks a row received" }
    require(expected.id.isNotBlank()) { "expected income id must not be blank" }
    require(expected.id !in persistedSnapshotVersions) { "id ${expected.id} already belongs to another ledger record" }
    // Expected rows share the ledger's id namespace with bound debts: a debt's
    // id lives in the binding map before any snapshot exists, and registering a
    // row under it would corrupt both records' snapshot checks, so it is
    // rejected here too.
    require(expected.id !in persistedEntityBindings) { "id ${expected.id} already belongs to a bound debt" }
    return expected.copy(snapshotVersion = issueSnapshot(expected.id, expected.copy(snapshotVersion = 0)))
}

/**
 * Confirms receipt: the only place expected income turns into posted income
 * (P-17). Returns the posted event and the expected row marked received.
 * The actual amount may differ from the expected one.
 *
 * Only the exact row state this ledger issued can be confirmed: a copied or
 * edited object (a cleared receivedEventId, a changed amount) fails closed, so
 * one expected row can never post two incomes. The posted event is protected
 * from plain reversal; undoing a confirmation goes through
 * [unconfirmExpectedIncome], which restores the expected line in the same step.
 */
fun Ledger.confirmExpectedIncome(
    expected: ExpectedIncome,
    accountId: String,
    categoryId: String,
    receivedAmount: Money,
    receivedDate: LocalDate,
    createdAt: Instant,
): Pair<LedgerEvent, ExpectedIncome> {
    require(!expected.isReceived) { "expected income ${expected.id} is already confirmed" }
    requireIssuedSnapshot(expected.id, expected.snapshotVersion, expected.copy(snapshotVersion = 0))
    val event = postIncome(
        accountId = accountId,
        categoryId = categoryId,
        amount = receivedAmount,
        date = receivedDate,
        createdAt = createdAt,
        note = expected.label,
        source = EventSource.RECURRING,
    )
    protectFromReversalFor(expected.id, event.id)
    val updated = expected.copy(receivedEventId = event.id)
    return event to updated.copy(snapshotVersion = issueSnapshot(updated.id, updated.copy(snapshotVersion = 0)))
}

/**
 * Undoes a confirmation: reverses the protected income event (the only way that
 * event can be reversed) and returns the expected row unreceived, so the
 * Outlook shows the line as expected again. A mistaken confirmation is never
 * corrected by reversing the income directly (it is protected) or by editing
 * the row (a forged row fails the issued-state check).
 */
fun Ledger.unconfirmExpectedIncome(
    expected: ExpectedIncome,
    effectiveDate: LocalDate,
    createdAt: Instant,
    note: String? = null,
): Pair<LedgerEvent, ExpectedIncome> {
    require(expected.isReceived) { "expected income ${expected.id} is not confirmed" }
    requireIssuedSnapshot(expected.id, expected.snapshotVersion, expected.copy(snapshotVersion = 0))
    val reversal = reverseProtectedEvent(
        expected.id,
        expected.receivedEventId!!,
        effectiveDate,
        createdAt,
        note ?: "unconfirm expected income ${expected.id}",
    )
    val updated = expected.copy(receivedEventId = null)
    return reversal to updated.copy(snapshotVersion = issueSnapshot(updated.id, updated.copy(snapshotVersion = 0)))
}

/** A dated known outflow: a bill, a commitment, a loan instalment, a rent payment. */
data class Commitment(val id: String, val date: LocalDate, val amount: Money, val label: String) {
    init {
        Koshari10.requireEgp(amount)
        require(amount.minor > 0) { "a commitment amount is positive; it is subtracted" }
    }
}

enum class Scenario { EXPECTED, CONSERVATIVE, WHAT_IF }

/** One point on the projected-balance timeline. [item] is null for the starting point. */
data class TimelinePoint(
    val date: LocalDate,
    val label: String,
    val change: Money,
    val balanceAfter: Money,
    val isExpectedIncome: Boolean,
)

/**
 * P-16 outlook result. [lowestBalance] is the lowest projected balance on the
 * timeline (including the start), [lowestDate] when it happens and [lowestCause]
 * the label of the item that caused it (null when the start is the lowest).
 * [safeToSpendNow] = lowest balance minus reserve, never below zero.
 * [shortfall] is how far below the reserve the lowest balance falls, zero if it
 * never does, and [shortfallDate] is the date of that dip.
 */
data class Outlook(
    val scenario: Scenario,
    val timeline: List<TimelinePoint>,
    val lowestBalance: Money,
    val lowestDate: LocalDate,
    val lowestCause: String?,
    val safeToSpendNow: Money,
    val shortfall: Money,
    val shortfallDate: LocalDate?,
)

object OutlookEngine {

    /**
     * Builds the dated timeline from [today] to [horizon] (the next expected
     * payday, inclusive) and applies the chronological lowest-balance rule.
     *
     * - [startingLiquidCash] excludes credit limits; the caller passes only cash
     *   the user actually holds.
     * - Items before [today] or after [horizon] are ignored. Already-received
     *   expected income is ignored (it is in the balance).
     * - On the same date, outflows apply before inflows, so the projection is
     *   never rosier than the worst order of the day.
     * - EXPECTED includes expected income, reduced by its confidence haircut.
     *   CONSERVATIVE leaves out uncertain income. WHAT_IF is EXPECTED plus the
     *   extra [whatIf] items the user typed (positive amounts are inflows,
     *   negative are outflows).
     */
    fun project(
        ledger: Ledger,
        scenario: Scenario,
        today: LocalDate,
        horizon: LocalDate,
        startingLiquidCash: Money,
        reserve: Money,
        commitments: List<Commitment>,
        expectedIncome: List<ExpectedIncome>,
        whatIf: List<Pair<LocalDate, Money>> = emptyList(),
    ): Outlook {
        require(horizon >= today) { "horizon $horizon is before today $today" }
        Koshari10.requireEgp(startingLiquidCash)
        Koshari10.requireEgp(reserve)
        require(reserve.minor >= 0) { "reserve cannot be negative" }
        whatIf.forEach { Koshari10.requireEgp(it.second) }
        // One commitment counts once: a repeated id (a card due listed next to its
        // own repayment, or a caller bug) would subtract the same money twice.
        require(commitments.distinctBy { it.id }.size == commitments.size) {
            "duplicate commitment ids: ${commitments.map { it.id }}"
        }
        // The same expected row listed twice would add its income twice.
        require(expectedIncome.distinctBy { it.id }.size == expectedIncome.size) {
            "duplicate expected income ids: ${expectedIncome.map { it.id }}"
        }
        // Expected income is projected only from the exact row state this ledger
        // issued: a stale or forged row (old amount, old version, unknown id)
        // would overstate safe-to-spend, so it fails closed instead.
        expectedIncome.forEach {
            ledger.requireIssuedSnapshot(it.id, it.snapshotVersion, it.copy(snapshotVersion = 0))
        }
        val zero = Money.zero(startingLiquidCash.currency)

        data class Item(val date: LocalDate, val label: String, val delta: Money, val income: Boolean)

        val items = ArrayList<Item>()
        // An overdue commitment is still owed: it counts as due today instead of
        // vanishing from the projection and overstating safe-to-spend.
        commitments.forEach { items += Item(if (it.date < today) today else it.date, it.label, -it.amount, false) }
        expectedIncome.filter { !it.isReceived }.forEach {
            val include = scenario != Scenario.CONSERVATIVE || !it.isUncertain
            if (include) {
                // The haircut rounds down: a projection must never overstate
                // money that has not arrived (1 piastre at 50% projects as 0).
                val amt = if (scenario == Scenario.CONSERVATIVE || it.confidencePercent == 100) it.amount
                else it.amount.times(BigDecimal(it.confidencePercent).movePointLeft(2), RoundingMode.FLOOR)
                items += Item(it.date, it.label, amt, true)
            }
        }
        if (scenario == Scenario.WHAT_IF) {
            whatIf.forEach { (d, m) -> items += Item(d, "What-if", m, m.minor > 0) }
        }
        // Past-dated expected income stays excluded (money that has not arrived
        // is never counted); the clamp above already lifted overdue commitments.
        val ordered = items
            .filter { it.date >= today && it.date <= horizon }
            .sortedWith(compareBy<Item> { it.date }.thenBy { it.delta.minor >= 0 })

        var running = startingLiquidCash
        var lowest = startingLiquidCash
        var lowestDate = today
        var lowestCause: String? = null
        val timeline = ArrayList<TimelinePoint>()
        for (it in ordered) {
            running += it.delta
            timeline += TimelinePoint(it.date, it.label, it.delta, running, it.income)
            if (running < lowest) {
                lowest = running; lowestDate = it.date; lowestCause = it.label
            }
        }
        val room = lowest - reserve
        val safe = if (room < zero) zero else room
        val shortfall = if (room < zero) -room else zero
        return Outlook(
            scenario = scenario,
            timeline = timeline,
            lowestBalance = lowest,
            lowestDate = lowestDate,
            lowestCause = lowestCause,
            safeToSpendNow = safe,
            shortfall = shortfall,
            shortfallDate = if (shortfall.minor > 0) lowestDate else null,
        )
    }
}
