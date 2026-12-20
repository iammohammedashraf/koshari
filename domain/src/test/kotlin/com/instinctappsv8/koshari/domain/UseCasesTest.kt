package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.TrashEntry
import com.instinctappsv8.koshari.ledger.netWorthOn
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.IssuedStatement
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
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
internal class FakeLedgerRepository : LedgerRepository {
    val accounts = mutableMapOf<String, Account>()
    val categories = mutableMapOf<String, Category>()
    private val events = mutableListOf<LedgerEvent>()
    private val reversed = mutableSetOf<String>()
    private val protectedIds = mutableSetOf<String>()
    val openingEventIds = mutableMapOf<String, String>()
    var savePostingCalls = 0
        private set
    /** How many times the whole ledger was restored, which adding a category must not do. */
    var loadCalls = 0
        private set
    /** How many times the category tree alone was read. */
    var loadCategoriesCalls = 0
        private set
    var lastWatermark: Int? = null
        private set

    /** One-shot test hook: runs after the next load, before the caller saves. */
    var afterLoadHook: (() -> Unit)? = null

    override fun readStored(): Ledger {
        loadCalls++
        val hook = afterLoadHook
        afterLoadHook = null
        val ledger = Ledger.restore(
            accounts, categories, events.toList(), reversed.toSet(), protectedIds.toSet(), emptyMap(),
        )
        hook?.invoke()
        return ledger
    }

    override fun loadCategories(): Map<String, Category> {
        loadCategoriesCalls++
        return categories.toMap()
    }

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

