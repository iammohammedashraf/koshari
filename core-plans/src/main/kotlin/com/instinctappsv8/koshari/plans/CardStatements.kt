package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate

/**
 * F-003/F-070 card statement view, built only from the ledger's own events and the
 * P-13 [CardCycle] arithmetic. Nothing is stored: a statement is a read of the trail.
 *
 * Forward-only cycles (D-015): the statement for a date uses the account's CURRENT
 * statement day. Changing it later does not re-assign past purchases to new periods
 * in any stored form; the view simply reads with the day in force.
 *
 * Sign convention (P-04): a card balance is <= 0 when money is owed. Here [purchases]
 * is the total of money-owed legs (shown positive) and [payments] the total of
 * repayments and credits (shown positive).
 */
data class CardStatement(
    val accountId: String,
    val closing: LocalDate,
    val periodStart: LocalDate,
    /** Sum of legs that increase what is owed, within the period. Positive number. */
    val purchases: Money,
    /** Sum of legs that reduce what is owed, within the period. Positive number. */
    val paymentsInPeriod: Money,
    /** What was owed at the end of the closing day, floored at zero (a credit balance owes nothing). */
    val owedAtClosing: Money,
    /** Repayments posted after the closing day, up to and including the as-of date. */
    val paidSinceClosing: Money,
    /** What is still due for this statement: owedAtClosing less paidSinceClosing, never below zero. */
    val remainingDue: Money,
    val dueDate: CardCycle.DueDate,
    /**
     * DR-002 option 3: the minimum payment exactly as the user typed it from the issuer's
     * statement, or null when none was entered. The app never computes or derives this figure
     * (no percentage, no floor, no per-card amount), so it is passed in, never calculated here.
     */
    val enteredMinimum: Money? = null,
)

object CardStatements {

    /** Card and pay-later accounts that have both cycle days can produce a statement. */
    fun hasCycle(account: Account): Boolean =
        account.isLiability && account.statementDay != null && account.dueDay != null

    /**
     * The statement that closes on [closing] (use [CardCycle.statementClosingFor] to
     * find it from a purchase date). [asOf] bounds "paid since closing"; events after it are ignored.
     */
    fun statementFor(
        ledger: Ledger,
        accountId: String,
        closing: LocalDate,
        asOf: LocalDate,
        enteredMinimum: Money? = null,
    ): CardStatement {
        val account = ledger.accounts[accountId]
            ?: throw IllegalArgumentException("unknown account $accountId")
        require(hasCycle(account)) { "account $accountId has no statement day and due day set" }
        val statementDay = account.statementDay!!
        val dueDay = account.dueDay!!
        val period = CardCycle.periodOf(closing, statementDay)
        val zero = Money.zero(Currency.EGP)

        var purchases = zero
        var payments = zero
        var balanceAtClosing = zero
        var after = zero
        val reversedIds = ledger.persistedReversedEventIds
        for (event in ledger.events) {
            // A reversed event and its reversal cancel in the balance, but must not show up as
            // phantom purchases or payments in the breakdown (a reversal's legs have the opposite
            // sign). The balance below still sums every leg, so both sides net to zero there.
            val inBreakdown = event.id !in reversedIds && event.kind != EventKind.REVERSAL
            for (leg in event.legs) {
                if (leg.accountId != accountId) continue
                val d = event.effectiveDate
                if (d <= closing) balanceAtClosing += leg.amount
                if (!inBreakdown) continue
                if (d in period) {
                    if (leg.amount.minor < 0) purchases += -leg.amount else payments += leg.amount
                }
                if (d > closing && d <= asOf && leg.amount.minor > 0) after += leg.amount
            }
        }
        val owed = if (balanceAtClosing.minor < 0) -balanceAtClosing else zero
        val remaining = if (owed > after) owed - after else zero
        return CardStatement(
            accountId = accountId,
            closing = closing,
            periodStart = period.start,
            purchases = purchases,
            paymentsInPeriod = payments,
            owedAtClosing = owed,
            paidSinceClosing = after,
            remainingDue = remaining,
            dueDate = CardCycle.dueDateWithNote(closing, dueDay),
            enteredMinimum = enteredMinimum,
        )
    }

    /** The statement a purchase made on [date] falls in, under the account's current cycle. */
    fun statementContaining(ledger: Ledger, accountId: String, date: LocalDate, asOf: LocalDate): CardStatement {
        val account = ledger.accounts[accountId]
            ?: throw IllegalArgumentException("unknown account $accountId")
        val day = requireNotNull(account.statementDay) { "account $accountId has no statement day set" }
        return statementFor(ledger, accountId, CardCycle.statementClosingFor(date, day), asOf)
    }
}
