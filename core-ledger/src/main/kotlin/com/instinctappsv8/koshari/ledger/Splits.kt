package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/** One slice of a split: an amount against a category (or account). Always positive. */
data class SplitPart(val id: String, val amount: Money)

/**
 * F-024 / F-025, P-01: ONE expense event whose category legs (and, for a payment
 * split across accounts, whose account legs) must add up exactly. Nothing is
 * rounded here: the parts are given in whole piastres and a mismatch is
 * rejected, never absorbed. Use [Money.split] to cut an even split; it hands the
 * leftover piastres to the first parts so the total is exact.
 *
 * Reversal and restore treat it as one event, so every leg moves together (P-18).
 */
fun Ledger.postSplitExpense(
    accountParts: List<SplitPart>,
    categoryParts: List<SplitPart>,
    date: LocalDate,
    createdAt: Instant,
    note: String? = null,
    source: EventSource = EventSource.MANUAL,
): LedgerEvent {
    require(accountParts.isNotEmpty()) { "a split expense needs at least one paying account" }
    require(categoryParts.isNotEmpty()) { "a split expense needs at least one category" }
    val zero = Money.zero(Currency.EGP)
    for (p in accountParts + categoryParts) {
        Koshari10.requireEgp(p.amount)
        require(p.amount > zero) { "every split part must be positive, got ${p.amount.format()}" }
    }
    require(accountParts.map { it.id }.toSet().size == accountParts.size) {
        "an account may appear once in a split; combine its amounts"
    }
    val paid = accountParts.fold(zero) { a, p -> a + p.amount }
    val categorised = categoryParts.fold(zero) { a, p -> a + p.amount }
    require(paid == categorised) {
        "split parts must add up exactly: accounts pay ${paid.format()} but categories total ${categorised.format()}"
    }
    return post(
        LedgerEvent(
            id = newId(),
            effectiveDate = date,
            createdAt = createdAt,
            kind = EventKind.EXPENSE,
            groupId = newId(),
            note = note,
            source = source,
            legs = accountParts.map { LedgerLeg(id = newId(), accountId = it.id, amount = -it.amount) } +
                categoryParts.map { LedgerLeg(id = newId(), categoryId = it.id, amount = it.amount) },
        ),
    )
}

/**
 * P-11: net worth as of [date], derived from the events alone (never stored).
 * Counts every event with effectiveDate <= date, so a reversal dated later
 * cancels the original from its own date, not retroactively.
 *
 * F-006 (D-047): legs on an account excluded from totals are left out, so the figure on a date and
 * the figure today are computed over the same set of accounts. The exclusion belongs to the account,
 * not to an event, so it applies to that account's whole history rather than from some date.
 */
fun Ledger.netWorthOn(date: LocalDate): Money {
    val counted = accountsCountedInTotals()
    return events.fold(Money.zero(Currency.EGP)) { acc, e ->
        if (e.effectiveDate > date) acc
        else acc + e.legs.filter { leg -> leg.accountId?.let(counted::contains) == true }
            .fold(Money.zero(Currency.EGP)) { d, l -> d + l.amount }
    }
}

/** Longest daily history range one call will compute (about ten years). */
const val MAX_NET_WORTH_SPAN_DAYS = 3660L

/**
 * Daily net worth from [from] to [to] inclusive (P-11 history). One pass over
 * the events (sorted by effective date) instead of a rescan per day, and a span
 * cap so a bad range cannot allocate without bound.
 */
fun Ledger.netWorthSeries(from: LocalDate, to: LocalDate): List<Pair<LocalDate, Money>> {
    require(!to.isBefore(from)) { "history range ends before it starts" }
    val days = java.time.temporal.ChronoUnit.DAYS.between(from, to)
    require(days < MAX_NET_WORTH_SPAN_DAYS) { "history range is longer than $MAX_NET_WORTH_SPAN_DAYS days" }
    val zero = Money.zero(Currency.EGP)
    val sorted = events.sortedBy { it.effectiveDate }
    // F-006 (D-047): the same accounts netWorth() counts, so a series cannot draw a line that its
    // own last point disagrees with.
    val counted = accountsCountedInTotals()
    var i = 0
    var running = zero
    fun delta(e: LedgerEvent) =
        e.legs.filter { leg -> leg.accountId?.let(counted::contains) == true }.fold(zero) { d, l -> d + l.amount }
    while (i < sorted.size && !sorted[i].effectiveDate.isAfter(from)) { running += delta(sorted[i]); i++ }
    val out = ArrayList<Pair<LocalDate, Money>>(days.toInt() + 1)
    var day = from
    while (true) {
        out += day to running
        if (day == to) break
        day = day.plusDays(1)
        while (i < sorted.size && !sorted[i].effectiveDate.isAfter(day)) { running += delta(sorted[i]); i++ }
    }
    return out
}

/**
 * F-028: events that look like the one being entered: same kind, same account,
 * same amount, same category, effective within [windowDays] of [date], not
 * reversed. A warning only: the caller decides whether to continue.
 */
fun Ledger.possibleDuplicates(
    kind: EventKind,
    accountId: String,
    categoryId: String,
    amount: Money,
    date: LocalDate,
    windowDays: Long = 1,
): List<LedgerEvent> {
    require(kind == EventKind.EXPENSE || kind == EventKind.INCOME) { "duplicate check applies to expense and income" }
    require(windowDays >= 0) { "duplicate window cannot be negative, got $windowDays" }
    Koshari10.requireEgp(amount)
    require(amount > Money.zero(Currency.EGP)) { "amount must be positive, got ${amount.format()}" }
    val reversed = persistedReversedEventIds
    val signed = if (kind == EventKind.EXPENSE) -amount else amount
    return events.filter { e ->
        e.kind == kind && e.id !in reversed &&
            kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(e.effectiveDate, date)) <= windowDays &&
            e.legs.any { it.accountId == accountId && it.amount == signed } &&
            e.legs.any { it.categoryId == categoryId }
    }
}
