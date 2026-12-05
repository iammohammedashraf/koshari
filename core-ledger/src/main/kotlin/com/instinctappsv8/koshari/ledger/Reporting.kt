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
 * One entry per month from [first] to [last], both included, with empty months
 * present rather than skipped: a trend line with holes in it misstates the
 * months in which nothing was recorded.
 */
fun Ledger.monthlyTrend(first: YearMonth, last: YearMonth): List<MonthTotal> {
    require(!last.isBefore(first)) { "a trend cannot end before it starts: $first to $last" }
    val months = ChronoUnit.MONTHS.between(first, last).toInt() + 1
    require(months <= MAX_TREND_MONTHS) { "a trend is capped at $MAX_TREND_MONTHS months, asked for $months" }
    return (0 until months).map { index ->
        val month = first.plusMonths(index.toLong())
        val report = spendingReport(ReportPeriod.ofMonth(month))
        MonthTotal(month, report.spending, report.income)
    }
}
