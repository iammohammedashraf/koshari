package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Money
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * P-09 option B (claim and obligation view). Money paid in before you receive
 * the pot is an asset on [claimAccountId] (a SAVINGS-kind account, "Gam3ya paid
 * in"). On payout that claim is used up and the contributions you still owe
 * open as a liability on [obligationAccountId] (a PAYLATER-kind account).
 * Contributions are never expenses; net worth does not move unless an admin fee
 * is paid. Use one pair of accounts per Gam3ya: the figures are derived from
 * this object's own counters, not from shared account balances.
 */
data class Gam3ya(
    val id: String,
    val claimAccountId: String,
    val obligationAccountId: String,
    val members: Int,
    val monthly: Money,
    /** 1-based month in which you receive the pot. */
    val turnMonth: Int,
    val contributionsPaid: Int = 0,
    val received: Boolean = false,
    val snapshotVersion: Int = 0,
) {
    val pot: Money get() = monthly.times(BigDecimal(members))
    val paidIn: Money get() = monthly.times(BigDecimal(contributionsPaid))

    /** Contributions still to pay (months not yet paid). */
    val monthsLeft: Int get() = members - contributionsPaid

    /** Asset still held as a claim on the pot: paid in before receiving, else zero. */
    val claim: Money get() = if (received) Money.zero(monthly.currency) else paidIn

    /** Liability: the contributions still owed after you received the pot. */
    val obligation: Money get() = if (received) pot - paidIn else Money.zero(monthly.currency)

    /** Immutable terms the ledger bound at start. */
    val fingerprint: String get() = "$members|${monthly.minor}|$turnMonth|$claimAccountId|$obligationAccountId"
}

private const val CONTRIBUTION_NOTE = "Gam3ya contribution"
private const val PAYOUT_NOTE = "Gam3ya payout"

private fun Gam3ya.claimKey() = "$id:claim"
private fun Gam3ya.owedKey() = "$id:owed"

/** Fail closed unless this object matches the bound terms, sane counters and the ledger balances. */
private fun Ledger.requireGenuine(g: Gam3ya) {
    requireEntityBinding(g.claimKey(), g.claimAccountId, g.fingerprint)
    requireEntityBinding(g.owedKey(), g.obligationAccountId, g.fingerprint)
    requireCurrentSnapshot(g.id, g.snapshotVersion)
    require(g.contributionsPaid in 0..g.members) { "contributions paid must be between 0 and ${g.members}" }
    // The counters must equal what the ledger itself recorded on the bound
    // accounts (only this module can post there), so a copy cannot be reset
    // even when both balances are zero (DeepSeek P-09 round 2).
    val mine = setOf(g.claimAccountId, g.obligationAccountId)
    val contributions = events.count { e -> e.note == CONTRIBUTION_NOTE && e.legs.any { it.accountId in mine } }
    val paidOut = events.any { e -> e.note == PAYOUT_NOTE && e.legs.any { it.accountId == g.claimAccountId } }
    require(contributions == g.contributionsPaid && paidOut == g.received) {
        "this Gam3ya state does not match the ledger history: reload it"
    }
    require(balanceOf(g.claimAccountId) == g.claim) {
        "the claim account does not match this Gam3ya (${balanceOf(g.claimAccountId).format()} vs ${g.claim.format()})"
    }
    require(balanceOf(g.obligationAccountId) == -g.obligation) {
        "the obligation account does not match this Gam3ya"
    }
}

private fun Ledger.requireSpendable(accountId: String, g: Gam3ya) {
    val a = accounts[accountId] ?: throw IllegalArgumentException("unknown account $accountId")
    // Any account bound to a Gam3ya or a debt is closed, not only this one's.
    require(!isAccountBound(accountId)) {
        "use your own cash or bank account, not an account bound to a Gam3ya or debt"
    }
    require(!a.isLiability) { "use a cash, bank or wallet account, not ${a.kind}" }
}


@OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)
fun Ledger.startGam3ya(
    claimAccountId: String,
    obligationAccountId: String,
    members: Int,
    monthly: Money,
    turnMonth: Int,
): Gam3ya {
    Koshari10.requireEgp(monthly)
    require(monthly > Money.zero(monthly.currency)) { "monthly contribution must be positive" }
    require(members in 2..1200) { "a Gam3ya needs between 2 and 1200 members" }
    require(turnMonth in 1..members) { "turn month must be between 1 and $members" }
    // The pot must fit the Long minor-unit range.
    Math.multiplyExact(monthly.minor, members.toLong())
    require(claimAccountId != obligationAccountId) { "claim and obligation need two different accounts" }
    require(accounts[claimAccountId]?.kind == AccountKind.SAVINGS) {
        "the Gam3ya paid-in claim needs a SAVINGS-kind account"
    }
    require(accounts[obligationAccountId]?.kind == AccountKind.PAYLATER) {
        "the Gam3ya obligation needs a PAYLATER-kind (liability) account"
    }
    // Check BOTH accounts are free before binding either: a failed start must not leave one bound.
    require(!isAccountBound(claimAccountId) && !isAccountBound(obligationAccountId)) {
        "a Gam3ya account already belongs to a Gam3ya or debt"
    }
    // Zero balances are not enough: prior events (even net-zero ones with a reserved note) would be
    // counted as this Gam3ya's history (DeepSeek P-09 round 4). The accounts must be untouched.
    require(events.none { e -> e.legs.any { it.accountId == claimAccountId || it.accountId == obligationAccountId } }) {
        "the Gam3ya accounts must be new accounts with no history"
    }
    val g = Gam3ya(newId(), claimAccountId, obligationAccountId, members, monthly, turnMonth)
    bindEntityAccount(g.claimKey(), claimAccountId, g.fingerprint)
    bindEntityAccount(g.owedKey(), obligationAccountId, g.fingerprint)
    // Issued, not merely versioned: the state is recorded so a caller that loses this object can
    // read it back and carry on instead of abandoning the circle (issue 119, item 10).
    return g.copy(snapshotVersion = issueSnapshot(g.id, g.copy(snapshotVersion = 0)))
}

