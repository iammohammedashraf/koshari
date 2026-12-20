package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import com.instinctappsv8.koshari.ledger.TrashEntry
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.ledger.postAdjustment
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.netWorthSeries
import com.instinctappsv8.koshari.ledger.possibleDuplicates
import com.instinctappsv8.koshari.ledger.postCardPurchase
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postSplitExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.plans.Budget
import com.instinctappsv8.koshari.plans.BudgetCancel
import com.instinctappsv8.koshari.plans.BudgetHistory
import com.instinctappsv8.koshari.plans.BudgetStatus
import com.instinctappsv8.koshari.plans.Budgets
import com.instinctappsv8.koshari.plans.CardCycle
import com.instinctappsv8.koshari.plans.CardStatement
import com.instinctappsv8.koshari.plans.CardStatements
import com.instinctappsv8.koshari.plans.IssuedStatement
import java.time.temporal.ChronoUnit
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.ledger.localDate
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/**
 * Use cases (docs/03 3.2, layer 4). Each loads the ledger, posts through
 * core-ledger (so every policy guard applies), and persists the new tail.
 * Threading: synchronous, matching LedgerStore; the UI layer wraps these on a
 * background dispatcher.
 */

/**
 * High-water mark of the persisted trail: [Ledger.restore] assigns seq from 0
 * contiguously, so the last persisted event's seq is size - 1 (-1 when empty).
 * savePosting re-checks this against the database inside its transaction, so
 * a concurrent writer can never be silently overwritten.
 */
private val Ledger.persistedWatermark: Int get() = events.size - 1

class AddExpense(private val repo: LedgerRepository) {
    operator fun invoke(
        accountId: String,
        categoryId: String,
        amount: Money,
        date: LocalDate,
        createdAt: Instant,
        note: String? = null,
        source: EventSource = EventSource.MANUAL,
    ): LedgerEvent {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val event = ledger.postExpense(accountId, categoryId, amount, date, createdAt, note, source)
        repo.savePosting(ledger, watermark)
        return event
    }
}

class AddIncome(private val repo: LedgerRepository) {
    operator fun invoke(
        accountId: String,
        categoryId: String,
        amount: Money,
        date: LocalDate,
        createdAt: Instant,
        note: String? = null,
        source: EventSource = EventSource.MANUAL,
    ): LedgerEvent {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val event = ledger.postIncome(accountId, categoryId, amount, date, createdAt, note, source)
        repo.savePosting(ledger, watermark)
        return event
    }
}

/**
 * P-03: a transfer moves value between own accounts; an optional fee is a
 * separate expense event in the same group, committed atomically with it.
 */
class AddTransfer(private val repo: LedgerRepository) {
    operator fun invoke(
        fromAccountId: String,
        toAccountId: String,
        amount: Money,
        date: LocalDate,
        createdAt: Instant,
        fee: Money? = null,
        feeAccountId: String? = null,
        feeCategoryId: String? = null,
        note: String? = null,
    ): List<LedgerEvent> {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val events = ledger.postTransfer(
            fromAccountId, toAccountId, amount, date, createdAt, fee, feeAccountId, feeCategoryId, note,
        )
        repo.savePosting(ledger, watermark)
        return events
    }
}

/**
 * A submission id that already wrote an account, arriving again with different values.
 *
 * The same draft resubmitted unchanged is answered with the account it wrote, but a changed one
 * cannot be: its opening balance has already posted, and a second posting would double it. Nothing
 * is written, so the caller is told rather than handed an account that does not hold what was typed.
 */
class DraftAlreadySavedException(val accountId: String) :
    IllegalStateException("account $accountId was already saved from this submission")

/**
 * Creates an account and, when [openingBalance] is non-zero, posts its opening
 * balance (P-02: opening balances are events too). The category must be an
 * OPENING_BALANCE category. The account row, the opening posting and the
 * opening-event link commit in ONE transaction
 * ([LedgerRepository.saveAccountWithOpening]), so a rejected watermark cannot
 * leave the account persisted without its opening balance.
 */
