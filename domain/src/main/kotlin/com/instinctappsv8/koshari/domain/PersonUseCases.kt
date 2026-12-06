package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.plans.Person

/**
 * F-060 people (docs/03-architecture.md 3.3 `person | id, name, folder`).
 *
 * A person is a name and an optional folder and posts nothing: no event, no leg, no balance. These
 * use cases therefore load no ledger, and a failure leaves the store exactly as it was.
 *
 * Names and folders are trimmed at the edge, so " Sara" and "Sara" are the same person to the user
 * rather than two rows in a picker. Trimming a name to nothing is refused by [Person] itself.
 */

/** Adds a person. [id] is injectable so a test can name the row it is about to create. */
class AddPerson(private val repo: LedgerRepository) {
    operator fun invoke(name: String, folder: String? = null, id: String = newId()): Person {
        val person = Person(id = id, name = name.trim(), folder = folder?.trim()?.ifEmpty { null })
        require(repo.loadPeople().none { it.id == person.id }) { "a person with id ${person.id} already exists" }
        repo.savePerson(person)
        return person
    }
}

/** Renames one person. Nothing else about them changes; their debts are untouched. */
class RenamePerson(private val repo: LedgerRepository) {
    operator fun invoke(personId: String, name: String): Person {
        val person = repo.personById(personId)
        val renamed = person.copy(name = name.trim())
        repo.savePerson(renamed)
        return renamed
    }
}

/** Files a person under [folder], or with a null folder files them nowhere. A label, not a table. */
class SetPersonFolder(private val repo: LedgerRepository) {
    operator fun invoke(personId: String, folder: String?): Person {
        val person = repo.personById(personId)
        val filed = person.copy(folder = folder?.trim()?.ifEmpty { null })
        repo.savePerson(filed)
        return filed
    }
}

/** Every person, name order. The debts that point at them carry the money, not the person. */
class ListPeople(private val repo: LedgerRepository) {
    operator fun invoke(): List<Person> =
        repo.loadPeople().sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
}

private fun LedgerRepository.personById(personId: String): Person =
    loadPeople().firstOrNull { it.id == personId } ?: throw IllegalArgumentException("unknown person $personId")
