package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Random 128-bit text id, as the data model requires (docs/03-architecture.md 3.3). */
fun newId(): String = UUID.randomUUID().toString()

enum class AccountKind { CASH, BANK, WALLET, SAVINGS, CARD, PAYLATER, DEPOSIT }

/**
 * F-002 (D-046): a debit card is a view and a payment instrument of the bank account it is linked
 * to. One underlying account, one balance, one ledger: the card holds no balance, no limit and no
 * events of its own, and it is not an Account row, so every total already counts that account once.
 *
 * What it carries is what a person reads off the card itself: the label they know it by and, when
 * they typed them, its last four digits. An absent label is the app's own default rather than a
 * missing value, so the card keeps a name that follows the language the app is in until the user
 * names it themselves.
 */
data class DebitCard(
    val label: String? = null,
    val last4: String? = null,
) {
    init {
        require(label == null || label.isNotBlank()) { "a debit card label is either absent or named, not blank" }
        require(last4 == null || (last4.length == LAST4_DIGITS && last4.all { it in '0'..'9' })) {
            "a debit card's last four digits are exactly four digits, got \"$last4\""
        }
    }

    companion object {
        const val LAST4_DIGITS = 4
    }
}

data class Account(
    val id: String,
    val name: String,
    val kind: AccountKind,
    /**
     * D-077: a limit belongs to a liability kind, and that rule is enforced where an account is
     * recorded, in `AddAccount`, not here. This constructor is also the hydration path for rows
     * already on a device (`AccountEntity.toModel`), and a stored row has to load as it was
     * written: a guard here would fail the whole ledger load for any account saved before the
     * rule existed. `ConvertersTest` holds that case.
     */
    val creditLimit: Money? = null,
    /**
     * F-001: archiving replaces deletion. An archived account keeps its history and
     * balance (and stays in net worth, P-11) but accepts no NEW postings; reversing
     * an old event on it is still allowed.
     */
    val archived: Boolean = false,
    /** P-13: card cycle. Day of month the statement closes; card/pay-later only, 1..31. */
    val statementDay: Int? = null,
    /** P-13: day of month the payment is due; card/pay-later only, 1..31. */
    val dueDay: Int? = null,
    /**
     * F-005: the number a mobile wallet is registered to, kept as the user typed it. It is a label,
     * not a posting: no balance, total or report reads it, and a blank one is simply absent.
     */
    val phoneNumber: String? = null,
    /**
     * F-002 (D-046): the debit card linked to this account, or null when there is none. A card is a
     * view of the account, never a second Account: it adds no balance and posts nothing, so no total
     * counts anything twice. Unlinking clears this field and touches nothing else.
     */
    val debitCard: DebitCard? = null,
    /**
     * F-006 (D-047): when true this account's balance is out of every total, and nothing else about
     * it changes. The flag is a balance-inclusion rule, not a way to make spending disappear: every
     * event stays where it is, an expense paid from this account still counts in its category and in
     * the reports, and no posted event, posting rule or rebuildable balance is touched.
     */
    val excluded: Boolean = false,
) {
    init {
        require(statementDay == null || statementDay in 1..31) { "statement day must be 1..31, got $statementDay" }
        require(dueDay == null || dueDay in 1..31) { "due day must be 1..31, got $dueDay" }
        require((statementDay == null) == (dueDay == null)) {
            "statement day and due day are set together or not at all"
        }
        require((statementDay == null && dueDay == null) || isLiability) {
            "statement and due day apply to card and pay-later accounts only"
        }
        // F-002 (D-046): the card is a view of one bank account. Any other kind carrying one would
        // be a second representation of the same money, which the ruling forbids.
        require(debitCard == null || kind == AccountKind.BANK) {
            "a debit card links to a bank account only, not to a $kind account"
        }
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
    /** F-040: `#RRGGBB` from the shipped palette, or null for the kind's default tint. */
    val colour: String? = null,
    /** F-040: a name from the shipped icon set, or null for the kind's default icon. */
    val icon: String? = null,
    /** F-040: order within one level of the tree; siblings break ties by name. */
    val sortOrder: Int = 0,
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

/**
 * P-18 trash entry: the record of a delete. Delete posts reversal events and
 * moves the record to trash; the original events stay in the append-only
 * trail (reversed), so the entry only references them. Restore re-posts every
 * member event in one atomic posting and removes the entry; purge removes
 * only the entry (F-026).
 *
 * @param events the trashed events in their original trail order. Every one
 *   must currently be reversed; a trashed event that is still active violates
 *   P-18 and fails the load closed.
 */
data class TrashEntry(
    val id: String,
    val deletedAt: Instant,
    val reason: String? = null,
    val events: List<LedgerEvent>,
) {
    init {
        require(events.isNotEmpty()) { "a trash entry needs at least one event" }
        require(events.map { it.id }.distinct().size == events.size) {
            "duplicate event id within trash entry $id"
        }
    }
}