class AddAccount(private val repo: LedgerRepository) {
    operator fun invoke(
        name: String,
        kind: AccountKind,
        openingBalance: Money,
        openingCategoryId: String,
        date: LocalDate,
        createdAt: Instant,
        creditLimit: Money? = null,
        statementDay: Int? = null,
        dueDay: Int? = null,
        /** F-005: a mobile wallet's phone number. A label, not a posting; blank means none. */
        phoneNumber: String? = null,
        /**
         * The opening-balance category to create, when the ledger has none yet. It commits in the
         * same transaction as the account and the opening posting, so a rejected account write
         * cannot leave an orphan category behind. Null when the category already exists or when
         * there is no opening balance to post.
         */
        newOpeningCategory: Category? = null,
        /**
         * The submission's own identity, saved with the form draft so it survives recreation.
         * Two calls that carry the same id are the same submission, which is what stops a
         * recreated screen from writing the account and its opening balance twice.
         */
        accountId: String = newId(),
    ): Account {
        require(name.isNotBlank()) { "account name must not be blank" }
        require(newOpeningCategory == null || newOpeningCategory.kind == CategoryKind.OPENING_BALANCE) {
            "the opening category must be an OPENING_BALANCE category"
        }
        require(newOpeningCategory == null || newOpeningCategory.id == openingCategoryId) {
            "the opening category must be the one the posting uses"
        }
        // P-12: reject non-EGP input even on the zero-balance fast path.
        Koshari10.requireEgp(openingBalance)
        creditLimit?.let { Koshari10.requireEgp(it) }
        // D-077: the same rule Account enforces, refused here so the form path fails before it
        // builds the account and its opening posting.
        require(creditLimit == null || kind == AccountKind.CARD || kind == AccountKind.PAYLATER) {
            "a credit limit applies to a card or pay-later account, not to a $kind account"
        }
        val account = Account(
            id = accountId,
            name = name.trim(),
            kind = kind,
            creditLimit = creditLimit,
            statementDay = statementDay,
            dueDay = dueDay,
            phoneNumber = phoneNumber?.trim()?.ifBlank { null },
        )
        // P-04: a card or pay-later account holds a liability, so the number the user types is what
        // is owed and the balance it posts is negative. The field keeps its wording; the sign is the
        // ledger's, and it is settled here rather than trusted from the screen.
        val openingAmount = if (account.isLiability) -openingBalance else openingBalance
        if (openingBalance.isZero()) {
            // No opening balance posts, so nothing needs a category; a caller that passes one
            // would create it for no reason.
            require(newOpeningCategory == null) { "a zero opening balance needs no category" }
            // Nothing is posted, so there is no second event to guard against: the id is the row's
            // primary key, and not rewriting that row is the whole of idempotency here. The store
            // answers whether it wrote the row, so the ordinary submission still never reads the
            // ledger, which is what lets a zero balance succeed on a store whose read is failing.
            // The id is the row's primary key, so a retry of this submission must not rewrite a
            // row that is already there: it would put back the flags the form was built with. A row
            // that is already there is either this same draft arriving twice, or a form restored
            // with this id and then edited; only here is the ledger read, to answer which it is.
            if (repo.insertAccountIfAbsent(account)) return account
            val loaded = repo.readStored()
            val stored = loaded.accounts[accountId]
                ?: throw IllegalStateException(
                    "account $accountId was reported present but is not in the ledger",
                )
            // Unchanged, it is the same draft arriving twice and is answered with what it wrote.
            // The comparison is the same one the opening-balance path uses, so the posted opening
            // balance counts: a first submission that posted 100 and a retry that says zero are not
            // the same draft, and reporting success would close the form on a balance the ledger
            // does not hold.
            if (sameDraft(stored, loaded, account, openingAmount)) return stored
            // Changed, there is nothing here that can write the edit: the row, its balance and its
            // flags belong to the first submission. Reporting success would close the form on
            // values the ledger does not hold, so it is refused and the screen says the account
            // already exists.
            throw DraftAlreadySavedException(accountId)
        }
        // A draft survives recreation, so the same submission can arrive twice: the first write
        // commits, the recreated screen loses the result and the user taps Add again. Finding the
        // id in the ledger means this exact draft is already written, so the call answers with the
        // account it wrote instead of writing a second one and a second opening posting. This is
        // also the ledger the save is checked against, so there is one read and no window between a
        // lookup and the save in which another writer's commit could move the watermark.
        val loaded = repo.readStored()
        loaded.accounts[accountId]?.let { stored ->
            // Unchanged, this is the same draft arriving twice and is answered with what it wrote.
            // Changed, it is refused: the opening balance posted on the first tap and posting it
            // again would double the account, so there is nothing here that can write the edit.
            if (sameDraft(stored, loaded, account, openingAmount)) return stored
            throw DraftAlreadySavedException(accountId)
        }
        // The in-memory ledger fixes its accounts at construction, so the
        // opening balance posts on a replay of the trail that includes the new
        // account; the account, the posting and the opening-event link then
        // commit in ONE transaction, so a rejected watermark cannot leave the
        // account persisted without its opening balance.
        // A category offered as new must actually be new. A caller that hands over an id the ledger
        // already holds is not creating anything, and posting against it would attach this account's
        // opening balance to an unrelated existing row; the pairing is checked here rather than
        // trusted from the screen (Director Entry 017).
        require(newOpeningCategory == null || newOpeningCategory.id !in loaded.categories) {
            "a new opening category must not already exist"
        }
        val watermark = loaded.persistedWatermark
        // A category created with this account is part of the same write, so the replay that posts
        // the opening balance already knows it.
        val categories = if (newOpeningCategory != null) {
            loaded.categories + (newOpeningCategory.id to newOpeningCategory)
        } else {
            loaded.categories
        }
        val posting = Ledger.restore(
            loaded.accounts + (account.id to account),
            categories,
            loaded.events,
            loaded.persistedReversedEventIds,
            loaded.persistedProtectedEventIds,
            loaded.persistedSnapshotVersions,
        )
        val openingEvent = posting.postOpeningBalance(account.id, openingAmount, openingCategoryId, date, createdAt)
        repo.saveAccountWithOpening(
            account, openingEvent.id, posting, watermark, listOfNotNull(newOpeningCategory),
        )
        return account
    }

