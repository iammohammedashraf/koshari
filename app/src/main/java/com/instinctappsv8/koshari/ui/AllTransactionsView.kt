package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.TransactionSearch

import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.fee
import com.instinctappsv8.koshari.ledger.feeAccountLeg
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate

/**
 * F-029, the read side of it: every event in the ledger, across all accounts, narrowed by the
 * filters the user set.
 *
 * The ledger decides what an event is and what it posts. This decides only what a person reads: one
 * line per event, the accounts it touched by name, the categories it carried, and the figure that
 * belongs to the action rather than to one of its legs.
 *
 * Nothing here is Compose, so the rules are tested without a screen.
 */

/**
 * Which kinds of event the list is narrowed to.
 *
 * The five choices are the account screen's own, so a person who has used one screen recognises the
 * other. Opening balances and reversals have no chip of their own: they are shown under All, and the
 * row says what it is, because a bucket for them would be a fourth way to look at a trail that the
 * account screen already does not offer.
 */
enum class TransactionTypeFilter {
    ALL,
    SPENDING,
    INCOME,
    TRANSFERS,
    ADJUSTMENTS,
}

/**
 * What the list is narrowed to.
 *
 * An empty set on a dimension means that dimension is not narrowing anything, so the default filter
 * shows the whole trail. A date bound of null is unbounded on that side, and both bounds are
 * inclusive: a person who picks the 1st to the 31st expects the 1st and the 31st.
 */
data class TransactionFilter(
    val type: TransactionTypeFilter = TransactionTypeFilter.ALL,
    val accountIds: Set<String> = emptySet(),
    val categoryIds: Set<String> = emptySet(),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val query: String = "",
) {
    /** True when this filter narrows anything at all. */
    val isActive: Boolean
        get() = type != TransactionTypeFilter.ALL ||
            accountIds.isNotEmpty() ||
            categoryIds.isNotEmpty() ||
            from != null ||
            to != null ||
            query.isNotBlank()
}

/**
 * One thing a filter can be narrowed to, already named.
 *
 * The list is drawn from this rather than from the ledger, so the screen never holds a second copy
 * of the accounts and categories and cannot draw an option the ledger does not have.
 */
data class FilterOption(val id: String, val name: String, val parentId: String? = null)

/** What an event's category side says, already named. */
sealed interface CategorySummary {
    /** An expense, an income or an adjustment against one category. */
    data class One(val name: String) : CategorySummary

    /** One event spread over several categories; the row says how many. */
    data class Many(val count: Int) : CategorySummary

    /** A transfer's account legs carry no category, and neither does an opening balance. */
    data object None : CategorySummary
}

/**
 * One line on the list.
 *
 * [accounts] is every account the event touched, by name, in the order its legs post them. A
 * transfer names both ends on one row, because it is one action; the alternative, one row per leg,
 * would let a reader who adds the column up count the same money twice.
 *
 * [reversed] and [isReversal] are carried rather than folded into the figure, so a person can see
 * that a row no longer moves a balance and that the row above it is what undid it.
 */
data class TransactionRow(
    val eventId: String,
    val date: LocalDate,
    val kind: EventKind,
    val amount: Money,
    /** The accounts the event touched, by id, so the screen can open one of them. */
    val accountIds: List<String>,
    /** The accounts the event touched, by name, in the order its legs post them. */
    val accounts: List<String>,
    val category: CategorySummary,
    val note: String?,
    val reversed: Boolean,
    val isReversal: Boolean,
    /**
     * The fee this transaction carries, when it carries one (the Owner's ruling of 18 December 2026:
     * a transfer and its fee are one transaction). It is drawn as its own line inside the row and is
     * not part of [amount], so the transfer's figure stays the transfer's and the fee is still
     * countable in its own category.
     */
    val fee: TransferFee? = null,
)

/** A fee inside the transaction that carries it: the amount and the category it is counted under. */
data class TransferFee(val amount: Money, val categoryName: String)

/**
 * The list, and enough of the counts around it to say what is being shown.
 *
 * [matchingCount] is how many events the filter lets through and [totalCount] how many the ledger
 * holds, so the screen can say "12 of 40" and a narrowed list cannot be mistaken for a quiet month.
 * [truncated] says the drawn rows are a prefix of the matching ones.
 */
data class AllTransactionsView(
    val rows: List<TransactionRow>,
    val matchingCount: Int,
    val totalCount: Int,
    val truncated: Boolean,
    /** The accounts the filter can be narrowed to, by name. */
    val accounts: List<FilterOption>,
    /** The categories the filter can be narrowed to, by name, with the parent they hang under. */
    val categories: List<FilterOption>,
) {
    /** True when the ledger holds nothing at all, which is not the same as a filter matching nothing. */
    val isEmptyLedger: Boolean get() = totalCount == 0

    /** True when the ledger holds events but none of them survives the filter. */
    val isNarrowedToNothing: Boolean get() = rows.isEmpty() && totalCount > 0
}

object AllTransactionsViewBuilder {

