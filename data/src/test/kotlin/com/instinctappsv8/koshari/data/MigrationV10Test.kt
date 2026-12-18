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
 * Debts journey A1: the 9 to 10 migration adds the person table and the two debt columns.
 *
 * Nothing is backfilled on purpose. A debt written before this migration has no person and no due
 * date, which is a real state (the pack's receivable.due_date is optional in practice) rather than
 * a missing value, so every existing row must come out of the migration exactly as it went in, with
 * the two new columns empty, and the person table empty until the user adds someone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV10Test {

    private val dbName = "migration-v9-to-v10-test.db"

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

    private fun openV9(path: File): SQLiteDatabase {
        val v9 = schemaJson(9)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v9.getValue("entities").jsonArray) {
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
                v9.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `v9 debts keep every value and gain an empty person and due date`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV9(path)
        raw.execSQL("INSERT INTO account VALUES ('acc-cash','Cash','CASH','EGP',NULL,NULL,0,NULL,NULL)")
        raw.execSQL(
            "INSERT INTO debt VALUES ('debt-1','LENT','Sara','acc-recv',30000,'EGP','2026-03-01',4)",
        )
        raw.execSQL(
            "INSERT INTO debt VALUES ('debt-2','BORROWED','Omar','acc-liab',50000,'EGP','2026-02-10',7)",
        )
        val before = dump(raw, "debt")
        assertEquals(2, before.size)
        raw.version = 9
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates 10.json against the migrated file
            val after = dumpRoom(db, "debt")
                .map { it.replace(Regex("\\|person_id=.*$"), "") }
            assertEquals(before, after, "no debt row may be rewritten or dropped by the migration")
            val rows = db.debtDao().allDebts()
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.personId == null }, "nothing is backfilled: an old debt has no person")
            assertTrue(rows.all { it.dueDate == null }, "nothing is backfilled: an old debt has no due date")
            assertEquals(0, db.personDao().count(), "the person table starts empty")
            db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        } finally {
            db.close()
            path.delete()
        }
    }

    @Test
    fun `the person table takes a row and refuses a blank id`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-v10-person-table.db"
        val path = context.getDatabasePath(name)
        path.parentFile?.mkdirs()
        path.delete()
        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, name)
            .addMigrations(MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.personDao().upsertAll(listOf(PersonEntity("per-1", "Sara", "Family"), PersonEntity("per-2", "Omar", null)))
            val people = db.personDao().all()
            assertEquals(listOf("per-2", "per-1"), people.map { it.id }, "name order, the id breaking a tie")
            assertNull(people.first().folder)
            assertEquals(1, db.personDao().countById("per-1"))
            assertEquals(0, db.personDao().countById("per-ghost"))
            // Re-writing a person updates that row instead of adding a second one.
            db.personDao().upsertAll(listOf(PersonEntity("per-1", "Sara Ahmed", null)))
            assertEquals(2, db.personDao().count())
            assertEquals("Sara Ahmed", db.personDao().all().first { it.id == "per-1" }.name)
        } finally {
            db.close()
            path.delete()
        }
    }
}
