package com.instinctappsv8.koshari.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * Room tables for the ledger core (docs/03-architecture.md 3.3). Money is
 * INTEGER minor units plus a currency code; ids are random 128-bit text;
 * dates are local ISO strings, timestamps UTC millis. The gam3ya and
 * remaining tables land with their own modules' PRs.
 */
@Entity(tableName = "account")
@Serializable
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    val currency: String,
    @ColumnInfo(name = "credit_limit_minor") val creditLimitMinor: Long? = null,
    @ColumnInfo(name = "opening_event_id") val openingEventId: String? = null,
    val archived: Boolean = false,
    @ColumnInfo(name = "statement_day") val statementDay: Int? = null,
    @ColumnInfo(name = "due_day") val dueDay: Int? = null,
    /** F-005: a mobile wallet's phone number, as typed; null when the account has none. */
    @ColumnInfo(name = "phone_number") val phoneNumber: String? = null,
    /**
     * F-002 (D-046): the debit card linked to this bank account. Null in both columns is an account
     * with no card, which is every account that had none before the columns existed. A card the user
     * never named stores an empty label, so a card with the app's default label and no last four is
     * still a card and not an account with none.
     */
    @ColumnInfo(name = "debit_card_label") val debitCardLabel: String? = null,
    @ColumnInfo(name = "debit_card_last4") val debitCardLast4: String? = null,
    /**
     * F-006 (D-047): out of every total. The default is stated in the column as well as here, so a
     * row that existed before the column means "counted", which is what it meant then.
     */
    @ColumnInfo(name = "excluded", defaultValue = "0") val excluded: Boolean = false,
)

@Entity(
    tableName = "category",
    indices = [Index(value = ["system_key"], unique = true)],
)
@Serializable
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    @ColumnInfo(name = "parent_id") val parentId: String? = null,
    @ColumnInfo(name = "counts_as_spending") val countsAsSpending: Boolean,
    /**
     * The stable machine identity of a system-owned category, or null for an ordinary one.
     *
     * D-028: exactly one row per database may carry [OPENING_BALANCE_SYSTEM_KEY], and the unique
     * index above is what enforces it, so two overlapping first submissions cannot both create one.
     * SQLite allows many nulls in a unique index, so ordinary categories are unaffected. The
     * localized display name is never the identity: an Arabic ledger and an English one hold
     * different names for the same system category.
     */
    @ColumnInfo(name = "system_key") val systemKey: String? = null,
    /**
     * F-040: the category's own colour, as a `#RRGGBB` string from the shipped palette, or null
     * when the user has not picked one. Null is not "no colour": the screen falls back to the
     * kind's default tint, so an untouched ledger looks the same as it did before this column.
     */
    @ColumnInfo(name = "colour") val colour: String? = null,
    /**
     * F-040: the category's icon, named from the shipped icon set, or null for the kind's
     * default. The name, not a codepoint: the set is ours and the row must survive a redraw.
     */
    @ColumnInfo(name = "icon") val icon: String? = null,
    /**
     * F-040: the user's order within one level of the tree. Siblings are ordered by
     * (sort_order, name) so two rows seeded at the same value still read deterministically;
     * a reorder rewrites the whole sibling group, never a single row.
     */
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
) {
    companion object {
        /** The system key of the canonical opening-balance category (D-028). */
        const val OPENING_BALANCE_SYSTEM_KEY = "opening_balance"
    }
}

@Entity(
    tableName = "ledger_event",
    indices = [Index("group_id"), Index("reverses_event_id")],
)
@Serializable
data class LedgerEventEntity(
    @PrimaryKey val id: String,
    /** Local ISO date (yyyy-MM-dd), per the data model. */
    @ColumnInfo(name = "effective_date") val effectiveDate: String,
    /** UTC epoch milliseconds. */
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val kind: String,
    @ColumnInfo(name = "group_id") val groupId: String,
    @ColumnInfo(name = "reverses_event_id") val reversesEventId: String? = null,
    val note: String? = null,
    val source: String,
    /** Position in the append-only trail; restores replay in this order. */
    @ColumnInfo(name = "seq") val seq: Int,
    /** Ledger reversal/protection flags live on the event row itself. */
    val reversed: Boolean = false,
    @ColumnInfo(name = "non_reversible") val nonReversible: Boolean = false,
)

