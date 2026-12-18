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

/** 3 to 4 (Step 2.2a): debts, their settlements and corrections. Additive; nothing to backfill. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `debt` (`id` TEXT NOT NULL, `direction` TEXT NOT NULL, `counterparty` TEXT NOT NULL, `tracking_account_id` TEXT NOT NULL, `principal_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, `date` TEXT NOT NULL, `bound_at_seq` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `debt_settlement` (`id` TEXT NOT NULL, `debt_id` TEXT NOT NULL, `date` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `kind` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `event_id` TEXT NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`debt_id`) REFERENCES `debt`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`event_id`) REFERENCES `ledger_event`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_debt_settlement_debt_id` ON `debt_settlement` (`debt_id`)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_debt_settlement_event_id` ON `debt_settlement` (`event_id`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `debt_correction` (`id` TEXT NOT NULL, `debt_id` TEXT NOT NULL, `settlement_id` TEXT NOT NULL, `date` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `reason` TEXT NOT NULL, `reversal_event_id` TEXT NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`debt_id`) REFERENCES `debt`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`reversal_event_id`) REFERENCES `ledger_event`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_debt_correction_debt_id` ON `debt_correction` (`debt_id`)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_debt_correction_reversal_event_id` ON `debt_correction` (`reversal_event_id`)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_debt_correction_settlement_id` ON `debt_correction` (`settlement_id`)",
        )
    }
}


/**
 * 4 to 5 (Step 2.2c): P-18 trash entries and their event links. Additive;
 * nothing to backfill. The DDL is copied from the exported 5.json (identity
 * hash d0ea475b82f5cd624c4a50699b10f9ed) so Room's schema validation accepts
 * the migrated database.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `trash_entry` (`id` TEXT NOT NULL, `deleted_at` INTEGER NOT NULL, `reason` TEXT, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `trash_entry_event` (`id` TEXT NOT NULL, `trash_id` TEXT NOT NULL, `event_id` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`trash_id`) REFERENCES `trash_entry`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`event_id`) REFERENCES `ledger_event`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_trash_entry_event_trash_id` ON `trash_entry_event` (`trash_id`)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_trash_entry_event_event_id` ON `trash_entry_event` (`event_id`)",
        )
    }
}

/**
 * 5 to 6 (F-003/F-070): P-13 card cycle on the account row. Two nullable columns,
 * so existing accounts keep NULL (no cycle set) and nothing is rewritten. The DDL
 * is copied from the exported 6.json (identity hash 4717721b0f54262d5e1574de4b538062).
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `account` ADD COLUMN `statement_day` INTEGER")
        db.execSQL("ALTER TABLE `account` ADD COLUMN `due_day` INTEGER")
    }
}

/**
 * 6 to 7 (DR-002 option 3): the per-statement minimum payment the user types from the
 * issuer's statement. A new table only, nothing to backfill. The DDL is copied from the
 * exported 7.json (identity hash b9203338bbc13c6f2a442cfe595e337e).
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `statement_minimum` (`account_id` TEXT NOT NULL, `closing_date` TEXT NOT NULL, `minimum_minor` INTEGER NOT NULL, `entered_at` INTEGER NOT NULL, PRIMARY KEY(`account_id`, `closing_date`), FOREIGN KEY(`account_id`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }
}

/**
 * D-017: one row per issued statement holding the cycle days and due date frozen at issue,
 * so a later card-cycle change cannot move a statement that was already issued.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `issued_statement` (`account_id` TEXT NOT NULL, `closing_date` TEXT NOT NULL, `statement_day` INTEGER NOT NULL, `due_day` INTEGER NOT NULL, `due_date` TEXT NOT NULL, `issued_at` INTEGER NOT NULL, PRIMARY KEY(`account_id`, `closing_date`), FOREIGN KEY(`account_id`) REFERENCES `account`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }
}

/**
 * F-005: a mobile wallet's phone number.
 *
 * The column is nullable and nothing is backfilled: an account written before this migration has no
 * phone number, which is a real state rather than a missing value, so every existing row keeps every
 * value it had and gains an empty column. The number is a label the user types; it posts nothing.
 *
 * The DDL matches the exported 11.json.
 */
