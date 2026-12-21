package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/**
 * Posting helpers, one per policy-shaped user action. Each builds balanced
 * events and posts them through [Ledger.post] so every validation applies.
 */

/** Opening balances are events too (P-02). */
fun Ledger.postOpeningBalance(
    accountId: String,
    amount: Money,
    openingCategoryId: String,
    date: LocalDate,
    createdAt: Instant,
): LedgerEvent {
    // P-04: the sign rule itself lives at the posting boundary (Ledger.validateLegs), so it holds for
    // every path that can build an opening balance, not only for callers of this helper. This one
    // still documents the shape the caller owes it: a card or pay-later account is posted with what
    // is owed as a negative balance, because the ledger stores a liability that way.
    return post(
        LedgerEvent(
            id = newId(),
            effectiveDate = date,
            createdAt = createdAt,
            kind = EventKind.OPENING_BALANCE,
            groupId = newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = accountId, amount = amount),
                LedgerLeg(id = newId(), categoryId = openingCategoryId, amount = -amount),
            ),
        ),
    )
}

fun Ledger.postExpense(
    accountId: String,
    categoryId: String,
    amount: Money,
    date: LocalDate,
    createdAt: Instant,
    note: String? = null,
    source: EventSource = EventSource.MANUAL,
): LedgerEvent {
    Koshari10.requireEgp(amount)
    require(amount > Money.zero(Currency.EGP)) { "expense amount must be positive, got ${amount.format()}" }
    return post(
    LedgerEvent(
        id = newId(),
        effectiveDate = date,
        createdAt = createdAt,
        kind = EventKind.EXPENSE,
        groupId = newId(),
        note = note,
        source = source,
        legs = listOf(
            LedgerLeg(id = newId(), accountId = accountId, amount = -amount),
            LedgerLeg(id = newId(), categoryId = categoryId, amount = amount),
        ),
    ),
    )
}

fun Ledger.postIncome(
    accountId: String,
    categoryId: String,
    amount: Money,
    date: LocalDate,
    createdAt: Instant,
    note: String? = null,
    source: EventSource = EventSource.MANUAL,
): LedgerEvent {
    Koshari10.requireEgp(amount)
    require(amount > Money.zero(Currency.EGP)) { "income amount must be positive, got ${amount.format()}" }
    return post(
    LedgerEvent(
        id = newId(),
        effectiveDate = date,
        createdAt = createdAt,
        kind = EventKind.INCOME,
        groupId = newId(),
        note = note,
        source = source,
        legs = listOf(
            LedgerLeg(id = newId(), accountId = accountId, amount = amount),
            LedgerLeg(id = newId(), categoryId = categoryId, amount = -amount),
        ),
    ),
    )
}

/**
 * P-03: a transfer moves value between your own accounts. It is not income and
 * not expense. A fee is a separate expense event with its own fee account, in
 * the same group, so reversing the transfer reverses the fee with it.
 */
