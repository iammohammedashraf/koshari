package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.AddPerson
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.ListPeople
import com.instinctappsv8.koshari.domain.RenamePerson
import com.instinctappsv8.koshari.domain.SetPersonFolder
import com.instinctappsv8.koshari.plans.Person

/** Why a person was not saved, as something the screen can say in either language. */
enum class PeopleError {
    NAME_BLANK,
    NAME_TOO_LONG,
    FOLDER_TOO_LONG,
    REFUSED,
}

sealed interface PersonOutcome {
    data class Saved(val person: Person) : PersonOutcome
    data class Refused(val error: PeopleError) : PersonOutcome
}

/**
 * One heading in the people list: a folder, or the people the user has not filed.
 *
 * A folder is a label, not a table (docs/03-architecture.md 3.3 `person | id, name, folder`), so the
 * headings are derived from the people themselves and a folder disappears when its last person
 * leaves it. [folder] is null for the unfiled group, which is a real state rather than a missing one.
 */
data class PersonGroup(val folder: String?, val people: List<Person>)

/**
 * F-060 people, the screen's side of it: add, rename and file a person, and group them for the list.
 *
 * Nothing here posts to the ledger. A person is a name and a folder, so every failure leaves the
 * store exactly as it was, and the screen says why in the user's language.
 */
object PeopleFlow {

    /**
     * Everyone, grouped by folder for the list: folders in name order, then the unfiled people
     * last, and the people inside a group in name order.
     *
     * Folder matching ignores case, the way sorting does: "Family" and "family" are one heading,
     * not two, because a user who types the same label twice has one folder. The heading shows the
     * spelling that sorts first, so it does not change with the order people are added in.
     */
    fun groups(people: List<Person>): List<PersonGroup> {
        val byFolder = people.groupBy { it.folder?.lowercase() }
        val named = byFolder.filterKeys { it != null }.map { (_, members) ->
            PersonGroup(members.minOf { it.folder!! }, members.sortedWith(byName))
        }.sortedBy { it.folder!!.lowercase() }
        val unfiled = byFolder[null]?.sortedWith(byName).orEmpty()
        return if (unfiled.isEmpty()) named else named + PersonGroup(null, unfiled)
    }

    private val byName = compareBy<Person>({ it.name.lowercase() }, { it.id })

    /** Adds a person, or says why not. The name is trimmed; a folder of spaces files them nowhere. */
    fun add(repo: LedgerRepository, name: String, folder: String?): PersonOutcome {
        validate(name, folder)?.let { return PersonOutcome.Refused(it) }
        return try {
            PersonOutcome.Saved(AddPerson(repo)(name, folder))
        } catch (e: IllegalArgumentException) {
            // Person's own rules refused it (a name that is only spaces, an over-long label):
            // the screen shows a refusal rather than a crash, and nothing was written.
            PersonOutcome.Refused(PeopleError.REFUSED)
        }
    }

    /** Renames one person. Their folder and their debts are untouched. */
    fun rename(repo: LedgerRepository, personId: String, name: String): PersonOutcome {
        validate(name, null)?.let { return PersonOutcome.Refused(it) }
        return try {
            PersonOutcome.Saved(RenamePerson(repo)(personId, name))
        } catch (e: IllegalArgumentException) {
            PersonOutcome.Refused(PeopleError.REFUSED)
        }
    }

    /** Files one person under [folder], or with a null or blank folder files them nowhere. */
    fun file(repo: LedgerRepository, personId: String, folder: String?): PersonOutcome {
        validate("a name", folder)?.let { return PersonOutcome.Refused(it) }
        return try {
            PersonOutcome.Saved(SetPersonFolder(repo)(personId, folder))
        } catch (e: IllegalArgumentException) {
            PersonOutcome.Refused(PeopleError.REFUSED)
        }
    }

    /** Everyone, name order, for a picker that does not group. */
    fun everyone(repo: LedgerRepository): List<Person> = ListPeople(repo)()

    /** The screen's own rules, checked before anything is written. Null means it may be saved. */
    private fun validate(name: String, folder: String?): PeopleError? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return PeopleError.NAME_BLANK
        if (trimmed.length > Person.NAME_MAX_LENGTH) return PeopleError.NAME_TOO_LONG
        if ((folder?.trim()?.length ?: 0) > Person.FOLDER_MAX_LENGTH) return PeopleError.FOLDER_TOO_LONG
        return null
    }
}
