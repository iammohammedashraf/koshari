package com.instinctappsv8.koshari.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        LedgerEventEntity::class,
        LedgerLegEntity::class,
        EntityVersionEntity::class,
        LoanEntity::class,
        LoanRowEntity::class,
        InstalmentPlanEntity::class,
        InstalmentRowEntity::class,
        ExpectedIncomeEntity::class,
        ProtectedEventOwnerEntity::class,
        PersonEntity::class,
        DebtEntity::class,
        DebtSettlementEntity::class,
        DebtCorrectionEntity::class,
        TrashEntryEntity::class,
        TrashEntryEventEntity::class,
        StatementMinimumEntity::class,
        IssuedStatementEntity::class,
        BudgetEntryEntity::class,
    ],
    version = KoshariDatabase.DB_VERSION,
    exportSchema = true,
)
abstract class KoshariDatabase : RoomDatabase() {
    companion object {
        /** The Room schema version; the backup container rejects newer dumps. */
        const val DB_VERSION = 18
    }

    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun eventDao(): EventDao
    abstract fun versionDao(): VersionDao
    abstract fun planDao(): PlanDao
    abstract fun expectedIncomeDao(): ExpectedIncomeDao
    abstract fun personDao(): PersonDao
    abstract fun debtDao(): DebtDao
    abstract fun trashDao(): TrashDao
    abstract fun statementMinimumDao(): StatementMinimumDao
    abstract fun issuedStatementDao(): IssuedStatementDao
    abstract fun budgetEntryDao(): BudgetEntryDao
}

/**
 * Opens the on-device database with the committed migration chain, so an app upgrade
 * migrates an existing file instead of throwing. Screens get their store from here;
 * the ui module never sees Room.
 */
fun openKoshariDatabase(context: android.content.Context, name: String = "koshari.db"): KoshariDatabase =
    androidx.room.Room.databaseBuilder(context, KoshariDatabase::class.java, name)
        .addMigrations(*KOSHARI_MIGRATIONS)
        .build()
