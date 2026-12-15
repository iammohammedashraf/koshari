package com.instinctappsv8.koshari.ui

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

    LaunchedEffect(month) {
        val reading = month
        // A figure from an earlier read must not sit beside a later failure: the month being read
        // is not the month on screen until the read lands.
        loadedMonth = null
        failed = false
        try {
            val read = withContext(Dispatchers.IO) {
                val ledger = repo.load()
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

/**
 * One card and, when it is open, what sits under it: its children as cards, or its own postings
 * when it has none. Recursive, so a category at any depth of the five-level tree opens to the same
 * thing, and a container's share is read against the card it sits under rather than against the
 * month.
 */
@Composable
private fun SummaryNode(
    node: CategorySummaryNode,
    depth: Int,
    summary: CategorySummary,
    categories: List<Category>,
    transactions: Map<String, List<CategoryPosting>>,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
    locale: java.util.Locale,
    arabicDigits: Boolean,
) {
    val children = summary.childrenOf(node.categoryId)
    // The rows this card carries itself. A category that has children can still hold its own
    // postings, and those are what the card shows above the children it opens to.
    val rows = transactions[node.categoryId].orEmpty().filter { it.direct }
    val open = node.categoryId in expanded
    val indent = 26.dp * depth
    if (depth == 0) {
        CategoryCard(
            node = node,
            colour = colourOf(categories.effectiveColourOrKind(node.categoryId)),
            name = categories.nameOf(node.categoryId),
            expanded = open,
            hasChildren = children.isNotEmpty() || rows.isNotEmpty(),
            onToggle = { onToggle(node.categoryId) },
        )
    } else {
        SubCard(
            node = node,
            colour = colourOf(categories.effectiveColourOrKind(node.categoryId)),
            name = categories.nameOf(node.categoryId),
            parentName = node.parentId?.let { categories.nameOf(it) }.orEmpty(),
            parentAmount = node.parentId?.let { summary.node(it)?.amount } ?: node.amount,
            expanded = open,
            onToggle = { onToggle(node.categoryId) },
            indent = indent,
        )
    }
    if (!open) return
    if (rows.isNotEmpty()) {
        rows.forEach { posting ->
            TransactionRow(posting, locale, arabicDigits, start = indent + 22.dp)
        }
    }
    if (children.isEmpty()) {
        if (rows.isEmpty()) {
            Text(
                stringResource(R.string.summary_no_transactions),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = indent + 22.dp),
            )
        }
        return
    }
    children.forEach { child ->
        SummaryNode(
            node = child,
            depth = depth + 1,
            summary = summary,
            categories = categories,
            transactions = transactions,
            expanded = expanded,
            onToggle = onToggle,
            locale = locale,
            arabicDigits = arabicDigits,
        )
    }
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
                        color = colourOf(colours.effectiveColourOrKind(categoryId)),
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
@Composable
private fun CategoryCard(
    node: CategorySummaryNode,
    colour: Color,
    name: String,
    expanded: Boolean,
    hasChildren: Boolean,
    onToggle: () -> Unit,
) {
    val stateLabel = stringResource(
        if (expanded) R.string.summary_expanded else R.string.summary_collapsed,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = stateLabel
                contentDescription = name
            }
            .clickable(enabled = hasChildren, onClick = onToggle)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(modifier = Modifier.size(14.dp).background(colour, CircleShape))
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            // A root's share is read against the month, which is what the donut divides too.
            Text(
                pluralStringResource(
                    R.plurals.summary_share_and_count,
                    node.postingCount,
                    shareText(node.share),
                    node.postingCount,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(moneyText(node.amount), style = MaterialTheme.typography.bodyLarge)
        if (hasChildren) {
            Text(if (expanded) "\u25BE" else "\u25B8", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun SubCard(
    node: CategorySummaryNode,
    colour: Color,
    name: String,
    parentName: String,
    parentAmount: Money,
    expanded: Boolean,
    onToggle: () -> Unit,
    indent: androidx.compose.ui.unit.Dp = 26.dp,
) {
    val stateLabel = stringResource(
        if (expanded) R.string.summary_expanded else R.string.summary_collapsed,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = stateLabel
                contentDescription = name
            }
            .clickable(onClick = onToggle)
            .padding(start = indent, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(modifier = Modifier.size(10.dp).background(colour, CircleShape))
        // The name takes the room it can get and the figures sit in one column at the end. Side by
        // side with a long name and a long share line, the name was squeezed to a letter a line.
        Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Column(horizontalAlignment = Alignment.End) {
            Text(moneyText(node.amount), style = MaterialTheme.typography.bodyMedium)
            // Nested, the share is read against the parent it opened under, not against the
            // month: a sub repeating its parent's percentage looks like nothing opened.
            Text(
                pluralStringResource(
                    R.plurals.summary_sub_share_and_count,
                    node.postingCount,
                    parentShareText(node.amount, parentAmount),
                    parentName,
                    node.postingCount,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun TransactionRow(
    posting: CategoryPosting,
    locale: java.util.Locale,
    arabicDigits: Boolean,
    start: androidx.compose.ui.unit.Dp,
) {
    val event = posting.event
    // The amount is the part of this event that belongs to the card it was opened under, not the
    // first category leg on the event: a split expense would otherwise show one category's share
    // under another.
    val amount = posting.ownAmount
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = start, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(EntryFlow.dateLabel(event.effectiveDate, locale, arabicDigits), style = MaterialTheme.typography.bodySmall)
        Text(
            event.note ?: stringResource(R.string.summary_no_note),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(moneyText(amount), style = MaterialTheme.typography.bodySmall)
    }
}

/** A share as a whole-number percentage, which is what a card can carry at phone width. */
private fun shareText(share: Double): Int = (share * 100).roundToInt()

/** A sub's share of the card it sits under, and zero rather than a division when that card is. */
private fun parentShareText(amount: Money, parentAmount: Money): Int {
    if (parentAmount.isZero()) return 0
    return (amount.minor.toDouble() / parentAmount.minor.toDouble() * 100).roundToInt()
}

private fun colourOf(hex: String): Color = Color(android.graphics.Color.parseColor(hex))

/** The colour a category is drawn in, or its kind's default when it carries none. */
private fun List<Category>.effectiveColourOrKind(categoryId: String): String {
    val category = firstOrNull { it.id == categoryId } ?: return CategoryKindFallback
    return effectiveColour(category)
}

private val CategoryKindFallback: String = "#4A4A4A"

private fun List<Category>.nameOf(categoryId: String): String =
    firstOrNull { it.id == categoryId }?.name.orEmpty()
