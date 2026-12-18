package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.CategoryPosting
import com.instinctappsv8.koshari.ledger.CategorySummary
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.categorySummary
import com.instinctappsv8.koshari.ledger.sharePercentsOf
import com.instinctappsv8.koshari.ledger.summaryPostings
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.monthlyTrend
import com.instinctappsv8.koshari.ledger.spendingReport
import com.instinctappsv8.koshari.ledger.spendingStats
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the Insights screen draws (F-102), built from the reporting engine and nothing else.
 *
 * It is a plain value with a pure builder, the same shape as AccountsView: the screen composes it
 * off the main thread and never computes money itself. Every amount here is an integer of minor
 * units; [InsightMonth.bar] is the only non-integer, and it is geometry for a bar's width, never an
 * amount.
 */
data class InsightSlice(
    val categoryId: String,
    val name: String,
    val amount: Money,
    /**
     * This slice's share of the set it is drawn with, rescaled so the slices add up to 100, or null
     * when the set has no positive total and there is no share to print (issue 121, item 57).
     */
    val sharePercent: Int?,
)

data class InsightMonth(val month: YearMonth, val spending: Money, val bar: Float)

/** A category's own months, which is as far as a drill-down can go until F-020's list exists. */
data class InsightCategoryMonths(val categoryId: String, val name: String, val months: List<InsightMonth>)

data class InsightsView(
    val month: YearMonth,
    val spending: Money,
    val income: Money,
    val slices: List<InsightSlice>,
    val trend: List<InsightMonth>,
    val drillDown: InsightCategoryMonths?,
    val canGoForward: Boolean,
    /**
     * Whether the ledger holds anything at all, which is what tells an empty month apart from an
     * empty app: a month with nothing recorded is a month to come back to, and a ledger with no
     * records yet is a screen that should say how to start (issue 121, item 54).
     */
    val hasAnyRecords: Boolean = true,
) {
    /**
     * Whether the month has anything to report. Income counts: a month in which money came in and
     * none went out has a figure the user needs to see, and reading it as empty told them there was
     * nothing recorded when the ledger said otherwise (issue 121, item 56).
     */
    val isEmpty: Boolean get() = slices.isEmpty() && income.minor == 0L
}

/**
 * The slices' shares, rescaled so the set adds up to exactly 100 (Owner, 18 December 2026: rescale
 * every share so they sum to 100%). The rule is the ledger's, so the pie and the summary cards
 * cannot disagree about what a share means; this only applies it to the slices being drawn.
 */
private fun List<InsightSlice>.rescaled(): List<InsightSlice> {
    val shares = sharePercentsOf(map { it.amount }) ?: return map { it.copy(sharePercent = null) }
    return mapIndexed { index, slice -> slice.copy(sharePercent = shares[index]) }
}

object InsightsViewBuilder {
    const val TREND_MONTHS = 6

    private fun zeroEgp(): Money = Money.zero(Currency.EGP)

    /**
     * @param month the month on screen.
     * @param today the current month, which is the last one the screen may show: a month that has
     *   not happened yet has nothing to report and would only invite a wrong reading.
     * @param selectedCategoryId the category drilled into, or null for the month as a whole.
     */
    fun build(
        ledger: Ledger,
        month: YearMonth,
        today: YearMonth,
        selectedCategoryId: String? = null,
    ): InsightsView {
        val report = ledger.spendingReport(ReportPeriod.ofMonth(month))
        val slices = report.slices.mapNotNull { slice ->
            val category = ledger.categories[slice.categoryId] ?: return@mapNotNull null
            InsightSlice(category.id, category.name, slice.amount, null)
        }.rescaled()
        val first = month.minusMonths((TREND_MONTHS - 1).toLong())
        val totals = ledger.monthlyTrend(first, month)
        val drillDown = selectedCategoryId?.let { id ->
            val category = ledger.categories[id]
            if (category == null) {
                null
            } else {
                // The category's own line through the same six months: one report per month, because
                // the engine's period is the month and a second aggregation path would be a second
                // set of rules to keep in step.
                val months = totals.map { total ->
                    val inMonth = ledger.spendingReport(ReportPeriod.ofMonth(total.month))
                        .slices.firstOrNull { it.categoryId == id }?.amount ?: zeroEgp()
                    total.month to inMonth
                }
                InsightCategoryMonths(id, category.name, bars(months))
            }
        }
        return InsightsView(
            month = month,
            spending = report.spending,
            income = report.income,
            slices = slices,
            trend = bars(totals.map { it.month to it.spending }),
            drillDown = drillDown,
            canGoForward = month.isBefore(today),
            hasAnyRecords = ledger.events.isNotEmpty(),
        )
    }

