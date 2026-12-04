package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Random 128-bit text id, as the data model requires (docs/03-architecture.md 3.3). */
fun newId(): String = UUID.randomUUID().toString()

enum class AccountKind { CASH, BANK, WALLET, SAVINGS, CARD, PAYLATER, DEPOSIT }

data class Account(
    val id: String,
    val name: String,
    val kind: AccountKind,
    val creditLimit: Money? = null,
    /**
     * F-001: archiving replaces deletion. An archived account keeps its history and
     * balance (and stays in net worth, P-11) but accepts no NEW postings; reversing
     * an old event on it is still allowed.
     */
    val archived: Boolean = false,
) {
    init {
        // A bad limit must fail at creation, not at statement-display time.
        creditLimit?.let {
            Koshari10.requireEgp(it)
            require(it.minor >= 0) { "card limit cannot be negative, got ${it.format()}" }
        }
    }

    /** Card and pay-later accounts hold liabilities: their balance is <= 0 (P-04). */
    val isLiability: Boolean get() = kind == AccountKind.CARD || kind == AccountKind.PAYLATER
}

enum class CategoryKind { EXPENSE, INCOME, OPENING_BALANCE, ADJUSTMENT }

data class Category(
    val id: String,
    val name: String,
    val kind: CategoryKind,
    val parentId: String? = null,
    /**
     * P-19: a reconciliation difference counts in cash flow but is not spending
     * unless the user picks a real category. P-20: loan interest and fees are
     * expenses and appear in category reports; principal, repayments and
     * transfers never do (they carry no expense category leg at all).
     */
    val countsAsSpending: Boolean = kind == CategoryKind.EXPENSE,
)

enum class EventKind {
    OPENING_BALANCE,
    EXPENSE,
    INCOME,
    TRANSFER,
    TRANSFER_FEE,
    ADJUSTMENT,
    REVERSAL,
}

enum class EventSource { MANUAL, RECURRING, IMPORT, ADJUSTMENT }

/**
 * One posted financial change (P-02). Events are never edited in place; an edit
 * is a [REVERSAL] plus a new event, and the original stays visible.
 *
 * @param groupId ties the legs of one user action across events (a transfer and
 *   its fee, a payment and its splits) so they reverse and restore together (P-03, P-18).
 */
data class LedgerEvent(
    val id: String,
    val effectiveDate: LocalDate,
    val createdAt: Instant,
    val kind: EventKind,
    val groupId: String,
    val reversesEventId: String? = null,
    val note: String? = null,
    val source: EventSource = EventSource.MANUAL,
    val legs: List<LedgerLeg>,
)

/**
 * One signed amount inside an event, against an account or a category.
 * Legs of an event sum to zero for every posting kind (docs/03-architecture.md 3.3).
 */
data class LedgerLeg(
    val id: String,
    val accountId: String? = null,
    val categoryId: String? = null,
    val amount: Money,
) {
    init {
        require((accountId == null) != (categoryId == null)) {
            "a leg posts to exactly one of an account or a category"
        }
    }
}