@Entity(
    tableName = "ledger_leg",
    foreignKeys = [
        ForeignKey(
            entity = LedgerEventEntity::class,
            parentColumns = ["id"],
            childColumns = ["event_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        // Issue 119, item 38: a leg names an account or a category, and until now nothing at the
        // database level stopped a row naming one that is not there. The ledger refuses such a leg
        // when it posts, so this only closes the door on a row written by anything else: a restored
        // or hand-edited database. Accounts are archived rather than deleted, so the cascade never
        // fires for a real ledger.
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["account_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("event_id"), Index("account_id"), Index("category_id")],
)
@Serializable
data class LedgerLegEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "event_id") val eventId: String,
    /** Exactly one of account_id / category_id is set (the core model requires it). */
    @ColumnInfo(name = "account_id") val accountId: String? = null,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val currency: String,
)

/** Monotonic per-entity snapshot versions (core-ledger nextSnapshotVersion). */
@Entity(tableName = "entity_version")
@Serializable
data class EntityVersionEntity(
    @PrimaryKey @ColumnInfo(name = "entity_id") val entityId: String,
    val version: Int,
)

/**
 * P-06 loans: the schedule is generated once and kept, never recomputed.
 * Rows are upserted in place on each save (a loan's row count is fixed at
 * disbursement). The snapshot version lives in entity_version, not here.
 */
@Entity(tableName = "loan")
@Serializable
data class LoanEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "loan_account_id") val loanAccountId: String,
    @ColumnInfo(name = "interest_category_id") val interestCategoryId: String,
    @ColumnInfo(name = "principal_minor") val principalMinor: Long,
    @ColumnInfo(name = "interest_total_minor") val interestTotalMinor: Long,
    val currency: String,
    val closed: Boolean = false,
)

@Entity(
    tableName = "loan_schedule_row",
    foreignKeys = [
        ForeignKey(
            entity = LoanEntity::class,
            parentColumns = ["id"],
            childColumns = ["loan_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("loan_id")],
)
@Serializable
data class LoanRowEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "loan_id") val loanId: String,
    /** Schedule order: rows restore in this order, not by date sort. */
    val position: Int,
    @ColumnInfo(name = "due_date") val dueDate: String,
    @ColumnInfo(name = "principal_due_minor") val principalDueMinor: Long,
    @ColumnInfo(name = "interest_due_minor") val interestDueMinor: Long,
    @ColumnInfo(name = "fees_due_minor") val feesDueMinor: Long,
    @ColumnInfo(name = "interest_recognised") val interestRecognised: Boolean,
    @ColumnInfo(name = "paid_principal_minor") val paidPrincipalMinor: Long,
    @ColumnInfo(name = "paid_interest_minor") val paidInterestMinor: Long,
    @ColumnInfo(name = "paid_fees_minor") val paidFeesMinor: Long,
)

/** P-05 instalment plans: price expensed at purchase, fee recognised per row. */
@Entity(tableName = "instalment_plan")
@Serializable
data class InstalmentPlanEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "paylater_account_id") val paylaterAccountId: String,
    @ColumnInfo(name = "finance_charge_category_id") val financeChargeCategoryId: String,
    @ColumnInfo(name = "price_minor") val priceMinor: Long,
    @ColumnInfo(name = "fee_minor") val feeMinor: Long,
    val currency: String,
)

@Entity(
    tableName = "instalment_row",
    foreignKeys = [
        ForeignKey(
            entity = InstalmentPlanEntity::class,
            parentColumns = ["id"],
            childColumns = ["plan_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("plan_id")],
)
@Serializable
data class InstalmentRowEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "plan_id") val planId: String,
    val position: Int,
    @ColumnInfo(name = "due_date") val dueDate: String,
    @ColumnInfo(name = "principal_due_minor") val principalDueMinor: Long,
    @ColumnInfo(name = "fee_due_minor") val feeDueMinor: Long,
    @ColumnInfo(name = "fee_recognised") val feeRecognised: Boolean,
    @ColumnInfo(name = "paid_fee_minor") val paidFeeMinor: Long,
    @ColumnInfo(name = "paid_principal_minor") val paidPrincipalMinor: Long,
)

/**
 * Expected income rows (P-16/P-17). The snapshot version lives in
 * entity_version, not here, same convention as loans and plans. A row's
 * received_event_id names the confirmation event once confirmed; the owner
 * binding for that event is in protected_event_owner.
 */
@Entity(tableName = "expected_income")
@Serializable
data class ExpectedIncomeEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "expected_date") val expectedDate: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val currency: String,
    val label: String,
    val irregular: Boolean,
    @ColumnInfo(name = "confidence_percent") val confidencePercent: Int,
    @ColumnInfo(name = "received_event_id") val receivedEventId: String?,
)

