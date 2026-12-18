package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/**
 * F-011's query layer: one account's transactions, as plain values.
 *
 * The account detail screen is built on this and nothing else, so the rules live here rather than in
 * a composable: what counts as a row, what order rows come in, which side of the event the account
 * is on, and where a period begins and ends. No screen, no state, no strings.
 *
 * The rules it encodes are the ledger's, not its own:
 * - A row is an event that has at least one leg on the account, and it appears once however many
 *   legs it has there. Splits, transfers and reversals are single rows.
 * - The amount is the account's own side of the event, signed the way the ledger signs it: negative
 *   when money leaves the account, positive when it arrives. It is the sum of the account's legs, so
 *   an event that touches the account twice still reads as one movement.
 * - The other side is what the money moved against: a category for an expense or income, the other
 *   account for a transfer, several categories for a split, and nothing for an adjustment.
 * - The period is decided by each event's effective date, and both ends are included, the same rule
 *   the reporting layer uses. A reversal counts where the ledger dated it, so an edit is neutral in
 *   the periods it did not change and a delete cancels from the day it was made.
 * - Newest first, and ties broken by creation time and then id, so the same ledger always draws the
 *   same list and a test can assert an order rather than a set.
 * - Nothing is filtered out: a reversed event still appears, flagged, because the account's balance
 *   is the sum of every row and a list that hid one would not add up to it.
 */
data class AccountTransaction(
    val eventId: String,
    val date: LocalDate,
    val createdAt: Instant,
    val kind: EventKind,
    /** The account's own side of the event, signed: negative leaves the account. */
    val amount: Money,
    val other: OtherSide,
    val note: String?,
    /** A later event has reversed this one, so it no longer moves the balance. */
    val reversed: Boolean,
    /** This event is itself a reversal of an earlier one. */
    val isReversal: Boolean,
    /**
     * The fee this transaction carries, when it carries one and this account paid it. The amount
     * above leaves the fee out, so the row keeps the transaction's own figure and the fee is drawn
     * as its own line; the account's net movement still counts it, because the account is down it.
     */
    val fee: CarriedFee? = null,
)

/** What the money moved against, in ids only: the label is the screen's, in the user's language. */
sealed interface OtherSide {
    /** An expense or income: one category. */
    data class Category(val id: String) : OtherSide

    /** A transfer: the account on the other end. */
    data class Account(val id: String) : OtherSide

    /** A split: [count] categories in one event. */
    data class Split(val count: Int) : OtherSide

    /** Nothing on the other side, as an adjustment that only moves this account. */
    data object None : OtherSide
}

/**
 * One account's history for one period.
 *
 * [netMovement] is the sum of [rows], so a screen never has to reconcile a list with a total, and
 * [closingBalance] is the account's balance at the end of the period: the same number the accounts
 * list shows when the period runs to today, and the number the period strip reads backwards from.
 */
data class AccountHistory(
    val accountId: String,
    val period: ReportPeriod?,
    val rows: List<AccountTransaction>,
    /**
     * The sum of [rows], or null when that sum is not representable as money (D-045).
     *
     * A period can hold rows that are all readable while their total is not: the sum leaves the
     * range the amount type can hold. The rows are still returned and the screen shows them; only
     * the total reports itself as unavailable. It is never worked out from the closing and opening
     * balances instead, because then the figure on screen would not be the total of the list.
     */
    val netMovement: Money?,
    /**
     * The balance at the end of the period, or null when that balance is not representable (D-082).
     *
     * The same containment [netMovement] has carried since D-045, for the same reason: the rows are
     * readable and the screen keeps them, and only the one figure that cannot be represented reports
     * itself as unavailable. It is never replaced by the cached balance, a previous period's figure
     * or a partial sum.
     */
    val closingBalance: Money?,
)

private fun zeroEgp(): Money = Money.zero(Currency.EGP)

/**
 * One account's transactions, newest first, optionally bounded by [period].
 *
 * A null period is the whole trail, which is what the detail screen opens on before the user picks
 * a strip. An unknown account is a programming error rather than an empty screen, so it fails here
 * instead of drawing a blank list that looks like an account with no history.
 */
