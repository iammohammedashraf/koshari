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
 */
fun Ledger.netWorthOn(date: LocalDate): Money =
    events.fold(Money.zero(Currency.EGP)) { acc, e ->
        if (e.effectiveDate > date) acc
        else acc + e.legs.filter { it.accountId != null }.fold(Money.zero(Currency.EGP)) { d, l -> d + l.amount }
    }

/** Daily net worth from [from] to [to] inclusive (P-11 history). */
fun Ledger.netWorthSeries(from: LocalDate, to: LocalDate): List<Pair<LocalDate, Money>> {
    require(!to.isBefore(from)) { "history range ends before it starts" }
    return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }
        .map { it to netWorthOn(it) }.toList()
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
    val reversed = persistedReversedEventIds
    val signed = if (kind == EventKind.EXPENSE) -amount else amount
    return events.filter { e ->
        e.kind == kind && e.id !in reversed &&
            kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(e.effectiveDate, date)) <= windowDays &&
            e.legs.any { it.accountId == accountId && it.amount == signed } &&
            e.legs.any { it.categoryId == categoryId }
    }
}
