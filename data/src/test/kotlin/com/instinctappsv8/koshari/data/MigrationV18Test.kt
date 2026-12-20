package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.YearMonth
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV18Test {

    private val dbName = "migration-v17-to-v18-test.db"

    private fun schemaJson(version: Int) = Json.parseToJsonElement(
        File("schemas/com.instinctappsv8.koshari.data.KoshariDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun openV17(path: File): SQLiteDatabase {
        val v17 = schemaJson(17)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v17.getValue("entities").jsonArray) {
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
                v17.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    /**
     * The same fixture read the way the app reads it. The rows prove the migration wrote the right
     * columns; this proves the production reader resolves them into the budgets a month is reported
     * with, which is what the hand check on #424 verified and never pinned.
     */
    @Test
    fun `the migrated budgets resolve through the production reader`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        openV17(path).use { raw ->
            raw.execSQL("INSERT INTO category (id, name, kind, counts_as_spending, sort_order) VALUES ('food', 'Food', 'EXPENSE', 1, 0), ('travel', 'Travel', 'EXPENSE', 1, 0)")
            raw.execSQL("INSERT INTO budget VALUES ('food', 300000, 'EGP', 1, '2026-11'), ('travel', 80000, 'EGP', 0, '2026-12')")
            raw.version = 17
        }
        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_17_18).allowMainThreadQueries().build()
        try {
            val histories = LedgerStore(db).loadBudgetHistories()
            val food = histories.single { it.categoryId == "food" }
            val travel = histories.single { it.categoryId == "travel" }

            assertEquals(300000L, food.inForce(YearMonth.of(2026, 11))!!.limit.minor)
            assertNull(travel.inForce(YearMonth.of(2026, 11)))
            assertEquals(80000L, travel.inForce(YearMonth.of(2026, 12))!!.limit.minor)
        } finally {
            db.close()
            path.delete()
        }
    }

    @Test
    fun `v17 budgets become one set entry each without changing their start months`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        openV17(path).use { raw ->
            raw.execSQL("INSERT INTO category (id, name, kind, counts_as_spending, sort_order) VALUES ('food', 'Food', 'EXPENSE', 1, 0), ('travel', 'Travel', 'EXPENSE', 1, 0)")
            raw.execSQL("INSERT INTO budget VALUES ('food', 300000, 'EGP', 1, '2026-11'), ('travel', 80000, 'EGP', 0, '2026-12')")
            raw.version = 17
        }
        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_17_18).allowMainThreadQueries().build()
        try {
            val rows = db.budgetEntryDao().all()
            assertEquals(listOf("food", "travel"), rows.map { it.categoryId })
            assertEquals(listOf("2026-11", "2026-12"), rows.map { it.effectiveMonth })
            assertEquals(listOf(300000L, 80000L), rows.map { it.limitMinor })
            assertEquals(listOf(1, 0), rows.map { it.rollover })
            assertEquals(listOf("EGP", "EGP"), rows.map { it.currency })
            assertEquals(listOf(KIND_SET, KIND_SET), rows.map { it.kind })
        } finally {
            db.close()
            path.delete()
        }
    }
}
