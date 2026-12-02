package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.YearMonth

/**
 * P-15 budgets.
 *
 * Counted: expense-category legs that count as spending (expenses, loan interest and fees).
 * Not counted: transfers, loan principal, card repayments, savings earmarks and receivable
 * lending, because those carry no spending-category leg. A split transaction counts each
 * split in its own category. A sub-category rolls up into its parent.
 *
 * A reversal or restore belongs to the month of the event it undoes, so reversing a March
 * expense in April gives the March budget its money back and leaves April untouched.
 *
 * Roll-over is optional per budget. The carried amount is last month's unused allowance
 * (its limit plus what it carried, minus what was spent), never below zero: overspending
 * does not become a debt in the next month. Carry starts at [Budget.startMonth].
 */
/** Longest budget span in months. */
const val MAX_SPAN_MONTHS = 1200

data class Budget(
    val categoryId: String,
    val limit: Money,
    val rollover: Boolean,
    val startMonth: YearMonth,
) {
    init {
        require(limit.minor > 0) { "budget limit must be positive" }
        require(limit.currency == Currency.EGP) { "EGP only in 1.0" }
        // Roll-over can pile up to limit x span; keep every sum far from Long overflow.
        require(limit.minor <= Long.MAX_VALUE / (2L * MAX_SPAN_MONTHS)) { "budget limit too large" }
    }
}

data class BudgetStatus(
    val month: YearMonth,
    val limit: Money,
    /** Shown on screen when roll-over is on; zero otherwise. */
    val carried: Money,
    val allowance: Money,
    val spent: Money,
    /** Allowance minus spent. Negative when over budget. */
    val remaining: Money,
)

object Budgets {
    private const val MAX_MONTHS = MAX_SPAN_MONTHS

    /** Refuse a category tree where a parent chain loops back on itself. */
    private fun requireAcyclic(ledger: Ledger) {
        for (start in ledger.categories.values) {
            var current = start
            var steps = 0
            while (current.parentId != null) {
                current = ledger.categories[current.parentId] ?: break
                require(++steps <= ledger.categories.size) { "category parent cycle at ${start.id}" }
            }
        }
    }

    /** The category and every descendant. A parent cycle in the data is refused. */
    fun subtree(ledger: Ledger, categoryId: String): Set<String> {
        require(categoryId in ledger.categories) { "unknown category $categoryId" }
        requireAcyclic(ledger)
        val out = mutableSetOf(categoryId)
        var grew = true
        while (grew) {
            grew = false
            for (c in ledger.categories.values) {
                if (c.id !in out && c.parentId != null && c.parentId in out) {
                    out += c.id
                    grew = true
                }
            }
        }
        return out
    }

    /** The month an event counts in: its own date, or for a reversal the month of the event it undoes. */
    private fun budgetMonthOf(event: LedgerEvent, byId: Map<String, LedgerEvent>): YearMonth {
        var current = event
        var hops = 0
        while (current.reversesEventId != null) {
            current = byId[current.reversesEventId] ?: break
            require(++hops <= MAX_MONTHS) { "reversal chain too long" }
        }
        return YearMonth.from(current.effectiveDate)
    }

    /** Spending in [month] for the category and its sub-categories. */
    fun spent(ledger: Ledger, categoryId: String, month: YearMonth): Money =
        spentByMonth(ledger, categoryId).getOrDefault(month, Money.zero(Currency.EGP))

    private fun spentByMonth(ledger: Ledger, categoryId: String): Map<YearMonth, Money> {
        val ids = subtree(ledger, categoryId)
        val events = ledger.events
        val byId = events.associateBy { it.id }
        val out = mutableMapOf<YearMonth, Money>()
        for (event in events) {
            var month: YearMonth? = null
            for (leg in event.legs) {
                val catId = leg.categoryId ?: continue
                if (catId !in ids) continue
                val cat = ledger.categories.getValue(catId)
                if (cat.kind != CategoryKind.EXPENSE || !cat.countsAsSpending) continue
                val m = month ?: budgetMonthOf(event, byId).also { month = it }
                out[m] = (out[m] ?: Money.zero(Currency.EGP)) + leg.amount
            }
        }
        return out
    }

    fun status(ledger: Ledger, budget: Budget, month: YearMonth): BudgetStatus {
        val cat = ledger.categories[budget.categoryId] ?: throw IllegalArgumentException("unknown category ${budget.categoryId}")
        require(cat.kind == CategoryKind.EXPENSE && cat.countsAsSpending) { "a budget needs a spending category" }
        require(month >= budget.startMonth) { "month is before the budget starts" }
        val months = java.time.temporal.ChronoUnit.MONTHS.between(budget.startMonth, month)
        require(months < MAX_MONTHS) { "budget span too long" }
        val spentBy = spentByMonth(ledger, budget.categoryId)
        val zero = Money.zero(Currency.EGP)
        var carried = zero
        var m = budget.startMonth
        while (true) {
            val allowance = budget.limit + carried
            val spent = spentBy[m] ?: zero
            if (m == month) {
                return BudgetStatus(month, budget.limit, carried, allowance, spent, allowance - spent)
            }
            carried = if (budget.rollover) maxOf(zero, allowance - spent) else zero
            m = m.plusMonths(1)
        }
    }
}
