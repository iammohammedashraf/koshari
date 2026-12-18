package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * The reporting layer (F-102, and the base F-103 and F-104 build on).
 *
 * Everything here reads the event trail and returns plain values: no screen, no
 * state, no formatting, no strings. The calendar is the app's own, so a period
 * is two local Cairo dates and a month is a calendar month.
 *
 * The rules it encodes are the ledger's, not its own:
 * - Spending is a leg on a category whose kind is EXPENSE and which counts as
 *   spending (P-15, P-20). A transfer carries no category leg, so it never
 *   appears; a transfer fee is its own expense event with its own category, so
 *   it does. Loan interest and fees are expenses; principal is not.
 * - A period is decided by each event's effective date, and a reversal counts
 *   where the ledger dated it: an edit's reversal sits on the ORIGINAL event's
 *   date (P-11), so an edit is neutral in every period and only the replacement
 *   counts, where it landed. A plain reversal (a delete) sits on the date it was
 *   made, so it cancels from that day forward, which is what the ledger already
 *   does to net worth.
 * - Income is a leg on an INCOME category, with the sign the posting rules give
 *   it, so an income reversal cancels the same way.
 * - Every posting that counts as spending carries a category by construction
 *   (postExpense requires one), so there is no uncategorised bucket and the
 *   slices add up to the total exactly.
 * - Amounts are signed. A category that nets negative (refunded more than
 *   spent) keeps its negative slice, because the report's job is to say what
 *   happened; a chart decides for itself whether to draw it. A slice is dropped
 *   only when its net for the period is exactly zero.
 */
data class ReportPeriod(val from: LocalDate, val to: LocalDate) {
    init {
        require(!to.isBefore(from)) { "a period cannot end before it starts: $from to $to" }
    }

    operator fun contains(date: LocalDate): Boolean = !date.isBefore(from) && !date.isAfter(to)

