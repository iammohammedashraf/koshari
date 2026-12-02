package com.instinctappsv8.koshari.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room tables for the ledger core (docs/03-architecture.md 3.3). Money is
 * INTEGER minor units plus a currency code; ids are random 128-bit text;
 * dates are local ISO strings, timestamps UTC millis. The plan/loan/gam3ya
 * and remaining tables land with their own modules' PRs.
 */
@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    val currency: String,
    @ColumnInfo(name = "credit_limit_minor") val creditLimitMinor: Long? = null,
    @ColumnInfo(name = "opening_event_id") val openingEventId: String? = null,
    val archived: Boolean = false,
)

@Entity(tableName = "category")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    @ColumnInfo(name = "parent_id") val parentId: String? = null,
    @ColumnInfo(name = "counts_as_spending") val countsAsSpending: Boolean,
)

@Entity(
    tableName = "ledger_event",
    indices = [Index("group_id"), Index("reverses_event_id")],
)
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
    ],
    indices = [Index("event_id"), Index("account_id"), Index("category_id")],
)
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
data class EntityVersionEntity(
    @PrimaryKey @ColumnInfo(name = "entity_id") val entityId: String,
    val version: Int,
)
