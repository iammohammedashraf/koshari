package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.IssuedStatement
import java.io.File
import java.time.LocalDate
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
 * DIR-08: the 11 to 12 migration adds the issued statement's stored amount.
 *
 * Nothing is backfilled on purpose. A statement issued before this migration has no stored amount,
 * and the only figure available now would be derived from the ledger as it stands today, which is
 * not what that statement said when it was issued. Writing it in would manufacture a historical
 * claim out of later data, so the column stays empty for those rows and every value they already
 * carry comes out of the migration unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV12Test {

    private val dbName = "migration-v11-to-v12-test.db"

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

    private fun openV11(path: File): SQLiteDatabase {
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
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '" +
                v11.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `an issued statement keeps every value it had and gains an empty amount`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV11(path)
        raw.execSQL("INSERT INTO account VALUES ('acc-card','Visa','CARD','EGP',500000,'ev-1',0,5,25,'01000000000')")
        raw.execSQL(
            "INSERT INTO issued_statement VALUES ('acc-card','2027-01-15',15,5,'2027-02-05',1767225600000)",
        )
        raw.version = 11
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates the compiled schema against the migrated file
            val row = db.issuedStatementDao().find("acc-card", "2027-01-15")
            assertTrue(row != null, "the issued statement survives the migration")
            assertEquals(15, row!!.statementDay)
            assertEquals(5, row.dueDay)
            assertEquals("2027-02-05", row.dueDate)
            assertEquals(1767225600000L, row.issuedAt)
            assertNull(row.owedAtClosingMinor, "nothing is backfilled: an old statement has no stored amount")
            val sqlite = db.openHelper.readableDatabase
            sqlite.query("PRAGMA table_info(`issued_statement`)").use { c ->
                val cols = mutableListOf<String>()
                while (c.moveToNext()) cols += c.getString(1)
                assertTrue("owed_at_closing_minor" in cols, "the migration adds the column")
            }
            // And a statement issued after the migration goes through the store the app uses, so
            // the save path is exercised rather than the DAO sitting under it.
            val store = LedgerStore(db)
            store.saveIssuedStatement(
                IssuedStatement(
                    accountId = "acc-card",
                    closing = LocalDate.parse("2027-02-15"),
                    statementDay = 15,
                    dueDay = 5,
                    dueDate = LocalDate.parse("2027-03-05"),
                    issuedAtUtcMs = 1767225600001L,
                    // Nothing is owed on this ledger, and the store refuses an amount the
                    // committed ledger disagrees with, so the figure the ledger gives is zero.
                    owedAtClosing = Money(0L, Currency.EGP),
                ),
            )
            assertEquals(
                0L,
                store.loadIssuedStatement("acc-card", LocalDate.parse("2027-02-15"))?.owedAtClosing?.minor,
            )
        } finally {
            db.close()
        }
    }
}
