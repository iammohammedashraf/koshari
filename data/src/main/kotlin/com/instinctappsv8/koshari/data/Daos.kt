package com.instinctappsv8.koshari.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

@Dao
interface AccountDao {
    // @Upsert updates in place where REPLACE would delete + re-insert the row,
    // which would cascade away children if foreign keys are added later.
    @Upsert
    fun upsertAll(accounts: List<AccountEntity>)

    @Query("SELECT * FROM account ORDER BY rowid")
    fun all(): List<AccountEntity>

    @Query("SELECT COUNT(*) FROM account")
    fun count(): Int
}

@Dao
interface CategoryDao {
    @Upsert
    fun upsertAll(categories: List<CategoryEntity>)

    @Query("SELECT * FROM category ORDER BY rowid")
    fun all(): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM category")
    fun count(): Int
}

@Dao
interface EventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insertEvents(events: List<LedgerEventEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insertLegs(legs: List<LedgerLegEntity>)

    @Query("SELECT * FROM ledger_event ORDER BY seq")
    fun allEvents(): List<LedgerEventEntity>

    // rowid keeps the insertion order stable across VACUUM and index scans,
    // so a restored event's legs come back in the order they were posted.
    @Query("SELECT * FROM ledger_leg ORDER BY rowid")
    fun allLegs(): List<LedgerLegEntity>

    /** Reversal/protection flags change on existing rows when a reversal posts. */
    @Query("UPDATE ledger_event SET reversed = :reversed, non_reversible = :nonReversible WHERE id = :id")
    fun updateFlags(id: String, reversed: Boolean, nonReversible: Boolean)

    @Query("SELECT COALESCE(MAX(seq), -1) FROM ledger_event")
    fun maxSeq(): Int

    @Query("SELECT COUNT(*) FROM ledger_event")
    fun count(): Int

    /** One user's posting = events + legs in ONE transaction (docs/03 3.2). */
    @Transaction
    fun insertPosting(
        events: List<LedgerEventEntity>,
        legs: List<LedgerLegEntity>,
        flags: List<LedgerEventEntity>,
    ) {
        insertEvents(events)
        insertLegs(legs)
        flags.forEach { updateFlags(it.id, it.reversed, it.nonReversible) }
    }
}

@Dao
interface VersionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(versions: List<EntityVersionEntity>)

    @Query("SELECT * FROM entity_version")
    fun all(): List<EntityVersionEntity>
}
