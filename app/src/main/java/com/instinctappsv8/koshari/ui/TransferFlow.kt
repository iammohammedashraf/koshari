package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.AddTransfer
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/** Why a transfer was not saved, as something the screen can say in either language. */
enum class TransferError {
    AMOUNT_INVALID,
    AMOUNT_NOT_POSITIVE,
    FROM_MISSING,
    TO_MISSING,
    SAME_ACCOUNT,
    ACCOUNT_ARCHIVED,
    FEE_INVALID,
    FEE_NOT_POSITIVE,
    FEE_ACCOUNT_MISSING,
    FEE_ACCOUNT_ARCHIVED,
    FEE_CATEGORY_MISSING,
    NOTE_TOO_LONG,
}

/**
 * What the user has typed so far. A plain value, so the screen holds it and this file decides what
 * it means; the screen never decides whether a transfer is valid.
 */
data class TransferForm(
    val amountText: String = "",
    val fromAccountId: String? = null,
    val toAccountId: String? = null,
    val feeText: String = "",
    val feeAccountId: String? = null,
    val feeCategoryId: String? = null,
    val date: LocalDate,
    val note: String = "",
) {
    /** A fee is optional: an empty box means the transfer has none. */
    val hasFee: Boolean get() = feeText.isNotBlank()
}

sealed interface TransferOutcome {
    data class Posted(val events: List<LedgerEvent>) : TransferOutcome
    data class Refused(val errors: List<TransferError>) : TransferOutcome
}

/**
 * F-022, the screen's side of moving money between two of the user's own accounts.
 *
 * The posting rules live in the ledger and are not repeated here (P-03): this decides only whether
 * the form is complete enough to hand to [AddTransfer], and it checks what the ledger would
 * otherwise refuse with an exception, so the screen can say which field is wrong instead of failing.
 *
 * Three things this file is deliberately strict about:
 *
 * A transfer needs two different accounts. A transfer from an account to itself is not a no-op the
 * user meant; it is a mistake, and the ledger refuses it, so the form says which field to change.
 *
 * A fee is an expense, and the ledger posts it as a separate event in the same group so that
 * reversing the transfer reverses the fee with it (P-18). It therefore needs the account it was paid
 * from and an expense category: an empty category box is refused here rather than posted with a
 * guess, because a fee with no category would not appear in any spending report.
 *
 * An amount is a magnitude, exactly as in F-020: zero and negative amounts are refused rather than
 * quietly posted as the other direction.
 */
object TransferFlow {

    /** A note is a short label, not a document (the same limit F-020 uses). */
    const val NOTE_MAX_LENGTH = EntryFlow.NOTE_MAX_LENGTH

    /** The amount the user typed, or null when it is not one. Same parser as every other amount. */
    fun parseAmount(text: String): Money? = AddAccountFlow.parseAmount(text)

    /**
     * The accounts a transfer may move money between: the live ones, minus any account a debt uses
     * for tracking. The ledger posts on a tracking account only through the debt operations, so
     * offering one here would build a form that cannot be saved.
     */
    fun selectableAccounts(ledger: Ledger): List<Account> =
        EntryFlow.selectableAccounts(ledger).filterNot { ledger.isAccountBound(it.id) }

    /**
     * The categories a fee may be filed under: expenses, because a fee is money spent.
     *
     * An opening-balance or income category is not offered: the ledger would refuse the fee, and a
     * fee filed as income would understate spending.
     */
    fun feeCategories(ledger: Ledger): List<Category> =
        ledger.categories.values
            .filter { it.kind == CategoryKind.EXPENSE }
            .sortedBy { it.name.lowercase() }

    /** The account the form starts on: the first live one, or null when there are none. */
    fun defaultFrom(ledger: Ledger): String? = selectableAccounts(ledger).firstOrNull()?.id

    /**
     * The account the form starts on as the destination: the first live account that is not the
     * source, so the form does not open on a combination it would refuse.
     */
    fun defaultTo(ledger: Ledger, fromAccountId: String?): String? =
        selectableAccounts(ledger).firstOrNull { it.id != fromAccountId }?.id

    /** Every reason the form cannot be saved, in a fixed order, so a test can assert the list. */
    fun validate(form: TransferForm, ledger: Ledger): List<TransferError> {
        val errors = mutableListOf<TransferError>()

        val amount = parseAmount(form.amountText)
        if (amount == null) {
            errors += TransferError.AMOUNT_INVALID
        } else if (amount.minor <= 0L) {
            errors += TransferError.AMOUNT_NOT_POSITIVE
        }

        val from = form.fromAccountId?.let { ledger.accounts[it] }
        val to = form.toAccountId?.let { ledger.accounts[it] }
        when {
            from == null -> errors += TransferError.FROM_MISSING
            from.archived -> errors += TransferError.ACCOUNT_ARCHIVED
        }
        when {
            to == null -> errors += TransferError.TO_MISSING
            to.archived -> errors += TransferError.ACCOUNT_ARCHIVED
        }
        // Only meaningful when both ends exist: a missing account is already reported above, and
        // saying "the same account" about two nulls would be noise on top of it.
        if (from != null && to != null && from.id == to.id) errors += TransferError.SAME_ACCOUNT

        if (form.hasFee) {
            val fee = parseAmount(form.feeText)
            if (fee == null) {
                errors += TransferError.FEE_INVALID
            } else if (fee.minor <= 0L) {
                errors += TransferError.FEE_NOT_POSITIVE
            }
            val feeAccount = form.feeAccountId?.let { ledger.accounts[it] }
            when {
                feeAccount == null -> errors += TransferError.FEE_ACCOUNT_MISSING
                feeAccount.archived -> errors += TransferError.FEE_ACCOUNT_ARCHIVED
            }
            val feeCategory = form.feeCategoryId?.let { ledger.categories[it] }
            if (feeCategory == null || feeCategory.kind != CategoryKind.EXPENSE) {
                errors += TransferError.FEE_CATEGORY_MISSING
            }
        }

        if (form.note.length > NOTE_MAX_LENGTH) errors += TransferError.NOTE_TOO_LONG

        return errors
    }

    /**
     * Validates and posts. Nothing is written when the form is refused, so a mistake in one field
     * cannot leave half a transfer behind.
     */
    fun submit(repo: LedgerRepository, form: TransferForm, createdAt: Instant): TransferOutcome {
        val errors = validate(form, repo.readStored())
        if (errors.isNotEmpty()) return TransferOutcome.Refused(errors)

        val events = AddTransfer(repo)(
            fromAccountId = requireNotNull(form.fromAccountId),
            toAccountId = requireNotNull(form.toAccountId),
            amount = requireNotNull(parseAmount(form.amountText)),
            date = form.date,
            createdAt = createdAt,
            fee = if (form.hasFee) parseAmount(form.feeText) else null,
            feeAccountId = if (form.hasFee) form.feeAccountId else null,
            feeCategoryId = if (form.hasFee) form.feeCategoryId else null,
            note = form.note.trim().ifEmpty { null },
        )
        return TransferOutcome.Posted(events)
    }
}
