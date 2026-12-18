package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
 * D-046: the 12 to 13 migration adds the two debit-card columns and changes nothing else.
 *
 * The v12 file is built from the committed 11.json plus the 11->12 DDL this chain already carries,
 * because no schema JSON is committed for 12 or 13. Nothing is backfilled: an account that existed
 * before the columns has no card, which is exactly what two null columns mean.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV13Test {

    private val dbName = "migration-v12-to-v13-test.db"

    private fun schemaJson(version: Int) = Json.parseToJsonElement(
        File("schemas/com.instinctappsv8.koshari.data.KoshariDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun openV12(path: File): SQLiteDatabase {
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
        // The 11 -> 12 DDL, applied the way MIGRATION_11_12 applies it.
        raw.execSQL("ALTER TABLE `issued_statement` ADD COLUMN `owed_at_closing_minor` INTEGER DEFAULT NULL")
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '" +
                v11.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `a v12 account keeps every value it had and gains an empty card`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV12(path)
        raw.execSQL(
            "INSERT INTO account VALUES ('acc-bank','CIB','BANK','EGP',NULL,'ev-1',0,NULL,NULL,'01000000000')",
        )
        raw.version = 12
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates the compiled schema against the migrated file
            val row = db.accountDao().all().single { it.id == "acc-bank" }
            assertEquals("CIB", row.name)
            assertEquals("BANK", row.kind)
            assertEquals("ev-1", row.openingEventId)
            assertEquals("01000000000", row.phoneNumber)
            assertNull(row.debitCardLabel, "nothing is backfilled: an account that predates the card has none")
            assertNull(row.debitCardLast4)
            // And the migrated file takes a card write through the store the app uses.
            assertTrue(db.accountDao().setDebitCard("acc-bank", "Salary card", "4242") == 1)
            val updated = db.accountDao().all().single { it.id == "acc-bank" }
            assertEquals("Salary card", updated.debitCardLabel)
            assertEquals("4242", updated.debitCardLast4)
            assertEquals("CIB", updated.name)
        } finally {
            db.close()
            path.delete()
        }
    }
}