    /**
     * How many rows the list draws at most.
     *
     * The whole ledger is already in memory, so this is not a read limit: it is a drawing limit, so
     * a long trail cannot turn one screen into thousands of rows in a single measure pass. The
     * screen says when it has stopped at the cap, and the filters are how a person reaches the rest.
     */
    const val DEFAULT_LIMIT = 500

    fun build(
        ledger: Ledger,
        filter: TransactionFilter = TransactionFilter(),
        limit: Int = DEFAULT_LIMIT,
    ): AllTransactionsView {
        require(limit > 0) { "a row limit has to be a positive number of rows" }
        val wanted = categoryIdsWithDescendants(ledger.categories, filter.categoryIds)
        // Newest first on the effective date, which is the day the money moved as the user recorded
        // it; then newest first on when it was written, so an edit and its reversal keep their order.
        val ordered = ledger.events.sortedWith(
            compareByDescending<LedgerEvent> { it.effectiveDate }.thenByDescending { it.createdAt },
        )
        val matching = ordered.filter { matches(ledger, it, filter, wanted) }
        return AllTransactionsView(
            rows = matching.take(limit).map { row(ledger, it, ledger.persistedReversedEventIds) },
            matchingCount = matching.size,
            totalCount = ordered.size,
            truncated = matching.size > limit,
            accounts = ledger.accounts.values
                .map { FilterOption(it.id, it.name) }
                .sortedBy { it.name.lowercase() },
            categories = categoryOptions(ledger.categories.values),
        )
    }

    /**
     * The categories to offer, each parent followed by its own children.
     *
     * Sorted by name alone, a child can sit above its parent and read as another parent's child:
     * "Bills" then "Eating out" then "Food" puts a child of Food under Bills. The order here is the
     * tree's, so the indentation the panel draws means what it says. A category whose parent is not
     * in the ledger is drawn as a parent, because there is nothing to hang it from.
     */
    private fun categoryOptions(categories: Collection<Category>): List<FilterOption> {
        val known = categories.mapTo(mutableSetOf()) { it.id }
        val byParent = categories.groupBy { it.parentId }
        val out = mutableListOf<FilterOption>()
        val drawn = mutableSetOf<String>()
        // An explicit stack rather than a recursive walk: the ledger bounds a category's depth at
        // nothing, and a tree deep enough to exhaust the call stack would fail the whole list, not
        // just the panel, because the options are built before any row is returned.
        fun add(category: Category, drawnAs: String?) {
            val pending = ArrayDeque<Pair<Category, String?>>()
            pending.addLast(category to drawnAs)
            while (pending.isNotEmpty()) {
                val (current, parent) = pending.removeLast()
                // A parent chain that leads back to where it started is walked once and not again.
                if (!drawn.add(current.id)) continue
                out += FilterOption(current.id, current.name, parent)
                byParent[current.id].orEmpty()
                    .sortedByDescending { it.name.lowercase() }
                    .forEach { pending.addLast(it to it.parentId) }
            }
        }
        byParent[null].orEmpty()
            .sortedBy { it.name.lowercase() }
            .forEach { add(it, null) }
        // A category whose parent is not in the ledger hangs from nothing, so it is drawn as a
        // parent. The group keyed by its missing parent id is not empty: it holds the category
        // itself. The test is therefore against the ids the ledger has, not against an empty group.
        categories.filter { it.parentId != null && it.parentId !in known }
            .sortedBy { it.name.lowercase() }
            .forEach { add(it, null) }
        // What neither pass reached hangs from a parent that exists but leads in a circle, so no
        // root reaches it: it is drawn as a parent too, once, rather than vanishing from the panel.
        categories.filter { it.id !in drawn }
            .sortedBy { it.name.lowercase() }
            .forEach { add(it, null) }
        return out
    }

    /**
     * Whether an event belongs to what the filter asks for.
     *
     * An account matches when any of the event's account legs is on it, and a category matches when
     * any of its category legs is in the wanted set. That is what makes a split expense show up
     * under either of its categories rather than only under all of them together.
     */
    private fun matches(
        ledger: Ledger,
        event: LedgerEvent,
        filter: TransactionFilter,
        wantedCategories: Set<String>,
    ): Boolean {
        if (!matchesType(event.kind, filter.type)) return false
        val from = filter.from
        if (from != null && event.effectiveDate.isBefore(from)) return false
        val to = filter.to
        if (to != null && event.effectiveDate.isAfter(to)) return false
        if (filter.accountIds.isNotEmpty()) {
            val touches = event.legs.any { leg -> leg.accountId?.let { it in filter.accountIds } == true }
            if (!touches) return false
        }
        if (filter.categoryIds.isNotEmpty()) {
            val carries = event.legs.any { leg -> leg.categoryId?.let { it in wantedCategories } == true }
            if (!carries) return false
        }
        if (filter.query.isNotBlank() && !TransactionSearch.matches(filter.query, haystacks(ledger, event))) {
            return false
        }
        return true
    }

