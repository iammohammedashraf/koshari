package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.ledger.postAdjustment
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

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
        val ledger = repo.load()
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
        val ledger = repo.load()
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
        val ledger = repo.load()
        val watermark = ledger.persistedWatermark
        val events = ledger.postTransfer(
            fromAccountId, toAccountId, amount, date, createdAt, fee, feeAccountId, feeCategoryId, note,
        )
        repo.savePosting(ledger, watermark)
        return events
    }
}

/**
 * Creates an account and, when [openingBalance] is non-zero, posts its opening
 * balance (P-02: opening balances are events too). The category must be an
 * OPENING_BALANCE category. The account row and the event commit in order:
 * account first (saveAccounts), then the posting, so the event never
 * references an unknown account.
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
    ): Account {
        require(name.isNotBlank()) { "account name must not be blank" }
        // The in-memory ledger fixes its accounts at construction, so the new
        // account must be persisted first; the opening balance then posts on a
        // freshly loaded ledger that knows it.
        val account = Account(id = newId(), name = name.trim(), kind = kind, creditLimit = creditLimit)
        if (openingBalance.isZero()) {
            repo.saveAccounts(listOf(account))
            return account
        }
        repo.saveAccounts(listOf(account))
        val ledger = repo.load()
        val watermark = ledger.persistedWatermark
        val openingEvent = ledger.postOpeningBalance(account.id, openingBalance, openingCategoryId, date, createdAt)
        repo.saveAccounts(listOf(account), openingEventIds = mapOf(account.id to openingEvent.id))
        repo.savePosting(ledger, watermark)
        return account
    }
}

class AddCategory(private val repo: LedgerRepository) {
    operator fun invoke(
        name: String,
        kind: CategoryKind,
        parentId: String? = null,
        countsAsSpending: Boolean = true,
    ): Category {
        require(name.isNotBlank()) { "category name must not be blank" }
        val category = Category(
            id = newId(), name = name.trim(), kind = kind,
            parentId = parentId, countsAsSpending = countsAsSpending,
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
        val ledger = repo.load()
        val watermark = ledger.persistedWatermark
        val original = ledger.events.firstOrNull { it.id == eventId }
            ?: throw IllegalArgumentException("unknown event $eventId")
        require(original.kind == EventKind.EXPENSE || original.kind == EventKind.INCOME) {
            "only expense and income events can be edited in place, got ${original.kind}"
        }
        val accountLeg = original.legs.first { it.accountId != null }
        // Expenses draw the account down and feed the category; income is the mirror.
        val accountAmount = if (original.kind == EventKind.EXPENSE) -newAmount else newAmount
        val replacement = LedgerEvent(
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
        val posted = ledger.edit(eventId, replacement, createdAt)
        repo.savePosting(ledger, watermark)
        return posted
    }
}

/** Reverses a posted event (P-18: nothing is ever deleted or overwritten). */
class ReverseTransaction(private val repo: LedgerRepository) {
    operator fun invoke(
        eventId: String,
        date: LocalDate,
        createdAt: Instant,
        reason: String? = null,
    ): LedgerEvent {
        val ledger = repo.load()
        val watermark = ledger.persistedWatermark
        val reversal = ledger.reverse(eventId, date, createdAt, reason)
        repo.savePosting(ledger, watermark)
        return reversal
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
        val ledger = repo.load()
        val watermark = ledger.persistedWatermark
        val event = ledger.postAdjustment(accountId, realBalance, reasonCategoryId, date, createdAt, reason)
        if (event != null) repo.savePosting(ledger, watermark)
        return event
    }
}