    /**
     * Whether [stored], found under this submission's id, already holds exactly what this call
     * would write.
     *
     * The opening balance is compared against the account's own opening event rather than against
     * its balance: a balance moves with every later posting, and the opening event is the one thing
     * this call would post. A zero opening balance posts no event, so there the account row is the
     * whole record and a zero balance is what matches it.
     */
    private fun sameDraft(stored: Account, ledger: Ledger, account: Account, openingAmount: Money): Boolean {
        if (!sameAccountFields(stored, account)) return false
        val openingLeg = ledger.events
            .firstOrNull { event ->
                event.kind == EventKind.OPENING_BALANCE && event.legs.any { it.accountId == account.id }
            }
            ?.legs
            ?.first { it.accountId == account.id }
        return if (openingLeg == null) openingAmount.isZero() else openingLeg.amount == openingAmount
    }

    /**
     * The fields a submission sets. The flags are deliberately not among them: the form never sets
     * `excluded` or `archived`, so a retry carrying them would clear a flag the user set after the
     * first tap, which is the defect this comparison exists to keep out.
     */
    private fun sameAccountFields(stored: Account, account: Account): Boolean =
        stored.name == account.name && stored.kind == account.kind &&
            stored.creditLimit == account.creditLimit &&
            stored.statementDay == account.statementDay && stored.dueDay == account.dueDay &&
            stored.phoneNumber == account.phoneNumber
}

class AddCategory(private val repo: LedgerRepository) {
    operator fun invoke(
        name: String,
        kind: CategoryKind,
        parentId: String? = null,
        countsAsSpending: Boolean = true,
    ): Category {
        require(name.isNotBlank()) { "category name must not be blank" }
        // The tree is read once, and only the tree: adding a category asks about its parent, the
        // depth below it and the order of its siblings, none of which is in the event trail
        // (issue 119, item 27).
        val categories = repo.loadCategories()
        if (parentId != null) {
            // F-040/P-15: a sub-category needs an existing parent of the same
            // kind, or the tree and its rollups corrupt.
            val parent = categories[parentId]
                ?: throw IllegalArgumentException("unknown parent category $parentId")
            require(parent.kind == kind) {
                "sub-category kind $kind must match parent kind ${parent.kind}"
            }
            // F-040 (Owner, 16:48): the tree is at most five levels - folder, parent, then subs -
            // and everything below the parent is optional. A sixth level is refused.
            require(categoryDepth(categories.values, parentId) < MAX_CATEGORY_LEVELS - 1) {
                "that would put a category at a sixth level"
            }
        }
        // F-040: a new category lands at the end of its sibling group, so adding one never
        // reorders the tree the user already arranged.
        val nextOrder = categories.values
            .filter { it.parentId == parentId }
            .maxOfOrNull { it.sortOrder }
            ?.plus(1)
            ?: 0
        val category = Category(
            id = newId(), name = name.trim(), kind = kind,
            parentId = parentId, countsAsSpending = countsAsSpending,
            sortOrder = nextOrder,
        )
        repo.saveCategories(listOf(category))
        return category
    }
}

/**
 * Edits a posted transaction by reversal + replacement (P-18): the original is
 * reversed and the replacement posts fresh. The replacement keeps the
 * original's kind and account leg; amount, category, date and note may change.
 * Only EXPENSE/INCOME shapes (one account leg + one category leg) are editable
 * here; transfers and plan payments are reversed and re-entered instead.
 */
class EditTransaction(private val repo: LedgerRepository) {
    operator fun invoke(
        eventId: String,
        newAmount: Money,
        newDate: LocalDate,
        newCategoryId: String,
        createdAt: Instant,
        newNote: String? = null,
    ): LedgerEvent {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val replacement = ledger.editedReplacement(eventId, newAmount, newDate, newCategoryId, createdAt, newNote)
        val posted = ledger.edit(eventId, replacement, createdAt)
        repo.savePosting(ledger, watermark)
        return posted
    }
}

/**
 * The replacement for an in-place edit: same kind, source, group and account leg; amount, date,
 * category and note come from the caller. Shared by single and bulk edit so both obey one rule set.
 */
private fun Ledger.editedReplacement(
    eventId: String,
    newAmount: Money,
    newDate: LocalDate,
    newCategoryId: String,
    createdAt: Instant,
    newNote: String?,
): LedgerEvent {
    val original = events.firstOrNull { it.id == eventId }
        ?: throw IllegalArgumentException("unknown event $eventId")
    require(original.kind == EventKind.EXPENSE || original.kind == EventKind.INCOME) {
        "only expense and income events can be edited in place, got ${original.kind}"
    }
    require(original.legs.count { it.accountId != null } == 1 &&
        original.legs.count { it.categoryId != null } == 1) {
        "only events with one account leg and one category leg can be edited in place"
    }
    // Creation helpers reject non-positive amounts; edits must match them.
    require(newAmount > Money.zero(Currency.EGP)) {
        "edited amount must be positive, got ${newAmount.format()}"
    }
    val accountLeg = original.legs.first { it.accountId != null }
    // Expenses draw the account down and feed the category; income is the mirror.
    val accountAmount = if (original.kind == EventKind.EXPENSE) -newAmount else newAmount
    return LedgerEvent(
        id = newId(),
        effectiveDate = newDate,
        createdAt = createdAt,
        kind = original.kind,
        groupId = original.groupId,
        note = newNote,
        source = original.source,
        legs = listOf(
            LedgerLeg(id = newId(), accountId = accountLeg.accountId, amount = accountAmount),
            LedgerLeg(id = newId(), categoryId = newCategoryId, amount = -accountAmount),
        ),
    )
}