    /**
     * The fake commits everything at once anyway, but it mirrors the contract: the categories are
     * part of the same write, so a rejected watermark leaves none of them behind.
     */
    override fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
        newCategories: Collection<Category>,
    ) {
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        saveCategories(newCategories)
        saveAccountWithOpening(account, openingEventId, ledger, fromSeqExclusive)
    }

    override fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
    ) {
        // Mirrors LedgerStore rollback semantics: a watermark mismatch must
        // leave the store untouched (Room rolls the account insert back with
        // the transaction; here the check simply runs before any mutation).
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

    override fun setAccountArchived(accountId: String, archived: Boolean) {
        val a = accounts[accountId] ?: error("unknown account $accountId")
        accounts[accountId] = a.copy(archived = archived)
    }

    /** DR-002: the minimum payment the user typed, when a test gives one. */
    val statementMinimums = mutableMapOf<Pair<String, String>, Money>()

    override fun saveStatementMinimum(accountId: String, closing: java.time.LocalDate, minimum: Money?, enteredAtUtcMs: Long) {
        if (minimum == null) statementMinimums.remove(accountId to closing.toString())
        else statementMinimums[accountId to closing.toString()] = minimum
    }

    override fun loadStatementMinimum(accountId: String, closing: java.time.LocalDate): Money? =
        statementMinimums[accountId to closing.toString()]

    /** DIR-08: issued statements, keyed the way the database keys them. */
    val issuedStatements = mutableMapOf<Pair<String, String>, IssuedStatement>()

    override fun saveIssuedStatement(statement: IssuedStatement) {
        issuedStatements[statement.accountId to statement.closing.toString()] = statement
    }

    override fun loadIssuedStatement(accountId: String, closing: java.time.LocalDate): IssuedStatement? =
        issuedStatements[accountId to closing.toString()]

    override fun setAccountCycle(accountId: String, statementDay: Int?, dueDay: Int?) {
        val a = accounts[accountId] ?: error("unknown account $accountId")
        accounts[accountId] = a.copy(statementDay = statementDay, dueDay = dueDay)
    }

    override fun setAccountDebitCard(accountId: String, card: DebitCard?) {
        val a = accounts[accountId] ?: error("unknown account $accountId")
        accounts[accountId] = a.copy(debitCard = card)
    }

    override fun setAccountExcluded(accountId: String, excluded: Boolean) {
        val a = accounts[accountId] ?: error("unknown account $accountId")
        accounts[accountId] = a.copy(excluded = excluded)
    }

    override fun saveCategories(categories: Collection<Category>) {
        categories.forEach { this.categories[it.id] = it }
    }

    // Plan port members, unused by these tests (covered in PlanUseCasesTest).
    override fun loadLoans(): List<com.instinctappsv8.koshari.plans.Loan> =
        throw UnsupportedOperationException("not used by UseCasesTest")

    override fun loadInstalmentPlans(): List<com.instinctappsv8.koshari.plans.InstalmentPlan> =
        throw UnsupportedOperationException("not used by UseCasesTest")

    override fun savePostingWithLoan(
        ledger: Ledger,
        fromSeqExclusive: Int,
        loan: com.instinctappsv8.koshari.plans.Loan,
        expectedVersion: Int?,
    ): Unit = throw UnsupportedOperationException("not used by UseCasesTest")

    override fun savePostingWithInstalmentPlan(
        ledger: Ledger,
        fromSeqExclusive: Int,
        plan: com.instinctappsv8.koshari.plans.InstalmentPlan,
        expectedVersion: Int?,
    ): Unit = throw UnsupportedOperationException("not used by UseCasesTest")

    fun eventCount(): Int = events.size
    fun isReversed(eventId: String): Boolean = eventId in reversed

    // P-18 trash port. Same contract as LedgerStore: one watermark check, then the
    // posting and the entry land together (or, for a restore, the entry goes).
    val trash = mutableListOf<TrashEntry>()

    override fun loadTrash(): List<TrashEntry> = trash.toList()

    override fun savePostingWithTrashEntry(ledger: Ledger, fromSeqExclusive: Int, entry: TrashEntry) {
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        savePosting(ledger, fromSeqExclusive)
        trash += entry
    }

    override fun savePostingWithTrashRemoval(ledger: Ledger, fromSeqExclusive: Int, trashId: String) {
        require(fromSeqExclusive == events.size - 1) {
            "watermark $fromSeqExclusive does not match persisted ${events.size - 1}"
        }
        require(trash.any { it.id == trashId }) { "unknown or already removed trash entry $trashId" }
        savePosting(ledger, fromSeqExclusive)
        trash.removeAll { it.id == trashId }
    }

    override fun deleteTrashEntry(trashId: String) {
        trash.removeAll { it.id == trashId }
    }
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

        val ledger = repo.readStored()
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

        assertTrue(account.id in repo.readStored().accounts)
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
        assertEquals(egp(-25), repo.readStored().balanceOf(cash.id))
    }

    @Test
    fun `watermark advances across sequential postings`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair

        AddExpense(repo)(cash.id, food.id, egp(25), date, now)
        AddIncome(repo)(cash.id, "cat-salary", egp(1000), date, now)

        assertEquals(2, repo.eventCount())
        assertEquals(0, repo.lastWatermark)
        assertEquals(egp(975), repo.readStored().balanceOf(cash.id))
    }

    @Test
    fun `transfer with fee posts one event carrying the fee inside it`() {
        val repo = FakeLedgerRepository()
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val bank = Account("acc-bank", "Bank", AccountKind.BANK)
        repo.saveAccounts(listOf(cash, bank))
        repo.saveCategories(listOf(Category("cat-fees", "Fees", CategoryKind.EXPENSE)))

        val events = AddTransfer(repo)(
            cash.id, bank.id, egp(1000), date, now,
            fee = egp(10), feeAccountId = cash.id, feeCategoryId = "cat-fees",
        )

        // Since the Owner's ruling of 18 December 2026 a transfer and its fee are one transaction,
        // so there is one event with the fee as a leg inside it rather than two events in a group.
        assertEquals(1, events.size)
        val ledger = repo.readStored()
        assertEquals(egp(-1010), ledger.balanceOf(cash.id))
        assertEquals(egp(1000), ledger.balanceOf(bank.id))
        // The fee is a categorized leg of the transfer itself, not a second event.
        assertEquals(egp(10), events.single().legs.single { it.categoryId != null }.amount)
    }

    @Test
    fun `edit reverses the original and posts the replacement`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair
        val original = AddExpense(repo)(cash.id, food.id, egp(25), date, now, "wrong amount")

        val replacement = EditTransaction(repo)(original.id, egp(40), date, food.id, now, "corrected")

        assertTrue(repo.isReversed(original.id))
        assertEquals(egp(40), replacement.legs.first { it.categoryId != null }.amount)
        assertEquals(egp(-40), repo.readStored().balanceOf(cash.id))
        // Trail holds original + reversal + replacement.
        assertEquals(3, repo.eventCount())
    }

    @Test
    fun `edit of income keeps income sign convention`() {
        val (repo, pair) = seededRepo()
        val (cash, _) = pair
        val original = AddIncome(repo)(cash.id, "cat-salary", egp(1000), date, now)

        EditTransaction(repo)(original.id, egp(1200), date, "cat-salary", now)

        assertEquals(egp(1200), repo.readStored().balanceOf(cash.id))
    }

    @Test
    fun `reverse transaction arms the guard against a second reverse`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair
        val event = AddExpense(repo)(cash.id, food.id, egp(25), date, now)

        ReverseTransaction(repo)(event.id, date, now, "mistake")

        assertTrue(repo.isReversed(event.id))
        assertEquals(egp(0), repo.readStored().balanceOf(cash.id))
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
        assertEquals(egp(-20), repo.readStored().balanceOf(cash.id))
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

        assertEquals(category, repo.readStored().categories[category.id])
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
        assertEquals(egp(-25), repo.readStored().balanceOf(cash.id))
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

        // One event since 18 December 2026, so one reversal undoes the transfer and its fee together
        // by construction: the fee is a leg of the event that was reversed.
        assertEquals(1, reversals.size)
        val ledger = repo.readStored()
        assertEquals(egp(0), ledger.balanceOf(cash.id))
        assertEquals(egp(0), ledger.balanceOf(bank.id))
        assertTrue(repo.isReversed(events.single().id))
    }

    @Test
    fun `the fee cannot be undone on its own, only with its transfer`() {
        val repo = FakeLedgerRepository()
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val bank = Account("acc-bank", "Bank", AccountKind.BANK)
        repo.saveAccounts(listOf(cash, bank))
        repo.saveCategories(listOf(Category("cat-fees", "Fees", CategoryKind.EXPENSE)))
        val events = AddTransfer(repo)(
            cash.id, bank.id, egp(1000), date, now,
            fee = egp(10), feeAccountId = cash.id, feeCategoryId = "cat-fees",
        )

        // There is no separate fee event to reverse through since 18 December 2026: the fee rides in
        // the transfer, so reversing the transfer is the only way to undo the fee, and doing it once
        // restores both balances.
        val reversals = ReverseTransaction(repo)(events.single().id, date, now, "wrong fee")

        assertEquals(1, reversals.size)
        assertTrue(repo.isReversed(events.single().id))
        assertEquals(egp(0), repo.readStored().balanceOf(cash.id))
    }

    @Test
    fun `edit rejects a transfer event`() {
        val repo = FakeLedgerRepository()
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val bank = Account("acc-bank", "Bank", AccountKind.BANK)
        repo.saveAccounts(listOf(cash, bank))
        val transfer = AddTransfer(repo)(cash.id, bank.id, egp(100), date, now).single()

        assertFailsWith<IllegalArgumentException> {
            EditTransaction(repo)(transfer.id, egp(50), date, "cat-food", now)
        }
    }

    @Test
    fun `edit rejects a multi-leg event`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair
        val bank = Account("acc-bank", "Bank", AccountKind.BANK)
        repo.saveAccounts(listOf(bank))
        // A valid but multi-account-leg expense, posted straight through the ledger.
        val ledger = repo.readStored()
        val split = ledger.post(
            com.instinctappsv8.koshari.ledger.LedgerEvent(
                id = "evt-split",
                effectiveDate = date,
                createdAt = now,
                kind = EventKind.EXPENSE,
                groupId = "grp-split",
                legs = listOf(
                    com.instinctappsv8.koshari.ledger.LedgerLeg(id = "l1", accountId = cash.id, amount = egp(-30)),
                    com.instinctappsv8.koshari.ledger.LedgerLeg(id = "l2", accountId = bank.id, amount = egp(-20)),
                    com.instinctappsv8.koshari.ledger.LedgerLeg(id = "l3", categoryId = food.id, amount = egp(50)),
                ),
            ),
        )
        repo.savePosting(ledger, -1)

        assertFailsWith<IllegalArgumentException> {
            EditTransaction(repo)(split.id, egp(50), date, food.id, now)
        }
    }

    @Test
    fun `edit rejects an income category on an expense`() {
        val (repo, pair) = seededRepo()
        val (cash, food) = pair
        val original = AddExpense(repo)(cash.id, food.id, egp(25), date, now)

        assertFailsWith<IllegalArgumentException> {
            EditTransaction(repo)(original.id, egp(25), date, "cat-salary", now)
        }
        // The edit validated the replacement before reversing: original stays active.
        assertEquals(egp(-25), repo.readStored().balanceOf(cash.id))
    }

    @Test
    fun `add account with a stale watermark leaves the store untouched`() {
        val repo = FakeLedgerRepository()
        val opening = Category("cat-opening", "Opening", CategoryKind.OPENING_BALANCE)
        val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        repo.saveCategories(listOf(opening, food))
        repo.saveAccounts(listOf(cash))
        val accountsBefore = repo.readStored().accounts.keys
        // Simulate a concurrent writer committing between load and save.
        repo.afterLoadHook = {
            val l = repo.readStored()
            l.postExpense(cash.id, food.id, egp(5), date, now)
            repo.savePosting(l, -1)
        }

        assertFailsWith<IllegalArgumentException> {
            AddAccount(repo)("Wallet", AccountKind.CASH, egp(500), opening.id, date, now)
        }

        assertEquals(accountsBefore, repo.readStored().accounts.keys)
        assertTrue(repo.openingEventIds.isEmpty())
    }

    @Test
    fun `add account rejects non-EGP opening balance even at zero`() {
        val repo = FakeLedgerRepository()
        repo.saveCategories(listOf(Category("cat-opening", "Opening", CategoryKind.OPENING_BALANCE)))

        assertFailsWith<IllegalArgumentException> {
            AddAccount(repo)("Wallet", AccountKind.CASH, Money(0, Currency.JPY), "cat-opening", date, now)
        }
        assertTrue(repo.readStored().accounts.isEmpty())
    }

    @Test
    fun `add account refuses a credit limit on a bank account and writes nothing`() {
        val repo = FakeLedgerRepository()
        repo.saveCategories(listOf(Category("cat-opening", "Opening", CategoryKind.OPENING_BALANCE)))

        assertFailsWith<IllegalArgumentException> {
            AddAccount(repo)(
                "Bank", AccountKind.BANK, egp(500), "cat-opening", date, now,
                creditLimit = egp(5000),
            )
        }
        assertTrue(repo.readStored().accounts.isEmpty())
        assertTrue(repo.openingEventIds.isEmpty())

        // the liability path still takes a limit, so the guard narrows the kind and nothing else
        val card = AddAccount(repo)(
            "Card", AccountKind.CARD, egp(0), "cat-opening", date, now.plusSeconds(1),
            creditLimit = egp(5000),
        )
        assertEquals(egp(5000), repo.readStored().accounts.getValue(card.id).creditLimit)
    }

    @Test
    fun `add category validates the parent`() {
        val (repo, _) = seededRepo()

        assertFailsWith<IllegalArgumentException> {
            AddCategory(repo)("Ghost", CategoryKind.EXPENSE, parentId = "cat-missing")
        }
        assertFailsWith<IllegalArgumentException> {
            AddCategory(repo)("Bad child", CategoryKind.EXPENSE, parentId = "cat-salary")
        }
        val before = repo.readStored().categories.size
        val loadsBefore = repo.loadCalls

        val child = AddCategory(repo)("Eating out", CategoryKind.EXPENSE, parentId = "cat-food")

        // Issue 119, item 27: adding a sub-category reads the tree, never the whole ledger.
        assertEquals(loadsBefore, repo.loadCalls, "adding a category must not restore the ledger")
        assertTrue(repo.loadCategoriesCalls > 0, "adding a category reads the category tree")
        assertEquals(child, repo.readStored().categories[child.id])
        assertEquals(before + 1, repo.readStored().categories.size)
    }
}