/**
 * DIR-08: an issued card statement stores the amount it was issued with.
 *
 * The column is nullable and nothing is backfilled. A statement issued before this migration had
 * no stored amount, and the only figure available for it now is one derived from the ledger as it
 * stands today, which is not what that statement said when it was issued. Writing that figure into
 * the row would manufacture a historical claim out of later data, so the column stays empty for
 * those rows and the app derives their figure as it did before. A statement issued after this
 * migration always writes the column, and [LedgerStore.saveIssuedStatement] refuses to rewrite a
 * frozen row, so the stored amount cannot move once written.
 */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `issued_statement` ADD COLUMN `owed_at_closing_minor` INTEGER DEFAULT NULL")
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `account` ADD COLUMN `phone_number` TEXT DEFAULT NULL")
    }
}

/**
 * D-094, the storage half: a budget becomes a history.
 *
 * The single `budget` row per category is replaced by `budget_entry`, which holds one row per entry
 * in that category's history. Every existing row becomes one `SET` entry effective from its own
 * `start_month`, which is exactly what that row meant: a limit in force from that month on. No figure
 * changes, no month loses its limit, and nothing is rewritten that was not a row of the old table.
 * The old table is dropped because the app can no longer write it.
 */
val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `budget_entry` (`id` TEXT NOT NULL, `category_id` TEXT NOT NULL, " +
                "`effective_month` TEXT NOT NULL, `kind` TEXT NOT NULL, `limit_minor` INTEGER, `currency` TEXT, " +
                "`rollover` INTEGER, `sequence` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_budget_entry_category_id` ON `budget_entry` (`category_id`)")
        // One entry per existing budget, effective from the month it already started at. The id is
        // derived from the category so a migration run twice on the same file cannot double the rows.
        db.execSQL(
            "INSERT OR IGNORE INTO `budget_entry` (`id`, `category_id`, `effective_month`, `kind`, " +
                "`limit_minor`, `currency`, `rollover`, `sequence`) " +
                "SELECT 'legacy-' || `category_id`, `category_id`, `start_month`, 'SET', `limit_minor`, " +
                "`currency`, `rollover`, 0 FROM `budget`",
        )
        db.execSQL("DROP TABLE `budget`")
    }
}

/** Every migration, in order; pass to Room.databaseBuilder(...).addMigrations(*KOSHARI_MIGRATIONS). */
/**
 * D-028: one canonical opening-balance category per database, enforced by the database.
 *
 * The column is nullable so ordinary categories are untouched, and the unique index allows many
 * nulls, so it constrains only rows that carry a system key.
 *
 * The backfill assigns the system key to exactly one pre-existing row: the lowest id among the
 * `OPENING_BALANCE` rows. That rule is safe here rather than a guess, because a category id is the
 * table's primary key and therefore unique, so a set of duplicates always has exactly one lowest
 * id and the choice does not depend on locale, display name, insertion order or clock. Every other
 * duplicate row is left exactly as it is, with its id, name and references intact and unmarked, and
 * no ledger reference is rewritten: the migration never deletes or reassigns anything.
 *
 * A database with no `OPENING_BALANCE` row gets no system key and the index is simply empty; the
 * first account with an opening balance establishes it through the create path.
 *
 * The DDL matches the exported 9.json (identity hash 2f686a18b6bc71ea8dee0b50b5d953ec).
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `category` ADD COLUMN `system_key` TEXT DEFAULT NULL")
        db.execSQL(
            "UPDATE `category` SET `system_key` = '" + CategoryEntity.OPENING_BALANCE_SYSTEM_KEY + "' " +
                "WHERE `id` = (SELECT `id` FROM `category` WHERE `kind` = 'OPENING_BALANCE' " +
                "ORDER BY `id` ASC LIMIT 1)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_category_system_key` ON `category` (`system_key`)",
        )
    }
}

/**
 * Debts journey A1 (F-060, F-061): people, and the person and due date a debt carries.
 *
 * `person` is a new table, so it starts empty. The two new debt columns are nullable and nothing
 * is backfilled: a debt written before this migration genuinely has no person and no due date, and
 * inventing either would be a guess about the user's life. Every existing debt row keeps every
 * value it had, and the person and due date are simply absent until the user gives them.
 *
 * The DDL matches the exported 10.json (identity hash 9cc47d1258e87620faaaa85f9ef85471).
 */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `person` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `folder` TEXT DEFAULT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("ALTER TABLE `debt` ADD COLUMN `person_id` TEXT DEFAULT NULL")
        db.execSQL("ALTER TABLE `debt` ADD COLUMN `due_date` TEXT DEFAULT NULL")
    }
}