/**
 * F-027 bulk edit: change the category and/or the date of several expense/income events at once.
 * Every event goes through the same per-event edit as [EditTransaction] (the original is reversed on
 * its ORIGINAL date, the replacement posts on its own date, amount, account, note and source are
 * kept), against ONE ledger read, and the whole batch is saved in ONE transaction. All or nothing:
 * if any event is refused (unknown, already reversed, a shape that cannot be edited in place, an
 * archived or debt-bound account, a category of the wrong kind) nothing is saved.
 */
class BulkEditTransactions(private val repo: LedgerRepository) {
    operator fun invoke(
        eventIds: List<String>,
        newCategoryId: String? = null,
        newDate: LocalDate? = null,
        createdAt: Instant,
    ): List<LedgerEvent> {
        require(eventIds.isNotEmpty()) { "select at least one transaction" }
        require(eventIds.toSet().size == eventIds.size) { "the same transaction was selected twice" }
        require(newCategoryId != null || newDate != null) { "choose a new category or a new date" }
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val posted = eventIds.map { id ->
            val original = ledger.events.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("unknown event $id")
            val amount = original.legs.firstOrNull { it.categoryId != null }?.amount?.let { if (it.minor < 0) -it else it }
                ?: throw IllegalArgumentException("only events with one account leg and one category leg can be edited in place")
            val category = newCategoryId ?: original.legs.first { it.categoryId != null }.categoryId!!
            val replacement = ledger.editedReplacement(id, amount, newDate ?: original.effectiveDate, category, createdAt, original.note)
            ledger.edit(id, replacement, createdAt)
        }
        // Nothing is saved until every edit succeeded; a throw above discards the in-memory ledger.
        repo.savePosting(ledger, watermark)
        return posted
    }
}

/**
 * Reverses a posted event (P-18: nothing is ever deleted or overwritten).
 * A transfer and its fee are one group (P-03): selecting either reverses the
 * whole group, so a fee can never stay active after its transfer is undone.
 */
class ReverseTransaction(private val repo: LedgerRepository) {
    operator fun invoke(
        eventId: String,
        date: LocalDate,
        createdAt: Instant,
        reason: String? = null,
    ): List<LedgerEvent> {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val target = ledger.events.firstOrNull { it.id == eventId }
            ?: throw IllegalArgumentException("unknown event $eventId")
        val reversals = if (target.kind == EventKind.TRANSFER || target.kind == EventKind.TRANSFER_FEE) {
            ledger.reverseGroup(target.groupId, date, createdAt, reason)
        } else {
            listOf(ledger.reverse(eventId, date, createdAt, reason))
        }
        repo.savePosting(ledger, watermark)
        return reversals
    }
}

/**
 * P-19: reconcile an account against a real figure; the difference becomes one
 * adjustment event (none when the balance already matches).
 */
class ReconcileAccount(private val repo: LedgerRepository) {
    operator fun invoke(
        accountId: String,
        realBalance: Money,
        reasonCategoryId: String,
        date: LocalDate,
        createdAt: Instant,
        reason: String,
    ): LedgerEvent? {
        // The boundary read: the balance being reconciled must already carry a loan's interest that
        // has come due on this account, or the adjustment posts it a second time (issue 430).
        val ledger = repo.loadAsOf(date)
        val watermark = ledger.persistedWatermark
        val event = ledger.postAdjustment(accountId, realBalance, reasonCategoryId, date, createdAt, reason)
        if (event != null) repo.savePosting(ledger, watermark)
        return event
    }
}

/** F-024/F-025: one expense split across categories and/or paying accounts, atomic and exact (P-01). */
class AddSplitExpense(private val repo: LedgerRepository) {
    operator fun invoke(
        accountParts: List<com.instinctappsv8.koshari.ledger.SplitPart>,
        categoryParts: List<com.instinctappsv8.koshari.ledger.SplitPart>,
        date: LocalDate,
        createdAt: Instant,
        note: String? = null,
    ): LedgerEvent {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val event = ledger.postSplitExpense(accountParts, categoryParts, date, createdAt, note)
        repo.savePosting(ledger, watermark)
        return event
    }
}

/** P-04 / F-033: a purchase on a card or pay-later account. Rejects non-liability accounts. */
class AddCardPurchase(private val repo: LedgerRepository) {
    operator fun invoke(
        cardAccountId: String,
        categoryId: String,
        amount: Money,
        date: LocalDate,
        createdAt: Instant,
        note: String? = null,
    ): LedgerEvent {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val event = ledger.postCardPurchase(cardAccountId, categoryId, amount, date, createdAt, note)
        repo.savePosting(ledger, watermark)
        return event
    }
}

/** F-028: read-only duplicate warning; posts nothing. */
class FindPossibleDuplicates(private val repo: LedgerRepository) {
    operator fun invoke(
        kind: EventKind,
        accountId: String,
        categoryId: String,
        amount: Money,
        date: LocalDate,
    ): List<LedgerEvent> = repo.readStored().possibleDuplicates(kind, accountId, categoryId, amount, date)
}

/** P-11: net worth history from the ledger. Read-only. */
class NetWorthHistory(private val repo: LedgerRepository) {
    operator fun invoke(from: LocalDate, to: LocalDate): List<Pair<LocalDate, Money>> =
        repo.readStored().netWorthSeries(from, to)
}

/**
 * F-001: archive or restore an account. Refused for a debt's tracking account (its
 * lifecycle belongs to the debt operations). Balance and history are untouched; the
 * ledger refuses new postings to an archived account. Idempotent.
 */
