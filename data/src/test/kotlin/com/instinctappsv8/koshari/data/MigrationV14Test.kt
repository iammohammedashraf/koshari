package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
 * D-047: the 13 to 14 migration adds the exclusion flag and nothing else.
 *
 * The v13 file is built from the committed 11.json plus the 11->12 and 12->13 DDL this chain already
 * carries, because no schema JSON is committed for 12, 13 or 14. The column is non-null with a stated
 * default, so every account that existed before it stays counted, which is what it was.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV14Test {

    private val dbName = "migration-v13-to-v14-test.db"

    private fun schemaJson(version: Int) = Json.parseToJsonElement(
        File("schemas/com.instinctappsv8.koshari.data.KoshariDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun openV13(path: File): SQLiteDatabase {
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
        // The 11 -> 12 and 12 -> 13 DDL, applied the way those migrations apply it.
        raw.execSQL("ALTER TABLE `issued_statement` ADD COLUMN `owed_at_closing_minor` INTEGER DEFAULT NULL")
        raw.execSQL("ALTER TABLE `account` ADD COLUMN `debit_card_label` TEXT DEFAULT NULL")
        raw.execSQL("ALTER TABLE `account` ADD COLUMN `debit_card_last4` TEXT DEFAULT NULL")
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '" +
                v11.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `a v13 account stays counted and keeps every value it had`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV13(path)
        raw.execSQL(
            "INSERT INTO account VALUES ('acc-bank','CIB','BANK','EGP',NULL,'ev-1',0,NULL,NULL,'01000000000'," +
                "'Salary card','4242')",
        )
        raw.version = 13
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates the compiled schema against the migrated file
            val row = db.accountDao().all().single { it.id == "acc-bank" }
            assertEquals("CIB", row.name)
            assertEquals("BANK", row.kind)
            assertEquals("ev-1", row.openingEventId)
            assertEquals("01000000000", row.phoneNumber)
            assertEquals("Salary card", row.debitCardLabel)
            assertEquals("4242", row.debitCardLast4)
            assertFalse(row.excluded, "an account that predates the flag was counted, so it stays counted")
            // And the migrated file takes the flag through the store the app uses.
            assertTrue(db.accountDao().setExcluded("acc-bank", true) == 1)
            assertTrue(db.accountDao().all().single { it.id == "acc-bank" }.excluded)
        } finally {
            db.close()
            path.delete()
        }
    }
}