class Milestone21UseCasesTest {
    private val date = LocalDate.of(2026, 12, 2)
    private val now: Instant = Instant.parse("2026-12-02T08:00:00Z")

    private fun repoWithCard(): FakeLedgerRepository {
        val (repo, _) = seededRepo()
        repo.saveAccounts(listOf(Account("acc-card", "Card", AccountKind.CARD, creditLimit = egp(20000))))
        AddAccount(repo)("Bank", AccountKind.BANK, egp(5000), "cat-opening", date, now)
        AddAccount(repo)("Wallet", AccountKind.CASH, egp(1000), "cat-opening", date, now.plusSeconds(1))
        return repo
    }

    @Test
    fun `split expense persists one event and a bad split persists nothing`() {
        val repo = repoWithCard()
        val cash = repo.accounts.getValue("acc-cash").id
        val before = repo.eventCount()
        val ok = AddSplitExpense(repo)(
            listOf(com.instinctappsv8.koshari.ledger.SplitPart(cash, egp(100))),
            listOf(
                com.instinctappsv8.koshari.ledger.SplitPart("cat-food", egp(60)),
                com.instinctappsv8.koshari.ledger.SplitPart("cat-food", egp(40)),
            ),
            date, now.plusSeconds(5),
        )
        assertEquals(before + 1, repo.eventCount())
        assertEquals(3, ok.legs.size)
        val after = repo.eventCount()
        assertFailsWith<IllegalArgumentException> {
            AddSplitExpense(repo)(
                listOf(com.instinctappsv8.koshari.ledger.SplitPart(cash, egp(100))),
                listOf(com.instinctappsv8.koshari.ledger.SplitPart("cat-food", egp(99))),
                date, now.plusSeconds(6),
            )
        }
        assertEquals(after, repo.eventCount())
    }

