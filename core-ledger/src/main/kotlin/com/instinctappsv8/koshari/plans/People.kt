package com.instinctappsv8.koshari.plans

/**
 * F-060: a person the user lent to or borrowed from, with the folder they are filed under.
 *
 * This is the pack's `person` row (docs/03-architecture.md 3.3: `person | id, name, folder`), so a
 * debt points at a person rather than at a typed name, and one person can hold several debts.
 *
 * A person is not money and posts nothing: they are a name and a folder, and the debts that point
 * at them carry every amount. Deleting a person is therefore not offered here: a person with a debt
 * would leave the debt without a name, and a person without one is harmless.
 *
 * The folder is a plain label rather than a second table, because that is what the pack describes.
 * It is nullable: a person the user has not filed belongs to no folder, which is a real state and
 * not a missing value.
 */
data class Person(
    val id: String,
    val name: String,
    val folder: String? = null,
) {
    init {
        require(id.isNotBlank()) { "a person id is required" }
        require(name.isNotBlank()) { "a person needs a name" }
        require(name.length <= NAME_MAX_LENGTH) { "a person's name is too long" }
        require(folder == null || folder.isNotBlank()) { "a folder is a label or nothing, never blank" }
        require(folder == null || folder.length <= FOLDER_MAX_LENGTH) { "a folder label is too long" }
    }

    companion object {
        /** A name is read in lists and pickers, so it is bounded rather than unbounded. */
        const val NAME_MAX_LENGTH = 60
        const val FOLDER_MAX_LENGTH = 40
    }
}