    /**
     * The text one event offers to a search.
     *
     * The names the row already draws, and the note: the category or categories, the account or
     * accounts, and what the person wrote. A split offers each of its categories rather than the
     * count the row shows, because someone searching "eating out" is looking for the category and
     * not for the number of them.
     */
    private fun haystacks(ledger: Ledger, event: LedgerEvent): List<String> = buildList {
        event.legs.mapNotNull { it.categoryId }.distinct().forEach { add(ledger.categories[it]?.name ?: it) }
        event.legs.mapNotNull { it.accountId }.distinct().forEach { add(ledger.accounts[it]?.name ?: it) }
        event.note?.let { add(it) }
    }

    private fun matchesType(kind: EventKind, filter: TransactionTypeFilter): Boolean = when (filter) {
        TransactionTypeFilter.ALL -> true
        TransactionTypeFilter.SPENDING -> kind == EventKind.EXPENSE || kind == EventKind.TRANSFER_FEE
        TransactionTypeFilter.INCOME -> kind == EventKind.INCOME
        TransactionTypeFilter.TRANSFERS -> kind == EventKind.TRANSFER
        TransactionTypeFilter.ADJUSTMENTS -> kind == EventKind.ADJUSTMENT
    }

    /**
     * The categories asked for, with everything filed underneath them.
     *
     * Picking "Food" means the sub-categories under it too: a person who narrows to a parent and
     * still has to add each child is being made to repeat themselves. The walk is over the tree the
     * ledger already holds, so a category with no children simply adds nothing.
     */
    private fun categoryIdsWithDescendants(
        categories: Map<String, Category>,
        selected: Set<String>,
    ): Set<String> {
        if (selected.isEmpty()) return emptySet()
        val children: Map<String?, List<Category>> = categories.values.groupBy { it.parentId }
        val out = linkedSetOf<String>()
        val pending = ArrayDeque<String>()
        selected.forEach { id ->
            if (out.add(id)) pending.addLast(id)
        }
        while (pending.isNotEmpty()) {
            val parent = pending.removeFirst()
            children[parent].orEmpty().forEach { child ->
                if (out.add(child.id)) pending.addLast(child.id)
            }
        }
        return out
    }

    private fun row(ledger: Ledger, event: LedgerEvent, reversed: Set<String>): TransactionRow =
        TransactionRow(
            eventId = event.id,
            date = event.effectiveDate,
            kind = event.kind,
            amount = amountOf(event),
            accountIds = event.legs.mapNotNull { it.accountId }.distinct(),
            // Two accounts can carry the same name, so the identity is the id: deduplicate on the id
            // and only then resolve the label, or a transfer between two accounts called "Visa"
            // would name one of them.
            accounts = event.legs.mapNotNull { it.accountId }.distinct()
                .map { ledger.accounts[it]?.name ?: it },
            category = categorySummary(ledger, event),
            note = event.note,
            fee = event.fee?.let { carried ->
                TransferFee(
                    amount = carried.amount,
                    categoryName = ledger.categories[carried.categoryId]?.name ?: carried.categoryId,
                )
            },
            reversed = event.id in reversed,
            isReversal = event.kind == EventKind.REVERSAL || event.reversesEventId != null,
        )

    /**
     * The figure one event is worth on the list.
     *
     * One row per event, so the figure has to be the event's, not one leg's: a transfer posts the
     * same money on two accounts, and a split payment posts one expense across several. The rule is
     * the account side that gave the money up when there is one, and the account side that received
     * it otherwise, added up. That is what the account screen shows for the account the money left,
     * and it never counts the same money twice.
     */
    private fun amountOf(event: LedgerEvent): Money {
        // The fee is a leg of this event and it moves the fee account too, so it is taken out of the
        // figure here and drawn as its own line: a row that showed transfer plus fee would hide the
        // fee from the category it belongs to and overstate the transfer.
        val feeLeg = event.feeAccountLeg
        val accountLegs = event.legs.filter { it.accountId != null && it !== feeLeg }
        val currency = (accountLegs.firstOrNull() ?: event.legs.first()).amount.currency
        val debits = accountLegs.filter { it.amount.minor < 0 }
        val credits = accountLegs.filter { it.amount.minor > 0 }
        val side = if (debits.isNotEmpty()) debits else credits
        // A total that cannot be represented is not a figure worth drawing. Adding it up throws, and
        // the screen turns a failed read into its own state rather than showing a number that is not
        // the event's: one leg standing in for a total would be a wrong figure, not a smaller one.
        return side.fold(Money.zero(currency)) { total, leg -> total + leg.amount }
    }

    private fun categorySummary(ledger: Ledger, event: LedgerEvent): CategorySummary {
        // Counted on ids for the same reason the accounts are: two categories may share a name, and
        // a split across both is two categories, not one.
        // A transfer's fee is counted under its own category, but that category is the fee's, not the
        // row's: the row moved against the other account, and the fee draws on its own line.
        val ids = event.legs.mapNotNull { it.categoryId }.distinct()
            .let { all -> if (event.kind == EventKind.TRANSFER) all - listOfNotNull(event.fee?.categoryId) else all }
        val names = ids.map { ledger.categories[it]?.name ?: it }
        return when (ids.size) {
            0 -> CategorySummary.None
            1 -> CategorySummary.One(names.single())
            else -> CategorySummary.Many(ids.size)
        }
    }
}
