package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money

/**
 * One row of the summary: a category's own postings, its whole subtree, and how much of the
 * period's spending that subtree is.
 *
 * [amount] is a display figure and is the roll-up (F-040, Owner 16:50): a container's figure is
 * everything under it at any depth. [ownAmount] is what posted directly to it. They are separate
 * fields rather than one, so a caller that wants "what the user spent in this category" cannot
 * accidentally add a container's roll-up to its children's and count a posting twice.
 */
data class CategorySummaryNode(
    val categoryId: String,
    val parentId: String?,
    val kind: CategoryKind,
    val amount: Money,
    val ownAmount: Money,
    /** How many postings sit under this category, at any depth. */
    val postingCount: Int,
    /**
     * This subtree's figure over the period's net spending, 0 when the period has none. It is a
     * signed ratio and is NOT bounded to 0..1: a period whose spending nets to zero or below can
     * leave a positive subtree over a non-positive total, and a subtree's own sign can differ from
     * the total's. It is kept for callers that want the ratio; anything a person reads uses
     * [sharePercent], which is the one bounded rule.
     */
    val share: Double,
    /**
     * This subtree's share of the period as whole percent, or null when the period's spending is not
     * positive and there is no share to print.
     *
     * The nodes at one level are rescaled together so they add up to exactly 100 (Owner, 18 December
     * 2026: rescale every share so they sum to 100%). Rounding each node on its own is what made a
     * level read 99 or 101, and clamping threw away a figure the arithmetic had produced: a subtree
     * can be more than the period's net spending when a reversal inside the period leaves the net at
     * or under zero. Both the summary cards and the insights slices read this field, so the two
     * screens cannot disagree about a share.
     */
    val sharePercent: Int?,
)

/**
 * The one share rule in the app: [amount]'s part of [total] as whole percent, half up, from minor
 * units so no floating point touches an amount.
 *
 * Zero when the total is not positive, because a period whose spending nets to zero or below has no
 * share to divide: a reversal dated inside the period (A-01 rule 10) can leave the net figure at or
 * under zero while a category still holds a positive figure, and dividing by it produces a
 * percentage past 100 or below zero. Bounded to -100..100 for the same reason.
 */
fun sharePercentOf(amount: Money, total: Money): Int {
    if (total.minor <= 0L) return 0
    // Exact and wide: `amount.minor * 100` overflows a Long for the largest amounts Money accepts,
    // and a percentage of a one-piastre total is far past Int, so both the multiply and the clamp
    // happen before anything narrows.
    val hundredfold = java.math.BigInteger.valueOf(amount.minor).multiply(java.math.BigInteger.valueOf(100))
    val divisor = java.math.BigInteger.valueOf(total.minor)
    // BigInteger.TWO is a Java 9 field and is not on Android below API 31; valueOf(2L) is the same value.
    val half = divisor.divide(java.math.BigInteger.valueOf(2L))
    val rounded = if (amount.minor >= 0) {
        hundredfold.add(half).divide(divisor)
    } else {
        hundredfold.subtract(half).divide(divisor)
    }
    val clamped = rounded.max(java.math.BigInteger.valueOf(-100)).min(java.math.BigInteger.valueOf(100))
    return clamped.toInt()
}

/**
 * The shares of a set of amounts as whole percent, rescaled so the set adds up to exactly 100
 * (Owner, 18 December 2026, in his words: rescale every share so they sum to 100%).
 *
 * Rounding each amount on its own is what made the set read wrong: three equal slices came out as
 * 33, 33, 33 and a slice over a hundred was clamped to it, so a screen could show shares that add up
 * to 99 or to 101 and a figure the arithmetic had actually produced was thrown away. This is the
 * largest-remainder rule: every share gets its floor, and the units left over go to the largest
 * remainders first, so the whole set sums to 100 by construction and the rounding error lands on the
 * slices it belongs to rather than on all of them.
 *
 * Null when the set has no positive total: a period whose spending nets to zero or below has no
 * shares to rescale, and a screen says that rather than printing 0% for every slice.
 *
 * A negative amount (a reversal inside the period) keeps its sign and takes part in the total, so a
 * set containing one still adds up to 100; the rule does not quietly drop it.
 */