    companion object {
        fun ofMonth(month: YearMonth): ReportPeriod = ReportPeriod(month.atDay(1), month.atEndOfMonth())

        fun ofYear(year: Int): ReportPeriod = ReportPeriod(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
    }
}

/**
 * One slice of the spending pie, in whole minor units.
 *
 * The label is the screen's business, not this layer's, so both languages come
 * from the same place as every other string.
 */
data class CategorySlice(val categoryId: String, val amount: Money)

/** One month of the trend: what went out and what came in during that month. */
data class MonthTotal(val month: YearMonth, val spending: Money, val income: Money)

/** A period's spending: its slices in descending order, the total, and the income beside it. */
data class SpendingReport(
    val period: ReportPeriod,
    val slices: List<CategorySlice>,
    val spending: Money,
    val income: Money,
)

/** A trend is capped so a nonsense range cannot walk the whole trail once per month. */
const val MAX_TREND_MONTHS: Int = 120

private fun zeroEgp(): Money = Money.zero(Currency.EGP)

/**
 * Spending and income for one period, with spending split by category.
 *
 * The slices add up to [SpendingReport.spending] by construction, so a screen
 * never has to reconcile a pie with a total.
 */
fun Ledger.spendingReport(period: ReportPeriod): SpendingReport {
    val slices = LinkedHashMap<String, Money>()
    var income = zeroEgp()

    for (event in events) {
        if (event.effectiveDate !in period) continue
        for (leg in event.legs) {
            val category = leg.categoryId?.let { categories[it] } ?: continue
            when {
                category.kind == CategoryKind.EXPENSE && category.countsAsSpending ->
                    slices[category.id] = (slices[category.id] ?: zeroEgp()) + leg.amount
                category.kind == CategoryKind.INCOME ->
                    income -= leg.amount
            }
        }
    }

    val ordered = slices.entries
        .filter { !it.value.isZero() }
        .map { CategorySlice(it.key, it.value) }
        .sortedWith(compareByDescending<CategorySlice> { it.amount.minor }.thenBy { it.categoryId })
    val spending = ordered.fold(zeroEgp()) { acc, slice -> acc + slice.amount }
    return SpendingReport(period, ordered, spending, income)
}

/**
 * F-040 (Owner, 16:50): a container's figure is the sum of everything under it, at any depth.
 *
 * This is a display figure, and it is deliberately not folded into [spendingReport]: that report's
 * slices add up to its total, and adding rolled-up parents to it would count every posting under a
 * container twice. Here each posting is counted exactly once per category it is reported under: a
 * leg adds its amount to the category it posted to and to each of that category's ancestors, so a
 * container's figure is the whole subtree and no leg is ever added to the same category twice.
 */
fun Ledger.categoryTotalsWithRollup(period: ReportPeriod): Map<String, Money> {
    val totals = LinkedHashMap<String, Money>()
    // Income posts its category leg negative and a reversal of that income mirrors it positive
    // (Posting.kt), so both are negated here: received income reads as the money that arrived, and
    // its reversal takes the figure back down. An absolute value would be wrong, because a reversal
    // has to reduce the figure rather than raise it. This is a display sign only; the ledger's own
    // signs are untouched (issue 304, finding 4915993960).
    val byId = events.associateBy { it.id }
    for (event in events) {
        if (event.effectiveDate !in period) continue
        val incomeShaped = when (event.kind) {
            EventKind.INCOME -> true
            EventKind.REVERSAL -> byId[event.reversesEventId]?.kind == EventKind.INCOME
            else -> false
        }
        for (leg in event.legs) {
            val posted = leg.categoryId?.let { categories[it] } ?: continue
            val amount = if (incomeShaped) -leg.amount else leg.amount
            val counted = mutableSetOf<String>()
            var current: Category? = posted
            // A cycle in the parent chain would otherwise add the same leg twice to one category.
            while (current != null && counted.add(current.id)) {
                totals[current.id] = (totals[current.id] ?: zeroEgp()) + amount
                current = current.parentId?.let { categories[it] }
            }
        }
    }
    return totals
}

/**
 * F-040: the categories that are containers, meaning they have at least one child.
 *
 * The rule is on having children rather than on depth (Owner, 16:50): a category with children is a
 * container and cannot accept an entry, and a category with no children can. A top-level category
 * with nothing under it is therefore an ordinary category the user can post to, which is what keeps
 * an existing ledger usable the moment this ships.
 */
fun Collection<Category>.containerIds(): Set<String> =
    mapNotNull { it.parentId }.toSet()

/**
 * One entry per month from [first] to [last], both included, with empty months
 * present rather than skipped: a trend line with holes in it misstates the
 * months in which nothing was recorded.
 */
fun Ledger.monthlyTrend(first: YearMonth, last: YearMonth): List<MonthTotal> {
    require(!last.isBefore(first)) { "a trend cannot end before it starts: $first to $last" }
    // The span is counted in Long and only narrowed once the cap has passed. Narrowing first is
    // how a span of 2^31 months or more wrapped to a negative number and satisfied the cap, so a
    // trend the cap exists to refuse was built instead (issue 119, item 30).
    val span = ChronoUnit.MONTHS.between(first, last) + 1
    require(span <= MAX_TREND_MONTHS) { "a trend is capped at $MAX_TREND_MONTHS months, asked for $span" }
    val months = span.toInt()
    return (0 until months).map { index ->
        val month = first.plusMonths(index.toLong())
        val report = spendingReport(ReportPeriod.ofMonth(month))
        MonthTotal(month, report.spending, report.income)
    }
}

/**
 * F-104's figures over a set of months: the average and the median month, and the savings rate.
 *
 * [months] is the caller's list, not a period, because "how many months am I averaging over" is a
 * question about the calendar rather than about the ledger: a whole past year has twelve, and a year
 * still in progress has as many as have happened. An empty list is refused rather than answered with
 * a zero, which would look like a month of no spending.
 *
 * The denominators, stated rather than implied:
 * - [averagePerMonth] is [spending] divided by the number of months in [months], rounded half up. A
 *   month in which nothing was recorded is a real zero and pulls the average down; it is not skipped.
 * - [medianPerMonth] is the median of those same monthly totals, rounded half up when the count is
 *   even. It is reported beside the average because one expensive month moves the average and barely
 *   moves the median, and the pair is what says whether the mean is representative.
 * - [savingsRatePercent] is (income - spending) / income, in whole percent, half up. The denominator
 *   is the income recorded in those months, which is what the ledger counts as income: a leg on an
 *   INCOME category. A transfer is neither income nor spending, so moving money between the user's own
 *   accounts never changes the rate. When income is zero the rate is null rather than zero: there is
 *   no denominator, and printing 0% would claim the user saved nothing when nothing came in.
 *
 *   A month whose income nets below zero, which a reversal dated inside the period can leave, gets a
 *   rate rather than null: the division is defined and the figure is meaningful once the sign is
 *   read, and null there said "not computable" about a figure the app could compute. The sign is
 *   carried, so a month that took in less than nothing and spent 50 shows a rate above 100 (issue
 *   119, item 31).
 * - [spending] follows the same rule as [spendingReport]: transfers and loan principal never count,
 *   fees and interest do.
 */
data class SpendingStats(
    val months: Int,
    val spending: Money,
    val income: Money,
    val averagePerMonth: Money,
    val medianPerMonth: Money,
    val savingsRatePercent: Int?,
) {
    val savings: Money get() = income - spending
}

/** Average and median month, income and savings rate over [months]. */
fun Ledger.spendingStats(months: List<YearMonth>): SpendingStats {
    require(months.isNotEmpty()) { "stats need at least one month to average over" }
    val totals = months.map { month ->
        val report = spendingReport(ReportPeriod.ofMonth(month))
        report.spending to report.income
    }
    val spending = totals.fold(zeroEgp()) { acc, pair -> acc + pair.first }
    val income = totals.fold(zeroEgp()) { acc, pair -> acc + pair.second }
    return SpendingStats(
        months = months.size,
        spending = spending,
        income = income,
        averagePerMonth = divideRounded(spending, months.size),
        medianPerMonth = medianOf(totals.map { it.first }),
        // Null only when there is no denominator at all. A negative income still divides: both
        // terms are flipped so the divisor is positive, which leaves the ratio unchanged and its
        // sign honest, rather than reporting "not computable" about a figure the app can compute.
        savingsRatePercent = when {
            income.minor > 0L -> percentOf(income - spending, income)
            income.minor < 0L -> percentOf(spending - income, Money(-income.minor, income.currency))
            else -> null
        },
    )
}

/** Half up, in whole minor units, for a positive divisor. */
private fun divideRounded(amount: Money, divisor: Int): Money {
    val d = divisor.toLong()
    val raw = amount.minor
    val rounded = if (raw >= 0) (raw + d / 2) / d else -((-raw + d / 2) / d)
    return Money(rounded, amount.currency)
}

/** Median of a non-empty list, half up when the count is even. */
private fun medianOf(values: List<Money>): Money {
    val sorted = values.sortedBy { it.minor }
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 1) {
        sorted[middle]
    } else {
        divideRounded(sorted[middle - 1] + sorted[middle], 2)
    }
}

/** [part] as whole percent of [whole], half up, when [whole] is positive. */
private fun percentOf(part: Money, whole: Money): Int {
    // The whole is a denominator, so it is stated here rather than assumed: the one caller already
    // refuses a non-positive income, and a rate over nothing is not zero, it is undefined.
    require(whole.minor > 0L) { "a percentage needs a positive whole, got ${whole.minor}" }
    // BigDecimal rather than `part.minor * 100`: that multiplication wraps once the amount is large
    // enough, and a wrapped sign reports a saving as a loss (issue 119, item 32). The rate is a
    // percentage of a whole the caller has already established is positive, so the division is
    // exact to the integer and rounds half away from zero, which is what the integer form did.
    val raw = java.math.BigDecimal(part.minor)
        .multiply(java.math.BigDecimal(100))
        .divide(java.math.BigDecimal(whole.minor), 0, java.math.RoundingMode.HALF_UP)
    // A rate beyond Int's range is clamped rather than truncated: the figure is nonsense at that
    // point, and a wrapped number would be worse than a bounded one.
    return raw.max(java.math.BigDecimal(Int.MIN_VALUE)).min(java.math.BigDecimal(Int.MAX_VALUE)).toInt()
}
