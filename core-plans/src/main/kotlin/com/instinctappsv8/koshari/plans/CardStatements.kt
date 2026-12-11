package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate

/**
 * F-003/F-070 card statement view, built from the ledger's own events and the
 * P-13 [CardCycle] arithmetic. The statement figures are a read of the trail; the one
 * stored thing is the [IssuedStatement] snapshot that freezes a statement once issued.
 *
 * Forward-only cycles (D-015): a statement that has not been issued is read with the
 * account's CURRENT statement day, and a cycle change does not re-assign past purchases
 * to new periods in any stored form.
 *
 * Issued statements (D-017, DR-003): once a statement is issued its cycle basis and due
 * date are frozen in [IssuedStatement], and later changes to the card's statement day or
 * due day do not move it.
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
    /**
     * What is still due for this statement: the amount the ledger says is owed at closing less
     * paidSinceClosing, never below zero. A correction dated on or before closing moves it; the
     * issued figure above does not.
     */
    val remainingDue: Money,
    val dueDate: CardCycle.DueDate,
    /**
     * DR-002 option 3: the minimum payment exactly as the user typed it from the issuer's
     * statement, or null when none was entered. The app never computes or derives this figure
     * (no percentage, no floor, no per-card amount), so it is passed in, never calculated here.
     */
    val enteredMinimum: Money? = null,
)

/**
 * D-017: the cycle basis and due date of one issued statement, frozen at issue. [statementDay]
 * fixes which period the statement covers and [dueDate] is the date worked out at issue; neither
 * is recomputed from the card's later settings.
 *
 * DIR-08: [owedAtClosing] is the amount owed at the closing day, taken from the ledger at the
 * moment of issue and frozen with the rest of the snapshot. It is the figure the statement
 * claimed when it was issued, so a later payment, refund or correction cannot move it. What is
 * still due is not measured from this frozen figure: [CardStatement.remainingDue] is the amount
 * the ledger says was owed at closing less what has been paid since, floored at zero, so a
 * correction dated on or before closing moves it while [owedAtClosing] stays where it was. A
 * null here means the row was written before the amount was stored (before DIR-08), and only
 * then does the statement fall back to deriving the claimed figure from the ledger; a new
 * statement is never written without it.
 */
data class IssuedStatement(
    val accountId: String,
    val closing: LocalDate,
    val statementDay: Int,
    val dueDay: Int,
    val dueDate: LocalDate,
    val issuedAtUtcMs: Long,
    val owedAtClosing: Money? = null,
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
        issued: IssuedStatement? = null,
    ): CardStatement {
        val account = ledger.accounts[accountId]
            ?: throw IllegalArgumentException("unknown account $accountId")
        require(hasCycle(account)) { "account $accountId has no statement day and due day set" }
        if (issued != null) {
            require(issued.accountId == accountId && issued.closing == closing) {
                "issued statement snapshot does not belong to $accountId closing $closing"
            }
        }
        // D-017: an issued statement keeps the days it was issued under. Only an unissued
        // statement is read with the card's current settings.
        val statementDay = issued?.statementDay ?: account.statementDay!!
        val dueDay = issued?.dueDay ?: account.dueDay!!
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
        // DIR-08: an issued statement keeps the amount it was issued with. The ledger is still
        // read above for the period breakdown and for what has been paid since closing, but the
        // figure the statement claimed is the stored one, not a fresh derivation: a later
        // correction restates the ledger, and it must not restate a statement already issued.
        val owedComputed = if (balanceAtClosing.minor < 0) -balanceAtClosing else zero
        val owed = issued?.owedAtClosing ?: owedComputed
        // D-041 (3): the issued figure above is frozen, and a correction still moves what is
        // outstanding. An edit posts a reversal and a replacement, a delete posts the reversal
        // alone, and both are dated on or before closing, so the remainder is measured against
        // the ledger rather than against the frozen figure.
        val remaining = if (owedComputed > after) owedComputed - after else zero
        return CardStatement(
            accountId = accountId,
            closing = closing,
            periodStart = period.start,
            purchases = purchases,
            paymentsInPeriod = payments,
            owedAtClosing = owed,
            paidSinceClosing = after,
            remainingDue = remaining,
            dueDate = CardCycle.noteFor(issued?.dueDate ?: CardCycle.dueDateFor(closing, dueDay)),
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
