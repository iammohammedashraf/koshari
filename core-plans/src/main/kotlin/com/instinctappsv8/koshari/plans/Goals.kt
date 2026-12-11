package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate

/**
 * P-10 savings goals (earmark model).
 *
 * A goal is an earmark of money that already sits in an account. Contributing
 * posts NOTHING to the ledger: cash does not move and net worth never changes.
 * Spendable balance = account balance minus the earmarks on it.
 * Withdrawing from a goal releases the earmark. Physically moving money to a
 * savings account is a normal transfer and is not this feature.
 */
data class Goal(
    val id: String,
    val name: String,
    val target: Money? = null,
    val targetDate: LocalDate? = null,
) {
    init {
        require(name.isNotBlank()) { "goal name is required" }
        target?.let {
            Koshari10.requireEgp(it)
            require(it.minor > 0) { "goal target must be positive" }
        }
    }
}

/** An amount of one goal reserved on one funding account. */
data class Earmark(val goalId: String, val accountId: String, val amount: Money)

/** Immutable earmark state. Every change returns a new book; the old one stays valid as a snapshot. */
class GoalBook private constructor(
    goals: Map<String, Goal>,
    earmarks: Map<Pair<String, String>, Money>,
) {
    /** Defensive copies: a cast to MutableMap throws instead of mutating this or another snapshot. */
    val goals: Map<String, Goal> = java.util.Collections.unmodifiableMap(goals.toMap())
    private val earmarks: Map<Pair<String, String>, Money> = java.util.Collections.unmodifiableMap(earmarks.toMap())

    constructor() : this(emptyMap(), emptyMap())

    private val zero = Money.zero(Currency.EGP)

    fun withGoal(goal: Goal): GoalBook {
        require(goal.id !in goals) { "goal ${goal.id} already exists" }
        return GoalBook(goals + (goal.id to goal), earmarks)
    }

    fun earmarks(): List<Earmark> =
        earmarks.map { (k, v) -> Earmark(k.first, k.second, v) }.sortedWith(compareBy({ it.goalId }, { it.accountId }))

    fun earmarked(goalId: String, accountId: String): Money = earmarks[goalId to accountId] ?: zero

    /** Everything reserved on [accountId] across all goals. */
    fun earmarkedOnAccount(accountId: String): Money =
        earmarks.filterKeys { it.second == accountId }.values.fold(zero) { a, b -> a + b }

    /** Goal progress: the sum of its earmarks across accounts. */
    fun progress(goalId: String): Money {
        require(goalId in goals) { "unknown goal $goalId" }
        return earmarks.filterKeys { it.first == goalId }.values.fold(zero) { a, b -> a + b }
    }

    /**
     * "Free to spend" for an account: balance minus earmarks. It never shows
     * below zero; [isOverEarmarked] tells the UI when spending since the earmark
     * left less in the account than is reserved.
     */
    fun freeToSpend(accountId: String, balance: Money): Money {
        val free = balance - earmarkedOnAccount(accountId)
        return if (free < zero) zero else free
    }

    fun isOverEarmarked(accountId: String, balance: Money): Boolean =
        balance < earmarkedOnAccount(accountId)

    /** Earmark [amount] of an account's free money for a goal. Cannot exceed what is free. */
    fun earmark(goalId: String, accountId: String, amount: Money, balance: Money): GoalBook {
        require(goalId in goals) { "unknown goal $goalId" }
        Koshari10.requireEgp(amount)
        require(amount.minor > 0) { "earmark amount must be positive, got ${amount.format()}" }
        val free = freeToSpend(accountId, balance)
        require(amount <= free) {
            "cannot earmark ${amount.format()}: only ${free.format()} is free to spend on this account"
        }
        return GoalBook(goals, earmarks + ((goalId to accountId) to (earmarked(goalId, accountId) + amount)))
    }

    /** Withdraw from a goal: release part of its earmark on an account. Cash does not move. */
    fun release(goalId: String, accountId: String, amount: Money): GoalBook {
        require(goalId in goals) { "unknown goal $goalId" }
        Koshari10.requireEgp(amount)
        require(amount.minor > 0) { "release amount must be positive, got ${amount.format()}" }
        val held = earmarked(goalId, accountId)
        require(amount <= held) { "cannot release ${amount.format()}: only ${held.format()} is earmarked" }
        val left = held - amount
        val next = if (left.isZero()) earmarks - (goalId to accountId) else earmarks + ((goalId to accountId) to left)
        return GoalBook(goals, next)
    }

    /** Remaining to the target, floored at zero; null when the goal has no target. */
    fun remaining(goalId: String): Money? {
        val t = goals.getValue(goalId).target ?: return null
        val left = t - progress(goalId)
        return if (left < zero) zero else left
    }
}

/**
 * Earmark against the ledger balance of the account as of [today] (the account must exist and not
 * be a liability).
 *
 * D-080: the balance this validates against is the as-of figure, not the cached all-event balance,
 * so money that arrives in the future cannot be earmarked before its date. [today] is the app's
 * Cairo date, read with `localDate(Instant.now())` by the caller.
 */
fun Ledger.earmarkGoal(
    book: GoalBook,
    goalId: String,
    accountId: String,
    amount: Money,
    today: LocalDate,
): GoalBook {
    val account = requireNotNull(accounts[accountId]) { "unknown account $accountId" }
    require(!account.isLiability) { "a goal cannot be funded from a card or pay-later account" }
    return book.earmark(goalId, accountId, amount, balanceAsOf(accountId, today))
}

/** D-080: free to spend is read from the balance as of [today], not the cached all-event balance. */
fun Ledger.freeToSpend(book: GoalBook, accountId: String, today: LocalDate): Money =
    book.freeToSpend(accountId, balanceAsOf(accountId, today))
