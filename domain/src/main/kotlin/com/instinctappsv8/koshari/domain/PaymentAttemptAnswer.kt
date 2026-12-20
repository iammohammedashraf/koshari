package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate

/**
 * The terms a payment was recorded with, as the ledger holds them.
 *
 * The screen never supplies these and never stores them: they come back from the event the ledger
 * already wrote, so an acknowledgement is a reading of what happened rather than a claim the caller
 * makes about itself (issue 427).
 */
data class RecordedPaymentTerms(
    val paymentId: String,
    /** The account the money went to, as the recorded event holds it. */
    val creditedAccountId: String?,
    /** The account the money came from, as the recorded event holds it. */
    val debitedAccountId: String?,
    val amount: Money?,
    val date: LocalDate,
)

/**
 * What the ledger holds under one payment id, whether or not the caller can name the terms it was
 * made for. A caller settling an attempt after a restart has the id and nothing else, which is the
 * point: the terms come from here rather than from a file the screen also writes (issue 427).
 */
data class RecordedPayment(
    val terms: RecordedPaymentTerms,
    val kind: EventKind,
)

/**
 * The ledger's answer about one payment attempt: given the id and the terms it was made for, is it
 * recorded, and is what is recorded this payment?
 *
 * A value rather than a boolean in an exception or a message to match on, because the callers that
 * need it are settling an attempt that may or may not have landed and have to decide what to show
 * the person, not fail.
 */
sealed interface PaymentAttemptAnswer {
    /** The id is recorded, and it is this payment: the loan, the funding account and the amount agree. */
    data class Recorded(val terms: RecordedPaymentTerms) : PaymentAttemptAnswer

    /**
     * The id is recorded as something else - another loan, another amount, another account, or an
     * event that is not a transfer at all. This attempt can never settle under it.
     */
    data class HeldByAnotherPayment(val terms: RecordedPaymentTerms) : PaymentAttemptAnswer

    /** Nothing is recorded under that id. */
    data object NotRecorded : PaymentAttemptAnswer
}

/**
 * The answer [this] event gives about an attempt made for these terms.
 *
 * The matching rule lives here, once, so every repository that answers the question answers it the
 * same way: a transfer whose legs carry the loan account and the amount on one side and the funding
 * account and its negative on the other is this payment, and anything else wearing the id is not.
 */
fun LedgerEvent.answerPaymentAttempt(
    paymentId: String,
    loanAccountId: String,
    fundingAccountId: String,
    amount: Money,
): PaymentAttemptAnswer {
    val loanLeg = legs.firstOrNull { it.accountId == loanAccountId && it.amount == amount }
    val fundingLeg = legs.firstOrNull { it.accountId == fundingAccountId && it.amount == -amount }
    // The terms come from the event itself, not from the legs that happened to match: a caller
    // asking about a payment that is recorded as something else still needs to be told what the id
    // holds, and building them from the failed match would hand back nulls for values the event has.
    val terms = recordedPayment().terms.copy(paymentId = paymentId)
    return if (kind == EventKind.TRANSFER && loanLeg != null && fundingLeg != null) {
        PaymentAttemptAnswer.Recorded(terms)
    } else {
        PaymentAttemptAnswer.HeldByAnotherPayment(terms)
    }
}

/**
 * The ledger holds that payment id for a different payment. A typed refusal rather than a message to
 * match on: the id is occupied, so this attempt can never settle under it (issue 427).
 *
 * It stays an [IllegalArgumentException] because the refusal it replaces was one, thrown by `require`
 * with the same words: a caller that already handles the old refusal keeps working, and a caller that
 * needs to tell this apart from any other refusal now can.
 */
class PaymentIdTakenByAnotherPayment(val paymentId: String) : IllegalArgumentException(
    "payment $paymentId is already recorded as a different payment; nothing was posted",
)

/**
 * The database holds a different snapshot version than the caller read. Typed so a caller can tell a
 * superseded copy from any other refusal without matching on an exception's text (issue 427), and an
 * [IllegalArgumentException] because that is what the `require` it replaces threw.
 */
class StaleRowVersion(val entityId: String, val expected: Int, val stored: Int) : IllegalArgumentException(
    "stale row state for $entityId: the caller read version $expected, the database holds $stored",
)

/**
 * What the ledger holds under [paymentId], or null when it holds nothing there.
 *
 * The credited and debited accounts are read off the legs the event was written with: the account
 * whose leg is positive received the money, the one whose leg is negative paid it. A caller that
 * cannot name the terms it is asking about - the screen after a restart - reads them from here.
 */
fun LedgerEvent.recordedPayment(): RecordedPayment {
    val credited = legs.firstOrNull { it.accountId != null && it.amount.minor > 0 }
    val debited = legs.firstOrNull { it.accountId != null && it.amount.minor < 0 }
    return RecordedPayment(
        terms = RecordedPaymentTerms(
            paymentId = id,
            creditedAccountId = credited?.accountId,
            debitedAccountId = debited?.accountId,
            amount = credited?.amount,
            date = effectiveDate,
        ),
        kind = kind,
    )
}
