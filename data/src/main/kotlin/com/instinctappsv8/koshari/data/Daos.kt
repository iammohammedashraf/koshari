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

    /**
     * F-006 (D-047): a creation retry adds the row only if it is not there, and changes nothing if it
     * is. Answers the row id Room assigned, or -1 when it ignored the insert, so the caller can tell
     * a first write from a retry instead of assuming success.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIfAbsent(account: AccountEntity): Long

    @Query("SELECT * FROM account ORDER BY rowid")
    fun all(): List<AccountEntity>

    @Query("SELECT COUNT(*) FROM account")
    fun count(): Int

    /** F-001 edit: touches only the name. Opening link, limit, cycle and archive flag stay as stored. */
    @Query("UPDATE account SET name = :name WHERE id = :id")
    fun setName(id: String, name: String): Int

    /** Touches only the archived flag: opening link, limit and every other column stay as stored. */
    @Query("UPDATE account SET archived = :archived WHERE id = :id")
    fun setArchived(id: String, archived: Boolean): Int

    /** Touches only the two cycle columns (D-015): opening link, limit and archive flag stay as stored. */
    @Query("UPDATE account SET statement_day = :statementDay, due_day = :dueDay WHERE id = :id")
    fun setCycle(id: String, statementDay: Int?, dueDay: Int?): Int

    /**
     * F-002 (D-046): touches only the two debit-card columns. The name, kind, limit, cycle, archive
     * flag and opening link stay as stored, which is what makes unlinking the card harmless to the
     * account it is a view of.
     *
     * The bank-only rule is enforced here as well as in the model, because the use case checks the
     * kind on a row it has already read: a row whose kind changed between that read and this update
     * would otherwise end up carrying a card, which is a row the model then refuses to load. A row
     * that is not a bank account matches nothing, so the update reports 0 and the store treats it as
     * a failed write rather than a silent one.
     */
    @Query(
        "UPDATE account SET debit_card_label = :label, debit_card_last4 = :last4 " +
            "WHERE id = :id AND kind = 'BANK'",
    )
    fun setDebitCard(id: String, label: String?, last4: String?): Int

    /** F-006 (D-047): touches only the excluded flag. Every other column stays as stored. */
    @Query("UPDATE account SET excluded = :excluded WHERE id = :id")
    fun setExcluded(id: String, excluded: Boolean): Int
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

    /**
     * One event by id, and its legs. A payment attempt is answered by reading the event the ledger
     * already wrote for it, which is why the answer does not need the whole trail (issue 427).
     */
    @Query("SELECT * FROM ledger_event WHERE id = :id")
    fun eventById(id: String): LedgerEventEntity?

    @Query("SELECT * FROM ledger_leg WHERE event_id = :eventId ORDER BY rowid")
    fun legsOf(eventId: String): List<LedgerLegEntity>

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

    /** The stored version of one entity, or null when the ledger never issued one. */
    @Query("SELECT version FROM entity_version WHERE entity_id = :entityId")
    fun versionOf(entityId: String): Int?
}

@Dao
interface PlanDao {
    // @Upsert: rows are fixed in number and updated in place as payments and
    // recognitions land; REPLACE would delete + re-insert (cascade-safe here,
    // but pointless churn).
    @Upsert
    fun upsertLoans(loans: List<LoanEntity>)

    @Upsert
    fun upsertLoanRows(rows: List<LoanRowEntity>)

    @Upsert
    fun upsertInstalmentPlans(plans: List<InstalmentPlanEntity>)

    @Upsert
    fun upsertInstalmentRows(rows: List<InstalmentRowEntity>)

    @Query("SELECT * FROM loan ORDER BY rowid")
    fun allLoans(): List<LoanEntity>

    @Query("SELECT * FROM loan_schedule_row ORDER BY loan_id, position")
    fun allLoanRows(): List<LoanRowEntity>

    @Query("SELECT * FROM instalment_plan ORDER BY rowid")
    fun allInstalmentPlans(): List<InstalmentPlanEntity>

    @Query("SELECT * FROM instalment_row ORDER BY plan_id, position")
    fun allInstalmentRows(): List<InstalmentRowEntity>

    /** A plan and its rows commit together (docs/03 3.2: one transaction). */
    @Transaction
    fun upsertLoanWithRows(loan: LoanEntity, rows: List<LoanRowEntity>) {
        upsertLoans(listOf(loan))
        upsertLoanRows(rows)
    }

    @Transaction
    fun upsertInstalmentPlanWithRows(plan: InstalmentPlanEntity, rows: List<InstalmentRowEntity>) {
        upsertInstalmentPlans(listOf(plan))
        upsertInstalmentRows(rows)
    }
}

/** Expected-income rows and protected-event owner bindings (data-layer Step 1). */
@Dao
interface ExpectedIncomeDao {
    @Upsert
    fun upsertRows(rows: List<ExpectedIncomeEntity>)

    @Insert
    fun insertOwners(owners: List<ProtectedEventOwnerEntity>)

    @Query("SELECT * FROM expected_income ORDER BY expected_date, id")
    fun allRows(): List<ExpectedIncomeEntity>

    @Query("SELECT * FROM protected_event_owner ORDER BY event_id")
    fun allOwners(): List<ProtectedEventOwnerEntity>
}

