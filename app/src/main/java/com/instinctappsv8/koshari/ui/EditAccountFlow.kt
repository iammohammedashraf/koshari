package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.ArchiveAccount
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.RenameAccount
import com.instinctappsv8.koshari.domain.SetAccountExcluded
import com.instinctappsv8.koshari.domain.SetDebitCard
import com.instinctappsv8.koshari.ledger.DebitCard

/** What the screen can say after a write threw: the flag is stored, it is not, or it is unknown. */
enum class EditAccountWriteReport {
    SAVED,
    NOT_SAVED,
    UNCONFIRMED,
}

/** Why an account change was not saved, as something the screen can say in either language. */
enum class EditAccountError {
    NAME_BLANK,
    NAME_TOO_LONG,
    BOUND_TO_DEBT,
    CARD_LABEL_TOO_LONG,
    CARD_LAST4_INVALID,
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

    /**
     * What the screen can honestly say after a write threw and the re-read was tried (#274).
     *
     * The write and the read are two different failures. A write that committed and a read that
     * failed look identical from the catch, so the screen asks the store instead of guessing: when
     * the read works, what is stored is the answer, and the banner follows it. Reporting "nothing
     * was changed" after a write that did change something is the one outcome that must not happen,
     * because it tells the user their change was not applied when it was.
     *
     * [stored] is the value as the store holds it after the failure, or null when the re-read failed
     * too, and [wanted] is what the write asked for. Every path in the edit screen uses this: the
     * exclusion flag, the name, the archive state and the debit card.
     */
    fun <T> reportAfterFailedWrite(stored: T?, wanted: T): EditAccountWriteReport =
        if (stored == null) EditAccountWriteReport.UNCONFIRMED else reportAfterRead(stored, wanted)

    /**
     * The same decision once the account HAS been read.
     *
     * Kept separate because a null stored value and a failed read are not the same thing, and one of
     * the values being compared is legitimately null: removing a debit card asks for a card that is
     * absent, and an absent card that was read is a saved removal, not an unknown one.
     */
    fun <T> reportAfterRead(stored: T, wanted: T): EditAccountWriteReport =
        if (stored == wanted) EditAccountWriteReport.SAVED else EditAccountWriteReport.NOT_SAVED

    /**
     * F-006 (D-047): takes this account's balance out of the totals, or puts it back.
     *
     * The flag is a balance-inclusion rule and nothing else. It changes no posted event, no posting
     * rule and no rebuildable balance, and spending from the account still counts in the category it
     * was spent in, which is why there is no refusal case here the way there is for archive: D-047
     * puts no account kind and no account state outside the flag.
     */
    fun setExcluded(repo: LedgerRepository, accountId: String, excluded: Boolean): List<EditAccountError> {
        SetAccountExcluded(repo)(accountId, excluded)
        return emptyList()
    }

    /** A card label is read on one line beside the account, so it is bounded like the name. */
    const val CARD_LABEL_MAX_LENGTH = 40

    /** The last four digits are optional; when given they are exactly four digits and nothing else. */
    fun validateCardLast4(last4: String): List<EditAccountError> {
        val trimmed = last4.trim()
        val digits = trimmed.length == DebitCard.LAST4_DIGITS && trimmed.all { it in '0'..'9' }
        return if (trimmed.isEmpty() || digits) emptyList() else listOf(EditAccountError.CARD_LAST4_INVALID)
    }

    /**
     * F-002 (D-046): links a debit card to this bank account, or names an existing one again. The
     * card is a view of the account, so nothing about the account, its events or its balance
     * changes: an empty label means the app's own default label, and an empty last four means the
     * user did not give one.
     */
    fun setDebitCard(
        repo: LedgerRepository,
        accountId: String,
        label: String,
        last4: String,
    ): List<EditAccountError> {
        val trimmedLabel = label.trim()
        val errors = validateCardLast4(last4).toMutableList()
        if (trimmedLabel.length > CARD_LABEL_MAX_LENGTH) errors += EditAccountError.CARD_LABEL_TOO_LONG
        if (errors.isNotEmpty()) return errors
        SetDebitCard(repo)(
            accountId,
            DebitCard(
                label = trimmedLabel.ifBlank { null },
                last4 = last4.trim().ifBlank { null },
            ),
        )
        return emptyList()
    }

    /** Removes the card and the link only (D-046): the account, its events and its balance stay. */
    fun removeDebitCard(repo: LedgerRepository, accountId: String) {
        SetDebitCard(repo)(accountId, null)
    }
}
