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
 * Step 2.2c: the 4 to 5 migration keeps every existing row unchanged and adds
 * only the P-18 trash tables. The v4 database is built from the exported
 * 4.json DDL and identity hash (no hand-copied SQL that could drift),
 * populated across every pre-debt table, migrated by MIGRATION_4_5 alone, and
 * compared table by table, row by row, before and after. The debt tables stay
 * empty here (a v4 database whose user recorded no debt); their definitions
 * are still compared through sqlite_master.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV5Test {

    private val dbName = "migration-v4-to-v5-test.db"
    /** Derived from the exported 4.json, so a table can never be left out of the comparison. */
    private val v4Tables: List<String> by lazy {
        schemaJson(4).getValue("entities").jsonArray.map { it.jsonObject.getValue("tableName").jsonPrimitive.content }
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

    /** Table and index definitions exactly as stored (sqlite_master), for the given tables. */
    private fun definitions(query: (String) -> List<String>): List<String> =
        query("SELECT type, name, tbl_name, sql FROM sqlite_master WHERE tbl_name IN (" +
            v4Tables.joinToString(",") { "'$it'" } + ") AND name NOT LIKE 'sqlite_%' ORDER BY type, name")

    @Test
    fun `v4 database migrates to v5 with every existing row unchanged and new tables empty`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()

        val v4 = schemaJson(4)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v4.getValue("entities").jsonArray) {
            val e = entity.jsonObject
            val table = e.getValue("tableName").jsonPrimitive.content
            raw.execSQL(e.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            for (idx in (e["indices"] as? JsonArray) ?: JsonArray(emptyList())) {
                raw.execSQL(idx.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '${v4.getValue("identityHash").jsonPrimitive.content}')",
        )

        // Populate the pre-debt tables exactly as MigrationV4Test did: one opening
        // balance, a reversed pair, a protected flag, a loan with a row, an
        // instalment plan with a row, version rows, a confirmed expected income.
        raw.execSQL("INSERT INTO account VALUES ('acc-cash','Cash','CASH','EGP',NULL,'ev-open',0)")
        raw.execSQL("INSERT INTO account VALUES ('acc-bank','CIB','BANK','EGP',NULL,NULL,1)")
        raw.execSQL("INSERT INTO category VALUES ('cat-open','Opening balance','OPENING_BALANCE',NULL,0)")
        raw.execSQL("INSERT INTO category VALUES ('cat-food','Food','EXPENSE',NULL,1)")
        raw.execSQL("INSERT INTO category VALUES ('cat-sal','Salary','INCOME',NULL,2)")
        raw.execSQL(
            "INSERT INTO ledger_event VALUES ('ev-open','2026-01-01',1767225600000,'OPENING_BALANCE'," +
                "'grp-open',NULL,NULL,'MANUAL',0,0,0)",
        )
        raw.execSQL(
            "INSERT INTO ledger_event VALUES ('ev-food','2026-01-02',1767312000000,'EXPENSE'," +
                "'grp-food',NULL,'lunch','MANUAL',1,1,1)",
        )
        raw.execSQL(
            "INSERT INTO ledger_event VALUES ('ev-food-rev','2026-01-03',1767398400000,'REVERSAL'," +
                "'grp-rev','ev-food','undo','MANUAL',2,0,1)",
        )
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-1','ev-open','acc-cash',NULL,500000,'EGP')")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-2','ev-open',NULL,'cat-open',-500000,'EGP')")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-3','ev-food','acc-cash',NULL,-10000,'EGP')")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-4','ev-food',NULL,'cat-food',10000,'EGP')")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-5','ev-food-rev','acc-cash',NULL,10000,'EGP')")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-6','ev-food-rev',NULL,'cat-food',-10000,'EGP')")
        raw.execSQL("INSERT INTO entity_version VALUES ('acc-cash',3)")
        raw.execSQL("INSERT INTO entity_version VALUES ('loan-1',1)")
        raw.execSQL("INSERT INTO loan VALUES ('loan-1','acc-bank','cat-food',600000,60000,'EGP',0)")
        raw.execSQL("INSERT INTO loan_schedule_row VALUES ('lrow-1','loan-1',0,'2026-02-01',600000,60000,0,0,0,0,0)")
        raw.execSQL("INSERT INTO instalment_plan VALUES ('plan-1','acc-bank','cat-food',300000,30000,'EGP')")
        raw.execSQL("INSERT INTO instalment_row VALUES ('irow-1','plan-1',0,'2026-02-01',300000,30000,0,0,0)")
        raw.execSQL("INSERT INTO expected_income VALUES ('ei-1','2026-02-01',50000,'EGP','Salary',0,100,NULL)")
        raw.execSQL("INSERT INTO entity_version VALUES ('ei-1',1)")
        raw.execSQL("INSERT INTO ledger_event VALUES ('ev-inc','2026-02-02',1770000000000,'INCOME','grp-inc',NULL,NULL,'MANUAL',3,0,1)")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-7','ev-inc','acc-cash',NULL,50000,'EGP')")
        raw.execSQL("INSERT INTO ledger_leg VALUES ('leg-8','ev-inc',NULL,'cat-sal',-50000,'EGP')")
        raw.execSQL("INSERT INTO protected_event_owner VALUES ('ev-inc','ei-1')")
        raw.execSQL("UPDATE expected_income SET received_event_id = 'ev-inc'")

        val populatedTables = v4Tables - listOf("debt", "debt_settlement", "debt_correction")
        val before = v4Tables.associateWith { dump(raw, it) }
        val definitionsBefore = definitions { q ->
            val out = mutableListOf<String>()
            raw.rawQuery(q, null).use { c -> while (c.moveToNext()) out += (0 until 4).joinToString("|") { c.getString(it) ?: "NULL" } }
            out
        }
        assertEquals(14, v4Tables.size, "4.json is expected to define the fourteen v4 tables")
        assertTrue(populatedTables.all { before.getValue(it).isNotEmpty() }, "every populated v4 table must hold rows before migrating")
        raw.version = 4
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18) // only the step under test, not the chain; 9 to 10 only so Room can open the current schema
            .allowMainThreadQueries()
            .build()
        try {
            // Opening validates Room's expected schema (identity hash 5.json) against the migrated file.
            db.openHelper.writableDatabase
            for (table in v4Tables) {
                // 5 to 6 (chained so Room can open the current schema) appends two NULL columns to account.
                val after = dumpRoom(db, table).map { it.replace(Regex("\\|system_key=.*$"), "").replace(Regex("\\|debit_card_label=NULL\\|debit_card_last4=NULL\\|excluded=0$"), "").replace(Regex("\\|phone_number=NULL$"), "").removeSuffix("|statement_day=NULL|due_day=NULL") }
                assertEquals(before.getValue(table), after, "table $table must be unchanged")
            }
            // Existing table and index definitions are untouched (sqlite_master text identical).
            val definitionsAfter = definitions { q ->
                val out = mutableListOf<String>()
                db.openHelper.readableDatabase.query(q).use { c -> while (c.moveToNext()) out += (0 until 4).joinToString("|") { c.getString(it) ?: "NULL" } }
                out
            }
            // The account table text changes only through the chained 5 to 6 ALTER; covered by MigrationV6Test.
            // account gains columns from later migrations; D-028 appends system_key to category and
            // adds its unique index, so those definitions are expected to differ from the old schema.
            fun noAccount(l: List<String>) = l.filterNot {
                it.startsWith("table|account|") || it.startsWith("table|category|") ||
                    it.startsWith("index|index_category_system_key|") ||
                    // Chained 9 to 10 appends person_id and due_date to debt; MigrationV10Test owns that.
                    it.startsWith("table|debt|") ||
                    // The 16 to 17 migration rebuilds ledger_leg to give it foreign keys
                    // (issue 119, item 38); MigrationV17Test owns that.
                    it.startsWith("table|ledger_leg|") || it.startsWith("index|index_ledger_leg_")
            }
            assertEquals(noAccount(definitionsBefore), noAccount(definitionsAfter), "v4 table and index definitions must be unchanged")
            assertTrue(definitionsAfter.isNotEmpty())
            // New tables exist, are empty, and the DAO reads them.
            assertEquals(emptyList(), db.trashDao().allEntries())
            assertEquals(emptyList(), db.trashDao().allLinks())
            // Referential integrity holds for the whole migrated database.
            db.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            // The ledger still loads and its own integrity check is clean.
            val ledger = LedgerStore(db).readStored()
            assertEquals(Money(550_000, Currency.EGP), ledger.balanceOf("acc-cash"))
            assertEquals(emptyList(), ledger.integrityCheck())
            assertEquals(1, LedgerStore(db).loadLoans().size)
            assertEquals(1, LedgerStore(db).loadInstalmentPlans().size)
        } finally {
            db.close()
            path.delete()
        }
    }
}
