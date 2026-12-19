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

/**
 * One entry in a category's budget history.
 *
 * A budget is a history, not a single row: an edit adds an entry from the month it is made in and
 * leaves every earlier entry where it is, so a month that has closed keeps the limit it was
 * reported with. [Budget] is a limit in force from its [Budget.startMonth]; [BudgetEnd] is the
 * month a budget stopped applying.
 */
sealed interface BudgetEntry {
    val effectiveFrom: YearMonth
}

data class Budget(
    val categoryId: String,
    val limit: Money,
    val rollover: Boolean,
    val startMonth: YearMonth,
) : BudgetEntry {
    override val effectiveFrom: YearMonth get() = startMonth

    init {
        require(limit.minor > 0) { "budget limit must be positive" }
        require(limit.currency == Currency.EGP) { "EGP only in 1.0" }
        // Roll-over can pile up to limit x span; keep every sum far from Long overflow.
        require(limit.minor <= Long.MAX_VALUE / (2L * MAX_SPAN_MONTHS)) { "budget limit too large" }
    }
}

/** The month a budget stopped applying. Nothing is in force from it until a later entry says so. */
data class BudgetEnd(override val effectiveFrom: YearMonth) : BudgetEntry

/** Cancels a scheduled change at this month, keeping the earlier active budget if there is one. */
data class BudgetCancel(override val effectiveFrom: YearMonth) : BudgetEntry

/**
 * One category's budget entries, oldest first, in the order they were made.
 *
 * Append-only: an edit or a removal adds an entry and rewrites none, so the figures a month was
 * reported with are still there to read after the budget has changed.
 */
data class BudgetHistory(val categoryId: String, val entries: List<BudgetEntry>) {
    // Replay in write order. END clears every still-pending change known at removal time. A later
    // SET can start the budget again. CANCEL clears only the scheduled change in its own month.
    private val carryBoundaries = java.util.TreeSet<YearMonth>()
    private val timeline = java.util.TreeMap<YearMonth, BudgetEntry>().apply {
        for (entry in this@BudgetHistory.entries) {
            when (entry) {
                is Budget -> {
                    require(entry.categoryId == categoryId) { "budget entry is on a different category" }
                    put(entry.effectiveFrom, entry)
                }
                is BudgetEnd -> {
                    tailMap(entry.effectiveFrom, true).clear()
                    carryBoundaries.tailSet(entry.effectiveFrom, true).clear()
                    carryBoundaries.add(entry.effectiveFrom)
                    put(entry.effectiveFrom, entry)
                }
                is BudgetCancel -> {
                    val month = entry.effectiveFrom
                    require(remove(month) is Budget) { "no scheduled budget to cancel" }
                    // Cancelling a replacement is not cancelling the removal it replaced.
                    if (month in carryBoundaries) put(month, BudgetEnd(month))
                }
            }
        }
    }

    /** The entry in force in [month], or null when none is. */
    fun entryInForce(month: YearMonth): BudgetEntry? = timeline.floorEntry(month)?.value

    /** The limit in force in [month], or null when the budget does not apply that month. */
    fun inForce(month: YearMonth): Budget? = entryInForce(month) as? Budget

    fun hasSetAt(month: YearMonth): Boolean = timeline[month] is Budget

    internal fun carryStart(month: YearMonth): YearMonth? {
        if (inForce(month) == null) return null
        // A same-month SET can replace the END for lookup, but cannot carry across it.
        val lastEnd = carryBoundaries.floor(month) ?: return timeline.firstKey()
        val atBoundary = timeline.ceilingEntry(lastEnd)
        return if (atBoundary?.value is Budget) atBoundary.key else timeline.higherKey(lastEnd)
    }

