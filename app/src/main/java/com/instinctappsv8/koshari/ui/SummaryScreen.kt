package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.loadAsOf
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.CategoryColours
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.defaultColour
import com.instinctappsv8.koshari.domain.effectiveColour
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategorySummary
import com.instinctappsv8.koshari.ledger.CategoryPosting
import com.instinctappsv8.koshari.ledger.CategorySummaryNode
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.categorySummary
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.ledger.summaryPostings
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-102: the period's spending as a summary.
 *
 * A donut for the period at the top, then one card per top-level category with its share and how
 * many postings sit under it. A card opens in place to its sub-categories, and a sub opens to its
 * transactions. There is no second ring inside the donut: at phone width a nested ring is
 * unreadable, which is why the expansion happens in the list instead (Owner, 19:36).
 *
 * The figures are display only and come from one pass in which every posting is counted once per
 * category it is reported under, so a container's card is its whole subtree and the shares of the
 * cards add up to the period's spending rather than to something larger.
 */
@Composable
fun SummaryScreen(
    repo: LedgerRepository,
    onClose: () -> Unit,
    today: () -> LocalDate = { localDate(Instant.now()) },
) {
    var month by remember { mutableStateOf(YearMonth.from(today())) }
    var summary by remember { mutableStateOf<CategorySummary?>(null) }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var transactions by remember { mutableStateOf<Map<String, List<CategoryPosting>>>(emptyMap()) }
    // Any card at any depth can be open: the tree is up to five levels deep (F-040), so one slot
    // per level would stop the third level from ever opening.
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loadedMonth by remember { mutableStateOf<YearMonth?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // The store is a key as well as the month: a restore replaces the store under the running app
    // (MainActivity adopts the replacement after a backup transition), and a summary that kept its
    // earlier read would show the previous ledger's figures on the path where a stale figure costs
    // the most.
    LaunchedEffect(month, repo) {
        val reading = month
        // A figure from an earlier read must not sit beside a later failure: the month being read
        // is not the month on screen until the read lands.
        loadedMonth = null
        failed = false
        try {
            val read = withContext(Dispatchers.IO) {
                // A month's spending is a built figure, so it comes from the boundary read: a loan
                // that came due belongs in the month it fell due, not in whichever month someone
                // next opened Accounts (issue 430).
                val ledger = repo.loadAsOf(today())
                val period = ReportPeriod.ofMonth(reading)
                Triple(
                    ledger.categorySummary(period),
                    ledger.categories.values.toList(),
                    ledger.summaryPostings(period),
                )
            }
            summary = read.first
            categories = read.second
            transactions = read.third
            loadedMonth = reading
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            summary = null
            transactions = emptyMap()
            loadedMonth = null
            failed = true
        }
    }

    // Android Back leaves this screen for the one it was opened from, as the Close button does.
    androidx.activity.compose.BackHandler { onClose() }

    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0]
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, locale.language)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val previousLabel = stringResource(R.string.insights_previous_month)
    val nextLabel = stringResource(R.string.insights_next_month)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.summary_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onClose) { Text(stringResource(R.string.budgets_close)) }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { month = month.minusMonths(1); expanded = emptySet() },
                modifier = Modifier.semantics { contentDescription = previousLabel },
            ) { Text(if (rtl) "\u203A" else "\u2039", style = MaterialTheme.typography.titleLarge) }
            Text(
                monthLabel(month, locale, arabicDigits),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(
                onClick = { month = month.plusMonths(1); expanded = emptySet() },
                modifier = Modifier.semantics { contentDescription = nextLabel },
            ) { Text(if (rtl) "\u2039" else "\u203A", style = MaterialTheme.typography.titleLarge) }
        }

        if (failed) {
            Text(
                stringResource(R.string.summary_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        val current = summary?.takeIf { loadedMonth == month }
        if (current != null) {
            Donut(
                roots = current.nodes.filter { it.parentId == null },
                colours = categories,
                centre = moneyText(current.spending),
            )
            Text(
                stringResource(R.string.summary_spending, moneyText(current.spending)),
                style = MaterialTheme.typography.titleMedium,
            )
            // A month whose spending nets to zero because an expense was reversed is not an empty
            // month: the cards still count the postings and open to them.
            if (current.nodes.all { it.postingCount == 0 }) {
                Text(stringResource(R.string.summary_empty), style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
            current.nodes.filter { it.parentId == null }.forEach { root ->
                SummaryNode(
                    node = root,
                    depth = 0,
                    summary = current,
                    categories = categories,
                    transactions = transactions,
                    expanded = expanded,
                    onToggle = { id ->
                        expanded = if (id in expanded) expanded - id else expanded + id
                    },
                    locale = locale,
                    arabicDigits = arabicDigits,
                    periodLabel = stringResource(R.string.summary_period_month),
                )
            }
        }
    }
}

/**
 * The arc each root gets, in degrees, against the positive roots only. A category left negative by
 * a deletion in the month takes no arc rather than pushing the others past a full circle; an empty
 * or wholly negative period gives no arcs at all, which is drawn as the grey ring.
 */
internal fun donutSweeps(roots: List<CategorySummaryNode>): List<Pair<String, Float>> {
    val total = roots.sumOf { if (it.amount.minor > 0L) it.amount.minor else 0L }
    if (total <= 0L) return emptyList()
    return roots
        .filter { it.amount.minor > 0L }
        .map { it.categoryId to (it.amount.minor.toDouble() / total.toDouble() * 360.0).toFloat() }
}

/** The period as one ring: a root's slice is its share, and the whole is the period's spending. */
@Composable
private fun Donut(roots: List<CategorySummaryNode>, colours: List<Category>, centre: String) {
    // A deletion in the month can leave a category negative. Arcs are drawn against the positive
    // roots only: a negative slice would otherwise push the others past a full circle.
    val sweeps = donutSweeps(roots)
    val size = 200.dp
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val stroke = Stroke(width = 36.dp.toPx(), cap = StrokeCap.Butt)
            var start = -90f
            if (sweeps.isEmpty()) {
                drawArc(
                    color = Color(0xFF9E9E9E),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = stroke,
                )
            } else {
                sweeps.forEach { (categoryId, sweep) ->
                    drawArc(
                        color = categoryColourOf(colours.effectiveColourOrKind(categoryId)),
                        startAngle = start,
                        sweepAngle = sweep,
                        useCenter = false,
                        style = stroke,
                    )
                    start += sweep
                }
            }
        }
        Text(
            text = centre,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * A category card. It is one expandable node: the tap toggles it, and its expanded state is
 * announced, so a screen reader reaches the same subs a tap does rather than a picture that
 * silently changes (Owner, 19:36).
 */
