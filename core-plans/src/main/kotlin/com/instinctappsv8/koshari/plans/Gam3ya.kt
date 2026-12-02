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
}

fun Ledger.startGam3ya(
    claimAccountId: String,
    obligationAccountId: String,
    members: Int,
    monthly: Money,
    turnMonth: Int,
): Gam3ya {
    Koshari10.requireEgp(monthly)
    require(monthly > Money.zero(monthly.currency)) { "monthly contribution must be positive" }
    require(members >= 2) { "a Gam3ya needs at least 2 members" }
    require(turnMonth in 1..members) { "turn month must be between 1 and $members" }
    require(accounts[claimAccountId]?.kind == AccountKind.SAVINGS) {
        "the Gam3ya paid-in claim needs a SAVINGS-kind account"
    }
    require(accounts[obligationAccountId]?.kind == AccountKind.PAYLATER) {
        "the Gam3ya obligation needs a PAYLATER-kind (liability) account"
    }
    val g = Gam3ya(newId(), claimAccountId, obligationAccountId, members, monthly, turnMonth)
    return g.copy(snapshotVersion = nextSnapshotVersion(g.id))
}

/**
 * Pay the next monthly contribution. Before you receive the pot it adds to the
 * claim; after, it pays down the obligation. Never an expense (P-09).
 */
fun Ledger.payGam3yaContribution(
    g: Gam3ya,
    fundingAccountId: String,
    date: LocalDate,
    createdAt: Instant,
): Gam3ya {
    requireCurrentSnapshot(g.id, g.snapshotVersion)
    require(g.monthsLeft > 0) { "all ${g.members} contributions are already paid" }
    require(fundingAccountId != g.claimAccountId && fundingAccountId != g.obligationAccountId) {
        "pay contributions from your own cash or bank account"
    }
    val to = if (g.received) g.obligationAccountId else g.claimAccountId
    val events = postTransfer(fundingAccountId, to, g.monthly, date, createdAt, note = "Gam3ya contribution")
    // A reversal would leave the counters claiming a payment the ledger undid.
    events.forEach { protectFromReversal(it.id) }
    return g.copy(contributionsPaid = g.contributionsPaid + 1)
        .let { it.copy(snapshotVersion = nextSnapshotVersion(g.id)) }
}

/**
 * Receive the pot once, after paying at least up to your turn month. One
 * atomic event: cash up by the pot, claim used up by everything paid in, and
 * the contributions still owed open as the obligation.
 */
fun Ledger.receiveGam3yaPot(
    g: Gam3ya,
    receivingAccountId: String,
    date: LocalDate,
    createdAt: Instant,
): Gam3ya {
    requireCurrentSnapshot(g.id, g.snapshotVersion)
    require(!g.received) { "the pot was already received" }
    require(g.contributionsPaid >= g.turnMonth) {
        "pay your month-${g.turnMonth} contribution before receiving the pot"
    }
    require(receivingAccountId != g.claimAccountId && receivingAccountId != g.obligationAccountId) {
        "receive the pot into your own cash or bank account"
    }
    require(receivingAccountId in accounts) { "unknown account $receivingAccountId" }
    require(balanceOf(g.claimAccountId) >= g.paidIn) {
        "the claim account holds less than the ${g.paidIn.format()} paid in"
    }
    val owed = g.pot - g.paidIn
    val legs = buildList {
        add(LedgerLeg(newId(), accountId = receivingAccountId, amount = g.pot))
        add(LedgerLeg(newId(), accountId = g.claimAccountId, amount = -g.paidIn))
        if (!owed.isZero()) add(LedgerLeg(newId(), accountId = g.obligationAccountId, amount = -owed))
    }
    val event = post(
        LedgerEvent(
            id = newId(), effectiveDate = date, createdAt = createdAt, kind = EventKind.TRANSFER,
            groupId = newId(), note = "Gam3ya payout", source = EventSource.MANUAL, legs = legs,
        ),
    )
    protectFromReversal(event.id)
    return g.copy(received = true).let { it.copy(snapshotVersion = nextSnapshotVersion(g.id)) }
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
    require(fundingAccountId != g.claimAccountId && fundingAccountId != g.obligationAccountId) {
        "pay the fee from your own cash or bank account"
    }
    return postExpense(fundingAccountId, feeCategoryId, amount, date, createdAt, note = "Gam3ya admin fee")
}