/**
 * F-001 edit: renames an account.
 *
 * A name is a label the user reads, so it is trimmed and refused when it is blank: an account with
 * no name would be unreadable in every picker and report. Nothing else about the account changes,
 * and no event is touched, because a name is not financial history. A duplicate name is allowed
 * deliberately: two accounts at the same bank are a real thing, and the ledger keys on ids.
 */
class RenameAccount(private val repo: LedgerRepository) {
    operator fun invoke(accountId: String, name: String) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "an account name must not be blank" }
        val ledger = repo.readStored()
        require(accountId in ledger.accounts) { "unknown account $accountId" }
        if (ledger.accounts.getValue(accountId).name == trimmed) return
        repo.setAccountName(accountId, trimmed)
    }
}

class ArchiveAccount(private val repo: LedgerRepository) {
    operator fun invoke(accountId: String, archived: Boolean = true) {
        val ledger = repo.readStored()
        require(accountId in ledger.accounts) { "unknown account $accountId" }
        require(!archived || !ledger.isAccountBound(accountId)) {
            "a debt's tracking account cannot be archived; close the debt first"
        }
        repo.setAccountArchived(accountId, archived)
    }
}

/**
 * P-18: delete posts the reversal events and records the trash entry in ONE
 * transaction. Nothing is removed: the originals stay in the append-only trail
 * (reversed) and the entry references them in their original order.
 *
 * Every member of the event's group is trashed together (P-03: a transfer and its
 * fee, a payment and its splits), so a restore puts back exactly what the delete
 * took away. A group member that is protected (a plan or loan payment) or already
 * reversed refuses the whole delete, as does a reversal event itself.
 */
class DeleteTransaction(private val repo: LedgerRepository) {
    operator fun invoke(
        eventId: String,
        date: LocalDate,
        createdAt: Instant,
        reason: String? = null,
    ): TrashEntry {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val target = ledger.events.firstOrNull { it.id == eventId }
            ?: throw IllegalArgumentException("unknown event $eventId")
        require(target.kind != EventKind.REVERSAL) { "a reversal cannot be deleted" }
        require(eventId !in ledger.persistedReversedEventIds) { "event $eventId is already deleted" }
        // The whole group goes: trashing half of it would leave a fee or a split
        // active without the event it belongs to. An edit already left the reversed
        // original in the group (P-02), so only the still-active members are deleted
        // now and the earlier reversal stays where it is.
        val members = ledger.events.filter { it.groupId == target.groupId && it.kind != EventKind.REVERSAL }
        val active = members.filter { it.id !in ledger.persistedReversedEventIds }
        if (active.size == members.size) {
            ledger.reverseGroup(target.groupId, date, createdAt, reason)
        } else {
            active.forEach { ledger.reverse(it.id, date, createdAt, reason) }
        }
        val entry = TrashEntry(newId(), createdAt, reason, active)
        repo.savePostingWithTrashEntry(ledger, watermark, entry)
        return entry
    }
}

/**
 * P-18 restore: every trashed record is re-posted in ONE posting and the entry is
 * removed in the same transaction. If any part cannot be restored (an archived
 * account, a category that no longer exists) the whole restore is refused and the
 * entry stays in the trash.
 *
 * The copies keep their original effective dates, so the money counts again on the
 * dates it actually happened; they get new ids, and each original group gets one
 * fresh group id so a restored transfer and its fee stay together.
 */
class RestoreTrashEntry(private val repo: LedgerRepository) {
    operator fun invoke(trashId: String, createdAt: Instant): List<LedgerEvent> {
        val ledger = repo.readStored()
        val watermark = ledger.persistedWatermark
        val entry = repo.loadTrash().firstOrNull { it.id == trashId }
            ?: throw IllegalArgumentException("unknown trash entry $trashId")
        val groupIds = mutableMapOf<String, String>()
        val copies = entry.events.map { original ->
            original.copy(
                id = newId(),
                groupId = groupIds.getOrPut(original.groupId) { newId() },
                createdAt = createdAt,
                reversesEventId = null,
                legs = original.legs.map { it.copy(id = newId()) },
            )
        }
        // postAll validates every copy before any of them is recorded, so a refused
        // copy leaves the in-memory ledger and the store untouched.
        ledger.postAll(copies)
        repo.savePostingWithTrashRemoval(ledger, watermark, trashId)
        return copies
    }
}

/**
 * F-026/P-18 purge: permanently removes ONLY the trash entry (its event links go
 * with it). The reversed originals stay in the trail; purge never rewrites history.
 */
class PurgeTrashEntry(private val repo: LedgerRepository) {
    operator fun invoke(trashId: String) {
        require(repo.loadTrash().any { it.id == trashId }) { "unknown trash entry $trashId" }
        repo.deleteTrashEntry(trashId)
    }
}

/** The trash, newest delete first, for the trash screen. */
class ListTrash(private val repo: LedgerRepository) {
    operator fun invoke(): List<TrashEntry> = repo.loadTrash().sortedByDescending { it.deletedAt }
}

/**
 * D-048 (F-026): the v1.0 trash window. An entry deleted at T can be restored until T plus 90 days
 * and is purged once that moment has passed; the window is fixed and has no setting.
 *
 * The window covers recoverability metadata only. What the purge removes is the trash entry and its
 * event references; the reversed originals stay in the append-only trail for good (P-02, P-18).
 */
