package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.ArchiveAccount
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.RenameAccount

/** Why an account change was not saved, as something the screen can say in either language. */
enum class EditAccountError {
    NAME_BLANK,
    NAME_TOO_LONG,
    BOUND_TO_DEBT,
}

/**
 * F-001's edit half: renaming an account, and archiving or restoring it.
 *
 * The two are one flow because they are the same intent from the user's side, "this account is not
 * what it was", and because archive is otherwise reachable from nowhere: the engine has had
 * [ArchiveAccount] since the account slice, with no action in any screen.
 *
 * What is deliberately not here: colour and user-defined order. Both are F-001 gaps and neither is
 * part of D-025's Slice 1, so the edit screen does not pretend to offer them.
 *
 * Archive refuses one case and says so rather than failing: an account a debt uses for tracking
 * cannot be archived while the debt is open, because the debt would lose the account its balance is
 * read from.
 */
object EditAccountFlow {

    /** A name is read in lists and pickers, so it is bounded rather than unbounded. */
    const val NAME_MAX_LENGTH = 60

    fun validateName(name: String): List<EditAccountError> {
        val trimmed = name.trim()
        val errors = mutableListOf<EditAccountError>()
        if (trimmed.isEmpty()) errors += EditAccountError.NAME_BLANK
        if (trimmed.length > NAME_MAX_LENGTH) errors += EditAccountError.NAME_TOO_LONG
        return errors
    }

    /** Renames, or returns why it did not. Nothing else about the account changes. */
    fun rename(repo: LedgerRepository, accountId: String, name: String): List<EditAccountError> {
        val errors = validateName(name)
        if (errors.isNotEmpty()) return errors
        RenameAccount(repo)(accountId, name)
        return emptyList()
    }

    /**
     * Archives or restores an account. The refusal for a debt's tracking account is reported as a
     * value rather than thrown, because it is something the user can act on.
     */
    fun setArchived(repo: LedgerRepository, accountId: String, archived: Boolean): List<EditAccountError> =
        try {
            ArchiveAccount(repo)(accountId, archived)
            emptyList()
        } catch (e: IllegalArgumentException) {
            listOf(EditAccountError.BOUND_TO_DEBT)
        }
}