    @Test
    fun `card purchase raises the liability and rejects a cash account`() {
        val repo = repoWithCard()
        AddCardPurchase(repo)("acc-card", "cat-food", egp(2000), date, now.plusSeconds(5))
        assertEquals(egp(-2000), repo.readStored().balanceOf("acc-card"))
        val n = repo.eventCount()
        assertFailsWith<IllegalArgumentException> {
            AddCardPurchase(repo)("acc-cash", "cat-food", egp(10), date, now.plusSeconds(6))
        }
        assertEquals(n, repo.eventCount())
    }

    @Test
    fun `duplicate finder and net worth history are read only`() {
        val repo = repoWithCard()
        AddExpense(repo)("acc-cash", "cat-food", egp(45), date, now.plusSeconds(5))
        val n = repo.eventCount()
        assertEquals(1, FindPossibleDuplicates(repo)(EventKind.EXPENSE, "acc-cash", "cat-food", egp(45), date).size)
        val series = NetWorthHistory(repo)(date, date.plusDays(1))
        assertEquals(2, series.size)
        assertEquals(repo.readStored().netWorth(), series.last().second)
        assertEquals(n, repo.eventCount())
    }
}

class ArchiveAccountTest {
    private val date = LocalDate.of(2026, 12, 2)
    private val now: Instant = Instant.parse("2026-12-02T08:00:00Z")

    @Test
    fun `archived account keeps balance and history, refuses new postings, allows reversal and restore`() {
        val (repo, _) = seededRepo()
        AddAccount(repo)("Wallet", AccountKind.CASH, egp(500), "cat-opening", date, now)
        val wallet = repo.accounts.values.first { it.name == "Wallet" }
        val spend = AddExpense(repo)(wallet.id, "cat-food", egp(50), date, now.plusSeconds(1))
        ArchiveAccount(repo)(wallet.id)
        ArchiveAccount(repo)(wallet.id) // idempotent
        val l = repo.readStored()
        assertEquals(egp(450), l.balanceOf(wallet.id))
        assertEquals(l.netWorth(), egp(450))
        val n = repo.eventCount()
        assertFailsWith<IllegalArgumentException> { AddExpense(repo)(wallet.id, "cat-food", egp(1), date, now.plusSeconds(2)) }
        assertFailsWith<IllegalArgumentException> { AddIncome(repo)(wallet.id, "cat-salary", egp(1), date, now.plusSeconds(2)) }
        assertFailsWith<IllegalArgumentException> { EditTransaction(repo)(spend.id, egp(60), date, "cat-food", now.plusSeconds(3)) }
        assertEquals(n, repo.eventCount())
        // a rejected edit left the original active
        assertEquals(egp(450), repo.readStored().balanceOf(wallet.id))
        ReverseTransaction(repo)(spend.id, date, now.plusSeconds(4))
        assertEquals(egp(500), repo.readStored().balanceOf(wallet.id))
        ArchiveAccount(repo)(wallet.id, archived = false)
        AddExpense(repo)(wallet.id, "cat-food", egp(5), date, now.plusSeconds(5))
        assertEquals(egp(495), repo.readStored().balanceOf(wallet.id))
    }

    @Test
    fun `unknown account is rejected`() {
        val (repo, _) = seededRepo()
        assertFailsWith<IllegalArgumentException> { ArchiveAccount(repo)("nope") }
    }
}

/** F-027 bulk edit: per-event edit semantics (Director ruling 57858594), atomic, all or nothing. */
class BulkEditTest {
    private val d2 = LocalDate.of(2026, 12, 2)
    private val d3 = LocalDate.of(2026, 12, 3)
    private val d5 = LocalDate.of(2026, 12, 5)
    private val now: Instant = Instant.parse("2026-12-05T08:00:00Z")

    private fun repoWith(): Triple<FakeLedgerRepository, Account, Category> {
        val (repo, pair) = seededRepo()
        repo.saveCategories(listOf(Category("cat-fuel", "Fuel", CategoryKind.EXPENSE)))
        return Triple(repo, pair.first, pair.second)
    }

