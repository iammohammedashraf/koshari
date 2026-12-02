package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An in-memory LedgerRepository that mirrors LedgerStore's contract: load()
 * rebuilds a fresh ledger through Ledger.restore, savePosting enforces the
 * caller watermark and commits only the new tail, and a failed save leaves
 * the store untouched. Records calls so tests can prove failure atomicity.
 */
private class FakeLedgerRepository : LedgerRepository {
    val accounts = mutableMapOf<String, Account>()
    val categories = mutableMapOf<String, Category>()
    private val events = mutableListOf<LedgerEvent>()
    private val reversed = mutableSetOf<String>()
    private val protectedIds = mutableSetOf<String>()
    val openingEventIds = mutableMapOf<String, String>()
    var savePostingCalls = 0
        private set
    var lastWatermark: Int? = null
        private set

    override fun load(): Ledger = Ledger.restore(
        accounts, categories, events.toList(), reversed.toSet(), protectedIds.toSet(), emptyMap(),
    )

    override fun savePosting(ledger: Ledger, fromSeqExclusive: Int) {
        lastWatermark = fromSeqExclusive
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        events.clear()
        events.addAll(ledger.events)
        reversed.clear()
        reversed.addAll(ledger.persistedReversedEventIds)
        protectedIds.clear()
        protectedIds.addAll(ledger.persistedProtectedEventIds)
        savePostingCalls++
    }

    override fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
    ) {
        // In-memory the whole block is trivially atomic; enforce the same
        // watermark contract so a stale caller still fails before any change.
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        accounts[account.id] = account
        if (openingEventId != null) openingEventIds[account.id] = openingEventId
        savePosting(ledger, fromSeqExclusive)
    }

    override fun saveAccounts(accounts: Collection<Account>, openingEventIds: Map<String, String>) {
        accounts.forEach { this.accounts[it.id] = it }
        this.openingEventIds.putAll(openingEventIds)
    }

    override fun saveCategories(categories: Collection<Category>) {
        categories.forEach { this.categories[it.id] = it }
    }

    fun eventCount(): Int = events.size
    fun isReversed(eventId: String): Boolean = eventId in reversed
}

private fun egp(pounds: Long) = Money(pounds * 100, Currency.EGP)

private fun seededRepo(): Pair<FakeLedgerRepository, Pair<Account, Category>> {
    val repo = FakeLedgerRepository()
    val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)
    val opening = Category("cat-opening", "Opening", CategoryKind.OPENING_BALANCE)
    repo.saveAccounts(listOf(cash))
    repo.saveCategories(listOf(food, salary, opening))
    return repo to (cash to food)
}

class UseCasesTest {
    private val date = LocalDate.of(2026, 12, 2)
    private val now: Instant = Instant.parse("2026-12-02T08:00:00Z")

    @Test
    fun `add account with opening balance posts the event and links it`() {
        val repo = FakeLedgerRepository()
        val opening = Category("cat-opening", "Opening", CategoryKind.OPENING_BALANCE)
        repo.saveCategories(listOf(opening))

        val account = AddAccount(repo)("Wallet", AccountKind.CASH, egp(500), opening.id, date, now)

        val ledger = repo.load()
        assertTrue(account.id in ledger.accounts)
        assertEquals(egp(500), ledger.balanceOf(account.id))
        val openingEvent = ledger.events.single()
        assertEquals(EventKind.OPENING_BALANCE, openingEvent.kind)
        assertEquals(openingEvent.id, repo.openingEventIds[account.id])
    }

    @Test
    fun `add account with zero opening balance posts no event`() {
        val repo = FakeLedgerRepository()
        repo.saveCategories(listOf(Category("cat-opening", "Opening", CategoryKind.OPENING_BALANCE)))

        val account = AddAccount(repo)("Savings", AccountKind.BANK, egp(0), "cat-opening", date, now)

        assertTrue(account.id in repo.load().accounts)
        assertEquals(0, repo.eventCount())
        assertTrue(account.id !in repo.openingEventIds)
    }

    @Test
    fun `add expense posts and persists with the correct watermark`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair

        val event = AddExpense(repo)(cash.id, food.id, egp(25), date, now, "koshari")

