package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.loadAsOfWithPending
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.ReconcileAccount
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/** Why a reconciliation was not saved, as something the screen can say in either language. */
enum class ReconcileError {
    ACCOUNT_MISSING,
    ACCOUNT_ARCHIVED,
    BALANCE_INVALID,
    CATEGORY_MISSING,
    REASON_BLANK,
    REASON_TOO_LONG,

    /**
     * The account's due interest could not be posted, so the figure the app shows is short by it.
     * Reconciling against that figure would post the difference as an adjustment and then the
     * interest would land on top of it, leaving the balance wrong in the other direction. The
     * person is told instead (issue 434).
     */
    INTEREST_PENDING,
}

data class ReconcileForm(
    val accountId: String? = null,
    val realBalanceText: String = "",
    val reasonCategoryId: String? = null,
    val date: LocalDate,
    val reason: String = "",
)

sealed interface ReconcileOutcome {
    /** An adjustment was posted, because the real figure differed from the app's. */
    data class Adjusted(val event: LedgerEvent) : ReconcileOutcome

    /** The figures already agreed, so nothing was posted. A confirmation is not a transaction. */
    data object Confirmed : ReconcileOutcome

    data class Refused(val errors: List<ReconcileError>) : ReconcileOutcome
}

/**
 * F-009, the screen's side of reconciling an account against a real figure.
 *
 * P-19: the balance never changes without an event. The app compares what it holds with what the
 * user counted, and the difference becomes ONE adjustment event with a reason and a date; when the
 * figures already agree, nothing is posted at all, because a zero adjustment is a confirmation and
 * not a transaction.
 *
 * The reason is required. An adjustment with no reason is a balance that changed for no recorded
 * cause, which is exactly what the audit trail exists to prevent.
 *
 * The category a difference is filed under is the user's choice among the categories that can hold
 * one: adjustment categories, and expense categories for a difference the user wants to count as
 * spending. Nothing is created here: D-030 authorises inline creation from F-020's entry form, and
 * this screen does not extend that.
 */
object ReconcileFlow {

    const val REASON_MAX_LENGTH = 200

    fun parseBalance(text: String): Money? = AddAccountFlow.parseAmount(text)

    /** The live accounts a figure can be counted against, minus any a debt tracks (see TransferFlow). */
    fun selectableAccounts(ledger: Ledger): List<Account> =
        EntryFlow.selectableAccounts(ledger).filterNot { ledger.isAccountBound(it.id) }

    /**
     * The categories a difference may be filed under. Adjustment first, because that is what a
     * difference usually is, then expenses, which the ledger also accepts for an adjustment.
     */
    fun reasonCategories(ledger: Ledger): List<Category> =
        ledger.categories.values
            .filter { it.kind == CategoryKind.ADJUSTMENT || it.kind == CategoryKind.EXPENSE }
            .sortedWith(compareBy({ if (it.kind == CategoryKind.ADJUSTMENT) 0 else 1 }, { it.name.lowercase() }))

    fun validate(form: ReconcileForm, ledger: Ledger): List<ReconcileError> {
        val errors = mutableListOf<ReconcileError>()

        val account = form.accountId?.let { ledger.accounts[it] }
        when {
            account == null -> errors += ReconcileError.ACCOUNT_MISSING
            account.archived -> errors += ReconcileError.ACCOUNT_ARCHIVED
        }

        // A real figure may be zero or negative: an overdrawn bank account is a real state, so the
        // only thing refused is something that is not a number at all.
        if (parseBalance(form.realBalanceText) == null) errors += ReconcileError.BALANCE_INVALID

        val category = form.reasonCategoryId?.let { ledger.categories[it] }
        if (category == null ||
            (category.kind != CategoryKind.ADJUSTMENT && category.kind != CategoryKind.EXPENSE)
        ) {
            errors += ReconcileError.CATEGORY_MISSING
        }

        if (form.reason.isBlank()) errors += ReconcileError.REASON_BLANK
        if (form.reason.length > REASON_MAX_LENGTH) errors += ReconcileError.REASON_TOO_LONG

        return errors
    }

    fun submit(repo: LedgerRepository, form: ReconcileForm, createdAt: Instant): ReconcileOutcome {
        // The boundary read, so the figure the person is matching already carries the interest that
        // has come due on the account. Computing the adjustment from the raw ledger and recognising
        // that interest afterwards posts it twice (issue 430).
        val asOf = repo.loadAsOfWithPending(form.date)
        // And when that read could not catch the account up, there is no figure here worth
        // reconciling against: the adjustment would be computed from a balance that is short by the
        // interest still waiting, and posting it would leave the account wrong once the interest
        // lands. Refused rather than adjusted.
        if (form.accountId != null && form.accountId in asOf.interestPendingOn) {
            return ReconcileOutcome.Refused(listOf(ReconcileError.INTEREST_PENDING))
        }
        val errors = validate(form, asOf.ledger)
        if (errors.isNotEmpty()) return ReconcileOutcome.Refused(errors)

        val event = ReconcileAccount(repo)(
            accountId = requireNotNull(form.accountId),
            realBalance = requireNotNull(parseBalance(form.realBalanceText)),
            reasonCategoryId = requireNotNull(form.reasonCategoryId),
            date = form.date,
            createdAt = createdAt,
            reason = form.reason.trim(),
        )
        return if (event == null) ReconcileOutcome.Confirmed else ReconcileOutcome.Adjusted(event)
    }
}