object TrashRetention {
    const val DAYS: Long = 90

    /** The moment from which [deletedAt]'s entry may be purged: the purge date the trash screen shows. */
    fun purgeAt(deletedAt: Instant): Instant = deletedAt.plus(DAYS, ChronoUnit.DAYS)
}

/**
 * D-048 (F-026): purges every trash entry whose purge date has been reached, and nothing else.
 *
 * An entry is purged at exactly its purge date rather than a moment after it, so the date the screen
 * shows is the date it stops being restorable. Returns the ids it purged, in trash order.
 */
class PurgeExpiredTrash(private val repo: LedgerRepository) {
    operator fun invoke(now: Instant): List<String> {
        val expired = ListTrash(repo)().filter { !TrashRetention.purgeAt(it.deletedAt).isAfter(now) }
        val purged = mutableListOf<String>()
        expired.forEach { entry ->
            // Two sweeps can run at once, at launch and from the Trash screen. Whichever gets there
            // second finds the row already gone; that is the work being done, not a failure, and it
            // must not abort the rest of the sweep.
            val removed = runCatching { PurgeTrashEntry(repo)(entry.id) }
            if (removed.isSuccess) {
                purged += entry.id
                return@forEach
            }
            // A failure is tolerated only when the read that follows shows the entry gone: that is
            // the race the comment above describes, and the work is done either way. An entry still
            // in the trash is a different thing. It is past its window, so the screen would list it,
            // offer Restore on it, and clear the error it never saw; the failure is rethrown so the
            // caller reports it instead of the sweep pretending the purge happened.
            if (repo.loadTrash().none { it.id == entry.id }) {
                purged += entry.id
            } else {
                throw removed.exceptionOrNull()
                    ?: IllegalStateException("trash entry ${entry.id} could not be purged and is still there")
            }
        }
        return purged
    }
}

/**
 * F-003 (D-015): sets or clears an account's statement day and due day. Card and
 * pay-later accounts only, each 1..31, both set or both cleared. Forward-only: no
 * posted event is touched, so purchases already assigned to a statement stay in the
 * statement they were assigned under; the statement view reads with the day now in force.
 */
class SetCardCycle(private val repo: LedgerRepository) {
    operator fun invoke(accountId: String, statementDay: Int?, dueDay: Int?) {
        val account = repo.readStored().accounts[accountId] ?: throw IllegalArgumentException("unknown account $accountId")
        require((statementDay == null) == (dueDay == null)) { "statement day and due day are set together or cleared together" }
        account.copy(statementDay = statementDay, dueDay = dueDay) // validates kind and 1..31
        repo.setAccountCycle(accountId, statementDay, dueDay)
    }
}

/**
 * F-006 (D-047): takes one account's balance out of the totals, or puts it back.
 *
 * The flag is a balance-inclusion rule and nothing more: expenses paid from the account still count
 * in their category and in the reports, income stays in its history, and no posted event is erased,
 * reversed, hidden or reclassified. Every total reads the one set in [Ledger.accountsCountedInTotals],
 * so the account cannot be counted in one aggregate and left out of another.
 */
class SetAccountExcluded(private val repo: LedgerRepository) {
    operator fun invoke(accountId: String, excluded: Boolean) {
        require(accountId in repo.readStored().accounts) { "unknown account $accountId" }
        repo.setAccountExcluded(accountId, excluded)
    }
}

/**
 * F-002 (D-046): links a debit card to a bank account, or with a null [card] removes the card and
 * the link. The card is a view of the account: this stores a label and, optionally, its last four
 * digits, and it posts nothing. Removing it never deletes, archives, renames or otherwise alters the
 * account, its events or its balance, which is the whole of what the ruling asks for.
 */
class SetDebitCard(private val repo: LedgerRepository) {
    operator fun invoke(accountId: String, card: DebitCard?) {
        val account = repo.readStored().accounts[accountId]
            ?: throw IllegalArgumentException("unknown account $accountId")
        require(account.kind == AccountKind.BANK) {
            "a debit card links to a bank account only, and $accountId is a ${account.kind} account"
        }
        repo.setAccountDebitCard(accountId, card)
    }
}

/**
 * F-070 settle card (P-04): paying a card is a TRANSFER from an asset account to the
 * card or pay-later account. It posts no expense and leaves net worth unchanged. The
 * amount is the user's choice; [suggestedAmount] gives the statement's remaining due.
 * Paying more than is owed leaves a credit balance, never an error.
 */
class SettleCard(private val repo: LedgerRepository) {
    operator fun invoke(
        cardAccountId: String,
        fromAccountId: String,
        amount: Money,
        date: LocalDate,
        createdAt: Instant,
        note: String? = null,
    ): List<LedgerEvent> {
        val accounts = repo.readStored().accounts
        val card = accounts[cardAccountId] ?: throw IllegalArgumentException("unknown account $cardAccountId")
        val from = accounts[fromAccountId] ?: throw IllegalArgumentException("unknown account $fromAccountId")
        require(card.isLiability) { "only a card or pay-later account can be settled" }
        require(!from.isLiability) { "settle from a cash, bank, wallet or savings account, not another card" }
        Koshari10.requireEgp(amount)
        require(amount.minor > 0) { "payment must be positive, got ${amount.format()}" }
        return AddTransfer(repo)(fromAccountId, cardAccountId, amount, date, createdAt, note = note)
    }

