package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
 * F-040: the 15 to 16 migration adds colour, icon and order to the category table, and changes
 * nothing else.
 *
 * The v15 file is built from the committed 11.json plus the DDL this chain already carries, the way
 * MigrationV15Test builds a v14 file. What matters here is that a category the user already had
 * comes through with every value it had, and that the three new columns read as "no colour, no
 * icon, seed order" rather than as anything that would repaint or reorder the tree on upgrade.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MigrationV16Test {

    private val dbName = "migration-v15-to-v16-test.db"

    private fun schemaJson(version: Int) = Json.parseToJsonElement(
        File("schemas/com.instinctappsv8.koshari.data.KoshariDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun openV15(path: File): SQLiteDatabase {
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
        // The 11 -> 12, 12 -> 13, 13 -> 14 and 14 -> 15 DDL, applied the way those migrations apply it.
        raw.execSQL("ALTER TABLE `issued_statement` ADD COLUMN `owed_at_closing_minor` INTEGER DEFAULT NULL")
        raw.execSQL("ALTER TABLE `account` ADD COLUMN `debit_card_label` TEXT DEFAULT NULL")
        raw.execSQL("ALTER TABLE `account` ADD COLUMN `debit_card_last4` TEXT DEFAULT NULL")
        raw.execSQL("ALTER TABLE `account` ADD COLUMN `excluded` INTEGER NOT NULL DEFAULT 0")
        raw.execSQL(
            "CREATE TABLE IF NOT EXISTS `budget` (`category_id` TEXT NOT NULL, `limit_minor` INTEGER NOT NULL, " +
                "`currency` TEXT NOT NULL, `rollover` INTEGER NOT NULL, `start_month` TEXT NOT NULL, " +
                "PRIMARY KEY(`category_id`), FOREIGN KEY(`category_id`) REFERENCES `category`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        raw.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        raw.execSQL(
            "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '" +
                v11.getValue("identityHash").jsonPrimitive.content + "')",
        )
        return raw
    }

    @Test
    fun `a v15 database gains three category columns and keeps every value it had`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val path = context.getDatabasePath(dbName)
        path.parentFile?.mkdirs()
        path.delete()
        val raw = openV15(path)
        raw.execSQL("INSERT INTO category VALUES ('cat-food','Food','EXPENSE',NULL,1,NULL)")
        raw.execSQL("INSERT INTO category VALUES ('cat-market','Market','EXPENSE','cat-food',1,NULL)")
        raw.execSQL("INSERT INTO category VALUES ('cat-open','Opening balance','OPENING_BALANCE',NULL,0,'opening_balance')")
        raw.version = 15
        raw.close()

        val db = Room.databaseBuilder(context, KoshariDatabase::class.java, dbName)
            .addMigrations(MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18)
            .allowMainThreadQueries()
            .build()
        try {
            db.openHelper.writableDatabase // validates the compiled schema against the migrated file

            val food = db.categoryDao().all().single { it.id == "cat-food" }
            assertEquals("Food", food.name)
            assertEquals("EXPENSE", food.kind)
            assertNull(food.parentId)
            assertEquals(true, food.countsAsSpending)
            assertNull(food.systemKey)
            // F-040: no colour and no icon mean "the kind's default", and 0 means "seed order, ties
            // by name", so an upgraded ledger looks and reads exactly as it did before the upgrade.
            assertNull(food.colour)
            assertNull(food.icon)
            assertEquals(0, food.sortOrder)

            // The sub-category keeps its parent: the tree the user had is the tree they get.
            val market = db.categoryDao().all().single { it.id == "cat-market" }
            assertEquals("cat-food", market.parentId)
            assertNull(market.colour)
            assertEquals(0, market.sortOrder)

            // The system-owned category keeps its key, so D-028's unique index still sees one row.
            val opening = db.categoryDao().all().single { it.id == "cat-open" }
            assertEquals(CategoryEntity.OPENING_BALANCE_SYSTEM_KEY, opening.systemKey)

            // And the migrated file takes a colour and an order, which is what the migration adds.
            db.categoryDao().upsertAll(
                listOf(food.copy(colour = "#1B5E9E", icon = "basket", sortOrder = 3)),
            )
            val updated = db.categoryDao().all().single { it.id == "cat-food" }
            assertEquals("#1B5E9E", updated.colour)
            assertEquals("basket", updated.icon)
            assertEquals(3, updated.sortOrder)
            // The row it did not touch is untouched.
            assertEquals(0, db.categoryDao().all().single { it.id == "cat-market" }.sortOrder)
        } finally {
            db.close()
            path.delete()
        }
    }
}
