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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-005: the 10 to 11 migration adds the mobile wallet phone number to `account`.
 *
 * Nothing is backfilled on purpose. An account written before this migration has no phone number,
 * which is a real state rather than a missing value, so every existing row must come out of the
 * migration exactly as it went in, with the new column empty.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV11Test {

    private val dbName = "migration-v10-to-v11-test.db"

    private fun schemaJson(version: Int): JsonObject {
        val f = File("schemas/com.instinctappsv8.koshari.data.KoshariDatabase/$version.json")
        assertTrue(f.exists(), "exported schema $version.json must exist at ${f.absolutePath}")
        return Json.parseToJsonElement(f.readText()).jsonObject.getValue("database").jsonObject
    }

    private fun columnsOf(db: SQLiteDatabase, table: String): List<String> {
        val cols = mutableListOf<String>()
        db.rawQuery("PRAGMA table_info(`$table`)", null).use { c -> while (c.moveToNext()) cols += c.getString(1) }
        return cols
    }

    /** Every column rendered with quote(), so NULL, 'null', 1 and '1' can never be confused. */
    private fun dump(db: SQLiteDatabase, table: String): List<String> {
        val cols = columnsOf(db, table)
        val sql = "SELECT " + cols.joinToString(", ") { "quote(`$it`)" } + " FROM `$table` ORDER BY " +
            cols.joinToString(", ") { "quote(`$it`)" }
        val out = mutableListOf<String>()
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) out += (0 until c.columnCount).joinToString("|") { i -> cols[i] + "=" + c.getString(i) }
        }
        return out
    }

    private fun dumpRoom(db: KoshariDatabase, table: String): List<String> {
        val h = db.openHelper.readableDatabase
        val cols = mutableListOf<String>()
        h.query("PRAGMA table_info(`$table`)").use { c -> while (c.moveToNext()) cols += c.getString(1) }
        val sql = "SELECT " + cols.joinToString(", ") { "quote(`$it`)" } + " FROM `$table` ORDER BY " +
            cols.joinToString(", ") { "quote(`$it`)" }
        val out = mutableListOf<String>()
        h.query(sql).use { c ->
            while (c.moveToNext()) out += (0 until c.columnCount).joinToString("|") { i -> cols[i] + "=" + c.getString(i) }
        }
        return out
    }

    private fun openV10(path: File): SQLiteDatabase {
        val v10 = schemaJson(10)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v10.getValue("entities").jsonArray) {
            val e = entity.jsonObject
            val table = e.getValue("tableName").jsonPrimitive.content
            raw.execSQL(e.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            for (idx in (e["indices"] as? JsonArray) ?: JsonArray(emptyList())) {
                raw.execSQL(idx.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '" +
                v10.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `v10 accounts keep every value and gain an empty phone number`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV10(path)
        raw.execSQL("INSERT INTO account VALUES ('acc-cash','Cash','CASH','EGP',NULL,NULL,0,NULL,NULL)")
        raw.execSQL(
            "INSERT INTO account VALUES ('acc-card','Visa','CARD','EGP',500000,'ev-1',0,5,25)",
        )
        val before = dump(raw, "account")
        assertEquals(2, before.size)
        raw.version = 10
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates the compiled schema against the migrated file
            val after = dumpRoom(db, "account")
                .map { it.replace(Regex("\\|phone_number=.*$"), "") }
            assertEquals(before, after, "no account row may be rewritten or dropped by the migration")
            val rows = db.accountDao().all()
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.phoneNumber == null }, "nothing is backfilled: an old account has no number")
            // The columns the card carried are still the card's.
            val card = rows.first { it.id == "acc-card" }
            assertEquals(500000L, card.creditLimitMinor)
            assertEquals(5, card.statementDay)
            assertEquals(25, card.dueDay)
            db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        } finally {
            db.close()
            path.delete()
        }
    }

    @Test
    fun `a phone number survives a write and a reopen`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-v11-phone.db"
        val path = context.getDatabasePath(name)
        path.parentFile?.mkdirs()
        path.delete()
        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, name)
            .addMigrations(MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.accountDao().upsertAll(
                listOf(
                    AccountEntity("acc-wallet", "Vodafone Cash", "WALLET", "EGP", phoneNumber = "01001234567"),
                    AccountEntity("acc-cash", "Cash", "CASH", "EGP"),
                ),
            )
            val wallet = db.accountDao().all().first { it.id == "acc-wallet" }
            assertEquals("01001234567", wallet.phoneNumber)
            assertNull(db.accountDao().all().first { it.id == "acc-cash" }.phoneNumber)
        } finally {
            // Closed, not deleted: the reopen below reads this same file.
            db.close()
        }
        val reopened = Room.databaseBuilder(context, KoshariDatabase::class.java, name)
            .addMigrations(MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("01001234567", reopened.accountDao().all().first { it.id == "acc-wallet" }.phoneNumber)
        } finally {
            reopened.close()
            path.delete()
        }
    }
}
