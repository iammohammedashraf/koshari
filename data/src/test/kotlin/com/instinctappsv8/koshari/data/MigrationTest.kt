package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * docs/05 5.1(3): migrations from every schema version. Builds a real v1
 * SQLite file from 1.json's DDL (with its identity hash), seeds v1 data,
 * opens Room at the current version through the full migration chain, and proves the v1 ledger survives
 * intact and the new plan tables accept writes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationTest {

    private val dbName = "migration-v1-to-v2-test.db"

    @Test
    fun `v1 database migrates to v2 preserving ledger data and accepting plan writes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        // v1 DDL, copied from 1.json (schema export).
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `account` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, `currency` TEXT NOT NULL, `credit_limit_minor` INTEGER, " +
                "`opening_event_id` TEXT, `archived` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `category` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, `parent_id` TEXT, `counts_as_spending` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `ledger_event` (`id` TEXT NOT NULL, `effective_date` TEXT NOT NULL, " +
                "`created_at` INTEGER NOT NULL, `kind` TEXT NOT NULL, `group_id` TEXT NOT NULL, " +
                "`reverses_event_id` TEXT, `note` TEXT, `source` TEXT NOT NULL, `seq` INTEGER NOT NULL, " +
                "`reversed` INTEGER NOT NULL, `non_reversible` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ledger_event_group_id` ON `ledger_event` (`group_id`)",
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ledger_event_reverses_event_id` ON `ledger_event` (`reverses_event_id`)",
        )
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `ledger_leg` (`id` TEXT NOT NULL, `event_id` TEXT NOT NULL, " +
                "`account_id` TEXT, `category_id` TEXT, `amount_minor` INTEGER NOT NULL, " +
                "`currency` TEXT NOT NULL, PRIMARY KEY(`id`), " +
                "FOREIGN KEY(`event_id`) REFERENCES `ledger_event`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ledger_leg_event_id` ON `ledger_leg` (`event_id`)",
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ledger_leg_account_id` ON `ledger_leg` (`account_id`)",
        )
        raw.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_ledger_leg_category_id` ON `ledger_leg` (`category_id`)",
        )
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `entity_version` (`entity_id` TEXT NOT NULL, `version` INTEGER NOT NULL, " +
                "PRIMARY KEY(`entity_id`))",
        )
        // v1 identity hash from 1.json: Room must see a genuine v1 database.
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '79eb0e7fbc4fe24566ed0901d9801eda')",
        )
        // Seed v1 data: one cash account with a 5,000.00 EGP opening balance.
        raw.execSQL("INSERT INTO account VALUES ('acc-cash','Cash','CASH','EGP',NULL,'ev-open',0)")
        raw.execSQL("INSERT INTO category VALUES ('cat-open','Opening balance','OPENING_BALANCE',NULL,0)")
        raw.execSQL(
            "INSERT INTO ledger_event VALUES ('ev-open','2026-01-01',1767225600000,'OPENING_BALANCE'," +
                "'grp-open',NULL,NULL,'MANUAL',1,0,0)",
        )
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-1','ev-open','acc-cash',NULL,500000,'EGP')")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-2','ev-open',NULL,'cat-open',-500000,'EGP')")
        raw.execSQL("INSERT INTO entity_version VALUES ('acc-cash',3)")
        // Room's open helper reads PRAGMA user_version: 0 would route through
        // onCreate (createAllTables) and never execute MIGRATION_1_2.
        raw.version = 1
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(*KOSHARI_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val store = LedgerStore(db)
            val ledger = store.readStored()
            assertEquals(Money(500_000, Currency.EGP), ledger.balanceOf("acc-cash"))
            assertEquals(listOf("ev-open"), ledger.events.map { it.id })
            assertEquals(3, db.versionDao().all().single { it.entityId == "acc-cash" }.version)

            // The migrated database accepts v2 plan writes and reads.
            val planDao = db.planDao()
            val loan = LoanEntity(
                id = "loan-1",
                loanAccountId = "acc-card",
                interestCategoryId = "cat-open",
                principalMinor = 600_000,
                interestTotalMinor = 60_000,
                currency = "EGP",
                closed = false,
            )
            planDao.upsertLoanWithRows(
                loan,
                listOf(
                    LoanRowEntity(
                        id = "row-1",
                        loanId = "loan-1",
                        position = 0,
                        dueDate = "2026-02-01",
                        principalDueMinor = 100_000,
                        interestDueMinor = 10_000,
                        feesDueMinor = 0,
                        interestRecognised = false,
                        paidPrincipalMinor = 0,
                        paidInterestMinor = 0,
                        paidFeesMinor = 0,
                    ),
                ),
            )
            assertEquals(1, planDao.allLoans().size)
            assertEquals(1, planDao.allLoanRows().size)
        } finally {
            db.close()
            path.delete()
        }
    }

    /** Proves the positive test really takes the v1 -> v2 upgrade path. */
    @Test
    fun `v1 database without the migration is rejected`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `account` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, `currency` TEXT NOT NULL, `credit_limit_minor` INTEGER, " +
                "`opening_event_id` TEXT, `archived` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '79eb0e7fbc4fe24566ed0901d9801eda')",
        )
        raw.version = 1
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            assertFailsWith<IllegalStateException> { db.openHelper.writableDatabase }
        } finally {
            db.close()
            path.delete()
        }
    }
}
