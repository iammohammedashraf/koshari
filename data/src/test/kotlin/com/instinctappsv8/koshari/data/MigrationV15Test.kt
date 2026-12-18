package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-049 (F-042): the 14 to 15 migration adds the budget table and nothing else.
 *
 * The v14 file is built from the committed 11.json plus the 11->12, 12->13 and 13->14 DDL this chain
 * already carries, because no schema JSON is committed for 12 or later. The table is new in 15, so
 * an install that never sets a budget keeps an empty one and nothing it already had moves.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV15Test {

    private val dbName = "migration-v14-to-v15-test.db"

    private fun schemaJson(version: Int) = Json.parseToJsonElement(
        File("schemas/com.instinctappsv8.koshari.data.KoshariDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun openV14(path: File): SQLiteDatabase {
        val v11 = schemaJson(11)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v11.getValue("entities").jsonArray) {
            val e = entity.jsonObject
            val table = e.getValue("tableName").jsonPrimitive.content
            raw.execSQL(e.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            for (idx in (e["indices"] as? JsonArray) ?: JsonArray(emptyList())) {
                raw.execSQL(idx.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
        // The 11 -> 12, 12 -> 13 and 13 -> 14 DDL, applied the way those migrations apply it.
        raw.execSQL("ALTER TABLE `issued_statement` ADD COLUMN `owed_at_closing_minor` INTEGER DEFAULT NULL")
        raw.execSQL("ALTER TABLE `account` ADD COLUMN `debit_card_label` TEXT DEFAULT NULL")
        raw.execSQL("ALTER TABLE `account` ADD COLUMN `debit_card_last4` TEXT DEFAULT NULL")
        raw.execSQL("ALTER TABLE `account` ADD COLUMN `excluded` INTEGER NOT NULL DEFAULT 0")
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '" +
                v11.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `a v14 database gains an empty budget table and keeps what it had`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV14(path)
        raw.execSQL(
            "INSERT INTO account VALUES ('acc-bank','CIB','BANK','EGP',NULL,'ev-1',0,NULL,NULL,'01000000000'," +
                "'Salary card','4242',0)",
        )
        raw.execSQL("INSERT INTO category VALUES ('cat-food','Food','EXPENSE',NULL,1,NULL)")
        raw.version = 14
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates the compiled schema against the migrated file
            // Every seeded value, not only the name: a migration that cleared the card fields or the
            // phone number would leave the name alone and still lose what the user had.
            val account = db.accountDao().all().single { it.id == "acc-bank" }
            assertEquals("CIB", account.name)
            assertEquals("BANK", account.kind)
            assertEquals("EGP", account.currency)
            assertEquals("ev-1", account.openingEventId)
            assertEquals("01000000000", account.phoneNumber)
            assertEquals("Salary card", account.debitCardLabel)
            assertEquals("4242", account.debitCardLast4)
            assertEquals(false, account.excluded)
            val category = db.categoryDao().all().single { it.id == "cat-food" }
            assertEquals("Food", category.name)
            assertEquals("EXPENSE", category.kind)
            assertEquals(null, category.parentId)
            assertEquals(true, category.countsAsSpending)
            assertEquals(null, category.systemKey)
            assertEquals(0, db.budgetEntryDao().count(), "an install that never set a budget has an empty table")

            // And the migrated file takes a budget, which is the only thing the migration adds.
            db.budgetEntryDao().insert(
                BudgetEntryEntity(
                    id = "budget-test",
                    kind = KIND_SET,
                    sequence = 1,
                    categoryId = "cat-food",
                    limitMinor = 300_000,
                    currency = "EGP",
                    rollover = 1,
                    effectiveMonth = "2026-12",
                ),
            )
            val row = db.budgetEntryDao().all().single()
            assertEquals(300_000, row.limitMinor)
            assertEquals(1, row.rollover)
            assertEquals("2026-12", row.effectiveMonth)
            assertTrue(db.budgetEntryDao().all().map { it.categoryId } == listOf("cat-food"))
        } finally {
            db.close()
            path.delete()
        }
    }
}