fun sharePercentsOf(amounts: List<Money>): List<Int>? {
    if (amounts.isEmpty()) return null
    val total = amounts.fold(java.math.BigInteger.ZERO) { acc, money -> acc + java.math.BigInteger.valueOf(money.minor) }
    if (total.signum() <= 0) return null
    val hundred = java.math.BigInteger.valueOf(100)
    data class Part(val index: Int, val floor: Long, val remainder: java.math.BigInteger)
    val parts = amounts.mapIndexed { index, money ->
        val scaled = java.math.BigInteger.valueOf(money.minor).multiply(hundred)
        val (quotient, remainder) = scaled.divideAndRemainder(total)
        Part(index, quotient.toLong(), remainder)
    }
    val assigned = parts.sumOf { it.floor }
    // The floors can never exceed 100 (each is at most its own share of a positive total), so the
    // remainder is between 0 and the number of parts.
    val shortfall = (100L - assigned).toInt()
    val byRemainder = parts.sortedWith(
        compareByDescending<Part> { it.remainder }.thenBy { it.index },
    )
    val out = IntArray(amounts.size)
    parts.forEach { out[it.index] = it.floor.toInt() }
    for (i in 0 until shortfall) {
        val part = byRemainder[i % byRemainder.size]
        out[part.index] = out[part.index] + 1
    }
    return out.toList()
}

/** The period's categories as a tree of summary nodes, roots first, each level in tree order. */
data class CategorySummary(
    val period: ReportPeriod,
    val nodes: List<CategorySummaryNode>,
    val spending: Money,
    val income: Money,
) {
    fun node(categoryId: String): CategorySummaryNode? = nodes.firstOrNull { it.categoryId == categoryId }
    fun childrenOf(parentId: String?): List<CategorySummaryNode> =
        nodes.filter { it.parentId == parentId }.sortedWith(compareBy({ it.amount.minor * -1 }, { it.categoryId }))
}

private fun zeroEgp(): Money = Money.zero(Currency.EGP)

/**
 * The period's spending by category, as a tree a summary screen can draw: a donut for the period,
 * cards for its categories, and each card opening in place to its subs.
 *
 * Every posting is counted once per category it is reported under: it adds its amount to the
 * category it posted to and to each of that category's ancestors, and it is counted once in each.
 * A container's figure is therefore its whole subtree and never the sum of its children plus its
 * own postings again. The share is that figure against the period's spending, which is the same
 * number `spendingReport` totals, so the shares of the roots add up to the whole.
 */
fun Ledger.categorySummary(period: ReportPeriod): CategorySummary {
    val amounts = mutableMapOf<String, Money>()
    val own = mutableMapOf<String, Money>()
    // A split event counts once per category, not once per leg: a card that says "2 transactions"
    // must open to two rows, and a split across two subs of one parent is one transaction there.
    val counted = mutableMapOf<String, MutableSet<String>>()

    for (event in events) {
        if (event.effectiveDate !in period) continue
        for (leg in event.legs) {
            val posted = leg.categoryId?.let { categories[it] } ?: continue
            if (posted.kind != CategoryKind.EXPENSE || !posted.countsAsSpending) continue
            own[posted.id] = (own[posted.id] ?: zeroEgp()) + leg.amount
            // Up the chain, once per category, with a bound so a parent cycle cannot loop.
            val seen = mutableSetOf<String>()
            var current: Category? = posted
            while (current != null && seen.add(current.id)) {
                amounts[current.id] = (amounts[current.id] ?: zeroEgp()) + leg.amount
                counted.getOrPut(current.id) { mutableSetOf() }.add(event.id)
                current = current.parentId?.let { categories[it] }
            }
        }
    }

    val report = spendingReport(period)
    val total = report.spending
    // A category that does not count as spending itself can still be the parent of one that does
    // (AddCategory allows it). Dropping it would leave its child's spending with no card to open
    // from and no arc to draw, so the ancestors of a spending category stay in the tree as
    // containers, carrying their subtree's figure and no own postings.
    val needed = mutableSetOf<String>()
    for (category in categories.values) {
        if (category.kind != CategoryKind.EXPENSE || !category.countsAsSpending) continue
        var current: Category? = category
        val seen = mutableSetOf<String>()
        while (current != null && seen.add(current.id)) {
            needed += current.id
            current = current.parentId?.let { categories[it] }
        }
    }
    val nodes = categories.values
        .filter { it.id in needed }
        .map { category ->
            val amount = amounts[category.id] ?: zeroEgp()
            CategorySummaryNode(
                categoryId = category.id,
                parentId = category.parentId,
                kind = category.kind,
                amount = amount,
                ownAmount = own[category.id] ?: zeroEgp(),
                postingCount = counted[category.id]?.size ?: 0,
                share = if (total.isZero()) 0.0 else amount.minor.toDouble() / total.minor.toDouble(),
                // Filled in below, level by level, so each level is rescaled as a set.
                sharePercent = null,
            )
        }
        .sortedWith(compareByDescending<CategorySummaryNode> { it.amount.minor }.thenBy { it.categoryId })
        .let(::rescaleShares)

    return CategorySummary(period = period, nodes = nodes, spending = total, income = report.income)
}

