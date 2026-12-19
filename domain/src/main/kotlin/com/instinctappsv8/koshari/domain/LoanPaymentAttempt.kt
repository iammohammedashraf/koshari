package com.instinctappsv8.koshari.domain

/**
 * A loan payment that has been given an id but has not been reconciled against the ledger yet: the
 * id it will be (or was) recorded under, and the terms it was made for, so a retry can be matched to
 * it and a different payment cannot be mistaken for it.
 */
data class LoanPaymentAttempt(
    val paymentId: String,
    /** The amount it was made for, or null while nothing has been submitted under the id. */
    val amountMinor: Long? = null,
    /** The account it was paid from, or null while nothing has been submitted under the id. */
    val fundingAccountId: String? = null,
) {
    /** True once terms were recorded for it, which is the only state the ledger can be asked about. */
    val submitted: Boolean get() = amountMinor != null && fundingAccountId != null
}
