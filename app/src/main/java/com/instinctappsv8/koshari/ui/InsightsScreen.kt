package com.instinctappsv8.koshari.ui

import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.loadAsOf
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * F-102's surface: one month's spending as a pie and a list, the income beside it, and the last six
 * months as a trend. Tapping a category drills into that category's own months.
 *
 * It reads the reporting engine through InsightsViewBuilder and computes nothing itself: the
 * amounts arrive as Money and are drawn by moneyText, so the digit and hide-balance rules are the
 * same ones every other screen obeys.
 *
 * The screen opens over the shell rather than as a third bottom-bar destination, the same way
 * Settings does: D-020 keeps the temporary two-destination navigation until F-127 replaces it.
 * The drill-down stops at a category's months. Opening the transactions behind a slice needs
 * F-020's list surface, which is held.
 */
@Composable
fun InsightsScreen(
    repo: LedgerRepository,
    onClose: () -> Unit,
    today: YearMonth = YearMonth.from(localDate(Instant.now())),
    /** The Cairo date the snapshot is built as of, which is what the read boundary is given. */
    todayDate: LocalDate = localDate(Instant.now()),
    /** The wait the screen parks on between Cairo days; a test supplies its own so it never spins. */
    waitForNextDay: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
) {
    val settings = LocalSettings.current
    val haptics = rememberHaptics(settings)
    val language = LocalConfiguration.current.locales[0].language
    val arabicDigits = usesArabicIndicDigits(settings.digits, language)
    val locale = Locale(language)
    // In Arabic the row reads right to left, so "back" has to point at the start of the reading
    // direction, which is the right-hand side.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val previousLabel = stringResource(R.string.insights_previous_month)
    val nextLabel = stringResource(R.string.insights_next_month)
    // The date the boundary read is given, kept in state and refreshed when the Cairo day turns: a
    // loan that comes due at midnight must be recognised by a report that is left open, not only by
    // one that is reopened (issue 430).
    var asOf by remember { mutableStateOf(todayDate) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, todayDate) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                asOf = todayDate
                waitForNextDay(com.instinctappsv8.koshari.ledger.millisUntilNextCairoMidnight(Instant.now()))
            }
        }
    }
    var month by remember { mutableStateOf(today) }
    var year by remember { mutableStateOf(today.year) }
    var yearMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var view by remember { mutableStateOf<InsightsView?>(null) }
    var yearView by remember { mutableStateOf<YearInsights?>(null) }
    var failed by remember { mutableStateOf(false) }
    // The year's cards need the categories themselves for names and colours, and which cards are
    // open is state of this screen, not of the read.
    var yearCategories by remember { mutableStateOf<List<com.instinctappsv8.koshari.ledger.Category>>(emptyList()) }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }

    // The store is a key as well as the selections: a restore replaces the store under the running
    // app (MainActivity adopts the replacement after a backup transition), and a screen that kept its
    // earlier read would show the previous ledger's figures on the path where a stale figure costs
    // the most. The summary was fixed the same way in this branch.
    LaunchedEffect(month, selected, yearMode, year, repo, asOf) {
        // A read that fails must not throw out of this effect: a restore can replace the store under
        // a screen that is already open, and the read that lands on the closing handle fails. The
        // screen says so and shows no figure rather than closing the app.
        failed = false
        try {
            if (yearMode) {
                val read = withContext(Dispatchers.IO) {
                    // The boundary read, so the report includes interest that has come due whether
                    // or not the Loans screen has been opened (issue 430).
                    val ledger = repo.loadAsOf(asOf)
                    InsightsViewBuilder.buildYear(ledger, year, today) to ledger.categories.values.toList()
                }
                yearView = read.first
                yearCategories = read.second
            } else {
                view = withContext(Dispatchers.IO) { InsightsViewBuilder.build(repo.loadAsOf(asOf), month, today, selected) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            view = null
            yearView = null
            failed = true
        }
    }

    // The figures belong to the period they were read for. Changing the month used to leave the
    // previous month's numbers on screen under the new month's label until the read landed, so the
    // one thing the header said was the month was contradicted by everything under it (issue 121,
    // item 52). A read for another month is not drawn at all; the drill-down keeps its figures,
    // because its month has not changed.
    val current = view?.takeIf { it.month == month }
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.insights_title), style = MaterialTheme.typography.headlineSmall)
            Button(onClick = onClose) { Text(stringResource(R.string.insights_close)) }
        }

        // F-103's year view sits behind the same screen rather than a second entry point: the shell
        // keeps its two destinations (D-020), and one report surface with two spans is easier to
        // find than two.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !yearMode,
                onClick = {
                    haptics.tap()
                    yearMode = false
                },
                label = { Text(stringResource(R.string.insights_view_month)) },
            )
            FilterChip(
                selected = yearMode,
                onClick = {
                    haptics.tap()
                    yearMode = true
                },
                label = { Text(stringResource(R.string.insights_view_year)) },
            )
        }

        if (failed) {
            Text(
                stringResource(R.string.insights_failed),
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (yearMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        haptics.tap()
                        year -= 1
                    },
                    modifier = Modifier.semantics { contentDescription = previousLabel },
                ) { Text(if (rtl) "\u203A" else "\u2039", style = MaterialTheme.typography.titleLarge) }
                Text(
                    yearLabel(year, arabicDigits),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(
                    // The arrow follows the selection, not the loaded report: read from the report it
                    // stayed open for as long as that read took, and a second tap inside that window
                    // took the selection past today (issue 309).
                    enabled = year < today.year,
                    onClick = {
                        haptics.tap()
                        year += 1
                    },
                    modifier = Modifier.semantics { contentDescription = nextLabel },
                ) { Text(if (rtl) "\u2039" else "\u203A", style = MaterialTheme.typography.titleLarge) }
            }

            val y = yearView?.takeIf { it.year == year }
            if (y != null) {
                Totals(y.spending, y.income)
                YearStats(y, arabicDigits)
                if (y.isEmpty) {
                    Text(
                        stringResource(
                            if (y.hasAnyRecords) R.string.insights_empty else R.string.insights_empty_no_ledger,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    // The pie's sectors come from the same tree the cards draw: a container is one
                    // sector of its whole subtree, not a sector of its own postings beside its
                    // children's.
                    Pie(y.pieSlices)
                    Text(stringResource(R.string.insights_by_category), style = MaterialTheme.typography.titleMedium)
                    // The year's categories are the same rolled-up tree the month's summary draws:
                    // a container carries its whole subtree here too, and opens in place.
                    y.tree.nodes.filter { it.parentId == null }.forEach { root ->
                        SummaryNode(
                            node = root,
                            depth = 0,
                            summary = y.tree,
                            categories = yearCategories,
                            transactions = y.postings,
                            expanded = expanded,
                            onToggle = { id ->
                                expanded = if (id in expanded) expanded - id else expanded + id
                            },
                            locale = locale,
                            arabicDigits = arabicDigits,
                            periodLabel = stringResource(R.string.summary_period_year),
                        )
                    }
                }
                HorizontalDivider()
                // Twelve bars are not "last six months": the year view names its own list.
                Text(stringResource(R.string.insights_year_months), style = MaterialTheme.typography.titleMedium)
                TrendRows(y.months, locale, arabicDigits)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Arrows rather than words: "Previous month" and "Next month" beside the month name do
                // not fit a 360dp phone, and a wrapped button reads as two buttons.
                TextButton(
                    onClick = {
                        haptics.tap()
                        month = month.minusMonths(1)
                        selected = null
                    },
                    modifier = Modifier.semantics { contentDescription = previousLabel },
                ) { Text(if (rtl) "\u203A" else "\u2039", style = MaterialTheme.typography.titleLarge) }
                Text(
                    monthLabel(month, locale, arabicDigits),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(
                    // Same as the year arrow above: the selection decides, so a read that failed or
                    // has not landed yet cannot strand the screen on a period it can leave (issue 309).
                    enabled = month.isBefore(today),
                    onClick = {
                        haptics.tap()
                        month = month.plusMonths(1)
                        selected = null
                    },
                    modifier = Modifier.semantics { contentDescription = nextLabel },
                ) { Text(if (rtl) "\u2039" else "\u203A", style = MaterialTheme.typography.titleLarge) }
            }

            if (current != null) {
                Totals(current.spending, current.income)
                if (current.isEmpty) {
                    Text(
                        stringResource(
                            if (current.hasAnyRecords) R.string.insights_empty else R.string.insights_empty_no_ledger,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Pie(current.slices)
                    Text(stringResource(R.string.insights_by_category), style = MaterialTheme.typography.titleMedium)
                    current.slices.forEachIndexed { index, slice ->
                        SliceRow(
                            slice = slice,
                            arabicDigits = arabicDigits,
                            color = sliceColor(index),
                            onClick = {
                                haptics.tap()
                                selected = if (selected == slice.categoryId) null else slice.categoryId
                            },
                        )
                    }
                }
                val drill = current.drillDown
                if (drill != null) {
                    HorizontalDivider()
                    Text(
                        stringResource(R.string.insights_drill_title, drill.name),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TrendRows(drill.months, locale, arabicDigits)
                    TextButton(onClick = { selected = null }) { Text(stringResource(R.string.insights_all_categories)) }
                }
                HorizontalDivider()
                Text(stringResource(R.string.insights_trend), style = MaterialTheme.typography.titleMedium)
                TrendRows(current.trend, locale, arabicDigits)
            }
        }
    }
}

/**
 * F-104's figures on the year view. The months they cover are stated, because "average month" over
 * a year still in progress is an average over the months that have happened, not over twelve.
 */
@Composable
private fun YearStats(view: YearInsights, arabicDigits: Boolean) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column {
            Text(stringResource(R.string.insights_average_month), style = MaterialTheme.typography.labelLarge)
            Text(moneyText(view.averageMonth), style = MaterialTheme.typography.titleMedium)
        }
        Column {
            Text(stringResource(R.string.insights_median_month), style = MaterialTheme.typography.labelLarge)
            Text(moneyText(view.medianMonth), style = MaterialTheme.typography.titleMedium)
        }
    }
    Column {
        Text(stringResource(R.string.insights_savings_rate), style = MaterialTheme.typography.labelLarge)
        val rate = view.savingsRatePercent
        Text(
            if (rate == null) {
                stringResource(R.string.insights_savings_rate_none)
            } else {
                stringResource(R.string.insights_share, percentText(rate, arabicDigits))
            },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.insights_months_counted, view.monthsCounted),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Totals(spending: Money, income: Money) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column {
            Text(stringResource(R.string.insights_spending), style = MaterialTheme.typography.labelLarge)
            Text(moneyText(spending), style = MaterialTheme.typography.titleLarge)
        }
        Column {
            Text(stringResource(R.string.insights_income), style = MaterialTheme.typography.labelLarge)
            Text(moneyText(income), style = MaterialTheme.typography.titleLarge)
        }
    }
}

/**
 * The pie. Only positive slices are drawn: a category that nets negative for the month is real and
 * stays in the list below with its sign, but an arc cannot say "less than nothing" without lying
 * about the others' proportions.
 */
@Composable
private fun Pie(slices: List<InsightSlice>) {
    val positive = slices.filter { it.amount.minor > 0L }
    val total = positive.sumOf { it.amount.minor }
    if (total <= 0L) return
    Canvas(modifier = Modifier.size(180.dp)) {
        var start = -90f
        positive.forEach { slice ->
            val index = slices.indexOf(slice)
            val sweep = 360f * (slice.amount.minor.toFloat() / total.toFloat())
            drawArc(
                color = sliceColor(index),
                startAngle = start,
                sweepAngle = sweep,
                useCenter = true,
                size = Size(size.width, size.height),
            )
            start += sweep
        }
    }
}

@Composable
private fun SliceRow(
    slice: InsightSlice,
    arabicDigits: Boolean,
    color: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(color))
        Text(slice.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        // A set with no positive total has no shares; the row says so rather than printing 0%
        // (issue 121, item 57).
        Text(
            slice.sharePercent
                ?.let { stringResource(R.string.insights_share, percentText(it, arabicDigits)) }
                ?: stringResource(R.string.share_not_applicable),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
        )
        Text(moneyText(slice.amount), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun TrendRows(months: List<InsightMonth>, locale: Locale, arabicDigits: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        months.forEach { entry ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    monthLabel(entry.month, locale, arabicDigits),
                    modifier = Modifier.weight(1.2f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(10.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(entry.bar)
                            .height(10.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Text(
                    moneyText(entry.spending),
                    modifier = Modifier.weight(1.2f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/**
 * Eight colours for the slices, in the order they are drawn. Fixed rather than derived from the
 * category id: two categories must never share a colour in one pie, and the order is stable because
 * the engine sorts the slices before this screen sees them.
 */
private val SLICE_COLORS = listOf(
    Color(0xFF2E7D32),
    Color(0xFF1565C0),
    Color(0xFFC62828),
    Color(0xFF6A1B9A),
    Color(0xFFEF6C00),
    Color(0xFF00838F),
    Color(0xFF4E342E),
    Color(0xFF37474F),
)

private fun sliceColor(index: Int): Color = SLICE_COLORS[Math.floorMod(index, SLICE_COLORS.size)]

/**
 * A whole percent in the digits the user's setting asks for (issue 121, item 55).
 *
 * Every other figure on this screen goes through the digit choice, and the percentages did not: in
 * Arabic they came out in Western digits beside totals written in Arabic-Indic ones. The sign is
 * kept as it is, so a negative savings rate reads the same way it does everywhere else.
 */
internal fun percentText(percent: Int, arabicDigits: Boolean): String =
    if (arabicDigits) toArabicIndicDigits(percent.toString()) else percent.toString()