    fun suggestedAmount(cardAccountId: String, closing: LocalDate, asOf: LocalDate): Money =
        CardStatements.statementFor(
            repo.readStored(), cardAccountId, closing, asOf,
            issued = repo.loadIssuedStatement(cardAccountId, closing),
        ).remainingDue
}

/**
 * DR-002 option 3 (Owner ruling, telegram 58591424): there is no app-defined minimum-payment
 * formula. The user enters the minimum exactly as printed on the issuer's statement and it is
 * stored per statement (account plus closing date). The app never derives, suggests, rounds or
 * validates it against the balance. A null [minimum] clears the entry. Zero is a valid entry.
 */
class SetStatementMinimum(private val repo: LedgerRepository) {
    operator fun invoke(accountId: String, closing: LocalDate, minimum: Money?, enteredAtUtcMs: Long) {
        val account = repo.readStored().accounts[accountId] ?: throw IllegalArgumentException("unknown account $accountId")
        require(CardStatements.hasCycle(account)) { "account $accountId has no statement day and due day set" }
        require(CardCycle.statementClosingFor(closing, account.statementDay!!) == closing) {
            "$closing is not a statement closing date for this card's current cycle"
        }
        minimum?.let {
            Koshari10.requireEgp(it)
            require(it.minor >= 0) { "minimum payment cannot be negative, got ${it.format()}" }
        }
        repo.saveStatementMinimum(accountId, closing, minimum, enteredAtUtcMs)
    }
}

/**
 * F-070: a statement together with the user-entered minimum payment for it (null when none
 * entered) and, when the statement has been issued, its frozen cycle basis and due date (D-017).
 */
class GetCardStatement(private val repo: LedgerRepository) {
    operator fun invoke(accountId: String, closing: LocalDate, asOf: LocalDate): CardStatement {
        val issued = repo.loadIssuedStatement(accountId, closing)
        // Issue 435: a statement that has not been issued is built from the recognised ledger, so
        // interest that came due on or before its closing date is in the figure the person reads
        // and in the minimum payment derived from it. Reading it raw understated both whenever a
        // loan drawn on the card had interest due and nothing had caught it up.
        //
        // An issued statement is frozen history (DIR-08): it is read exactly as stored, so drawing
        // it posts nothing and the figure stays the one it was issued with.
        val ledger = if (issued == null) repo.loadAsOf(asOf) else repo.readStored()
        return CardStatements.statementFor(
            ledger, accountId, closing, asOf,
            enteredMinimum = repo.loadStatementMinimum(accountId, closing),
            issued = issued,
        )
    }
}

/**
 * D-017 (DR-003 option 3, Director under Owner delegation): issues one statement, freezing the
 * card's statement day, due day and the resulting due date for that closing date. Once issued,
 * a later [SetCardCycle] cannot move it: [GetCardStatement] reads the frozen snapshot.
 *
 * The closing date must be a closing date under the card's CURRENT cycle and must not be in the
 * future ([today]), so a statement is issued when it has actually closed. Issuing the same
 * statement twice is refused rather than rewriting the frozen row. No ledger event is posted.
 */
class IssueStatement(private val repo: LedgerRepository) {
    operator fun invoke(
        accountId: String,
        closing: LocalDate,
        today: LocalDate,
        issuedAtUtcMs: Long,
    ): IssuedStatement {
        val account = repo.readStored().accounts[accountId] ?: throw IllegalArgumentException("unknown account $accountId")
        require(CardStatements.hasCycle(account)) { "account $accountId has no statement day and due day set" }
        val statementDay = account.statementDay!!
        val dueDay = account.dueDay!!
        require(CardCycle.statementClosingFor(closing, statementDay) == closing) {
            "$closing is not a statement closing date for this card's current cycle"
        }
        // D-044: the closing date has to have fully ended. Issuing on the closing date itself is
        // refused, because that day's entries are still arriving and the frozen figure would be
        // taken before the date it claims to close.
        require(closing.isBefore(today)) {
            "a statement can only be issued after its closing date has ended ($closing has not ended as of $today)"
        }
        require(repo.loadIssuedStatement(accountId, closing) == null) {
            "statement $closing for $accountId is already issued and its cycle is frozen"
        }
        // DIR-08: the amount owed at the closing day is read from the ledger here and stored with
        // the snapshot. The closing date has already ended (D-044), which stops new entries being
        // dated there, but a backdated entry can still land in it. So the store reads the ledger
        // again inside the transaction that inserts the snapshot and refuses an amount that no
        // longer matches what is committed, rather than freezing a figure the ledger disagrees with.
        // Issue 435: the figure frozen here is what was owed at closing, so the ledger is read as of
        // the closing date and not as of today. Recognition is pinned to [closing]: interest whose
        // due date is on or before it belongs in the statement, and interest due afterwards does
        // not, because it was not owed on the date this statement claims to close. Reading as of
        // today would post expenses the person did not ask for at the moment they issue an old
        // statement, and the store's in-transaction check would then compare against a ledger that
        // had moved.
        val owedAtClosing = CardStatements.statementFor(
            ledger = repo.loadAsOf(closing),
            accountId = accountId,
            closing = closing,
            asOf = closing,
        ).owedAtClosing
        val issued = IssuedStatement(
            accountId = accountId,
            closing = closing,
            statementDay = statementDay,
            dueDay = dueDay,
            dueDate = CardCycle.dueDateFor(closing, dueDay),
            issuedAtUtcMs = issuedAtUtcMs,
            owedAtClosing = owedAtClosing,
        )
        repo.saveIssuedStatement(issued)
        return issued
    }
}

