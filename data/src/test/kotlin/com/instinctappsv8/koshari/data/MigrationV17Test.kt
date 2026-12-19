package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
 * Issue 119, item 38: the 16 to 17 migration rebuilds `ledger_leg` with foreign keys to the account
 * and the category a leg names.
 *
 * What matters here is that a leg the user already had comes through with every value it had, and
 * that a leg naming an account the database does not hold can no longer be written.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV17Test {

    private val dbName = "migration-v16-to-v17-test.db"

    private fun schemaJson(version: Int) = Json.parseToJsonElement(
        File("schemas/com.instinctappsv8.koshari.data.KoshariDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun openV16(path: File): SQLiteDatabase {
        val v16 = schemaJson(16)
        val raw = SQLiteDatabase.openOrCreateDatabase(path, null)
        for (entity in v16.getValue("entities").jsonArray) {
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
                v16.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `a v16 leg comes through and a leg naming a missing account is refused`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV16(path)
        raw.execSQL(
            "INSERT INTO account (id, name, kind, currency, archived, excluded) " +
                "VALUES ('acc-cash','Cash','CASH','EGP',0,0)",
        )
        raw.execSQL(
            "INSERT INTO category (id, name, kind, counts_as_spending, sort_order) " +
                "VALUES ('cat-food','Food','EXPENSE',1,0)",
        )
        raw.execSQL(
            "INSERT INTO ledger_event (id, effective_date, created_at, kind, group_id, source, seq, reversed, non_reversible) " +
                "VALUES ('ev-1','2027-01-05',1,'EXPENSE','g-1','USER',0,0,0)",
        )
        raw.execSQL(
            "INSERT INTO ledger_leg (id, event_id, account_id, category_id, amount_minor, currency) " +
                "VALUES ('leg-1','ev-1','acc-cash',NULL,-9000,'EGP')",
        )
        raw.execSQL(
            "INSERT INTO ledger_leg (id, event_id, account_id, category_id, amount_minor, currency) " +
                "VALUES ('leg-2','ev-1',NULL,'cat-food',9000,'EGP')",
        )
        raw.version = 16
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            val writable = db.openHelper.writableDatabase // validates the compiled schema against the migrated file

            // Both legs survived the rebuild with their values and their sides intact.
            assertEquals(1, db.eventDao().allEvents().size)
            val legs = db.eventDao().allLegs()
            assertEquals(listOf("leg-1", "leg-2"), legs.map { it.id }.sorted())
            assertEquals(-9000L, legs.single { it.id == "leg-1" }.amountMinor)
            assertEquals("cat-food", legs.single { it.id == "leg-2" }.categoryId)

            // And the constraint the migration exists for: a leg naming an account that is not
            // there cannot be written, whatever wrote it.
            assertFailsWith<SQLiteConstraintException> {
                writable.execSQL(
                    "INSERT INTO ledger_leg (id, event_id, account_id, category_id, amount_minor, currency) " +
                        "VALUES ('leg-3','ev-1','acc-missing',NULL,-100,'EGP')",
                )
            }
            assertFailsWith<SQLiteConstraintException> {
                writable.execSQL(
                    "INSERT INTO ledger_leg (id, event_id, account_id, category_id, amount_minor, currency) " +
                        "VALUES ('leg-4','ev-1',NULL,'cat-missing',100,'EGP')",
                )
            }
        } finally {
            db.close()
        }
    }
}
