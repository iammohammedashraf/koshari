package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.ListBudgetStatuses
import com.instinctappsv8.koshari.domain.BudgetRemoval
import com.instinctappsv8.koshari.domain.RemoveBudget
import com.instinctappsv8.koshari.domain.SetBudget
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerInternalApi
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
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
 * D-049 (F-042): the budget use cases against the real store, each in a fresh ledger read, as the
 * app runs them.
 *
 * The P-15 arithmetic itself is covered by core-plans' own `BudgetsTest`, so nothing here recomputes
 * it. What is checked here is what the use cases add: that a budget set through them is the one read
 * back, that the list is every budget that has started by the month asked for and no other, that a
 * roll-over set here carries through the read, and that each refusal refuses rather than storing
 * something the status calculation could not read.
 */
@OptIn(LedgerInternalApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BudgetUseCasesTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "budget-usecases-test.db"
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val groceries = Category("cat-groc", "Groceries", CategoryKind.EXPENSE, parentId = "cat-food")
    private val transport = Category("cat-transport", "Transport", CategoryKind.EXPENSE)
    private val noCount = Category("cat-nc", "Not spending", CategoryKind.EXPENSE, countsAsSpending = false)
    private val nov = YearMonth.of(2026, 11)
    private val dec = YearMonth.of(2026, 12)
    private val t0: Instant = Instant.parse("2026-11-01T10:00:00Z")
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)
    private var db: KoshariDatabase? = null

    private fun open(): Pair<KoshariDatabase, LedgerStore> {
        val d = Room.databaseBuilder(ctx, KoshariDatabase::class.java, dbName).allowMainThreadQueries().build()
        db = d
        return d to LedgerStore(d)
    }

    @Before fun clean() { ctx.deleteDatabase(dbName) }
    @After fun tearDown() { db?.close(); ctx.deleteDatabase(dbName) }

    private fun seed(store: LedgerStore): Ledger {
        val ledger = Ledger(
            accounts = listOf(cash).associateBy { it.id },
            categories = listOf(opening, food, groceries, transport, noCount).associateBy { it.id },
        )
        val ev = ledger.postOpeningBalance(cash.id, egp("20000.00"), opening.id, LocalDate.of(2026, 1, 1), t0.minusSeconds(86400))
        store.saveAccounts(listOf(cash), mapOf(cash.id to ev.id))
        store.saveCategories(listOf(opening, food, groceries, transport, noCount))
        store.savePosting(ledger, -1)
        return ledger
    }

    /** Posts one expense into [store] on a fresh read of the ledger, the way a screen's write does. */
    private fun spend(store: LedgerStore, categoryId: String, major: String, date: String) {
        val ledger = store.readStored()
        // The watermark is the last stored seq, not the count: seq is the trail position.
        val from = ledger.events.size - 1
        ledger.postExpense(cash.id, categoryId, egp(major), LocalDate.parse(date), t0)
        store.savePosting(ledger, from)
    }

    @Test
    fun `a budget set through the use case is the one read back with its month's figures`() {
        val (_, store) = open()
        seed(store)
        spend(store, food.id, "1200.00", "2026-12-05")

        val saved = SetBudget(store) { dec.atDay(1) }(food.id, egp("3000.00"), rollover = false, startMonth = dec)
        assertEquals(food.id, saved.categoryId)

        val entry = ListBudgetStatuses(store)(dec).single()
        assertEquals(food.id, entry.categoryId, "the list carries the category the status does not")
        assertEquals(egp("3000.00"), entry.status.limit)
        assertEquals(egp("0.00"), entry.status.carried)
        assertEquals(egp("3000.00"), entry.status.allowance)
        assertEquals(egp("1200.00"), entry.status.spent)
        assertEquals(egp("1800.00"), entry.status.remaining)
    }

    @Test
    fun `a roll-over set here carries the month before into the month asked for`() {
        val (_, store) = open()
        seed(store)
        spend(store, food.id, "200.00", "2026-11-10")
        SetBudget(store) { nov.atDay(1) }(food.id, egp("1000.00"), rollover = true, startMonth = nov)

        val carried = ListBudgetStatuses(store)(dec).single().status
        assertEquals(egp("800.00"), carried.carried, "November's unused allowance carries")
        assertEquals(egp("1800.00"), carried.allowance)
        assertEquals(egp("1800.00"), carried.remaining)
    }

    @Test
    fun `a budget that has not started by the month asked for is not listed`() {
        val (_, store) = open()
        seed(store)
        SetBudget(store) { dec.atDay(1) }(food.id, egp("3000.00"), rollover = false, startMonth = dec)

        assertTrue(ListBudgetStatuses(store)(nov).isEmpty(), "a budget does not count before the month it starts")
        assertEquals(listOf(food.id), ListBudgetStatuses(store)(dec).map { it.categoryId })
    }

    @Test
    fun `the list is ordered by category and holds every budget that has started`() {
        val (_, store) = open()
        seed(store)
        SetBudget(store) { dec.atDay(1) }(transport.id, egp("800.00"), rollover = false, startMonth = dec)
        SetBudget(store) { nov.atDay(1) }(food.id, egp("3000.00"), rollover = false, startMonth = nov)

        assertEquals(
            listOf(food.id, transport.id),
            ListBudgetStatuses(store)(dec).map { it.categoryId },
        )
    }

    @Test
    fun `a sub-category's spending reaches the parent's budget through the use case`() {
        val (_, store) = open()
        seed(store)
        spend(store, groceries.id, "450.00", "2026-12-08")
        SetBudget(store) { dec.atDay(1) }(food.id, egp("3000.00"), rollover = false, startMonth = dec)

        assertEquals(egp("450.00"), ListBudgetStatuses(store)(dec).single().status.spent)
    }

    @Test
    fun `a budget on a category that is not an expense is refused and stores nothing`() {
        val (database, store) = open()
        seed(store)
        val failure = assertFailsWith<IllegalArgumentException> {
            SetBudget(store) { dec.atDay(1) }(opening.id, egp("1000.00"), rollover = false, startMonth = dec)
        }
        assertTrue(failure.message!!.contains("expense"), failure.message!!)
        assertEquals(0, database.budgetEntryDao().count())
    }

    @Test
    fun `a budget on an expense category that does not count as spending is refused`() {
        val (database, store) = open()
        seed(store)
        assertFailsWith<IllegalArgumentException> {
            SetBudget(store) { dec.atDay(1) }(noCount.id, egp("1000.00"), rollover = false, startMonth = dec)
        }
        assertEquals(0, database.budgetEntryDao().count(), "P-15 counts spending, so this budget could never be read")
    }

    @Test
    fun `removing a budget that is not there is refused, and removing one that is takes only it`() {
        val (_, store) = open()
        seed(store)
        assertFailsWith<IllegalArgumentException> { RemoveBudget(store) { dec.atDay(1) }(food.id, dec) }

        SetBudget(store) { dec.atDay(1) }(food.id, egp("3000.00"), rollover = false, startMonth = dec)
        SetBudget(store) { dec.atDay(1) }(transport.id, egp("800.00"), rollover = false, startMonth = dec)
        RemoveBudget(store) { dec.atDay(1) }(food.id, dec)

        assertEquals(listOf(transport.id), ListBudgetStatuses(store)(dec).map { it.categoryId })
    }

    @Test
    fun `removing a budget leaves the spending it counted where it was`() {
        val (_, store) = open()
        seed(store)
        spend(store, food.id, "1200.00", "2026-12-05")
        SetBudget(store) { dec.atDay(1) }(food.id, egp("3000.00"), rollover = false, startMonth = dec)
        RemoveBudget(store) { dec.atDay(1) }(food.id, dec)

        val ledger = store.readStored()
        assertEquals(1, ledger.events.count { it.kind == EventKind.EXPENSE }, "a budget is not a posting")
        assertEquals(egp("18800.00"), ledger.balanceOf(cash.id))
    }
    @Test
    fun `editing preserves the old month and its rollover while a closed month cannot be edited or removed`() {
        val (_, store) = open()
        seed(store)
        val set = SetBudget(store) { dec.atDay(1) }
        SetBudget(store) { nov.atDay(1) }(food.id, egp("1000"), true, nov)
        assertFailsWith<IllegalArgumentException> { set(food.id, egp("2000"), true, dec.minusMonths(1)) }
        assertFailsWith<IllegalArgumentException> { RemoveBudget(store) { dec.atDay(1) }(food.id, dec.minusMonths(1)) }
        set(food.id, egp("2000"), true, dec)
        assertEquals(egp("1000"), ListBudgetStatuses(store)(dec.minusMonths(1)).single().status.limit)
        assertEquals(egp("1000"), ListBudgetStatuses(store)(dec).single().status.carried)
        assertEquals(egp("2000"), ListBudgetStatuses(store)(dec).single().status.limit)
    }
    @Test
    fun `a first budget cannot rewrite a closed month`() {
        val (db, store) = open()
        seed(store)
        assertFailsWith<IllegalArgumentException> { SetBudget(store) { dec.atDay(1) }(food.id, egp("1000"), true, nov) }
        assertEquals(0, db.budgetEntryDao().count())
        assertEquals(emptyList(), ListBudgetStatuses(store)(nov))
    }

    @Test
    fun `cancelling a future change keeps the active budget and ending it prevents pending changes restarting it`() {
        val (_, store) = open()
        seed(store)
        val jan = dec.plusMonths(1)
        val feb = jan.plusMonths(1)
        val set = SetBudget(store) { dec.atDay(1) }
        val remove = RemoveBudget(store) { dec.atDay(1) }
        SetBudget(store) { nov.atDay(1) }(food.id, egp("1000"), false, nov)
        set(food.id, egp("1500"), false, dec)
        set(food.id, egp("2000"), false, jan)
        set(food.id, egp("2500"), false, feb)
        remove(food.id, jan, BudgetRemoval.CANCEL_SCHEDULED)
        assertEquals(egp("1500"), ListBudgetStatuses(store)(jan).single().status.limit)
        assertEquals(egp("2500"), ListBudgetStatuses(store)(feb).single().status.limit)
        remove(food.id, dec)
        for (month in listOf(dec, jan, feb)) assertEquals(emptyList(), ListBudgetStatuses(store)(month))
        assertEquals(egp("1000"), ListBudgetStatuses(store)(nov).single().status.limit)
        set(food.id, egp("2800"), true, jan)
        assertEquals(egp("2800"), ListBudgetStatuses(store)(jan).single().status.limit)
        assertEquals(egp("0"), ListBudgetStatuses(store)(jan).single().status.carried)
    }

    @Test
    fun `cancelling a future only budget allows a new start in the current month`() {
        val (_, store) = open()
        seed(store)
        val jan = dec.plusMonths(1)
        val set = SetBudget(store) { dec.atDay(1) }
        set(food.id, egp("2000"), false, jan)
        RemoveBudget(store) { dec.atDay(1) }(food.id, jan, BudgetRemoval.CANCEL_SCHEDULED)
        set(food.id, egp("1500"), false, dec)
        assertEquals(egp("1500"), ListBudgetStatuses(store)(jan).single().status.limit)
    }

    @Test
    fun `restarting after a long dormant history does not walk months before removal`() {
        val (_, store) = open()
        seed(store)
        val old = YearMonth.of(1900, 1)
        SetBudget(store) { old.atDay(1) }(food.id, egp("2000"), true, old)
        RemoveBudget(store) { nov.atDay(1) }(food.id, nov)
        SetBudget(store) { dec.atDay(1) }(food.id, egp("1500"), true, dec)
        assertEquals(egp("0"), ListBudgetStatuses(store)(dec).single().status.carried)
    }
    @Test
    fun `a stale cancel cannot end the active budget at Cairo month rollover`() {
        val (_, store) = open()
        seed(store)
        val jan = dec.plusMonths(1)
        SetBudget(store) { dec.atDay(1) }(food.id, egp("2000"), false, jan)
        val stale = RemoveBudget(store) { jan.atDay(1) }
        assertFailsWith<IllegalArgumentException> { stale(food.id, jan, BudgetRemoval.CANCEL_SCHEDULED) }
        assertEquals(egp("2000"), ListBudgetStatuses(store)(jan).single().status.limit)
    }
}