/** Debts with their settlements and corrections (data-layer Step 2.2a). */
@Dao
interface DebtDao {
    @Upsert
    fun upsertDebts(debts: List<DebtEntity>)

    @Upsert
    fun upsertSettlements(rows: List<DebtSettlementEntity>)

    @Upsert
    fun upsertCorrections(rows: List<DebtCorrectionEntity>)

    @Query("SELECT * FROM debt ORDER BY rowid")
    fun allDebts(): List<DebtEntity>

    @Query("SELECT * FROM debt_settlement ORDER BY debt_id, date, created_at, id")
    fun allSettlements(): List<DebtSettlementEntity>

    @Query("SELECT * FROM debt_correction ORDER BY debt_id, date, created_at, id")
    fun allCorrections(): List<DebtCorrectionEntity>

    /** A debt, its settlements and corrections commit together. */
    @Transaction
    fun upsertDebtWithRows(debt: DebtEntity, settlements: List<DebtSettlementEntity>, corrections: List<DebtCorrectionEntity>) {
        upsertDebts(listOf(debt))
        upsertSettlements(settlements)
        upsertCorrections(corrections)
    }
}

/**
 * F-060 people. A person is written whole (add or rename): nothing else references it by anything
 * but id, so there is no partial update to make.
 */
@Dao
interface PersonDao {
    @Upsert
    fun upsertAll(people: List<PersonEntity>)

    /** Name order for the pickers and the hub's people list; the id breaks a tie deterministically. */
    @Query("SELECT * FROM person ORDER BY name COLLATE NOCASE, id")
    fun all(): List<PersonEntity>

    @Query("SELECT COUNT(*) FROM person")
    fun count(): Int

    @Query("SELECT COUNT(*) FROM person WHERE id = :id")
    fun countById(id: String): Int
}

@Dao
interface TrashDao {
    @Insert
    fun insertEntries(rows: List<TrashEntryEntity>)

    @Insert
    fun insertLinks(rows: List<TrashEntryEventEntity>)

    @Query("SELECT * FROM trash_entry ORDER BY deleted_at, id")
    fun allEntries(): List<TrashEntryEntity>

    @Query("SELECT * FROM trash_entry_event ORDER BY trash_id, position")
    fun allLinks(): List<TrashEntryEventEntity>

    /** Removes only the entry row; its links go with it (CASCADE). */
    @Query("DELETE FROM trash_entry WHERE id = :id")
    fun deleteEntry(id: String): Int

    @Query("SELECT COUNT(*) FROM trash_entry")
    fun count(): Int

    @Transaction
    fun insertEntryWithLinks(entry: TrashEntryEntity, links: List<TrashEntryEventEntity>) {
        insertEntries(listOf(entry))
        insertLinks(links)
    }
}

@Dao
interface StatementMinimumDao {
    // Upsert: re-entering the figure for the same statement replaces it.
    @Upsert
    fun upsert(row: StatementMinimumEntity)

    @Query("DELETE FROM statement_minimum WHERE account_id = :accountId AND closing_date = :closingDate")
    fun delete(accountId: String, closingDate: String): Int

    @Query("SELECT * FROM statement_minimum WHERE account_id = :accountId AND closing_date = :closingDate")
    fun find(accountId: String, closingDate: String): StatementMinimumEntity?

    @Query("SELECT * FROM statement_minimum ORDER BY account_id, closing_date")
    fun all(): List<StatementMinimumEntity>

    @Insert
    fun insertAll(rows: List<StatementMinimumEntity>)

    @Query("SELECT COUNT(*) FROM statement_minimum")
    fun count(): Int
}

@Dao
interface IssuedStatementDao {
    /** ABORT on a duplicate: a statement is issued once and then frozen (D-017). */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insert(row: IssuedStatementEntity)

    @Query("SELECT * FROM issued_statement WHERE account_id = :accountId AND closing_date = :closingDate")
    fun find(accountId: String, closingDate: String): IssuedStatementEntity?

    /** D-078: the latest statement issued for one account, which is the one a screen may quote. */
    @Query("SELECT * FROM issued_statement WHERE account_id = :accountId ORDER BY closing_date DESC LIMIT 1")
    fun latestFor(accountId: String): IssuedStatementEntity?

    @Query("SELECT * FROM issued_statement ORDER BY account_id, closing_date")
    fun all(): List<IssuedStatementEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    fun insertAll(rows: List<IssuedStatementEntity>)

    @Query("SELECT COUNT(*) FROM issued_statement")
    fun count(): Int
}

/** D-094: append-only budget history, in the order it was written. */
@Dao
interface BudgetEntryDao {
    @Insert
    fun insertAll(entries: List<BudgetEntryEntity>)

    @Insert
    fun insert(entry: BudgetEntryEntity)

    /** Every entry, grouped by category and in the order it was made. */
    @Query("SELECT * FROM budget_entry ORDER BY category_id, sequence")
    fun all(): List<BudgetEntryEntity>

    @Query("SELECT * FROM budget_entry WHERE category_id = :categoryId ORDER BY sequence")
    fun forCategory(categoryId: String): List<BudgetEntryEntity>

    @Query("SELECT COALESCE(MAX(sequence), 0) FROM budget_entry")
    fun maxSequence(): Long

    @Query("SELECT COUNT(*) FROM budget_entry")
    fun count(): Int
}
