package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.CategoryKind

/**
 * D-037: the default category set Koshari 1.0 ships with.
 *
 * Common only: thirteen expense categories and four income categories, the ones an ordinary
 * household records every month. Saving is a transfer between accounts rather than a category, and
 * giving is not a category of its own, so neither appears here.
 *
 * The set is flat. Nested default subcategories are not seeded: F-041 asked for those and the
 * ruling replaces it with this flat set.
 *
 * Each entry's identity is its constant here, not its name. The stored name is whatever the
 * language of the first run supplies, and the row is an ordinary category afterwards: the user may
 * rename it, and nothing treats it as system-owned. The only system-owned category in the database
 * is the canonical opening-balance one (D-028), which this set does not touch.
 */
enum class DefaultCategory(val kind: CategoryKind) {
    GROCERIES(CategoryKind.EXPENSE),
    RESTAURANTS(CategoryKind.EXPENSE),
    TRANSPORT(CategoryKind.EXPENSE),
    BILLS(CategoryKind.EXPENSE),
    RENT(CategoryKind.EXPENSE),
    PHONE_AND_INTERNET(CategoryKind.EXPENSE),
    HEALTH(CategoryKind.EXPENSE),
    EDUCATION(CategoryKind.EXPENSE),
    CLOTHING(CategoryKind.EXPENSE),
    HOME(CategoryKind.EXPENSE),
    GIFTS_AND_OCCASIONS(CategoryKind.EXPENSE),
    ENTERTAINMENT(CategoryKind.EXPENSE),
    OTHER_EXPENSE(CategoryKind.EXPENSE),

    SALARY(CategoryKind.INCOME),
    SELF_EMPLOYMENT(CategoryKind.INCOME),
    GIFTS_RECEIVED(CategoryKind.INCOME),
    OTHER_INCOME(CategoryKind.INCOME),
    ;

    companion object {
        /** The expense half of the set, in the order it is seeded. */
        val expenses: List<DefaultCategory> = entries.filter { it.kind == CategoryKind.EXPENSE }

        /** The income half of the set, in the order it is seeded. */
        val incomes: List<DefaultCategory> = entries.filter { it.kind == CategoryKind.INCOME }
    }
}