/**
 * Which entity owns a protected ledger event (the ledger's
 * protectedEventOwners map). RESTRICT: an owned event can never be deleted
 * out from under its owner binding.
 */
@Entity(
    tableName = "protected_event_owner",
    foreignKeys = [
        ForeignKey(
            entity = LedgerEventEntity::class,
            parentColumns = ["id"],
            childColumns = ["event_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index("entity_id")],
)
@Serializable
data class ProtectedEventOwnerEntity(
    @PrimaryKey @ColumnInfo(name = "event_id") val eventId: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
)

/**
 * F-060 people: the pack's `person | id, name, folder` (docs/03-architecture.md 3.3). A person is
 * a name and an optional folder label and holds no money; the debts that point at them do.
 *
 * The folder is a plain label rather than a second table, because that is what the pack describes.
 * It is nullable: a person the user has not filed belongs to no folder, which is a real state.
 */
@Entity(tableName = "person")
@Serializable
data class PersonEntity(
    @PrimaryKey val id: String,
    val name: String,
    val folder: String? = null,
)

/**
 * P-08 debts (data-layer Step 2.2a). One row per lent/borrowed debt. The tracking
 * account is NOT a foreign key on purpose: the ledger binding is verified on load
 * (LedgerIntegrity) and a missing account fails the load closed. bound_at_seq is the
 * trail position at which the ledger bound the debt, restored so the child-event
 * "posted after the debt" rule still holds after a restart.
 */
@Entity(tableName = "debt")
@Serializable
data class DebtEntity(
    @PrimaryKey val id: String,
    val direction: String,
    val counterparty: String,
    @ColumnInfo(name = "tracking_account_id") val trackingAccountId: String,
    @ColumnInfo(name = "principal_minor") val principalMinor: Long,
    val currency: String,
    val date: String,
    @ColumnInfo(name = "bound_at_seq") val boundAtSeq: Int,
    /**
     * F-060/F-061: the person this debt is with, and the day it is due. Both nullable: every debt
     * written before schema 10 has neither, and a due date is optional even now (the user may not
     * know when they will be paid back).
     *
     * person_id is NOT a foreign key, for the same reason the tracking account is not: the load
     * verifies the reference and fails closed, so a debt can never quietly lose its person's name
     * and no migration has to reorder rows around a constraint.
     */
    @ColumnInfo(name = "person_id") val personId: String? = null,
    @ColumnInfo(name = "due_date") val dueDate: String? = null,
)

@Entity(
    tableName = "debt_settlement",
    foreignKeys = [
        ForeignKey(entity = DebtEntity::class, parentColumns = ["id"], childColumns = ["debt_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = LedgerEventEntity::class, parentColumns = ["id"], childColumns = ["event_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("debt_id"), Index("event_id", unique = true)],
)
@Serializable
data class DebtSettlementEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "debt_id") val debtId: String,
    val date: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val kind: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "event_id") val eventId: String,
)

@Entity(
    tableName = "debt_correction",
    foreignKeys = [
        ForeignKey(entity = DebtEntity::class, parentColumns = ["id"], childColumns = ["debt_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = LedgerEventEntity::class, parentColumns = ["id"], childColumns = ["reversal_event_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("debt_id"), Index("reversal_event_id", unique = true), Index("settlement_id", unique = true)],
)
@Serializable
data class DebtCorrectionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "debt_id") val debtId: String,
    @ColumnInfo(name = "settlement_id") val settlementId: String,
    val date: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val reason: String,
    @ColumnInfo(name = "reversal_event_id") val reversalEventId: String,
)

/**
 * P-18 trash: the record of a delete. The original events stay in the
 * append-only ledger_event trail (reversed); the entry only references them,
 * so a trashed event can never be physically deleted while it is linked here
 * (RESTRICT), and purging the entry never touches the trail (CASCADE covers
 * only the links).
 */
@Entity(tableName = "trash_entry")
@Serializable
data class TrashEntryEntity(
    @PrimaryKey val id: String,
    /** UTC epoch milliseconds. */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long,
    val reason: String? = null,
)

@Entity(
    tableName = "trash_entry_event",
    foreignKeys = [
        ForeignKey(entity = TrashEntryEntity::class, parentColumns = ["id"], childColumns = ["trash_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = LedgerEventEntity::class, parentColumns = ["id"], childColumns = ["event_id"], onDelete = ForeignKey.RESTRICT),
    ],
    indices = [Index("trash_id"), Index("event_id", unique = true)],
)
@Serializable
data class TrashEntryEventEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "trash_id") val trashId: String,
    @ColumnInfo(name = "event_id") val eventId: String,
    /** Original trail order inside the entry; restores re-post in this order. */
    val position: Int,
)

/**
 * DR-002 option 3 (Owner ruling): the minimum payment of one card statement exactly as the
 * user typed it from the issuer's statement. The app never computes or derives it; this row is
 * the only source. One row per (account, closing date); entering it again replaces the figure.
 */
@Entity(
    tableName = "statement_minimum",
    primaryKeys = ["account_id", "closing_date"],
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.CASCADE),
    ],
)
@Serializable
data class StatementMinimumEntity(
    @ColumnInfo(name = "account_id") val accountId: String,
    /** ISO local date of the statement's closing day. */
    @ColumnInfo(name = "closing_date") val closingDate: String,
    @ColumnInfo(name = "minimum_minor") val minimumMinor: Long,
    /** UTC epoch milliseconds when the user entered it. */
    @ColumnInfo(name = "entered_at") val enteredAt: Long,
)