/**
 * 12 to 13 (D-046): F-002's debit card. Two nullable columns on `account` hold the label and the
 * optional last four digits of the card linked to a bank account. Additive and nullable: no row is
 * read, altered or backfilled, and an account with no card keeps null in both, which is what an
 * account that never had one means. A card is not an Account row, so nothing here adds a balance
 * column or a table that a total would have to learn to skip.
 *
 * No schema JSON is exported for this version: none is committed for 12 either, and the v13 test
 * builds its v12 file from the committed 11.json plus this chain's own 11->12 DDL, which is the
 * same construction the v12 test uses.
 */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `account` ADD COLUMN `debit_card_label` TEXT DEFAULT NULL")
        db.execSQL("ALTER TABLE `account` ADD COLUMN `debit_card_last4` TEXT DEFAULT NULL")
    }
}

/**
 * 13 to 14 (D-047): F-006's exclusion flag. One non-null column with a stated default of 0, so every
 * account that existed before it stays counted, which is what it was. Additive: no row is read,
 * altered or backfilled, and no event, leg or balance is touched, because the flag decides only
 * which totals a balance enters.
 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `account` ADD COLUMN `excluded` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * D-049 (F-042): one budget per category, calendar months only. The table is new in 15, so the
 * migration creates it and touches nothing else; an install that never sets a budget keeps an
 * empty table.
 */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `budget` (`category_id` TEXT NOT NULL, `limit_minor` INTEGER NOT NULL, " +
                "`currency` TEXT NOT NULL, `rollover` INTEGER NOT NULL, `start_month` TEXT NOT NULL, " +
                "PRIMARY KEY(`category_id`), FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }
}

/**
 * F-040: a category can carry its own colour, icon and order. The three columns are nullable or
 * defaulted, so every existing row keeps reading exactly as it did: null colour and icon mean
 * "the kind's default", and 0 means "seed order, ties by name". No row is rewritten and no
 * figure changes; the tree the user already has stays the tree they see.
 */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `category` ADD COLUMN `colour` TEXT")
        db.execSQL("ALTER TABLE `category` ADD COLUMN `icon` TEXT")
        db.execSQL("ALTER TABLE `category` ADD COLUMN `sort_order` INTEGER NOT NULL DEFAULT 0")
    }
}

/**
 * Issue 119, item 38: `ledger_leg` gains foreign keys to the account and the category it names.
 *
 * SQLite cannot add a constraint to an existing table, so the table is rebuilt: create it with the
 * constraints, copy every row across, drop the old one, put the indices back. No value changes, and
 * every existing leg already names a row the ledger held, because the ledger refuses a leg that does
 * not. Accounts are archived rather than deleted, so the cascade never fires for a real ledger.
 */
val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `ledger_leg_new` (`id` TEXT NOT NULL, `event_id` TEXT NOT NULL, " +
                "`account_id` TEXT, `category_id` TEXT, `amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, " +
                "PRIMARY KEY(`id`), FOREIGN KEY(`event_id`) REFERENCES `ledger_event`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`account_id`) REFERENCES `account`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "INSERT INTO `ledger_leg_new` (`id`, `event_id`, `account_id`, `category_id`, `amount_minor`, `currency`) " +
                "SELECT `id`, `event_id`, `account_id`, `category_id`, `amount_minor`, `currency` FROM `ledger_leg`",
        )
        db.execSQL("DROP TABLE `ledger_leg`")
        db.execSQL("ALTER TABLE `ledger_leg_new` RENAME TO `ledger_leg`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_leg_event_id` ON `ledger_leg` (`event_id`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_leg_account_id` ON `ledger_leg` (`account_id`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_ledger_leg_category_id` ON `ledger_leg` (`category_id`)")
    }
}

/** Every migration, in order; pass to Room.databaseBuilder(...).addMigrations(*KOSHARI_MIGRATIONS). */
val KOSHARI_MIGRATIONS = arrayOf(
    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
    MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14,
    MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18,
)
