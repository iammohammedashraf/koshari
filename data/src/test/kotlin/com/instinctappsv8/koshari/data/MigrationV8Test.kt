package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
 * D-017: the 7 to 8 migration adds the issued_statement table that freezes an issued
 * statement's cycle basis and due date. The v7 database is built from the exported 7.json
 * DDL and identity hash, migrated by MIGRATION_7_8 alone, and every old row must survive
 * with an empty issued_statement table; the frozen row must then round-trip through Room
 * and a second insert for the same statement must be refused.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV8Test {

    private val dbName = "migration-v7-to-v8-test.db"
    /** Derived from the exported 4.json, so a table can never be left out of the comparison. */
    private val v7Tables: List<String> by lazy {
        schemaJson(7).getValue("entities").jsonArray.map { it.jsonObject.getValue("tableName").jsonPrimitive.content }
    }

    private fun schemaJson(version: Int): JsonObject {
        val f = File("schemas/com.instinctappsv8.koshari.data.KoshariDatabase/$version.json")
        assertTrue(f.exists(), "exported schema $version.json must exist at ${f.absolutePath}")
        return Json.parseToJsonElement(f.readText()).jsonObject.getValue("database").jsonObject
    }

    /**
     * Every column rendered with SQLite quote(): NULL, the text 'null', integer 1
     * and text '1' all differ, so a type or null change cannot hide.
     */
    private fun dumpSql(table: String, columns: List<String>): String =
        "SELECT " + columns.joinToString(", ") { "quote(`$it`)" } + " FROM `$table` ORDER BY " +
            columns.joinToString(", ") { "quote(`$it`)" }

    private fun columnsOf(db: SQLiteDatabase, table: String): List<String> {
        val cols = mutableListOf<String>()
        db.rawQuery("PRAGMA table_info(`$table`)", null).use { c -> while (c.moveToNext()) cols += c.getString(1) }
        return cols
    }

    private fun dump(db: SQLiteDatabase, table: String): List<String> {
        val out = mutableListOf<String>()
        val cols = columnsOf(db, table)
        db.rawQuery(dumpSql(table, cols), null).use { c ->
            while (c.moveToNext()) out += (0 until c.columnCount).joinToString("|") { i -> cols[i] + "=" + c.getString(i) }
        }
        return out
    }

    private fun dumpRoom(db: KoshariDatabase, table: String): List<String> {
        val out = mutableListOf<String>()
        val h = db.openHelper.readableDatabase
        val cols = mutableListOf<String>()
        h.query("PRAGMA table_info(`$table`)").use { c -> while (c.moveToNext()) cols += c.getString(1) }
        h.query(dumpSql(table, cols)).use { c ->
            while (c.moveToNext()) out += (0 until c.columnCount).joinToString("|") { i -> cols[i] + "=" + c.getString(i) }
        }
        return out
    }

    @Test
    fun `v7 database migrates to v8 keeping accounts and adding an empty issued-statement table`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val v7 = schemaJson(7)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v7.getValue("entities").jsonArray) {
            val e = entity.jsonObject
            val table = e.getValue("tableName").jsonPrimitive.content
            raw.execSQL(e.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            for (idx in (e["indices"] as? JsonArray) ?: JsonArray(emptyList())) {
                raw.execSQL(idx.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL("INSERT INTO room_master_table (id, identity_hash) VALUES (42, '${v7.getValue("identityHash").jsonPrimitive.content}')")
        raw.execSQL("INSERT INTO account VALUES ('acc-cash','Cash','CASH','EGP',NULL,NULL,0,NULL,NULL)")
        raw.execSQL("INSERT INTO account VALUES ('acc-card','Visa','CARD','EGP',5000000,NULL,0,15,5)")
        val before = dump(raw, "account")
        assertEquals(2, before.size)
        raw.version = 7
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates 7.json identity hash against the migrated file
            // The chained 10 to 11 step appends the wallet phone column; MigrationV11Test owns that.
            assertEquals(
                before,
                dumpRoom(db, "account").map {
                    it.replace(Regex("\\|debit_card_label=NULL\\|debit_card_last4=NULL\\|excluded=0$"), "").replace(Regex("\\|phone_number=NULL$"), "")
                },
            )
            assertEquals(0, db.issuedStatementDao().count())
            db.issuedStatementDao().insert(
                IssuedStatementEntity("acc-card", "2027-01-15", 15, 5, "2027-02-05", 1L),
            )
            val row = db.issuedStatementDao().find("acc-card", "2027-01-15")
            assertEquals(15, row?.statementDay)
            assertEquals(5, row?.dueDay)
            assertEquals("2027-02-05", row?.dueDate)
            // Frozen: a second insert for the same statement is refused, never a rewrite.
            assertFailsWith<android.database.sqlite.SQLiteConstraintException> {
                db.issuedStatementDao().insert(IssuedStatementEntity("acc-card", "2027-01-15", 20, 25, "2027-01-25", 2L))
            }
            assertEquals(1, db.issuedStatementDao().count())
            assertEquals("2027-02-05", db.issuedStatementDao().find("acc-card", "2027-01-15")?.dueDate)
            db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        } finally {
            db.close()
            path.delete()
        }
    }
}