/**
 * D-017 (DR-003, Director under Owner delegation): the cycle basis and due date frozen for one
 * issued statement. Once a statement is issued, later changes to the card's statement day or due
 * day must not move it, so the days in force at issue are stored here. The row is never rewritten
 * for a given (account, closing date); issuing the same statement twice is refused.
 */
@Entity(
    tableName = "issued_statement",
    primaryKeys = ["account_id", "closing_date"],
    foreignKeys = [
        ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["account_id"], onDelete = ForeignKey.CASCADE),
    ],
)
@Serializable
data class IssuedStatementEntity(
    @ColumnInfo(name = "account_id") val accountId: String,
    /** ISO local date of the statement's closing day. */
    @ColumnInfo(name = "closing_date") val closingDate: String,
    /** The card's statement day at the moment of issue; fixes the statement period. */
    @ColumnInfo(name = "statement_day") val statementDay: Int,
    /** The card's due day at the moment of issue. */
    @ColumnInfo(name = "due_day") val dueDay: Int,
    /** ISO local date of the due date worked out at issue; never recomputed. */
    @ColumnInfo(name = "due_date") val dueDate: String,
    /** UTC epoch milliseconds when the statement was issued. */
    @ColumnInfo(name = "issued_at") val issuedAt: Long,
    /**
     * DIR-08: what was owed at the closing day, in minor units, frozen at issue. Null only on a
     * row written before this column existed; a statement issued since always carries it.
     */
    @ColumnInfo(name = "owed_at_closing_minor") val owedAtClosingMinor: Long? = null,
)

/**
 * D-049 (F-042) with D-094: one entry in a category's budget history.
 *
 * A budget is a history, not a row that is overwritten. An edit appends an entry from the month it is
 * made in and rewrites none, so a month that has closed keeps the limit it was reported with; a
 * removal appends an [END] entry, so the months behind it still read their own limit.
 *
 * [kind] is `SET` for a limit in force from [effectiveMonth] or `END` for the month a budget stopped
 * applying. A `SET` row carries the limit, its currency and the roll-over flag; an `END` row carries
 * none of them. [sequence] orders entries made in the same month, so the later one is the one in force.
 */
@Entity(
    tableName = "budget_entry",
    foreignKeys = [
        ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["category_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("category_id")],
)
@Serializable
data class BudgetEntryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    /** ISO year-month, `2026-12`. */
    @ColumnInfo(name = "effective_month") val effectiveMonth: String,
    /** `SET` or `END`; see the class comment. */
    val kind: String,
    @ColumnInfo(name = "limit_minor") val limitMinor: Long? = null,
    val currency: String? = null,
    val rollover: Int? = null,
    /** Order within the same month: the higher one was written later and is the one in force. */
    val sequence: Long,
)