    companion object {
        /** The history of a budget that has never changed. */
        fun of(budget: Budget): BudgetHistory = BudgetHistory(budget.categoryId, listOf(budget))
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
        spentByMonth(ledger, categoryId, month, month).getOrDefault(month, Money.zero(Currency.EGP))

    /**
     * Spending per month for the category and its sub-categories, over [from]..[to] only.
     *
     * Every event used to be walked and totalled into a map for every month the ledger has ever
     * held, and the caller then read one of them: a budget card for this month paid for every month
     * before it, and a status walk that needs the months from the budget's first entry to the one on
     * screen paid for the years outside that span as well. The range is what the caller is going to
     * read, so nothing outside it is summed (issue 119, item 29).
     */
    private fun spentByMonth(ledger: Ledger, categoryId: String, from: YearMonth, to: YearMonth): Map<YearMonth, Money> {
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
                // The month is the one the event counts in, which for a reversal is the month of the
                // event it undoes, so the skip is on that and not on the event's own date.
                if (m < from || m > to) continue
                out[m] = (out[m] ?: Money.zero(Currency.EGP)) + leg.amount
            }
        }
        return out
    }

    /** P-15 for one budget that has never changed, as a history of one entry. */
    fun status(ledger: Ledger, budget: Budget, month: YearMonth): BudgetStatus {
        require(!month.isBefore(budget.startMonth)) { "month is before the budget starts" }
        return status(ledger, BudgetHistory.of(budget), month)
            ?: error("a budget in force in $month has a status")
    }

    /**
     * P-15 for a budget that has changed over time.
     *
     * The limit and the roll-over flag for [month] are the ones in force in it, and the carry is
     * computed month by month under the entries each of those months was under, so a closed month
     * keeps the figures it was reported with. Null when no limit is in force in [month]: before the
     * first entry, or after the budget stopped applying. A removal breaks the carry even when the
     * budget is started again in that same month.
     */
    fun status(ledger: Ledger, history: BudgetHistory, month: YearMonth): BudgetStatus? {
        val first = history.carryStart(month) ?: return null
        val cat = ledger.categories[history.categoryId]
            ?: throw IllegalArgumentException("unknown category ${history.categoryId}")
        require(cat.kind == CategoryKind.EXPENSE && cat.countsAsSpending) { "a budget needs a spending category" }
        // The walk below reads the months from the first entry to the one on screen, so those are
        // the only months summed.
        val spentBy = spentByMonth(ledger, history.categoryId, first, month)
        val zero = Money.zero(Currency.EGP)
        var carried = zero
        var m = first
        var steps = 0
        while (true) {
            steps++
            require(steps <= MAX_MONTHS) { "budget span too long" }
            val spent = spentBy[m] ?: zero
            val limit = history.inForce(m)
            if (limit == null) {
                carried = zero
                if (m == month) return null
            } else {
                val allowance = limit.limit + carried
                if (m == month) {
                    return BudgetStatus(month, limit.limit, carried, allowance, spent, allowance - spent)
                }
                carried = if (limit.rollover) maxOf(zero, allowance - spent) else zero
            }
            m = m.plusMonths(1)
        }
    }

    /**
     * Records [limit] as the budget on [history]'s category from [target] onward.
     *
     * The budget-edit ruling: an edit applies to the period it is made in, the value it replaces
     * stays in the history, and a closed period never changes. So an edit aimed at a month before
     * [currentMonth] is refused rather than applied, and every entry already in the history is kept
     * exactly as it is: nothing is rewritten and no earlier month moves.
     */
    fun edit(
        history: BudgetHistory,
        target: YearMonth,
        limit: Money,
        rollover: Boolean,
        currentMonth: YearMonth,
    ): BudgetHistory {
        require(!target.isBefore(currentMonth)) {
            "a budget edit applies from $currentMonth onward; $target has closed"
        }
        return history.copy(
            entries = history.entries + Budget(history.categoryId, limit, rollover, target),
        )
    }

    /**
     * Stops the budget applying from [from] onward, keeping every earlier entry.
     *
     * A removal is not an erasure: the months before [from] keep the limit they were reported with,
     * and only the months from [from] on report no budget. Like an edit, it cannot reach back into a
     * month that has closed.
     */
    fun end(history: BudgetHistory, from: YearMonth, currentMonth: YearMonth): BudgetHistory {
        require(!from.isBefore(currentMonth)) {
            "a budget removal applies from $currentMonth onward; $from has closed"
        }
        return history.copy(entries = history.entries + BudgetEnd(from))
    }
}
