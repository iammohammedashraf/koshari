package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.monthlyTrend
import com.instinctappsv8.koshari.ledger.spendingReport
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
    val sharePercent: Int,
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
) {
    val isEmpty: Boolean get() = slices.isEmpty()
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
            InsightSlice(category.id, category.name, slice.amount, sharePercent(slice.amount, report.spending))
        }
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
        )
    }

    /** Half up, in whole percent, from minor units: no floating point touches an amount. */
    private fun sharePercent(amount: Money, total: Money): Int {
        if (total.minor <= 0L) return 0
        val raw = amount.minor * 100
        val rounded = if (raw >= 0) (raw + total.minor / 2) / total.minor else (raw - total.minor / 2) / total.minor
        return rounded.toInt().coerceIn(-100, 100)
    }

    private fun bars(values: List<Pair<YearMonth, Money>>): List<InsightMonth> {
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
