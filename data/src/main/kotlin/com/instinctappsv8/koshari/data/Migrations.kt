package com.instinctappsv8.koshari.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Schema migrations (docs/03 3.2 item 3, docs/05 5.1 item 3). The DDL is
 * copied from the exported schema JSON so Room's schema validation accepts
 * the migrated database (identity hash ab31eab238eeef817b5e70ffebab317c).
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `loan` (`id` TEXT NOT NULL, `loan_account_id` TEXT NOT NULL, " +
                "`interest_category_id` TEXT NOT NULL, `principal_minor` INTEGER NOT NULL, " +
                "`interest_total_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, " +
                "`closed` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `loan_schedule_row` (`id` TEXT NOT NULL, `loan_id` TEXT NOT NULL, " +
                "`position` INTEGER NOT NULL, `due_date` TEXT NOT NULL, `principal_due_minor` INTEGER NOT NULL, " +
                "`interest_due_minor` INTEGER NOT NULL, `fees_due_minor` INTEGER NOT NULL, " +
                "`interest_recognised` INTEGER NOT NULL, `paid_principal_minor` INTEGER NOT NULL, " +
                "`paid_interest_minor` INTEGER NOT NULL, `paid_fees_minor` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`loan_id`) REFERENCES `loan`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_loan_schedule_row_loan_id` ON `loan_schedule_row` (`loan_id`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `instalment_plan` (`id` TEXT NOT NULL, `paylater_account_id` TEXT NOT NULL, " +
                "`finance_charge_category_id` TEXT NOT NULL, `price_minor` INTEGER NOT NULL, " +
                "`fee_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `instalment_row` (`id` TEXT NOT NULL, `plan_id` TEXT NOT NULL, " +
                "`position` INTEGER NOT NULL, `due_date` TEXT NOT NULL, `principal_due_minor` INTEGER NOT NULL, " +
                "`fee_due_minor` INTEGER NOT NULL, `fee_recognised` INTEGER NOT NULL, " +
                "`paid_fee_minor` INTEGER NOT NULL, `paid_principal_minor` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`plan_id`) REFERENCES `instalment_plan`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_instalment_row_plan_id` ON `instalment_row` (`plan_id`)",
        )
    }
}

/**
 * 2 to 3 (data-layer Step 1, PR 1a): additive only. Creates the expected-income
 * and protected-event-owner tables; no existing table or row is read, altered
 * or deleted. The DDL is copied from the exported 3.json (identity hash
 * 7d3c10500a1a3abfa8cffc8b30ee73c7) so Room's schema validation accepts the
 * migrated database. Existing databases hold no expected-income rows and no
 * owner bindings (nothing persisted them before), so there is nothing to backfill.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `expected_income` (`id` TEXT NOT NULL, `expected_date` TEXT NOT NULL, " +
                "`amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                "`irregular` INTEGER NOT NULL, `confidence_percent` INTEGER NOT NULL, " +
                "`received_event_id` TEXT, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `protected_event_owner` (`event_id` TEXT NOT NULL, " +
                "`entity_id` TEXT NOT NULL, PRIMARY KEY(`event_id`), " +
                "FOREIGN KEY(`event_id`) REFERENCES `ledger_event`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_protected_event_owner_entity_id` ON `protected_event_owner` (`entity_id`)",
        )
    }
}

/** Every migration, in order; pass to Room.databaseBuilder(...).addMigrations(*KOSHARI_MIGRATIONS). */
val KOSHARI_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
