package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Budget
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-049 (F-042): a budget is stored, replaced, removed and carried in a backup, and every one of
 * those is checked against the real store rather than a fake.
 *
 * A budget row is one category's limit for calendar months, so the cases here are about the row
 * itself: that it keeps its limit, its roll-over flag and its start month across a close and
 * reopen; that a second save on the same category replaces rather than duplicates it; that a
 * removal takes only that category's budget; that the foreign key refuses a budget on a category
 * the ledger does not have; and that a backup carries budgets only when its group is asked for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BudgetPersistenceTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "budget-persistence-test.db"
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val transport = Category("cat-transport", "Transport", CategoryKind.EXPENSE)
    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)
    private var db: KoshariDatabase? = null

    private fun open(): Pair<KoshariDatabase, LedgerStore> {
        val d = Room.databaseBuilder(ctx, KoshariDatabase::class.java, dbName).allowMainThreadQueries().build()
        db = d
        return d to LedgerStore(d)
    }

    @Before fun clean() { ctx.deleteDatabase(dbName) }
    @After fun tearDown() { db?.close(); ctx.deleteDatabase(dbName) }

    /** The ledger a budget points into: one cash account and two expense categories. */
    private fun seed(store: LedgerStore) {
        val ledger = Ledger(
            accounts = listOf(cash).associateBy { it.id },
            categories = listOf(opening, food, transport).associateBy { it.id },
        )
        val ev = ledger.postOpeningBalance(cash.id, egp("20000.00"), opening.id, LocalDate.of(2026, 1, 1), t0.minusSeconds(86400))
        store.saveAccounts(listOf(cash), mapOf(cash.id to ev.id))
        store.saveCategories(listOf(opening, food, transport))
        store.savePosting(ledger, -1)
    }

    @Test
    fun `a budget keeps every value it had across a close and reopen`() {
        open().let { (_, store) ->
            seed(store)
            store.appendBudgetEntry(food.id, Budget(food.id, limit = egp("3000.00"), rollover = true, startMonth = YearMonth.of(2026, 12)))
        }
        db?.close()

        val (_, store) = open()
        val stored = store.loadBudgetHistories().single().inForce(YearMonth.of(2026, 12))!!
        assertEquals(food.id, stored.categoryId)
        assertEquals(egp("3000.00"), stored.limit)
        assertEquals(Currency.EGP, stored.limit.currency)
        assertTrue(stored.rollover, "the roll-over flag is stored, not recomputed")
        assertEquals(YearMonth.of(2026, 12), stored.startMonth, "the start month is what carries the carry")
    }

    @Test
    fun `a same month edit appends and the last entry is in force`() {
        val (database, store) = open()
        seed(store)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        store.appendBudgetEntry(food.id, Budget(food.id, egp("2500.00"), rollover = true, startMonth = YearMonth.of(2026, 12)))

        assertEquals(2, database.budgetEntryDao().count())
        val entries = store.loadBudgetHistories().single().entries
        assertEquals(listOf(egp("3000.00"), egp("2500.00")), entries.filterIsInstance<Budget>().map { it.limit })
        val stored = store.loadBudgetHistories().single().inForce(YearMonth.of(2026, 12))!!
        assertEquals(egp("2500.00"), stored.limit)
        assertTrue(stored.rollover)
    }

    @Test
    fun `removing one budget leaves the other categories' budgets alone`() {
        val (database, store) = open()
        seed(store)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        store.appendBudgetEntry(transport.id, Budget(transport.id, egp("800.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        assertEquals(2, database.budgetEntryDao().count())

        val jan = YearMonth.of(2027, 1)
        store.appendBudgetEntry(food.id, com.instinctappsv8.koshari.plans.BudgetEnd(jan))

        val histories = store.loadBudgetHistories()
        assertEquals(listOf(transport.id), histories.mapNotNull { it.inForce(jan)?.categoryId })
        assertEquals(egp("3000.00"), histories.single { it.categoryId == food.id }.inForce(jan.minusMonths(1))?.limit)
        assertEquals(3, database.budgetEntryDao().count())
        // The category a budget was removed from is untouched: a budget is not a posting.
        assertTrue(database.categoryDao().all().any { it.id == food.id })
    }

    @Test
    fun `a budget on a category the ledger does not have is refused`() {
        val (database, store) = open()
        seed(store)
        assertFailsWith<SQLiteConstraintException> {
            store.appendBudgetEntry("cat-not-there", Budget("cat-not-there", egp("100.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        }
        assertEquals(0, database.budgetEntryDao().count())
    }

    @Test
    fun `a backup carries budgets when their group is chosen and brings them back`() {
        val (source, store) = open()
        seed(store)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("3000.00"), rollover = true, startMonth = YearMonth.of(2026, 12)))

        val january = YearMonth.of(2027, 1)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("2400"), true, january))
        val february = january.plusMonths(1)
        store.appendBudgetEntry(food.id, com.instinctappsv8.koshari.plans.BudgetEnd(february))
        val march = february.plusMonths(1)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("2000"), false, march))
        store.appendBudgetEntry(food.id, com.instinctappsv8.koshari.plans.BudgetCancel(march))
        val before = store.loadBudgetHistories()

        val text = KoshariBackup.export(
            source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L, passphrase = null,
            groups = setOf(KoshariBackup.Group.BUDGETS),
        )
        source.close()

        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        KoshariBackup.restore(text, null, target)
        val histories = LedgerStore(target).loadBudgetHistories()
        assertEquals(before, histories)
        assertEquals(egp("2400"), histories.single().inForce(january)?.limit)
        assertEquals(null, histories.single().inForce(february))
        assertEquals(null, histories.single().inForce(march))
        val restored = LedgerStore(target).loadBudgetHistories().single().inForce(YearMonth.of(2026, 12))!!
        assertEquals(food.id, restored.categoryId)
        assertEquals(egp("3000.00"), restored.limit)
        assertTrue(restored.rollover)
        assertEquals(YearMonth.of(2026, 12), restored.startMonth)
        target.close()
    }

    @Test
    fun `a backup without the budgets group leaves them out`() {
        val (source, store) = open()
        seed(store)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        val text = KoshariBackup.export(
            source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L, passphrase = null,
            groups = setOf(KoshariBackup.Group.PLANS),
        )
        source.close()

        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        KoshariBackup.restore(text, null, target)
        assertEquals(0, target.budgetEntryDao().count(), "a group that was not chosen is not in the file")
        target.close()
    }

    @Test
    fun `a container that claims an older schema while carrying budgets is refused`() {
        val (source, store) = open()
        seed(store)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        val text = KoshariBackup.export(source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L)
        source.close()

        // A file that says it is from before budgets existed, but still holds a budget row.
        val older = text.replace(
            "\"dbVersion\":${KoshariDatabase.DB_VERSION}",
            "\"dbVersion\":14",
        )
        assertTrue(older != text, "the export names the current schema version")

        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(older, null, target)
        }
        assertTrue(failure.message!!.contains("budget data"), failure.message!!)
        assertEquals(0, target.budgetEntryDao().count(), "a refused restore writes nothing")
        target.close()
    }

    private fun sha(text: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * Re-signs an edited payload with an honest hash, so only the content checks can reject it: the
     * point of the two refusals below is that a file which passes the checksum still cannot install a
     * budget the app could not have written.
     */
    private fun rewrap(backup: String, edit: (JsonObject) -> JsonObject): String {
        val json = Json { }
        val container = json.parseToJsonElement(backup).jsonObject
        val payload = edit(container.getValue("payload").jsonObject)
        val text = json.encodeToString(JsonObject.serializer(), payload)
        val rewritten = container + ("payload" to payload) + ("payloadSha256" to JsonPrimitive(sha(text)))
        return json.encodeToString(JsonObject.serializer(), JsonObject(rewritten))
    }

    @Test
    fun `a restore refuses a budget on a category that cannot be budgeted`() {
        val (source, store) = open()
        seed(store)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        val text = KoshariBackup.export(source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L)
        source.close()

        // A checksum-valid file whose budget points at the opening-balance category: the foreign key
        // accepts it, and every read of the budgets screen would then fail.
        val tampered = rewrap(text) { payload ->
            JsonObject(
                payload.toMutableMap().also { p ->
                    p["budgetEntries"] = kotlinx.serialization.json.JsonArray(
                        p.getValue("budgetEntries").jsonArray.map { row ->
                            JsonObject(row.jsonObject.toMutableMap().also { it["categoryId"] = JsonPrimitive(opening.id) })
                        },
                    )
                },
            )
        }
        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(tampered, null, target)
        }
        assertTrue(failure.message!!.contains("cannot be budgeted"), failure.message!!)
        assertNothingWritten(target)
        target.close()
    }

    @Test
    fun `a restore refuses a budget whose rollover flag is not a flag`() {
        val (source, store) = open()
        seed(store)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        val text = KoshariBackup.export(source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L)
        source.close()

        val tampered = rewrap(text) { payload ->
            JsonObject(
                payload.toMutableMap().also { p ->
                    p["budgetEntries"] = kotlinx.serialization.json.JsonArray(
                        p.getValue("budgetEntries").jsonArray.map { row ->
                            JsonObject(row.jsonObject.toMutableMap().also { it["rollover"] = JsonPrimitive(2) })
                        },
                    )
                },
            )
        }
        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(tampered, null, target)
        }
        assertTrue(failure.message!!.contains("rollover 2"), failure.message!!)
        assertNothingWritten(target)
        target.close()
    }

    @Test
    fun `a legacy version 2 backup restores the old budget from its start month`() {
        val (source, store) = open()
        seed(store)
        val text = KoshariBackup.export(source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L)
        source.close()
        val legacy = rewrap(text) { payload ->
            val budgets = Json.parseToJsonElement(
                """[{"categoryId":"${food.id}","limitMinor":300000,"currency":"EGP","rollover":1,"startMonth":"2026-11"}]""",
            )
            JsonObject(payload + ("budgets" to budgets))
        }.replace("\"dbVersion\":${KoshariDatabase.DB_VERSION}", "\"dbVersion\":17")
            .replace("\"format\":${KoshariBackup.FORMAT_VERSION}", "\"format\":2")
        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java).allowMainThreadQueries().build()
        try {
            KoshariBackup.restore(legacy, null, target)
            val history = LedgerStore(target).loadBudgetHistories().single()
            assertEquals(1, history.entries.size)
            assertEquals(egp("3000"), history.inForce(YearMonth.of(2026, 11))?.limit)
            assertEquals(null, history.inForce(YearMonth.of(2026, 10)))
        } finally {
            target.close()
        }
    }

    @Test
    fun `restore keeps a removal when the replacement in the same month was cancelled`() {
        val (source, store) = open()
        seed(store)
        val dec = YearMonth.of(2026, 12)
        val nov = dec.minusMonths(1)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("1000"), true, nov))
        store.appendBudgetEntry(food.id, com.instinctappsv8.koshari.plans.BudgetEnd(dec))
        store.appendBudgetEntry(food.id, Budget(food.id, egp("2000"), true, dec))
        store.appendBudgetEntry(food.id, com.instinctappsv8.koshari.plans.BudgetCancel(dec))
        val text = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java).allowMainThreadQueries().build()
        try {
            KoshariBackup.restore(text, null, target)
            val statuses = com.instinctappsv8.koshari.domain.ListBudgetStatuses(LedgerStore(target))
            assertEquals(egp("1000"), statuses(nov).single().status.limit)
            assertEquals(emptyList(), statuses(dec))
            assertEquals(emptyList(), statuses(dec.plusMonths(1)))
        } finally {
            target.close()
        }
    }

    @Test
    fun `large restored ordering markers cannot exhaust subsequent budget writes`() {
        val (source, store) = open()
        seed(store)
        val dec = YearMonth.of(2026, 12)
        store.appendBudgetEntry(food.id, Budget(food.id, egp("3000"), false, dec))
        store.appendBudgetEntry(food.id, Budget(food.id, egp("2500"), true, dec))
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val updated = rewrap(backup) { payload ->
            val rows = payload.getValue("budgetEntries").jsonArray
            val changed = rows.mapIndexed { index, row ->
                JsonObject(row.jsonObject + ("sequence" to JsonPrimitive(Long.MAX_VALUE - 2 + index)))
            }
            JsonObject(payload + ("budgetEntries" to kotlinx.serialization.json.JsonArray(changed)))
        }
        val first = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java).allowMainThreadQueries().build()
        val second = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java).allowMainThreadQueries().build()
        try {
            KoshariBackup.restore(updated, null, first)
            val restored = LedgerStore(first)
            assertEquals(egp("2500"), restored.loadBudgetHistories().single().inForce(dec)?.limit)
            restored.appendBudgetEntry(food.id, Budget(food.id, egp("2400"), false, dec))
            restored.appendBudgetEntry(transport.id, Budget(transport.id, egp("800"), false, dec))
            KoshariBackup.restore(KoshariBackup.export(first, "0.1.0-phase1", 2L), null, second)
            assertEquals(restored.loadBudgetHistories(), LedgerStore(second).loadBudgetHistories())
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun `backup writer rejects final UTF8 size the reader cannot restore`() {
        val (db, store) = open()
        seed(store)
        val control = KoshariBackup.export(db, "0.1.0-phase1", 1L)
        assertTrue(control.toByteArray(Charsets.UTF_8).size < BackupService.MAX_BACKUP_BYTES)
        // The encoded bytes exceed the ceiling even though the character count does not.
        val version = "م".repeat((BackupService.MAX_BACKUP_BYTES / 2).toInt())
        val rejected = assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.export(db, version, 1L) }
        assertTrue(rejected.message!!.contains("was not written"))
    }

    @Test
    fun `a locally malformed end is not read as a valid removal`() {
        val (db, store) = open()
        seed(store)
        db.budgetEntryDao().insert(BudgetEntryEntity("bad-end", food.id, "2026-12", KIND_END, limitMinor = 300_000, sequence = 1))
        assertFailsWith<IllegalArgumentException> { store.loadBudgetHistories() }
    }

    @Test
    fun `a locally ambiguous sequence is refused before choosing a limit`() {
        val (db, store) = open()
        seed(store)
        db.budgetEntryDao().insertAll(listOf(
            BudgetEntryEntity("first", food.id, "2026-12", KIND_SET, 300_000, "EGP", 0, 1),
            BudgetEntryEntity("second", food.id, "2026-12", KIND_SET, 250_000, "EGP", 0, 1),
        ))
        assertFailsWith<IllegalArgumentException> { store.loadBudgetHistories() }
    }

    /** A refused restore must leave the ledger tables empty too, not only the budgets table. */
    private fun assertNothingWritten(db: KoshariDatabase) {
        assertEquals(0, db.budgetEntryDao().count())
        assertEquals(0, db.accountDao().count())
        assertEquals(0, db.categoryDao().count())
        assertEquals(0, db.eventDao().count())
    }

    @Test
    fun `a rollover flag that is not a flag fails the read instead of reading as on`() {
        val (database, store) = open()
        seed(store)
        // Written straight through the DAO, which is the route the converter has to defend: restore
        // refuses this value, but a row that reached the table another way must not read as "on".
        database.budgetEntryDao().insert(
            BudgetEntryEntity(
                id = "flag-test",
                kind = KIND_SET,
                sequence = 1,
                categoryId = food.id,
                limitMinor = 300_000,
                currency = "EGP",
                rollover = 2,
                effectiveMonth = "2026-12",
            ),
        )
        val failure = assertFailsWith<IllegalArgumentException> { store.loadBudgetHistories() }
        assertTrue(failure.message!!.contains("rollover must be 0 or 1"), failure.message!!)
    }
}