        assertEquals(EventKind.EXPENSE, event.kind)
        assertEquals(1, repo.eventCount())
        assertEquals(-1, repo.lastWatermark)
        // Balance derives from the event: cash is down 25.
        assertEquals(egp(-25), repo.load().balanceOf(cash.id))
    }

    @Test
    fun `watermark advances across sequential postings`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair

        AddExpense(repo)(cash.id, food.id, egp(25), date, now)
        AddIncome(repo)(cash.id, "cat-salary", egp(1000), date, now)

        assertEquals(2, repo.eventCount())
        assertEquals(0, repo.lastWatermark)
        assertEquals(egp(975), repo.load().balanceOf(cash.id))
    }

    @Test
    fun `transfer with fee commits both events atomically in one group`() {
        val repo = FakeLedgerRepository()
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val bank = Account("acc-bank", "Bank", AccountKind.BANK)
        repo.saveAccounts(listOf(cash, bank))
        repo.saveCategories(listOf(Category("cat-fees", "Fees", CategoryKind.EXPENSE)))

        val events = AddTransfer(repo)(
            cash.id, bank.id, egp(1000), date, now,
            fee = egp(10), feeAccountId = cash.id, feeCategoryId = "cat-fees",
        )

        assertEquals(2, events.size)
        assertEquals(events[0].groupId, events[1].groupId)
        val ledger = repo.load()
        assertEquals(egp(-1010), ledger.balanceOf(cash.id))
        assertEquals(egp(1000), ledger.balanceOf(bank.id))
    }

    @Test
    fun `edit reverses the original and posts the replacement`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair
        val original = AddExpense(repo)(cash.id, food.id, egp(25), date, now, "wrong amount")

        val replacement = EditTransaction(repo)(original.id, egp(40), date, food.id, now, "corrected")

        assertTrue(repo.isReversed(original.id))
        assertEquals(egp(40), replacement.legs.first { it.categoryId != null }.amount)
        assertEquals(egp(-40), repo.load().balanceOf(cash.id))
        // Trail holds original + reversal + replacement.
        assertEquals(3, repo.eventCount())
    }

    @Test
    fun `edit of income keeps income sign convention`() {
        val (repo, pair) = seededRepo()
        val (cash, _) = pair
        val original = AddIncome(repo)(cash.id, "cat-salary", egp(1000), date, now)

        EditTransaction(repo)(original.id, egp(1200), date, "cat-salary", now)

        assertEquals(egp(1200), repo.load().balanceOf(cash.id))
    }

    @Test
    fun `reverse transaction arms the guard against a second reverse`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair
        val event = AddExpense(repo)(cash.id, food.id, egp(25), date, now)

        ReverseTransaction(repo)(event.id, date, now, "mistake")

        assertTrue(repo.isReversed(event.id))
        assertEquals(egp(0), repo.load().balanceOf(cash.id))
        assertFailsWith<IllegalArgumentException> {
            ReverseTransaction(repo)(event.id, date, now, "again")
        }
    }

    @Test
    fun `reconcile posts the difference and no event when already matching`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair
        AddExpense(repo)(cash.id, food.id, egp(25), date, now)
        repo.saveCategories(listOf(Category("cat-adj", "Adjustments", CategoryKind.ADJUSTMENT)))
        val before = repo.eventCount()

        val noop = ReconcileAccount(repo)(cash.id, egp(-25), "cat-adj", date, now, "counted")
        assertNull(noop)
        assertEquals(before, repo.eventCount())

        val adjustment = ReconcileAccount(repo)(cash.id, egp(-20), "cat-adj", date, now, "found a fiver")
        assertNotNull(adjustment)
        assertEquals(EventKind.ADJUSTMENT, adjustment.kind)
        assertEquals(egp(-20), repo.load().balanceOf(cash.id))
    }

    @Test
    fun `failed posting leaves the repository untouched`() {
        val (repo, pair) = seededRepo()
        val (cash, _) = pair
        val savesBefore = repo.savePostingCalls

        assertFailsWith<IllegalArgumentException> {
            AddExpense(repo)(cash.id, "cat-does-not-exist", egp(25), date, now)
        }

        assertEquals(savesBefore, repo.savePostingCalls)
        assertEquals(0, repo.eventCount())
    }

    @Test
    fun `add category persists without posting events`() {
        val (repo, _) = seededRepo()

        val category = AddCategory(repo)("Transport", CategoryKind.EXPENSE)

        assertEquals(category, repo.load().categories[category.id])
        assertEquals(0, repo.eventCount())
    }

    @Test
    fun `edit rejects a non-positive replacement amount`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair
        val original = AddExpense(repo)(cash.id, food.id, egp(25), date, now)
        val savesBefore = repo.savePostingCalls

        assertFailsWith<IllegalArgumentException> {
            EditTransaction(repo)(original.id, egp(0), date, food.id, now)
        }
        assertFailsWith<IllegalArgumentException> {
            EditTransaction(repo)(original.id, egp(-10), date, food.id, now)
        }
        assertEquals(savesBefore, repo.savePostingCalls)
        assertEquals(egp(-25), repo.load().balanceOf(cash.id))
    }

    @Test
    fun `reversing a transfer reverses its fee in the same group`() {
        val repo = FakeLedgerRepository()
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val bank = Account("acc-bank", "Bank", AccountKind.BANK)
        repo.saveAccounts(listOf(cash, bank))
        repo.saveCategories(listOf(Category("cat-fees", "Fees", CategoryKind.EXPENSE)))
        val events = AddTransfer(repo)(
            cash.id, bank.id, egp(1000), date, now,
            fee = egp(10), feeAccountId = cash.id, feeCategoryId = "cat-fees",
        )

        val reversals = ReverseTransaction(repo)(events[0].id, date, now, "wrong transfer")

        assertEquals(2, reversals.size)
        val ledger = repo.load()
        assertEquals(egp(0), ledger.balanceOf(cash.id))
        assertEquals(egp(0), ledger.balanceOf(bank.id))
        assertTrue(events.all { repo.isReversed(it.id) })
    }
}