/**
 * D-049 (F-042): sets one category's budget for calendar months from [startMonth], or changes the one
 * already there.
 *
 * The period is a calendar month and there is nothing to choose: the ruling keeps 1.0 monthly and
 * defers weekly, fortnightly and user-defined cycles until the monthly behaviour is validated. The
 * budget applies to an expense category, because P-15 counts expenses and loan interest and fees, and
 * a limit on an income or opening-balance category would be a limit on something the app never spends
 * from. The limit is EGP and positive, which [Budget] itself enforces.
 */
class SetBudget(
    private val repo: LedgerRepository,
    private val today: () -> LocalDate = { localDate(Instant.now()) },
) {
    operator fun invoke(
        categoryId: String,
        limit: Money,
        rollover: Boolean,
        startMonth: YearMonth,
    ): Budget {
        val ledger = repo.readStored()
        val category = ledger.categories[categoryId]
            ?: throw IllegalArgumentException("unknown category $categoryId")
        require(category.kind == CategoryKind.EXPENSE) {
            "a budget is for an expense category; ${category.id} is ${category.kind}"
        }
        // P-15 counts spending, so a category that does not count as spending has nothing to
        // budget: the stored budget would be one the status calculation refuses to read.
        require(category.countsAsSpending) {
            "a budget is for a category that counts as spending; ${category.id} does not"
        }
        val budget = Budget(categoryId = categoryId, limit = limit, rollover = rollover, startMonth = startMonth)
        // This applies to a first SET as well as an edit. Migrated historical rows are read, not
        // created via this use case, so an upgrade does not rewrite a closed month.
        require(!startMonth.isBefore(YearMonth.from(today()))) { "a budget cannot start in a closed month" }
        repo.appendBudgetEntry(categoryId, budget)
        return budget
    }
}

/**
 * D-049 (F-042): removes one category's budget.
 *
 * A budget is not a posting, so nothing in the ledger moves: the events it counted stay where they
 * are and the category keeps its spending. Removing a budget that is not there is refused rather than
 * answered with silence, so a screen cannot report a change it did not make.
 */
enum class BudgetRemoval { END, CANCEL_SCHEDULED }

class RemoveBudget(
    private val repo: LedgerRepository,
    private val today: () -> LocalDate = { localDate(Instant.now()) },
) {
    /**
     * [from] is the month the removal is made in, and it is the month the budget stops applying: the
     * months behind it keep their limit, because the entry that set it is still there.
     */
    operator fun invoke(categoryId: String, from: YearMonth, operation: BudgetRemoval = BudgetRemoval.END) {
        val history = repo.loadBudgetHistories().firstOrNull { it.categoryId == categoryId }
        val currentMonth = YearMonth.from(today())
        require(history != null && canRemoveBudget(history, from, currentMonth, operation)) {
            "a budget can end this month, or be cancelled before it starts"
        }
        val entry = when (operation) {
            BudgetRemoval.END -> Budgets.end(history, from, currentMonth).entries.last()
            BudgetRemoval.CANCEL_SCHEDULED -> BudgetCancel(from)
        }
        repo.appendBudgetEntry(categoryId, entry)
    }
}

/** End the current budget, or cancel only a change scheduled to take effect in the selected future month. */
fun canRemoveBudget(
    history: BudgetHistory,
    from: YearMonth,
    currentMonth: YearMonth,
    operation: BudgetRemoval,
): Boolean = when (operation) {
    BudgetRemoval.END -> from == currentMonth && history.inForce(currentMonth) != null
    BudgetRemoval.CANCEL_SCHEDULED -> from.isAfter(currentMonth) && history.hasSetAt(from)
}

/**
 * D-049 (F-042) with P-15: one calendar month's status for every budget that has started by then.
 *
 * The month is a calendar month, and the figures are the month's own: unused allowance carries only
 * when the budget says so, an overspend never becomes a debt in the next month, and a sub-category's
 * spending rolls up into its parent. The payday-to-payday Outlook and Safe-to-Spend are a separate
 * dated cash timeline under P-16 and are not derived from these figures.
 */
class ListBudgetStatuses(private val repo: LedgerRepository) {
    operator fun invoke(month: YearMonth): List<BudgetMonthStatus> =
        forSnapshot(repo.readStored(), repo.loadBudgetHistories(), month)

    fun forSnapshot(ledger: Ledger, histories: List<BudgetHistory>, month: YearMonth): List<BudgetMonthStatus> =
        histories
            .sortedBy { it.categoryId }
            .mapNotNull { history ->
                // D-094: the month reads the entry in force in it, so a budget set later never
                // rewrites a month before it and a removed one stops from the month it was removed.
                history.inForce(month)?.let {
                    BudgetMonthStatus(categoryId = history.categoryId, status = checkNotNull(Budgets.status(ledger, history, month)))
                }
            }
}

/**
 * D-049 (F-042): one budget and its month. The status alone does not say which budget it belongs
 * to, so a screen that draws a list of them needs the pair rather than the figures on their own.
 */
data class BudgetMonthStatus(val categoryId: String, val status: BudgetStatus)
