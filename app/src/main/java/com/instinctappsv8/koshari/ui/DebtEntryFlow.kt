package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.Person
import com.instinctappsv8.koshari.plans.borrow
import com.instinctappsv8.koshari.plans.lend
import java.time.Instant
import java.time.LocalDate

/** Why a lent or borrowed entry was not saved, as something the screen can say in either language. */
enum class DebtEntryError {
    PERSON_BLANK,
    PERSON_TOO_LONG,

    /**
     * The typed name is the name of more than one person the user already has. The entry is
     * refused rather than filed against whichever of them happened to be listed first, because
     * the two are different people and only the user knows which one this is.
     */
    PERSON_AMBIGUOUS,
    AMOUNT_INVALID,
    AMOUNT_NOT_POSITIVE,
    ACCOUNT_MISSING,
    REFUSED,
}

sealed interface DebtEntryOutcome {
    data class Saved(val debt: Debt) : DebtEntryOutcome
    data class Refused(val errors: List<DebtEntryError>) : DebtEntryOutcome
}

/**
 * What the entry form holds: who it is with, which way the money went, how much, and when it is due.
 *
 * [personId] is null when the user typed a name rather than picking one; [personName] is then the
 * name to match or to create. [fundingAccountId] is the account the money left (lent) or arrived in
 * (borrowed).
 */
data class DebtEntryForm(
    val personId: String? = null,
    val personName: String = "",
    val direction: DebtDirection = DebtDirection.LENT,
    val amountText: String = "",
    val fundingAccountId: String? = null,
    val dueDate: LocalDate? = null,
)

/**
 * F-061, the entry form's side of it: a lent or borrowed entry with its person, its amount and its
 * due date.
 *
 * The ledger needs a tracking account of its own for each debt (docs/03-architecture.md 3.3 keeps
 * the money in double entry), so the form opens one named after the person. Nothing here decides
 * what is owed: the amount, the direction and the due date go to the ledger, which owns every rule
 * about them.
 *
 * Nothing is written until the ledger has accepted the whole entry. The person, the account, the
 * posting and the debt then commit together ([LedgerRepository.saveDebtEntry]), so a refusal
 * leaves the store exactly as it was rather than a person and a zero-balance account behind.
 */
object DebtEntryFlow {

    fun parseAmount(text: String): Money? = AddAccountFlow.parseAmount(text)

    /** The screen's own rules, checked before anything is written. Empty means it may be saved. */
    fun validate(form: DebtEntryForm, people: List<Person>): List<DebtEntryError> {
        val errors = mutableListOf<DebtEntryError>()
        val typedName = form.personName.trim()
        if (form.personId == null) {
            when {
                typedName.isEmpty() -> errors += DebtEntryError.PERSON_BLANK
                typedName.length > Person.NAME_MAX_LENGTH -> errors += DebtEntryError.PERSON_TOO_LONG
                people.count { it.name.equals(typedName, ignoreCase = true) } > 1 ->
                    errors += DebtEntryError.PERSON_AMBIGUOUS
            }
        }
        val amount = parseAmount(form.amountText)
        when {
            amount == null -> errors += DebtEntryError.AMOUNT_INVALID
            amount.minor <= 0 -> errors += DebtEntryError.AMOUNT_NOT_POSITIVE
        }
        if (form.fundingAccountId == null) errors += DebtEntryError.ACCOUNT_MISSING
        return errors
    }

    /**
     * Saves the entry. The debt is built on a replay of the ledger that already holds the tracking
     * account, so every guard the ledger applies runs before a single row is written; the person,
     * the account and the debt then commit in one transaction.
     */
    fun submit(
        repo: LedgerRepository,
        form: DebtEntryForm,
        people: List<Person>,
        date: LocalDate,
        createdAt: Instant,
    ): DebtEntryOutcome {
        val errors = validate(form, people)
        if (errors.isNotEmpty()) return DebtEntryOutcome.Refused(errors)
        val amount = parseAmount(form.amountText) ?: return DebtEntryOutcome.Refused(listOf(DebtEntryError.AMOUNT_INVALID))
        val funding = form.fundingAccountId ?: return DebtEntryOutcome.Refused(listOf(DebtEntryError.ACCOUNT_MISSING))
        // The person is decided before anything is written: the one picked, the one the typed name
        // names outright, or a new one under that name.
        val resolved = resolvePerson(form, people)
            ?: return DebtEntryOutcome.Refused(listOf(DebtEntryError.PERSON_AMBIGUOUS))
        val existing = resolved.person
        val name = existing?.name ?: form.personName.trim()
        return try {
            val person = existing ?: Person(id = newId(), name = name)
            // The tracking account is empty and belongs to this debt alone, which is what the
            // ledger requires of it; a liability is a card so the app shows it as money owed.
            val kind = if (form.direction == DebtDirection.LENT) AccountKind.CASH else AccountKind.CARD
            val tracking = Account(id = newId(), name = name, kind = kind)
            val loaded = repo.readStored()
            val watermark = loaded.events.size - 1
            // A debt's tracking account is not a place money moves through, and the loaded ledger
            // is the one that knows which accounts those are: a replay built from a plain restore
            // does not carry the debt bindings, so this guard is checked here rather than lost.
            require(!loaded.isAccountBound(funding)) {
                "the other account of a debt cannot be another debt's tracking account"
            }
            // A replay that includes the new account, so the ledger sees it when it checks the
            // entry and posts the transfer. Nothing here is stored yet.
            val replayed = Ledger.restore(
                loaded.accounts + (tracking.id to tracking),
                loaded.categories,
                loaded.events,
                loaded.persistedReversedEventIds,
                loaded.persistedProtectedEventIds,
                loaded.persistedSnapshotVersions,
            )
            val debt = if (form.direction == DebtDirection.LENT) {
                replayed.lend(name, tracking.id, funding, amount, date, createdAt, person.id, form.dueDate)
            } else {
                replayed.borrow(name, tracking.id, funding, amount, date, createdAt, person.id, form.dueDate)
            }
            repo.saveDebtEntry(person.takeIf { existing == null }, tracking, replayed, watermark, debt)
            DebtEntryOutcome.Saved(debt)
        } catch (e: IllegalArgumentException) {
            // The ledger refused it (an account it will not post to, an amount it will not take):
            // the screen says so rather than crashing, and nothing was written.
            DebtEntryOutcome.Refused(listOf(DebtEntryError.REFUSED))
        }
    }

    /**
     * The person the entry is with, or null when the typed name names more than one of them.
     *
     * A name that matches exactly one person is that person: the user typed the name they already
     * have, and a second row for the same name would split one person's debts in two.
     */
    private fun resolvePerson(form: DebtEntryForm, people: List<Person>): ExistingPerson? {
        form.personId?.let { id -> people.firstOrNull { it.id == id } }?.let { return ExistingPerson(it) }
        val typed = form.personName.trim()
        val matches = people.filter { it.name.equals(typed, ignoreCase = true) }
        return when (matches.size) {
            0 -> ExistingPerson(null)
            1 -> ExistingPerson(matches.single())
            else -> null
        }
    }

    /** A resolved person: the one the entry is with, or null when the entry creates a new one. */
    private data class ExistingPerson(val person: Person?)
}

/**
 * How one person is labelled in the picker. A name two people share is shown with the folder each
 * is filed under, because two people with the same name are two different people and the entry is
 * about one of them.
 */
internal fun personChipLabel(person: Person, people: List<Person>, unfiled: String): String {
    val shared = people.count { it.name.equals(person.name, ignoreCase = true) } > 1
    return if (shared) "${person.name} · ${person.folder ?: unfiled}" else person.name
}
