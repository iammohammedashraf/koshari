package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.AddCategory
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.AddIncome
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.domain.treeDepthFirst
import com.instinctappsv8.koshari.ledger.containerIds
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.possibleDuplicates
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Which side of the ledger the user is recording: money out or money in (F-020). */
enum class EntryKind { EXPENSE, INCOME }

/** Why an entry was not saved, as something the screen can say in either language. */
enum class EntryError {
    AMOUNT_INVALID,
    AMOUNT_NOT_POSITIVE,
    ACCOUNT_MISSING,
    ACCOUNT_ARCHIVED,
    CATEGORY_MISSING,
    CATEGORY_WRONG_KIND,

    /** F-040: a category with children is a container, and a container holds no entries. */
    CATEGORY_IS_CONTAINER,
    NOTE_TOO_LONG,
}

/**
 * What the user has typed so far. A plain value, so the screen holds it and this file decides what
 * it means; the screen never decides whether an entry is valid.
 */
data class EntryForm(
    val kind: EntryKind = EntryKind.EXPENSE,
    val amountText: String = "",
    val accountId: String? = null,
    val categoryId: String? = null,
    val date: LocalDate,
    val note: String = "",
)

sealed interface EntryOutcome {
    data class Posted(val event: LedgerEvent) : EntryOutcome
    data class Refused(val errors: List<EntryError>) : EntryOutcome
}

/**
 * F-020, the screen's side of income and expense entry.
 *
 * The posting rules live in the ledger and are not repeated here: this decides only whether the
 * form is complete enough to hand to [AddExpense] or [AddIncome], and it checks the things the
 * ledger would otherwise refuse with an exception, so the screen can say which field is wrong
 * instead of failing. An amount is a magnitude: the sign comes from the posting kind, so zero and
 * negative amounts are refused rather than silently posted as the other direction.
 */
object EntryFlow {
    /**
     * A note is a short label, not a document. The limit is stated here rather than left to the
     * database so the form can refuse it while the user is still typing.
     */
    const val NOTE_MAX_LENGTH = 200

    /**
     * The amount the user typed, or null when it is not one. This is the same parser the add-account
     * form uses, deliberately: one syntax rule covers both screens, so a number accepted in one is
     * accepted in the other and an amount can never be saved as a different one from what was typed.
     */
    fun parseAmount(text: String): Money? = AddAccountFlow.parseAmount(text)

    /**
     * The account the form should start on: the one the last entry used when it can still take a
     * posting, otherwise the first account that can. An account that was archived or removed since
     * the last entry must not leave the form pointing at nothing.
     */
    fun defaultAccount(ledger: Ledger, lastUsedAccountId: String?): String? {
        val selectable = selectableAccounts(ledger)
        return selectable.firstOrNull { it.id == lastUsedAccountId }?.id ?: selectable.firstOrNull()?.id
    }

    /**
     * D-030: the category a new entry needs can be created from the entry form itself.
     *
     * The kind comes from the entry, and `countsAsSpending` is passed explicitly rather than left to
     * AddCategory's default: an income category that counted as spending would corrupt every report
     * that reads it. A blank name is refused here rather than by an exception the screen would have
     * to catch, and nothing else about a category is offered: no parent, no colour, no order.
     */
    fun createCategory(repo: LedgerRepository, name: String, kind: EntryKind): Category? {
        if (name.isBlank()) return null
        val categoryKind = when (kind) {
            EntryKind.EXPENSE -> CategoryKind.EXPENSE
            EntryKind.INCOME -> CategoryKind.INCOME
        }
        return AddCategory(repo)(
            name = name.trim(),
            kind = categoryKind,
            countsAsSpending = kind == EntryKind.EXPENSE,
        )
    }

    /** The accounts an entry may post to: the live ones, in the order the account list shows them. */
    fun selectableAccounts(ledger: Ledger): List<Account> =
        ledger.accounts.values.filterNot { it.archived }.sortedBy { it.name.lowercase() }

    /** The categories of the kind this entry needs. An opening balance is never a choice here. */
    fun selectableCategories(ledger: Ledger, kind: EntryKind): List<Category> {
        val wanted = when (kind) {
            EntryKind.EXPENSE -> CategoryKind.EXPENSE
            EntryKind.INCOME -> CategoryKind.INCOME
        }
        // F-040: the picker reads the order the user arranged in the category screen, so the tree
        // they built is the list they choose from.
        // F-040: a container holds no entries, so it is not offered as one either.
        val containers = ledger.categories.values.containerIds()
        // The traversal comes before the filter. sortOrder is local to siblings, so sorting the
        // flat list put a child ahead of its parent and mixed one parent's children into another's
        // (issue 304, finding 4915993925). Traversing first keeps each child under its parent, and
        // a child whose parent is a container is still offered because the filter runs after.
        return ledger.categories.values
            .treeDepthFirst()
            .filter { it.kind == wanted && it.id !in containers }
    }