fun Ledger.postTransfer(
    fromAccountId: String,
    toAccountId: String,
    amount: Money,
    date: LocalDate,
    createdAt: Instant,
    fee: Money? = null,
    feeAccountId: String? = null,
    feeCategoryId: String? = null,
    note: String? = null,
    /**
     * The event's id. A caller that can be asked to record the same transfer twice - a payment
     * retried after the screen that made it was recreated - passes the id it already used, so the
     * ledger refuses the second one instead of recording the money again.
     */
    eventId: String = newId(),
    /**
     * The group this transfer belongs to. A loan payment passes the loan's own id, so the payment
     * says which loan it was made for rather than leaving a caller to infer it from an account two
     * loans can share. Callers with nothing to say about a group keep the default.
     */
    groupId: String = newId(),
): List<LedgerEvent> {
    // Validate everything before recording anything: a fee problem must not
    // leave the transfer half-posted (P-03/P-18 atomic group).
    require(fromAccountId != toAccountId) { "a transfer needs two different accounts" }
    Koshari10.requireEgp(amount)
    require(amount > Money.zero(Currency.EGP)) { "transfer amount must be positive, got ${amount.format()}" }
    if (fee != null) {
        requireNotNull(feeAccountId) { "a fee needs the account it is paid from" }
        requireNotNull(feeCategoryId) { "a fee needs an expense category" }
        require(feeAccountId in accounts) { "unknown fee account $feeAccountId" }
        require(feeCategoryId in categories) { "unknown fee category $feeCategoryId" }
        Koshari10.requireEgp(fee)
        require(fee > Money.zero(Currency.EGP)) { "fee must be positive, got ${fee.format()}" }
        require(categories.getValue(feeCategoryId).kind == CategoryKind.EXPENSE) {
            "a transfer fee needs an expense category"
        }
    }
    // P-18, and the Owner's ruling of 18 December 2026: a transfer and its fee are ONE transaction.
    // The fee is a categorized leg inside the transfer event, not a second event in the same group,
    // so the lists draw one row and the fee is part of it. Its category is carried on the leg, which
    // is what keeps it in the additional-fees total rather than hiding it inside the transfer.
    val legs = buildList {
        add(LedgerLeg(id = newId(), accountId = fromAccountId, amount = -amount))
        add(LedgerLeg(id = newId(), accountId = toAccountId, amount = amount))
        if (fee != null) {
            add(LedgerLeg(id = newId(), accountId = feeAccountId, amount = -fee))
            add(LedgerLeg(id = newId(), categoryId = feeCategoryId, amount = fee))
        }
    }
    val transfer = LedgerEvent(
        id = eventId,
        effectiveDate = date,
        createdAt = createdAt,
        kind = EventKind.TRANSFER,
        groupId = groupId,
        note = note,
        legs = legs,
    )
    // One event, so it is recorded atomically by construction: there is no second write to fail.
    return listOf(post(transfer))
}

/**
 * P-04: a card purchase is an ordinary expense posted to the card account; the
 * card balance goes more negative (liability up). A repayment is a transfer
 * onto the card, never a second expense.
 */
fun Ledger.postCardPurchase(
    cardAccountId: String,
    categoryId: String,
    amount: Money,
    date: LocalDate,
    createdAt: Instant,
    note: String? = null,
): LedgerEvent {
    val account = accounts[cardAccountId]
        ?: throw IllegalArgumentException("unknown account $cardAccountId")
    require(account.isLiability) { "${account.name} is not a card or pay-later account" }
    return postExpense(cardAccountId, categoryId, amount, date, createdAt, note)
}

/**
 * P-19: reconcile against a real figure. The difference becomes one adjustment
 * event with a reason and a date; the balance never changes without an event.
 * The reconciliation-difference category has countsAsSpending = false unless
 * the user picks a real category.
 */
fun Ledger.postAdjustment(
    accountId: String,
    realBalance: Money,
    reasonCategoryId: String,
    date: LocalDate,
    createdAt: Instant,
    reason: String,
): LedgerEvent? {
    // D-080 (Owner's ruling under D-039, 12 December 2026): the reference figure is the balance as
    // of the reconciliation's own date, not the all-event cache, so the figure the screen showed is
    // the figure the adjustment is computed against. The event itself is written as it always was,
    // and the cache, the rebuild and the integrity check are untouched.
    val difference = realBalance - balanceAsOf(accountId, date)
    // P-19 records the DIFFERENCE as the event; a zero difference is a
    // confirmation, not a transaction, so no event is posted (S-8).
    if (difference.isZero()) return null
    return post(
        LedgerEvent(
            id = newId(),
            effectiveDate = date,
            createdAt = createdAt,
            kind = EventKind.ADJUSTMENT,
            groupId = newId(),
            note = reason,
            source = EventSource.ADJUSTMENT,
            legs = listOf(
                LedgerLeg(id = newId(), accountId = accountId, amount = difference),
                LedgerLeg(id = newId(), categoryId = reasonCategoryId, amount = -difference),
            ),
        ),
    )
}