/**
 * Pay the next monthly contribution. Before you receive the pot it adds to the
 * claim; after, it pays down the obligation. Never an expense (P-09).
 */
@OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)
fun Ledger.payGam3yaContribution(
    g: Gam3ya,
    fundingAccountId: String,
    date: LocalDate,
    createdAt: Instant,
): Gam3ya {
    requireGenuine(g)
    require(g.monthsLeft > 0) { "all ${g.members} contributions are already paid" }
    requireSpendable(fundingAccountId, g)
    val to = if (g.received) g.obligationAccountId else g.claimAccountId
    val events = allowBoundPosting {
        postTransfer(fundingAccountId, to, g.monthly, date, createdAt, note = CONTRIBUTION_NOTE)
    }
    // A reversal would leave the counters claiming a payment the ledger undid.
    events.forEach { protectFromReversal(it.id) }
    return g.copy(contributionsPaid = g.contributionsPaid + 1)
        .let { updated -> updated.copy(snapshotVersion = issueSnapshot(g.id, updated.copy(snapshotVersion = 0))) }
}

/**
 * Receive the pot once, after paying at least up to your turn month. One
 * atomic event: cash up by the pot, claim used up by everything paid in, and
 * the contributions still owed open as the obligation.
 */
@OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)
fun Ledger.receiveGam3yaPot(
    g: Gam3ya,
    receivingAccountId: String,
    date: LocalDate,
    createdAt: Instant,
): Gam3ya {
    requireGenuine(g)
    require(!g.received) { "the pot was already received" }
    require(g.contributionsPaid >= g.turnMonth) {
        "pay your month-${g.turnMonth} contribution before receiving the pot"
    }
    requireSpendable(receivingAccountId, g)
    val owed = g.pot - g.paidIn
    val legs = buildList {
        add(LedgerLeg(newId(), accountId = receivingAccountId, amount = g.pot))
        add(LedgerLeg(newId(), accountId = g.claimAccountId, amount = -g.paidIn))
        if (!owed.isZero()) add(LedgerLeg(newId(), accountId = g.obligationAccountId, amount = -owed))
    }
    val event = allowBoundPosting {
        post(
            LedgerEvent(
                id = newId(), effectiveDate = date, createdAt = createdAt, kind = EventKind.TRANSFER,
                groupId = newId(), note = PAYOUT_NOTE, source = EventSource.MANUAL, legs = legs,
            ),
        )
    }
    protectFromReversal(event.id)
    return g.copy(received = true)
        .let { updated -> updated.copy(snapshotVersion = issueSnapshot(g.id, updated.copy(snapshotVersion = 0))) }
}

/** An admin fee is an expense, never part of a contribution (P-09). */
fun Ledger.postGam3yaFee(
    g: Gam3ya,
    fundingAccountId: String,
    feeCategoryId: String,
    amount: Money,
    date: LocalDate,
    createdAt: Instant,
): LedgerEvent {
    requireGenuine(g)
    requireSpendable(fundingAccountId, g)
    return postExpense(fundingAccountId, feeCategoryId, amount, date, createdAt, note = "Gam3ya admin fee")
}