fun Ledger.accountHistory(accountId: String, period: ReportPeriod? = null): AccountHistory {
    require(accountId in accounts) { "unknown account $accountId" }
    // Read once: the reversal set is a snapshot of the whole ledger, so copying it per row would
    // make a long history cost rows times reversed events.
    val reversedIds = persistedReversedEventIds
    val rows = events
        .filter { event -> event.legs.any { it.accountId == accountId } }
        .filter { event -> period == null || event.effectiveDate in period }
        .map { event -> event.toRow(accountId, reversedIds) }
        .sortedWith(
            compareByDescending<AccountTransaction> { it.date }
                .thenByDescending { it.createdAt }
                .thenByDescending { it.eventId },
        )
    // Summed in the ledger's own event order rather than in display order. The ledger never lets a
    // running balance leave the representable range, so an event that nets to zero for this account
    // cannot make the total overflow by being added before the event that offsets it.
    var net: Money? = zeroEgp()
    for (event in events) {
        if (period != null && event.effectiveDate !in period) continue
        val running = net ?: break
        net = try {
            running + event.accountDelta(accountId)
        } catch (e: ArithmeticException) {
            // D-045: the total does not fit. The rows are unaffected and are still returned.
            null
        }
    }
    // D-082: the closing figure is contained on its own. A period whose closing balance cannot be
    // represented keeps its rows, its period strip and its actions; only the figure goes.
    val closing = try {
        balanceThrough(accountId, period?.to)
    } catch (e: ArithmeticException) {
        null
    }
    return AccountHistory(accountId, period, rows, net, closing)
}

/**
 * The account's balance at the end of [through], or the whole trail when it is null.
 *
 * Computed from the events rather than from the cached balance, because a period that ends in the
 * past has no cached balance: the cache is today's.
 */
fun Ledger.balanceThrough(accountId: String, through: LocalDate? = null): Money {
    require(accountId in accounts) { "unknown account $accountId" }
    // Per event, then across events, the same boundaries rebuildBalance uses: an event whose legs
    // net to zero for this account must not overflow by being flattened into one running sum.
    return events
        .filter { event -> through == null || !event.effectiveDate.isAfter(through) }
        .fold(zeroEgp()) { acc, event -> acc + event.accountDelta(accountId) }
}

/** The account's own side of one event, netted inside the event so a zero-net event adds nothing. */
private fun LedgerEvent.accountDelta(accountId: String): Money =
    legs.filter { it.accountId == accountId }.fold(zeroEgp()) { acc, leg -> acc + leg.amount }

private fun LedgerEvent.toRow(accountId: String, reversedIds: Set<String>): AccountTransaction {
    // The fee is a leg of this event (the Owner's ruling of 18 December 2026), so it is taken out of
    // the figure and of the counterpart here: a transfer with a fee moved against the other account,
    // not against the fee's category, and its own amount is the transfer's.
    val carried = fee
    val feeLeg = feeAccountLeg
    val mine = legs.filter { it.accountId == accountId && it !== feeLeg }
    val amount = mine.fold(zeroEgp()) { acc, leg -> acc + leg.amount }
    val categories = legs.mapNotNull { it.categoryId }.distinct()
    val otherAccountLegs = legs.filter { it.accountId != null && it.accountId != accountId }
    // A fee paid from the account on the other end is still that account; only a fee leg from a third
    // account is left out of the counterpart.
    val withoutFee = otherAccountLegs.filterNot { it === feeLeg }
    val otherAccounts = (if (withoutFee.isEmpty()) otherAccountLegs else withoutFee)
        .mapNotNull { it.accountId }.distinct()
    // An adjustment only moves this account and its reason category is a label, not a counterpart,
    // so it reads as nothing on the other side even though the ledger records a category leg for it.
    // One category is the counterpart even when several accounts paid, because a split paid from two
    // accounts is still spending on that category; a transfer carries no category and falls through
    // to the account on the other end.
    val other = when {
        kind == EventKind.ADJUSTMENT -> OtherSide.None
        kind == EventKind.TRANSFER && otherAccounts.isNotEmpty() ->
            if (otherAccounts.size == 1) OtherSide.Account(otherAccounts.single()) else OtherSide.Split(otherAccounts.size)
        categories.size > 1 -> OtherSide.Split(categories.size)
        categories.size == 1 -> OtherSide.Category(categories.single())
        otherAccounts.size == 1 -> OtherSide.Account(otherAccounts.single())
        otherAccounts.size > 1 -> OtherSide.Split(otherAccounts.size)
        else -> OtherSide.None
    }
    return AccountTransaction(
        eventId = id,
        date = effectiveDate,
        createdAt = createdAt,
        kind = kind,
        amount = amount,
        other = other,
        note = note,
        reversed = id in reversedIds,
        isReversal = reversesEventId != null,
        fee = carried?.takeIf { feeLeg?.accountId == accountId },
    )
}
