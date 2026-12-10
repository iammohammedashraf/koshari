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
            store.saveBudget(Budget(categoryId = food.id, limit = egp("3000.00"), rollover = true, startMonth = YearMonth.of(2026, 12)))
        }
        db?.close()

        val (_, store) = open()
        val stored = store.loadBudgets().single()
        assertEquals(food.id, stored.categoryId)
        assertEquals(egp("3000.00"), stored.limit)
        assertEquals(Currency.EGP, stored.limit.currency)
        assertTrue(stored.rollover, "the roll-over flag is stored, not recomputed")
        assertEquals(YearMonth.of(2026, 12), stored.startMonth, "the start month is what carries the carry")
    }

    @Test
    fun `saving the same category again replaces its budget rather than adding a second`() {
        val (database, store) = open()
        seed(store)
        store.saveBudget(Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        store.saveBudget(Budget(food.id, egp("2500.00"), rollover = true, startMonth = YearMonth.of(2026, 12)))

        assertEquals(1, database.budgetDao().count())
        val stored = store.loadBudgets().single()
        assertEquals(egp("2500.00"), stored.limit)
        assertTrue(stored.rollover)
    }

    @Test
    fun `removing one budget leaves the other categories' budgets alone`() {
        val (database, store) = open()
        seed(store)
        store.saveBudget(Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        store.saveBudget(Budget(transport.id, egp("800.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        assertEquals(2, database.budgetDao().count())

        store.deleteBudget(food.id)

        assertEquals(listOf(transport.id), store.loadBudgets().map { it.categoryId })
        assertEquals(1, database.budgetDao().count())
        // The category a budget was removed from is untouched: a budget is not a posting.
        assertTrue(database.categoryDao().all().any { it.id == food.id })
    }

    @Test
    fun `a budget on a category the ledger does not have is refused`() {
        val (database, store) = open()
        seed(store)
        assertFailsWith<SQLiteConstraintException> {
            store.saveBudget(Budget("cat-not-there", egp("100.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        }
        assertEquals(0, database.budgetDao().count())
    }

    @Test
    fun `a backup carries budgets when their group is chosen and brings them back`() {
        val (source, store) = open()
        seed(store)
        store.saveBudget(Budget(food.id, egp("3000.00"), rollover = true, startMonth = YearMonth.of(2026, 12)))

        val text = KoshariBackup.export(
            source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L, passphrase = null,
            groups = setOf(KoshariBackup.Group.BUDGETS),
        )
        source.close()

        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        KoshariBackup.restore(text, null, target)
        val restored = LedgerStore(target).loadBudgets().single()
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
        store.saveBudget(Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
        val text = KoshariBackup.export(
            source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L, passphrase = null,
            groups = setOf(KoshariBackup.Group.PLANS),
        )
        source.close()

        val target = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        KoshariBackup.restore(text, null, target)
        assertEquals(0, target.budgetDao().count(), "a group that was not chosen is not in the file")
        target.close()
    }

    @Test
    fun `a container that claims an older schema while carrying budgets is refused`() {
        val (source, store) = open()
        seed(store)
        store.saveBudget(Budget(food.id, egp("3000.00"), rollover = false, startMonth = YearMonth.of(2026, 12)))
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
        assertEquals(0, target.budgetDao().count(), "a refused restore writes nothing")
        target.close()
    }
}
