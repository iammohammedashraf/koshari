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
    // P-04: a card or pay-later account holds a liability, and the ledger stores what is owed as a
    // negative balance. The screen asks for what is owed and negates it before it gets here, so a
    // positive amount reaching this helper is the sign the ledger must never carry, whatever path
    // produced it. A card that is genuinely in credit is reached by paying it, not by opening it.
    val account = accounts[accountId] ?: throw IllegalArgumentException("unknown account $accountId")
    require(!account.isLiability || amount.minor <= 0) {
        "${account.name} is a card or pay-later account: an opening balance is what is owed, posted " +
            "as a negative balance, got ${amount.format()}"
    }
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
    val groupId = newId()
    val transfer = LedgerEvent(
        id = newId(),
        effectiveDate = date,
        createdAt = createdAt,
        kind = EventKind.TRANSFER,
        groupId = groupId,
        note = note,
        legs = listOf(
            LedgerLeg(id = newId(), accountId = fromAccountId, amount = -amount),
            LedgerLeg(id = newId(), accountId = toAccountId, amount = amount),
        ),
    )
    if (fee == null) return listOf(post(transfer))
    val feeEvent = LedgerEvent(
        id = newId(),
        effectiveDate = date,
        createdAt = createdAt,
        kind = EventKind.TRANSFER_FEE,
        groupId = groupId,
        note = note,
        legs = listOf(
            LedgerLeg(id = newId(), accountId = feeAccountId, amount = -fee),
            LedgerLeg(id = newId(), categoryId = feeCategoryId, amount = fee),
        ),
    )
    // P-18: the transfer and its fee commit together or not at all.
    return postAll(listOf(transfer, feeEvent))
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
    val difference = realBalance - balanceOf(accountId)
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