    /**
     * Every reason the form cannot be saved, in a fixed order, so a screen can show them all at
     * once and a test can assert the list rather than the first message.
     */
    fun validate(form: EntryForm, ledger: Ledger): List<EntryError> {
        val errors = mutableListOf<EntryError>()

        val amount = parseAmount(form.amountText)
        if (amount == null) {
            errors += EntryError.AMOUNT_INVALID
        } else if (amount.minor <= 0L) {
            errors += EntryError.AMOUNT_NOT_POSITIVE
        }

        val account = form.accountId?.let { ledger.accounts[it] }
        when {
            account == null -> errors += EntryError.ACCOUNT_MISSING
            account.archived -> errors += EntryError.ACCOUNT_ARCHIVED
        }

        val category = form.categoryId?.let { ledger.categories[it] }
        if (category == null) {
            errors += EntryError.CATEGORY_MISSING
        } else {
            val wanted = when (form.kind) {
                EntryKind.EXPENSE -> CategoryKind.EXPENSE
                EntryKind.INCOME -> CategoryKind.INCOME
            }
            if (category.kind != wanted) errors += EntryError.CATEGORY_WRONG_KIND
            // F-040 (Owner, 16:50): a category with children is a container and accepts no entry,
            // whatever depth it sits at; a category with no children accepts one.
            if (category.id in ledger.categories.values.containerIds()) {
                errors += EntryError.CATEGORY_IS_CONTAINER
            }
        }

        if (form.note.trim().length > NOTE_MAX_LENGTH) errors += EntryError.NOTE_TOO_LONG

        return errors
    }

    /**
     * The date as the user's language writes it, in the digits their setting asks for. A date is not
     * a money value, but a reader of Arabic should not see one kind of numeral in the date field and
     * another beside the amount.
     */
    fun dateLabel(date: LocalDate, locale: Locale, arabicDigits: Boolean): String {
        val text = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        return if (arabicDigits) toArabicIndicDigits(text) else text
    }

    /**
     * F-028: the entries this draft may be a repeat of.
     *
     * The comparison is not re-implemented here: `Ledger.possibleDuplicates` owns it, and this
     * decides only whether the form is complete enough to compare. An unfinished form produces no
     * warning, and neither does one that would be refused, so a warning never appears about an
     * entry that could not be saved anyway.
     *
     * It is a warning, not a rule: the ledger accepts the posting whatever this returns.
     */
    fun possibleDuplicates(ledger: Ledger, form: EntryForm): List<LedgerEvent> {
        if (validate(form, ledger).isNotEmpty()) return emptyList()
        val amount = parseAmount(form.amountText) ?: return emptyList()
        return ledger.possibleDuplicates(
            kind = when (form.kind) {
                EntryKind.EXPENSE -> EventKind.EXPENSE
                EntryKind.INCOME -> EventKind.INCOME
            },
            accountId = requireNotNull(form.accountId),
            categoryId = requireNotNull(form.categoryId),
            amount = amount,
            date = form.date,
        )
    }

    /**
     * The amount [accountId] moved on a stored entry, as a magnitude, so a duplicate warning shows
     * the figure that actually matched the draft beside the date.
     *
     * It reads that account's own leg rather than summing the category legs. On an expense split
     * across accounts the category legs total the whole event, so the sum showed 200 EGP beside a
     * draft of 120 EGP that matched only the cash share (issue 204). The category sum stays as the
     * fallback for an event with no leg on that account, which the match itself cannot produce.
     */
    fun duplicateAmount(event: LedgerEvent, accountId: String?): Money {
        val leg = event.legs.firstOrNull { accountId != null && it.accountId == accountId }
        val sum = leg?.amount ?: event.legs.filter { it.accountId == null }
            .fold(Money.zero(Currency.EGP)) { acc, l -> acc + l.amount }
        return if (sum.minor < 0L) -sum else sum
    }

    /** The note as it will be stored: trimmed, and absent when the user typed nothing. */
    fun storedNote(form: EntryForm): String? = form.note.trim().ifEmpty { null }

    /**
     * Posts the entry, or refuses it with every reason it could not be posted. The ledger is read
     * once and the same ledger is validated and posted against, so a category deleted between the
     * two cannot slip through as an exception.
     */
    fun submit(repo: LedgerRepository, form: EntryForm, createdAt: Instant): EntryOutcome {
        val ledger = repo.readStored()
        val errors = validate(form, ledger)
        if (errors.isNotEmpty()) return EntryOutcome.Refused(errors)
        val amount = requireNotNull(parseAmount(form.amountText))
        val accountId = requireNotNull(form.accountId)
        val categoryId = requireNotNull(form.categoryId)
        val note = storedNote(form)
        val event = when (form.kind) {
            EntryKind.EXPENSE ->
                AddExpense(repo)(accountId, categoryId, amount, form.date, createdAt, note)
            EntryKind.INCOME ->
                AddIncome(repo)(accountId, categoryId, amount, form.date, createdAt, note)
        }
        return EntryOutcome.Posted(event)
    }
}