    @Test
    fun `bulk category change keeps money and dates and moves spending`() {
        val (repo, cash, food) = repoWith()
        val a = AddExpense(repo)(cash.id, food.id, egp(25), d2, now.minusSeconds(60), "lunch")
        val b = AddExpense(repo)(cash.id, food.id, egp(35), d3, now.minusSeconds(50))
        val posted = BulkEditTransactions(repo)(listOf(a.id, b.id), newCategoryId = "cat-fuel", createdAt = now)
        val l = repo.readStored()
        assertEquals(2, posted.size)
        assertEquals(egp(-60), l.balanceOf(cash.id))
        assertEquals(egp(60), l.spendingByCategory().getValue("cat-fuel"))
        assertEquals(setOf(d2, d3), posted.map { it.effectiveDate }.toSet())
        assertEquals("lunch", posted.first { it.effectiveDate == d2 }.note)
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `bulk date move earlier and later keeps as-of net worth right on both sides`() {
        val (repo, cash, food) = repoWith()
        val a = AddExpense(repo)(cash.id, food.id, egp(100), d3, now.minusSeconds(60))
        val b = AddExpense(repo)(cash.id, food.id, egp(50), d2, now.minusSeconds(50))
        BulkEditTransactions(repo)(listOf(a.id), newDate = d2, createdAt = now) // d3 to d2 (earlier)
        BulkEditTransactions(repo)(listOf(b.id), newDate = d5, createdAt = now.plusSeconds(1)) // d2 to d5 (later)
        val l = repo.readStored()
        val before = LocalDate.of(2026, 12, 1)
        assertEquals(egp(0), l.netWorthOn(before))
        assertEquals(egp(-100), l.netWorthOn(d2)) // a counts from d2, b is cancelled on its own date
        assertEquals(egp(-100), l.netWorthOn(d3))
        assertEquals(egp(-150), l.netWorthOn(d5))
        assertEquals(l.netWorth(), l.netWorthOn(d5))
        assertEquals(egp(-150), l.balanceOf(cash.id))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `bulk edit is all or nothing when one event is refused`() {
        val (repo, cash, food) = repoWith()
        val a = AddExpense(repo)(cash.id, food.id, egp(25), d2, now.minusSeconds(60))
        val b = AddExpense(repo)(cash.id, food.id, egp(35), d3, now.minusSeconds(50))
        ReverseTransaction(repo)(b.id, d3, now.minusSeconds(40))
        val saves = repo.savePostingCalls
        val events = repo.eventCount()
        assertFailsWith<IllegalArgumentException> {
            BulkEditTransactions(repo)(listOf(a.id, b.id), newCategoryId = "cat-fuel", createdAt = now)
        }
        assertEquals(saves, repo.savePostingCalls)
        assertEquals(events, repo.eventCount())
        assertEquals(false, repo.isReversed(a.id))
        assertEquals(egp(-25), repo.readStored().balanceOf(cash.id))
    }

    @Test
    fun `bulk edit refuses an empty selection a duplicate a no-op and an unknown event`() {
        val (repo, cash, food) = repoWith()
        val a = AddExpense(repo)(cash.id, food.id, egp(25), d2, now.minusSeconds(60))
        val saves = repo.savePostingCalls
        assertFailsWith<IllegalArgumentException> { BulkEditTransactions(repo)(emptyList(), newDate = d3, createdAt = now) }
        assertFailsWith<IllegalArgumentException> { BulkEditTransactions(repo)(listOf(a.id, a.id), newDate = d3, createdAt = now) }
        assertFailsWith<IllegalArgumentException> { BulkEditTransactions(repo)(listOf(a.id), createdAt = now) }
        assertFailsWith<IllegalArgumentException> { BulkEditTransactions(repo)(listOf("nope"), newDate = d3, createdAt = now) }
        assertEquals(saves, repo.savePostingCalls)
    }

    @Test
    fun `bulk edit refuses transfers and a category of the wrong kind`() {
        val (repo, cash, food) = repoWith()
        val bank = Account("acc-bank", "Bank", AccountKind.BANK)
        repo.saveAccounts(listOf(bank))
        val transfer = AddTransfer(repo)(cash.id, bank.id, egp(10), d2, now.minusSeconds(70)).single()
        val a = AddExpense(repo)(cash.id, food.id, egp(25), d2, now.minusSeconds(60))
        val saves = repo.savePostingCalls
        assertFailsWith<IllegalArgumentException> { BulkEditTransactions(repo)(listOf(transfer.id), newDate = d3, createdAt = now) }
        assertFailsWith<IllegalArgumentException> { BulkEditTransactions(repo)(listOf(a.id), newCategoryId = "cat-salary", createdAt = now) }
        assertEquals(saves, repo.savePostingCalls)
    }

    @Test
    fun `bulk edit onto an archived account event is refused whole`() {
        val (repo, cash, food) = repoWith()
        val a = AddExpense(repo)(cash.id, food.id, egp(25), d2, now.minusSeconds(60))
        repo.saveAccounts(listOf(cash.copy(archived = true)))
        val saves = repo.savePostingCalls
        assertFailsWith<IllegalArgumentException> { BulkEditTransactions(repo)(listOf(a.id), newCategoryId = "cat-fuel", createdAt = now) }
        assertEquals(saves, repo.savePostingCalls)
        assertEquals(false, repo.isReversed(a.id))
    }

    @Test
    fun `an edited income keeps its sign through a bulk date change`() {
        val (repo, cash, _) = repoWith()
        val inc = AddIncome(repo)(cash.id, "cat-salary", egp(1000), d3, now.minusSeconds(60))
        BulkEditTransactions(repo)(listOf(inc.id), newDate = d2, createdAt = now)
        assertEquals(egp(1000), repo.readStored().balanceOf(cash.id))
        assertEquals(egp(1000), repo.readStored().netWorthOn(d2))
    }
}

/** P-18 delete, restore and purge (Step 2.2c domain use cases). */
class TrashUseCasesTest {
    private val d1 = LocalDate.of(2026, 12, 1)
    private val now: Instant = Instant.parse("2026-12-02T08:00:00Z")
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val fees = Category("cat-fees", "Bank fees", CategoryKind.EXPENSE)

    private fun seededRepo(): Pair<FakeLedgerRepository, List<LedgerEvent>> {
        val repo = FakeLedgerRepository()
        repo.saveAccounts(listOf(cash, bank))
        repo.saveCategories(listOf(fees))
        val posted = AddTransfer(repo)(
            cash.id, bank.id, egp(5000), d1, now.minusSeconds(60),
            fee = egp(5), feeAccountId = cash.id, feeCategoryId = fees.id,
        )
        return repo to posted
    }

    @Test
    fun `delete trashes the whole group and posts the reversals`() {
        val (repo, posted) = seededRepo()
        val entry = DeleteTransaction(repo)(posted.first().id, d1.plusDays(1), now, "deleted")
        val ledger = repo.readStored()
        // One event since 18 December 2026: the transfer carries its fee, so the trash entry holds
        // one original and one reversal, and the whole transfer is what gets undone.
        assertEquals(listOf(EventKind.TRANSFER), entry.events.map { it.kind })
        assertEquals(egp(0), ledger.balanceOf(cash.id))
        assertEquals(egp(0), ledger.balanceOf(bank.id))
        assertTrue(posted.all { repo.isReversed(it.id) })
        assertEquals(listOf(entry), repo.loadTrash())
    }

    @Test
    fun `a deletion reverses on the deletion date and does not reach back into an earlier day`() {
        // F6 / A-01 rule 10: the production path is DeleteTransaction forwarding its own date, so the
        // convention is pinned here as well as at Ledger.reverse in core-ledger (DatingConventionsTest).
        val (repo, posted) = seededRepo()
        val deletedOn = d1.plusDays(4)
        DeleteTransaction(repo)(posted.first().id, deletedOn, now, "deleted")
        val ledger = repo.readStored()
        val reversals = ledger.events.filter { it.kind == EventKind.REVERSAL }
        assertEquals(1, reversals.size)
        assertEquals(setOf(deletedOn), reversals.map { it.effectiveDate }.toSet())
        // Read the persisted originals back, not the list returned before the deletion: a deletion that
        // rewrote an original's stored date would leave `posted` untouched and this check would pass for
        // the wrong reason.
        val postedIds = posted.map { it.id }.toSet()
        val reloadedOriginals = ledger.events.filter { it.id in postedIds }
        assertEquals(posted.map { it.id to it.effectiveDate }.toSet(), reloadedOriginals.map { it.id to it.effectiveDate }.toSet())
        assertEquals(setOf(d1), reloadedOriginals.map { it.effectiveDate }.toSet())
        // A report read as of the day before the deletion still shows what was known then.
        assertEquals(egp(-5), ledger.netWorthOn(deletedOn.minusDays(1)))
        assertEquals(egp(-5), ledger.netWorthOn(d1))
        // And the correction lands on the day it was made.
        assertEquals(egp(0), ledger.netWorthOn(deletedOn))
    }

    @Test
    fun `delete refuses an unknown event, an already deleted one and a reversal`() {
        val (repo, posted) = seededRepo()
        assertFailsWith<IllegalArgumentException> { DeleteTransaction(repo)("nope", d1, now) }
        DeleteTransaction(repo)(posted.first().id, d1, now)
        val count = repo.eventCount()
        assertFailsWith<IllegalArgumentException> { DeleteTransaction(repo)(posted.first().id, d1, now) }
        val reversal = repo.readStored().events.first { it.kind == EventKind.REVERSAL }
        assertFailsWith<IllegalArgumentException> { DeleteTransaction(repo)(reversal.id, d1, now) }
        assertEquals(count, repo.eventCount())
        assertEquals(1, repo.loadTrash().size)
    }

    @Test
    fun `restore re-posts the transfer on its original date and empties the trash`() {
        val (repo, posted) = seededRepo()
        val entry = DeleteTransaction(repo)(posted.first().id, d1, now)
        val copies = RestoreTrashEntry(repo)(entry.id, now.plusSeconds(60))
        val ledger = repo.readStored()
        assertEquals(1, copies.size)
        assertEquals(emptyList(), repo.loadTrash())
        assertEquals(egp(-5005), ledger.balanceOf(cash.id))
        assertEquals(egp(5000), ledger.balanceOf(bank.id))
        assertEquals(setOf(d1), copies.map { it.effectiveDate }.toSet())
        assertEquals(1, copies.map { it.groupId }.distinct().size)
        assertTrue(copies.none { copy -> posted.any { it.id == copy.id } })
        assertTrue(copies.none { repo.isReversed(it.id) })
    }

    @Test
    fun `restore is refused whole when an account is archived and the entry stays`() {
        val (repo, posted) = seededRepo()
        val entry = DeleteTransaction(repo)(posted.first().id, d1, now)
        ArchiveAccount(repo)(cash.id)
        val count = repo.eventCount()
        assertFailsWith<IllegalArgumentException> { RestoreTrashEntry(repo)(entry.id, now.plusSeconds(60)) }
        assertEquals(count, repo.eventCount())
        assertEquals(listOf(entry), repo.loadTrash())
    }

    @Test
    fun `restore of an unknown entry is refused`() {
        val (repo, _) = seededRepo()
        assertFailsWith<IllegalArgumentException> { RestoreTrashEntry(repo)("nope", now) }
    }

    @Test
    fun `purge removes only the entry and never the trail`() {
        val (repo, posted) = seededRepo()
        val entry = DeleteTransaction(repo)(posted.first().id, d1, now)
        val count = repo.eventCount()
        PurgeTrashEntry(repo)(entry.id)
        assertEquals(emptyList(), repo.loadTrash())
        assertEquals(count, repo.eventCount())
        assertEquals(egp(0), repo.readStored().balanceOf(cash.id))
        assertFailsWith<IllegalArgumentException> { PurgeTrashEntry(repo)(entry.id) }
    }

    @Test
    fun `an edited expense can be deleted and restored on its own`() {
        val repo = FakeLedgerRepository()
        repo.saveAccounts(listOf(cash, bank))
        repo.saveCategories(listOf(fees))
        val spent = AddExpense(repo)(cash.id, fees.id, egp(100), d1, now.minusSeconds(60))
        // The edit reverses the original and posts a replacement that keeps the
        // original's group id (P-02), so the group now holds one reversed event.
        val edited = EditTransaction(repo)(spent.id, egp(120), d1.plusDays(1), fees.id, now.minusSeconds(30))
        val entry = DeleteTransaction(repo)(edited.id, d1.plusDays(2), now)
        assertEquals(listOf(edited.id), entry.events.map { it.id })
        assertEquals(egp(0), repo.readStored().balanceOf(cash.id))
        val copies = RestoreTrashEntry(repo)(entry.id, now.plusSeconds(60))
        assertEquals(1, copies.size)
        assertEquals(edited.effectiveDate, copies.single().effectiveDate)
        assertEquals(edited.legs.map { it.amount }, copies.single().legs.map { it.amount })
        assertEquals(egp(-120), repo.readStored().balanceOf(cash.id))
        assertEquals(emptyList(), repo.loadTrash())
    }

    @Test
    fun `the trash lists the newest delete first`() {
        val (repo, _) = seededRepo()
        val first = AddTransfer(repo)(cash.id, bank.id, egp(100), d1, now.minusSeconds(50)).single()
        val second = AddTransfer(repo)(cash.id, bank.id, egp(200), d1, now.minusSeconds(40)).single()
        val older = DeleteTransaction(repo)(first.id, d1, now.minusSeconds(30))
        val newer = DeleteTransaction(repo)(second.id, d1, now)
        assertEquals(listOf(newer.id, older.id), ListTrash(repo)().map { it.id })
    }

    @Test
    fun `the trash keeps an entry for 90 days and purges it on the purge date`() {
        val (repo, posted) = seededRepo()
        val entry = DeleteTransaction(repo)(posted.first().id, d1, now)
        val deletedAt = entry.deletedAt

        assertEquals(deletedAt.plus(90, ChronoUnit.DAYS), TrashRetention.purgeAt(deletedAt))

        // A day short of the window nothing is purged, and the entry is still restorable.
        assertEquals(emptyList(), PurgeExpiredTrash(repo)(deletedAt.plus(89, ChronoUnit.DAYS)))
        assertEquals(listOf(entry), repo.loadTrash())

        // On the purge date the entry goes, and the trail is exactly as long as it was.
        val events = repo.eventCount()
        assertEquals(listOf(entry.id), PurgeExpiredTrash(repo)(deletedAt.plus(90, ChronoUnit.DAYS)))
        assertEquals(emptyList(), repo.loadTrash())
        assertEquals(events, repo.eventCount())
        assertEquals(egp(0), repo.readStored().balanceOf(cash.id))
    }

    @Test
    fun `a sweep tolerates an entry another sweep already removed`() {
        val (repo, _) = seededRepo()
        val first = AddTransfer(repo)(cash.id, bank.id, egp(100), d1, now.minusSeconds(50)).single()
        val second = AddTransfer(repo)(cash.id, bank.id, egp(200), d1, now.minusSeconds(40)).single()
        val old = DeleteTransaction(repo)(first.id, d1, now.minusSeconds(30))
        val recent = DeleteTransaction(repo)(second.id, d1, now.minusSeconds(20))
        val past = now.plus(91, ChronoUnit.DAYS)

        // The launch sweep and the Trash screen can run at the same time. This double is the loser
        // of that race: the row it was about to remove is already gone, and its own removal throws.
        // It is the first entry the sweep reaches (newest delete first), so the test also shows the
        // sweep carries on to the one after it.
        val racing = object : LedgerRepository by repo {
            override fun deleteTrashEntry(trashId: String) {
                if (trashId == recent.id) {
                    repo.deleteTrashEntry(trashId)
                    throw IllegalStateException("already removed by the other sweep")
                }
                repo.deleteTrashEntry(trashId)
            }
        }

        // The work is done, so the sweep reports it and carries on to the next expired entry, in the
        // trash's own order: newest delete first.
        assertEquals(listOf(recent.id, old.id), PurgeExpiredTrash(racing)(past))
        assertEquals(emptyList(), racing.loadTrash())
    }

    @Test
    fun `a purge failure that leaves the entry in the trash is rethrown`() {
        val (repo, _) = seededRepo()
        val posted = AddTransfer(repo)(cash.id, bank.id, egp(100), d1, now.minusSeconds(50)).single()
        val entry = DeleteTransaction(repo)(posted.id, d1, now.minusSeconds(30))
        val past = now.plus(91, ChronoUnit.DAYS)

        // The row is still there when the removal fails, so the purge did not happen. Swallowing
        // this would leave an entry past its window listed and restorable, with no error anywhere.
        val failing = object : LedgerRepository by repo {
            override fun deleteTrashEntry(trashId: String) {
                throw IllegalStateException("the row could not be removed")
            }
        }

        val balanceBefore = failing.readStored().balanceOf(cash.id)
        val thrown = runCatching { PurgeExpiredTrash(failing)(past) }
        assertEquals("the row could not be removed", thrown.exceptionOrNull()?.message)
        assertEquals(listOf(entry.id), failing.loadTrash().map { it.id })
        // Nothing was reported as purged and nothing was deleted: the ledger is untouched.
        assertEquals(balanceBefore, failing.readStored().balanceOf(cash.id))
    }

    @Test
    fun `an entry is restorable on the last day of its window`() {
        val (repo, posted) = seededRepo()
        val entry = DeleteTransaction(repo)(posted.first().id, d1, now)
        val lastDay = entry.deletedAt.plus(89, ChronoUnit.DAYS)

        // Inside the window the purge leaves it alone, and the restore puts the same group back on
        // the accounts it came from. Listing the entry is not the same as being able to restore it.
        assertEquals(emptyList(), PurgeExpiredTrash(repo)(lastDay))
        assertEquals(listOf(entry.id), repo.loadTrash().map { it.id })

        val copies = RestoreTrashEntry(repo)(entry.id, lastDay)

        assertTrue(copies.isNotEmpty())
        assertEquals(emptyList(), repo.loadTrash())
        val ledger = repo.readStored()
        assertEquals(egp(-5005), ledger.balanceOf(cash.id))
        assertEquals(egp(5000), ledger.balanceOf(bank.id))
    }

    @Test
    fun `purging the expired entries leaves the ones still inside the window`() {
        val (repo, _) = seededRepo()
        val first = AddTransfer(repo)(cash.id, bank.id, egp(100), d1, now.minusSeconds(50)).single()
        val second = AddTransfer(repo)(cash.id, bank.id, egp(200), d1, now.minusSeconds(40)).single()
        val old = DeleteTransaction(repo)(first.id, d1, now.minusSeconds(30))
        val recent = DeleteTransaction(repo)(second.id, d1, now)

        assertEquals(
            listOf(old.id),
            PurgeExpiredTrash(repo)(old.deletedAt.plus(90, ChronoUnit.DAYS)),
        )
        assertEquals(listOf(recent.id), ListTrash(repo)().map { it.id })
    }

    @Test
    fun `issuing a statement stores the amount it was issued with, and a later entry cannot move it`() {
        val repo = FakeLedgerRepository()
        val card = Account("acc-card", "Visa", AccountKind.CARD, statementDay = 15, dueDay = 5)
        val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
        repo.saveAccounts(listOf(card))
        repo.saveCategories(listOf(food))
        val closing = LocalDate.of(2027, 1, 15)
        AddExpense(repo)("acc-card", food.id, egp(200), LocalDate.of(2027, 1, 10), now)

        val issued = IssueStatement(repo)("acc-card", closing, LocalDate.of(2027, 1, 16), 1_700_000_000_000L)

        assertEquals(egp(200), issued.owedAtClosing, "the amount owed at closing is stored at issue")

        // DIR-08: an entry posted later, inside the already-closed period, restates the ledger and
        // must not restate the statement that was issued from it.
        AddExpense(repo)("acc-card", food.id, egp(50), LocalDate.of(2027, 1, 12), now)
        assertEquals(egp(200), repo.loadIssuedStatement("acc-card", closing)?.owedAtClosing)
        val frozen = GetCardStatement(repo)("acc-card", closing, LocalDate.of(2027, 1, 20))
        assertEquals(egp(200), frozen.owedAtClosing, "the issued statement keeps the figure it was issued with")
    }
}

/**
 * F-002 (D-046): the card is a view of the account, so linking and unlinking it move no money. The
 * balance and the event count are asserted on both sides of each call, because "posts nothing" is
 * the part of the ruling a later change could break without any screen noticing.
 */
class DebitCardUseCaseTest {
    private val date = LocalDate.of(2026, 12, 2)
    private val now: Instant = Instant.parse("2026-12-02T08:00:00Z")

    @Test
    fun `linking a card posts nothing and unlinking leaves the account and its events alone`() {
        val repo = FakeLedgerRepository()
        val bank = Account("acc-bank", "CIB", AccountKind.BANK)
        val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
        repo.saveAccounts(listOf(bank))
        repo.saveCategories(listOf(food))
        AddExpense(repo)(bank.id, food.id, egp(25), date, now)
        val eventsBefore = repo.eventCount()
        val balanceBefore = repo.readStored().balanceOf(bank.id)

        SetDebitCard(repo)(bank.id, DebitCard("Salary card", "4242"))

        assertEquals("Salary card", repo.readStored().accounts.getValue(bank.id).debitCard?.label)
        assertEquals("4242", repo.readStored().accounts.getValue(bank.id).debitCard?.last4)
        assertEquals(eventsBefore, repo.eventCount())
        assertEquals(balanceBefore, repo.readStored().balanceOf(bank.id))
        assertEquals(1, repo.readStored().accounts.size, "a card is not a second account")

        SetDebitCard(repo)(bank.id, null)

        assertNull(repo.readStored().accounts.getValue(bank.id).debitCard)
        assertEquals(eventsBefore, repo.eventCount())
        assertEquals(balanceBefore, repo.readStored().balanceOf(bank.id))
        assertEquals("CIB", repo.readStored().accounts.getValue(bank.id).name)
    }

    @Test
    fun `a card is refused on an account that is not a bank account`() {
        val (repo, pair) = seededRepo()
        val (cash, _) = pair

        assertFailsWith<IllegalArgumentException> { SetDebitCard(repo)(cash.id, DebitCard()) }
        assertNull(repo.readStored().accounts.getValue(cash.id).debitCard)
        assertFailsWith<IllegalArgumentException> { SetDebitCard(repo)("missing", DebitCard()) }
    }
}

/**
 * F-006 (D-047): the flag moves the balance out of the totals and nothing else. The assertions on
 * the event count, the account's own balance and its category spending are the point: the ruling
 * forbids the exclusion from becoming a way to make real spending disappear.
 */
class AccountExclusionUseCaseTest {
    private val date = LocalDate.of(2026, 12, 2)
    private val now: Instant = Instant.parse("2026-12-02T08:00:00Z")

    @Test
    fun `excluding an account leaves the totals without it and leaves its events where they are`() {
        val repo = FakeLedgerRepository()
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
        repo.saveAccounts(listOf(cash))
        repo.saveCategories(listOf(food))
        AddExpense(repo)(cash.id, food.id, egp(25), date, now)
        val eventsBefore = repo.eventCount()
        val balanceBefore = repo.readStored().balanceOf(cash.id)

        SetAccountExcluded(repo)(cash.id, true)

        assertTrue(repo.readStored().accounts.getValue(cash.id).excluded)
        assertEquals(egp(0), repo.readStored().netWorth())
        assertEquals(eventsBefore, repo.eventCount(), "the flag posts nothing and reverses nothing")
        assertEquals(balanceBefore, repo.readStored().balanceOf(cash.id), "the account's own balance is untouched")
        assertEquals(egp(25), repo.readStored().spendingByCategory()[food.id], "its spending still counts")

        SetAccountExcluded(repo)(cash.id, false)

        assertEquals(egp(-25), repo.readStored().netWorth())
        assertFailsWith<IllegalArgumentException> { SetAccountExcluded(repo)("missing", true) }
    }
}
