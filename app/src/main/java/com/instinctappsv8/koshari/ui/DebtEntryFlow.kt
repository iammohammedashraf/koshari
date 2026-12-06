package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddPerson
import com.instinctappsv8.koshari.domain.BorrowMoney
import com.instinctappsv8.koshari.domain.LendMoney
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.Person
import java.time.Instant
import java.time.LocalDate

/** Why a lent or borrowed entry was not saved, as something the screen can say in either language. */
enum class DebtEntryError {
    PERSON_BLANK,
    PERSON_TOO_LONG,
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
 * [personId] is null when the user typed a name the app has not seen; [personName] is then the name
 * to create. [fundingAccountId] is the account the money left (lent) or arrived in (borrowed).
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
 * the money in double entry), so the form opens one named after the person and hands it to
 * [LendMoney] or [BorrowMoney]. Nothing here decides what is owed: the amount, the direction and
 * the due date go to the ledger, which owns every rule about them.
 */
object DebtEntryFlow {

    fun parseAmount(text: String): Money? = AddAccountFlow.parseAmount(text)

    /** The screen's own rules, checked before anything is written. Empty means it may be saved. */
    fun validate(form: DebtEntryForm, people: List<Person>): List<DebtEntryError> {
        val errors = mutableListOf<DebtEntryError>()
        val typedName = form.personName.trim()
        if (form.personId == null) {
            if (typedName.isEmpty()) errors += DebtEntryError.PERSON_BLANK
            else if (typedName.length > Person.NAME_MAX_LENGTH) errors += DebtEntryError.PERSON_TOO_LONG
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
     * Saves the entry. The person, the tracking account and the debt either all land or none do:
     * the debt write is the last step, so a refusal there leaves a person the user can see and
     * reuse rather than a half-written debt.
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
        val person = resolvePerson(repo, form, people)
        val name = person.name
        return try {
            // The tracking account is empty and belongs to this debt alone, which is what the
            // ledger requires of it; a liability is a card so the app shows it as money owed.
            val kind = if (form.direction == DebtDirection.LENT) AccountKind.CASH else AccountKind.CARD
            val tracking = AddAccount(repo)(name, kind, Money.zero(Currency.EGP), "", date, createdAt)
            val debt = if (form.direction == DebtDirection.LENT) {
                LendMoney(repo)(name, tracking.id, funding, amount, date, createdAt, person.id, form.dueDate)
            } else {
                BorrowMoney(repo)(name, tracking.id, funding, amount, date, createdAt, person.id, form.dueDate)
            }
            DebtEntryOutcome.Saved(debt)
        } catch (e: IllegalArgumentException) {
            // The ledger refused it (an account it will not post to, an amount it will not take):
            // the screen says so rather than crashing, and the debt was not written.
            DebtEntryOutcome.Refused(listOf(DebtEntryError.REFUSED))
        }
    }

    /** The person the entry is with: the one picked, or a new one under the typed name. */
    private fun resolvePerson(repo: LedgerRepository, form: DebtEntryForm, people: List<Person>): Person {
        val picked = form.personId?.let { id -> people.firstOrNull { it.id == id } }
        if (picked != null) return picked
        val typed = form.personName.trim()
        people.firstOrNull { it.name.equals(typed, ignoreCase = true) }?.let { return it }
        return AddPerson(repo)(typed)
    }
}