/**
 * Each level of the tree rescaled so the nodes at that level add up to exactly 100.
 *
 * The roots are the set a person compares: they are the pie's slices and the cards at the top. A
 * container's children are rescaled the same way among themselves, so opening a card shows shares of
 * the container that also add up, and a share above 100 or below zero is kept rather than clamped
 * away. A level whose total is not positive has no shares at all, and its nodes carry null.
 */
private fun rescaleShares(nodes: List<CategorySummaryNode>): List<CategorySummaryNode> {
    val byParent = nodes.groupBy { it.parentId }
    val shares = mutableMapOf<String, Int?>()
    for ((_, level) in byParent) {
        val rescaled = sharePercentsOf(level.map { it.amount })
        level.forEachIndexed { index, node -> shares[node.categoryId] = rescaled?.get(index) }
    }
    return nodes.map { node -> node.copy(sharePercent = shares[node.categoryId]) }
}

/**
 * The postings behind each category's figure, for a card that opens to the transactions it counts.
 *
 * Each event is filed under the category it posted to and under every ancestor of that category,
 * once in each, which is the same walk [categorySummary] counts: a container that opens to its
 * postings shows the whole subtree and not a second, different set of rows from the figure above it.
 */
fun Ledger.summaryPostings(period: ReportPeriod): Map<String, List<CategoryPosting>> {
    val byCategory = mutableMapOf<String, MutableList<CategoryPosting>>()
    for (event in events) {
        if (event.effectiveDate !in period) continue
        // One row per event and category, carrying the part of the event that belongs to that
        // category's subtree: a split across two subs is one row under their parent for the whole
        // amount, and one row under each sub for its own part.
        val rowIndex = mutableMapOf<String, Int>()
        for (leg in event.legs) {
            val posted = leg.categoryId?.let { categories[it] } ?: continue
            if (posted.kind != CategoryKind.EXPENSE || !posted.countsAsSpending) continue
            val seen = mutableSetOf<String>()
            var current: Category? = posted
            while (current != null && seen.add(current.id)) {
                val rows = byCategory.getOrPut(current.id) { mutableListOf() }
                val at = rowIndex[current.id]
                val isDirect = current.id == posted.id
                if (at == null) {
                    rowIndex[current.id] = rows.size
                    rows += CategoryPosting(
                        event = event,
                        amount = leg.amount,
                        ownAmount = if (isDirect) leg.amount else zeroEgp(),
                        direct = isDirect,
                    )
                } else {
                    val existing = rows[at]
                    rows[at] = CategoryPosting(
                        event = event,
                        amount = existing.amount + leg.amount,
                        // A split that posts 20 to the parent and 30 to its child is one row of 20
                        // under the parent, not of 50: the subtree amount is what the card counts,
                        // the own amount is what the row shows.
                        ownAmount = if (isDirect) existing.ownAmount + leg.amount else existing.ownAmount,
                        direct = existing.direct || isDirect,
                    )
                }
                current = current.parentId?.let { categories[it] }
            }
        }
    }
    return byCategory
}

/**
 * One posting as a card opens to it: the event, the part of it that belongs to that card, and
 * whether the event posted to that category directly. A card shows the direct rows and its children
 * as cards, so a category that has both is not left hiding one behind the other.
 */
data class CategoryPosting(
    val event: LedgerEvent,
    /** The part of the event inside this category's subtree. */
    val amount: Money,
    /** The part of the event posted to this category itself, which is the row it draws. */
    val ownAmount: Money,
    val direct: Boolean = false,
)