    internal fun bars(values: List<Pair<YearMonth, Money>>): List<InsightMonth> {
        val max = values.maxOfOrNull { it.second.minor } ?: 0L
        return values.map { (month, amount) ->
            val bar = if (max <= 0L) 0f else (amount.minor.toFloat() / max.toFloat()).coerceIn(0f, 1f)
            InsightMonth(month, amount, bar)
        }
    }
}

/**
 * The month as the user's language writes it, with the digits their setting asks for. The year is
 * formatted on its own so the digit choice is honoured even when the month name comes from a locale
 * whose own default digits differ.
 */
fun monthLabel(month: YearMonth, locale: Locale, arabicDigits: Boolean): String {
    val name = month.format(DateTimeFormatter.ofPattern("LLLL", locale))
    val year = month.year.toString()
    return "$name ${if (arabicDigits) toArabicIndicDigits(year) else year}"
}

/**
 * F-103's year view: the year's spending and income, the average and median month from F-104's
 * engine, the savings rate, the year's categories and one bar per month that has happened.
 *
 * [monthsCounted] is how many months the average and the median cover, and it is shown rather than
 * implied: a year still in progress has fewer than twelve, and a reader who is told "average month"
 * without being told the count will assume twelve.
 */
data class YearInsights(
    val year: Int,
    val spending: Money,
    val income: Money,
    val averageMonth: Money,
    val medianMonth: Money,
    val savingsRatePercent: Int?,
    val monthsCounted: Int,
    val slices: List<InsightSlice>,
    val months: List<InsightMonth>,
    val canGoForward: Boolean,
    /**
     * Whether the ledger holds anything at all, which is what tells an empty year apart from an
     * empty app (issue 121, item 54), the same field the month view carries.
     */
    val hasAnyRecords: Boolean = true,
    /**
     * The year's categories as the same rolled-up tree the month's summary draws, so a container
     * is its whole subtree here too and the two spans cannot disagree about the same category.
     */
    val tree: CategorySummary,
    /** The postings behind each card, so a card opens to what it counted. */
    val postings: Map<String, List<CategoryPosting>>,
    /**
     * The pie's sectors: one per top-level category of the rolled-up tree, so a container is one
     * sector of its whole subtree rather than a sector beside its children's.
     */
    val pieSlices: List<InsightSlice>,
) {
    val isEmpty: Boolean get() = slices.isEmpty()
}

/** The year view for [year], counting only months that have happened by [today]. */
fun InsightsViewBuilder.buildYear(ledger: Ledger, year: Int, today: YearMonth): YearInsights {
    val lastCounted = if (year < today.year) 12 else today.monthValue
    val counted = (1..lastCounted).map { YearMonth.of(year, it) }
    // A year still in progress reports the months that have happened, in the totals as well as in
    // the averages. A total spanning all twelve months while the average divided by eleven would
    // disagree with itself, and a December entry dated after today is not this year's figure yet.
    val period = ReportPeriod(counted.first().atDay(1), counted.last().atEndOfMonth())
    val report = ledger.spendingReport(period)
    val stats = ledger.spendingStats(counted)
    val slices = report.slices.mapNotNull { slice ->
        val category = ledger.categories[slice.categoryId] ?: return@mapNotNull null
        InsightSlice(category.id, category.name, slice.amount, null)
    }.rescaled()
    val tree = ledger.categorySummary(period)
    return YearInsights(
        year = year,
        spending = report.spending,
        income = report.income,
        averageMonth = stats.averagePerMonth,
        medianMonth = stats.medianPerMonth,
        savingsRatePercent = stats.savingsRatePercent,
        monthsCounted = counted.size,
        slices = slices,
        months = bars(ledger.monthlyTrend(YearMonth.of(year, 1), YearMonth.of(year, lastCounted)).map { it.month to it.spending }),
        canGoForward = year < today.year,
        hasAnyRecords = ledger.events.isNotEmpty(),
        tree = tree,
        postings = ledger.summaryPostings(period),
        pieSlices = tree.nodes
            .filter { it.parentId == null }
            .mapNotNull { node ->
                val category = ledger.categories[node.categoryId] ?: return@mapNotNull null
                InsightSlice(
                    categoryId = node.categoryId,
                    name = category.name,
                    amount = node.amount,
                    // The ledger already rescaled the roots as a set, so the pie and the cards read
                    // the same number for the same category.
                    sharePercent = node.sharePercent,
                )
            },
    )
}

/** The year in the digits the setting asks for. */
fun yearLabel(year: Int, arabicDigits: Boolean): String =
    if (arabicDigits) toArabicIndicDigits(year.toString()) else year.toString()
