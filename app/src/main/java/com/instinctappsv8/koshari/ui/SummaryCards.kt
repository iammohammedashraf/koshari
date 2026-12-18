package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryPosting
import com.instinctappsv8.koshari.ledger.CategorySummary
import com.instinctappsv8.koshari.ledger.CategorySummaryNode
import com.instinctappsv8.koshari.domain.effectiveColour
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Money
import kotlin.math.roundToInt

/**
 * F-102 and F-103: the category cards a period draws, shared by the month's summary and the year's
 * view so the two spans of the same tree cannot drift apart.
 *
 * A card is a real expandable node: it announces Expanded or Collapsed and carries the category's
 * name, and it is clickable only when it has something to open. A container's figure is its whole
 * subtree; a sub's share is read against the card it sits under.
 */

/**
 * One card and, when it is open, what sits under it: its children as cards, or its own postings
 * when it has none. Recursive, so a category at any depth of the five-level tree opens to the same
 * thing, and a container's share is read against the card it sits under rather than against the
 * month.
 */
@Composable
internal fun SummaryNode(
    node: CategorySummaryNode,
    depth: Int,
    summary: CategorySummary,
    categories: List<Category>,
    transactions: Map<String, List<CategoryPosting>>,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
    locale: java.util.Locale,
    arabicDigits: Boolean,
    periodLabel: String,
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
            colour = categoryColourOf(categories.effectiveColourOrKind(node.categoryId)),
            name = categories.nameOf(node.categoryId),
            expanded = open,
            hasChildren = children.isNotEmpty() || rows.isNotEmpty(),
            onToggle = { onToggle(node.categoryId) },
            periodLabel = periodLabel,
        )
    } else {
        SubCard(
            node = node,
            colour = categoryColourOf(categories.effectiveColourOrKind(node.categoryId)),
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
            periodLabel = periodLabel,
        )
    }
}


@Composable
internal fun CategoryCard(
    node: CategorySummaryNode,
    colour: Color,
    name: String,
    expanded: Boolean,
    hasChildren: Boolean,
    onToggle: () -> Unit,
    periodLabel: String,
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
            // A root's share is read against the month, which is what the donut divides too. A level
            // with no positive total has no shares, and the card says that rather than 0%
            // (issue 121, item 57).
            val share = node.sharePercent
            Text(
                if (share == null) {
                    pluralStringResource(
                        R.plurals.summary_count_only,
                        node.postingCount,
                        node.postingCount,
                    )
                } else {
                    pluralStringResource(
                        R.plurals.summary_share_and_count,
                        node.postingCount,
                        share,
                        periodLabel,
                        node.postingCount,
                    )
                },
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
internal fun SubCard(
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
internal fun TransactionRow(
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

/** A sub's share of the card it sits under, and zero rather than a division when that card is. */
internal fun parentShareText(amount: Money, parentAmount: Money): Int {
    if (parentAmount.isZero()) return 0
    return (amount.minor.toDouble() / parentAmount.minor.toDouble() * 100).roundToInt()
}

internal fun categoryColourOf(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (e: IllegalArgumentException) {
    // A restore can carry a colour this build cannot parse. The screen still draws; a stored
    // string is not allowed to crash a period view.
    Color(0xFF4A4A4A)
}

/** The colour a category is drawn in, or its kind's default when it carries none. */
internal fun List<Category>.effectiveColourOrKind(categoryId: String): String {
    val category = firstOrNull { it.id == categoryId } ?: return CategoryKindFallback
    return effectiveColour(category)
}

private val CategoryKindFallback: String = "#4A4A4A"

internal fun List<Category>.nameOf(categoryId: String): String =
    firstOrNull { it.id == categoryId }?.name.orEmpty()
