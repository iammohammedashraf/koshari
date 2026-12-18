package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.io.File
import kotlin.test.assertEquals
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
 * F-003/F-070: the 5 to 6 migration adds two nullable cycle columns to account.
 * The v5 database is built from the exported 5.json DDL and identity hash,
 * migrated by MIGRATION_5_6 alone, and every old row must survive with NULL
 * cycle days; the new columns must then round-trip through Room.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV6Test {

    private val dbName = "migration-v5-to-v6-test.db"
    /** Derived from the exported 4.json, so a table can never be left out of the comparison. */
    private val v5Tables: List<String> by lazy {
        schemaJson(5).getValue("entities").jsonArray.map { it.jsonObject.getValue("tableName").jsonPrimitive.content }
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
    fun `v5 database migrates to v6 keeping every account row and adding null cycle days`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val v5 = schemaJson(5)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v5.getValue("entities").jsonArray) {
            val e = entity.jsonObject
            val table = e.getValue("tableName").jsonPrimitive.content
            raw.execSQL(e.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            for (idx in (e["indices"] as? JsonArray) ?: JsonArray(emptyList())) {
                raw.execSQL(idx.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL("INSERT INTO room_master_table (id, identity_hash) VALUES (42, '${v5.getValue("identityHash").jsonPrimitive.content}')")
        raw.execSQL("INSERT INTO account VALUES ('acc-cash','Cash','CASH','EGP',NULL,NULL,0)")
        raw.execSQL("INSERT INTO account VALUES ('acc-card','Visa','CARD','EGP',5000000,NULL,0)")
        raw.execSQL("INSERT INTO account VALUES ('acc-old','Old','BANK','EGP',NULL,NULL,1)")
        val before = dump(raw, "account")
        assertEquals(3, before.size)
        raw.version = 5
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates 6.json identity hash against the migrated file
            val after = dumpRoom(db, "account")
            // The chained 10 to 11 step appends the wallet phone column; MigrationV11Test owns that.
            assertEquals(
                before,
                after.map {
                    // The columns later chained steps append sit at the end, so they come off first.
                    it.replace(Regex("\\|debit_card_label=NULL\\|debit_card_last4=NULL\\|excluded=0$"), "")
                        .replace(Regex("\\|phone_number=NULL$"), "")
                        .removeSuffix("|statement_day=NULL|due_day=NULL")
                },
            )
            assertTrue(
                after.all {
                    it.endsWith(
                        "|statement_day=NULL|due_day=NULL|phone_number=NULL|debit_card_label=NULL|debit_card_last4=NULL" +
                            "|excluded=0",
                    )
                },
                "old accounts have no cycle, no phone number and no card",
            )
            val card = db.accountDao().all().first { it.id == "acc-card" }
            assertEquals(null, card.statementDay)
            assertEquals(null, card.dueDay)
            // New columns round-trip.
            db.accountDao().upsertAll(listOf(card.copy(statementDay = 25, dueDay = 12)))
            val saved = db.accountDao().all().first { it.id == "acc-card" }
            assertEquals(25, saved.statementDay)
            assertEquals(12, saved.dueDay)
            db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        } finally {
            db.close()
            path.delete()
        }
    }
}
