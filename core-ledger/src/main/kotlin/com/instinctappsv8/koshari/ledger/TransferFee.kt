package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Money

/**
 * A fee carried inside the transaction that paid it.
 *
 * The Owner's ruling of 18 December 2026 (issue 393): a transfer and its fee are one transaction, so
 * the fee is a categorized leg of the same event rather than a second event of its own. The fee is
 * counted under the category it carries; it is not part of the transfer's own figure.
 *
 * A version-1 ledger wrote the fee as its own event. Those events are left exactly as they are: this
 * reads a fee only when the event itself carries one, so an older fee event still reads as the event
 * it is.
 */
data class CarriedFee(val amount: Money, val categoryId: String)

/**
 * The fee this event carries, or null when it carries none.
 *
 * Only a transfer carries one: a fee rides on a transfer, while the categorized leg of an expense or
 * an income is that entry's own category and never a fee.
 */
val LedgerEvent.fee: CarriedFee?
    get() = if (kind != EventKind.TRANSFER) {
        null
    } else {
        legs.firstOrNull { it.categoryId != null }
            // A fee is a positive charge: postTransfer refuses a non-positive one and the importer
            // drops a zero one, so a zero-amount categorized leg is not a fee. Reading it as one would
            // let it match an unrelated zero-amount account leg as the fee's.
            ?.takeIf { it.amount.minor > 0 }
            ?.let { CarriedFee(it.amount, it.categoryId!!) }
    }

/**
 * The account leg that paid [fee], or null.
 *
 * postTransfer writes the transfer's own two legs first and the fee's account leg after them, so the
 * last account leg matching the fee's amount is the fee's. Taking the last one keeps the reading
 * right even when the fee happens to equal the transfer amount.
 */
val LedgerEvent.feeAccountLeg: LedgerLeg?
    get() = fee?.let { carried ->
        legs.lastOrNull { leg ->
            leg.accountId != null && leg.categoryId == null && leg.amount.minor == -carried.amount.minor
        }
    }
