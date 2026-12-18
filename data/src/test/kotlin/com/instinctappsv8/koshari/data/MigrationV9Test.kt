package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
 * D-028: the 8 to 9 migration gives the opening-balance system category a stable machine
 * identity and enforces it with a unique index.
 *
 * The fixture is deliberately the worst case: a v8 database that already holds three
 * OPENING_BALANCE rows, as an unconstrained create path could leave behind, with ledger
 * references pointing at the second and third of them. After the migration every row must
 * still be there with its id, name and references untouched, exactly one row must carry the
 * system key - the lowest id, which is the rule that makes the choice safe rather than a
 * guess - and the index must refuse a second row claiming the same key.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV9Test {

    private val dbName = "migration-v8-to-v9-test.db"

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

    private fun openV8(path: File): SQLiteDatabase {
        val v8 = schemaJson(8)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v8.getValue("entities").jsonArray) {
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
                v8.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `v8 duplicates keep every row and only the canonical one is marked`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV8(path)
        raw.execSQL("INSERT INTO account VALUES ('acc-cash','Cash','CASH','EGP',NULL,NULL,0,NULL,NULL)")
        // Three duplicates, inserted out of id order on purpose so the rule cannot pass by insertion order.
        raw.execSQL("INSERT INTO category VALUES ('cat-opening-c','رصيد افتتاحي','OPENING_BALANCE',NULL,1)")
        raw.execSQL("INSERT INTO category VALUES ('cat-opening-a','Opening balance','OPENING_BALANCE',NULL,1)")
        raw.execSQL("INSERT INTO category VALUES ('cat-opening-b','Opening balance','OPENING_BALANCE',NULL,1)")
        raw.execSQL("INSERT INTO category VALUES ('cat-food','Food','EXPENSE',NULL,1)")
        // References to the non-canonical duplicates must survive untouched.
        raw.execSQL(
            "INSERT INTO ledger_event VALUES ('ev-1','2026-12-01',1000,'OPENING_BALANCE','g-1',NULL,NULL,'MANUAL',0,0,0)",
        )
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-1','ev-1','acc-cash',NULL,100000,'EGP')")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-2','ev-1',NULL,'cat-opening-b',-100000,'EGP')")
        raw.execSQL(
            "INSERT INTO ledger_event VALUES ('ev-2','2026-12-02',2000,'OPENING_BALANCE','g-2',NULL,NULL,'MANUAL',1,0,0)",
        )
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-3','ev-2',NULL,'cat-opening-c',-50000,'EGP')")
        val categoriesBefore = dump(raw, "category")
        val legsBefore = dump(raw, "ledger_leg")
        assertEquals(4, categoriesBefore.size)
        assertEquals(3, legsBefore.size)
        raw.version = 8
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates 9.json identity hash against the migrated file
            // Every original category row survives column for column; the only change is the new key.
            val categoriesAfter = dumpRoom(db, "category")
                .map { it.replace(Regex("\\|system_key=.*$"), "") }
            assertEquals(categoriesBefore, categoriesAfter, "no category row may be deleted or rewritten")
            assertEquals(4, categoriesAfter.size, "no category row may be dropped")
            val categories = db.categoryDao().all()
            val systemKeys = categories.filter { it.systemKey != null }
            assertEquals(1, systemKeys.size, "exactly one canonical opening-balance category")
            assertEquals("cat-opening-a", systemKeys.single().id, "the lowest id is the canonical row")
            assertEquals(CategoryEntity.OPENING_BALANCE_SYSTEM_KEY, systemKeys.single().systemKey)
            val untouched = categories.filter { it.systemKey == null }.map { it.id }.sorted()
            assertEquals(listOf("cat-food", "cat-opening-b", "cat-opening-c"), untouched)
            assertEquals(legsBefore, dumpRoom(db, "ledger_leg"), "no ledger reference may be rewritten")
            // The invariant belongs to the database, not to a caller.
            assertFailsWith<android.database.sqlite.SQLiteConstraintException> {
                db.openHelper.writableDatabase.execSQL(
                    "UPDATE `category` SET `system_key` = 'opening_balance' WHERE `id` = 'cat-opening-b'",
                )
            }
            assertNull(db.categoryDao().all().first { it.id == "cat-opening-b" }.systemKey)
            db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        } finally {
            db.close()
            path.delete()
        }
    }

    @Test
    fun `v8 with no opening category migrates with an empty system key`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val empty = "migration-v8-to-v9-empty.db"
        val path = context.getDatabasePath(empty)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV8(path)
        raw.execSQL("INSERT INTO category VALUES ('cat-food','Food','EXPENSE',NULL,1)")
        raw.version = 8
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, empty)
            .addMigrations(MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase
            val categories = db.categoryDao().all()
            assertEquals(1, categories.size)
            assertTrue(categories.all { it.systemKey == null })
        } finally {
            db.close()
            path.delete()
        }
    }
}
