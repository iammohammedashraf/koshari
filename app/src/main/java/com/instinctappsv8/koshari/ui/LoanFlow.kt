package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.DisburseLoan
import com.instinctappsv8.koshari.domain.PayLoan
import com.instinctappsv8.koshari.domain.PayoffLoan
import com.instinctappsv8.koshari.domain.RecogniseLoanInterest
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.LoanInterest
import com.instinctappsv8.koshari.plans.LoanRow
import com.instinctappsv8.koshari.plans.MAX_SCHEDULE_ROWS
import com.instinctappsv8.koshari.plans.loanOutstanding
import java.math.BigDecimal
import java.time.Instant
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/** F-064: how the interest is quoted on the form, a flat rate or a fixed amount. */
enum class LoanInterestMode { PERCENT, FIXED }

/** Why a loan was not saved, as something the screen can say in either language. */
enum class LoanError {
    LOAN_ACCOUNT_MISSING,
    LOAN_ACCOUNT_NOT_LIABILITY,
    FUNDING_MISSING,
    FUNDING_IS_LIABILITY,
    FUNDING_SAME_AS_LOAN,
    CATEGORY_MISSING,
    CATEGORY_IS_CONTAINER,
    CATEGORY_NOT_SPENDING,
    PRINCIPAL_INVALID,
    PRINCIPAL_NOT_POSITIVE,
    RATE_INVALID,
    RATE_NEGATIVE,
    YEARS_INVALID,
    YEARS_NOT_POSITIVE,
    FIXED_INVALID,
    FIXED_NEGATIVE,
    COUNT_INVALID,
    FIRST_DUE_MISSING,
    FIRST_DUE_BEFORE_DATE,

    /** The ledger refused the whole entry; nothing was written. */
    REFUSED,
}

/**
 * What the new-loan form holds. The loan posts to a liability account (a card or a pay-later), the
 * principal arrives in [fundingAccountId], and the interest is quoted either as a flat rate over a
 * term or as a fixed amount. [date] is the day the money arrived; the schedule starts at
 * [firstDueDate].
 */
data class LoanForm(
    val loanAccountId: String? = null,
    val fundingAccountId: String? = null,
    val interestCategoryId: String? = null,
    val principalText: String = "",
    val mode: LoanInterestMode = LoanInterestMode.PERCENT,
    val rateText: String = "",
    val yearsText: String = "",
    val fixedText: String = "",
    val timing: InterestTiming = InterestTiming.SPREAD_EVENLY,
    val countText: String = "",
    val firstDueDate: LocalDate? = null,
    val date: LocalDate,
)

/** What a pass over the loans recognised, and what the ledger refused to recognise. */
data class RecognitionResult(val recognised: Int, val failed: Int)

/** One loan as the list draws it: whose it is, what is still owed, and the next row due. */
data class LoanRowView(
    val loan: Loan,
    val accountName: String,
    val outstanding: Money,
    val next: LoanRow?,
)

/**
 * F-064's read side. Nothing is computed here that the ledger owns: [loanOutstanding] decides what
 * a loan still owes, given the day, and this only decides what the list shows and in which order.
 * Open loans come first, then by the next row due; a loan with no row left sorts last.
 */
object LoansView {
    fun rows(ledger: Ledger, loans: List<Loan>, accounts: List<Account>, today: LocalDate): List<LoanRowView> =
        loans.map { loan ->
            LoanRowView(
                loan = loan,
                accountName = accounts.firstOrNull { it.id == loan.loanAccountId }?.name.orEmpty(),
                outstanding = ledger.loanOutstanding(loan, today),
                next = loan.rows.firstOrNull { !it.complete },
            )
        }.sortedWith(compareBy({ it.loan.closed }, { it.next?.dueDate ?: LocalDate.MAX }, { it.accountName }))

    /** What the open loans still add up to, per currency. */
    fun outstanding(rows: List<LoanRowView>): List<Money> {
        val byCurrency = LinkedHashMap<String, Money>()
        rows.forEach { row ->
            val money = row.outstanding
            val key = money.currency.code
            byCurrency[key] = byCurrency[key]?.plus(money) ?: money
        }
        return byCurrency.values.toList()
    }
}

/**
 * F-064, the entry form's side of it. The form's rules are checked here so the screen can say what
 * is wrong before anything is written; every rule about the money itself stays in the ledger, which
 * refuses the whole entry if it does not accept it.
 *
 * The interest is the ledger's: a flat rate over a term, or a fixed amount, and the timing decides
 * whether it lands spread across the rows or all in the first or the last one.
 */
object LoanFlow {
    fun parseAmount(text: String): Money? = AddAccountFlow.parseAmount(text)

    /**
     * A rate or a term as typed. The keyboard decides the digits: an Arabic one produces Arabic-Indic
     * digits and the Arabic decimal separator, so the text is normalised before it is parsed
     * ([toWesternDigits] maps U+066B to a full stop and the digits to ASCII).
     */
    fun parseNumber(text: String): BigDecimal? =
        toWesternDigits(text.trim()).replace(',', '.').toBigDecimalOrNull()

    fun parseCount(text: String): Int? = text.trim().toIntOrNull()

    fun interest(form: LoanForm): LoanInterest? = when (form.mode) {
        LoanInterestMode.PERCENT -> {
            // The form asks for a percentage; the ledger quotes a flat rate as a fraction of the
            // principal, so 10 in the field is 0.10 in the schedule.
            val percent = parseNumber(form.rateText)
            val years = parseNumber(form.yearsText)
            if (percent == null || years == null) null
            else LoanInterest.FlatRate(percent.divide(BigDecimal(100)), years)
        }
        LoanInterestMode.FIXED -> parseAmount(form.fixedText)?.let { LoanInterest.Fixed(it) }
    }

    /**
     * The loan accounts on offer: the liability kinds, which is what a loan posts to, minus the
     * accounts a personal debt opened for itself. The ledger refuses a posting to one of those from
     * anything but its own debt operation, so offering them would only produce a refusal.
     */
    fun loanAccounts(accounts: List<Account>, boundAccountIds: Set<String> = emptySet()): List<Account> =
        accounts.filter { it.isLiability && !it.archived && it.id !in boundAccountIds }

    /** The accounts the money can arrive in or leave from: anything that is not a liability or a bound one. */
    fun fundingAccounts(accounts: List<Account>, boundAccountIds: Set<String> = emptySet()): List<Account> =
        accounts.filter { !it.isLiability && !it.archived && it.id !in boundAccountIds }

    /** The accounts a personal debt opened for itself, which only that debt may post to. */
    fun boundAccountIds(debts: List<Debt>): Set<String> =
        debts.mapNotNull { it.trackingAccountId }.toSet()

    /**
     * The categories that are only containers: D-090 keeps a category with children free of entries,
     * so one is never offered for interest and is refused if it is chosen anyway.
     */
    fun containerIds(categories: Collection<Category>): Set<String> =
        categories.mapNotNull { it.parentId }.toSet()

    /**
     * The interest categories on offer: expense categories with no children, which is what interest
     * is, and only those that count as spending. An expense leaf the spending report leaves out
     * (P-20) would take the interest out of every report while the loan still owed it, and nothing
     * the user does later repairs that, so it is not offered and it is refused if it arrives some
     * other way - a restored backup, for instance.
     */
    fun interestCategories(categories: Collection<Category>): List<Category> {
        val containers = containerIds(categories)
        return categories
            .filter { it.kind == CategoryKind.EXPENSE && it.id !in containers && it.countsAsSpending }
            .sortedBy { it.name }
    }

    /** The screen's own rules, checked before anything is written. Empty means it may be saved. */
    fun validate(form: LoanForm, accounts: List<Account>, categories: Collection<Category>): List<LoanError> {
        val errors = mutableListOf<LoanError>()
        val loanAccount = accounts.firstOrNull { it.id == form.loanAccountId }
        when {
            form.loanAccountId == null -> errors += LoanError.LOAN_ACCOUNT_MISSING
            loanAccount == null || !loanAccount.isLiability -> errors += LoanError.LOAN_ACCOUNT_NOT_LIABILITY
        }
        val funding = accounts.firstOrNull { it.id == form.fundingAccountId }
        when {
            form.fundingAccountId == null -> errors += LoanError.FUNDING_MISSING
            funding == null || funding.isLiability -> errors += LoanError.FUNDING_IS_LIABILITY
            form.fundingAccountId == form.loanAccountId -> errors += LoanError.FUNDING_SAME_AS_LOAN
        }
        when {
            categories.none { it.id == form.interestCategoryId } -> errors += LoanError.CATEGORY_MISSING
            form.interestCategoryId in containerIds(categories) -> errors += LoanError.CATEGORY_IS_CONTAINER
            categories.firstOrNull { it.id == form.interestCategoryId }?.countsAsSpending != true ->
                errors += LoanError.CATEGORY_NOT_SPENDING
        }
        val principal = parseAmount(form.principalText)
        when {
            principal == null -> errors += LoanError.PRINCIPAL_INVALID
            principal.minor <= 0L -> errors += LoanError.PRINCIPAL_NOT_POSITIVE
        }
        when (form.mode) {
            LoanInterestMode.PERCENT -> {
                val rate = parseNumber(form.rateText)
                val years = parseNumber(form.yearsText)
                when {
                    rate == null -> errors += LoanError.RATE_INVALID
                    rate < BigDecimal.ZERO -> errors += LoanError.RATE_NEGATIVE
                }
                when {
                    years == null -> errors += LoanError.YEARS_INVALID
                    years <= BigDecimal.ZERO -> errors += LoanError.YEARS_NOT_POSITIVE
                }
            }
            LoanInterestMode.FIXED -> {
                val fixed = parseAmount(form.fixedText)
                when {
                    fixed == null -> errors += LoanError.FIXED_INVALID
                    fixed.minor < 0L -> errors += LoanError.FIXED_NEGATIVE
                }
            }
        }
        val count = parseCount(form.countText)
        if (count == null || count < 1 || count > MAX_SCHEDULE_ROWS) errors += LoanError.COUNT_INVALID
        val firstDue = form.firstDueDate
        when {
            firstDue == null -> errors += LoanError.FIRST_DUE_MISSING
            firstDue < form.date -> errors += LoanError.FIRST_DUE_BEFORE_DATE
        }
        return errors
    }

    /**
     * The rows whose interest has come due and has not been recognised yet, which is the expense the
     * ledger still has to post for this loan. A payment that took interest without it would leave the
     * liability short by that amount and record no expense at all.
     */
    /**
     * The rows whose interest has come due and has not been posted yet. A row whose interest was
     * already paid still belongs here when it was never recognised: the expense is missing, and the
     * payoff refuses to close a loan that carries one, so this is the catch-up that repairs it.
     */
    fun dueInterestRows(loan: Loan, date: LocalDate): List<LoanRow> =
        if (loan.closed) emptyList()
        else loan.rows.filter { !it.interestRecognised && it.dueDate <= date && !it.interestDue.isZero() }

    /**
     * Records a payment. The interest that has come due is recognised first, row by row, so the
     * liability and the expense are in place before the money moves; the payment then goes through
     * [PayLoan], which keeps the rule about how it lands.
     */
    fun pay(
        repo: LedgerRepository,
        loanId: String,
        amount: Money,
        fundingAccountId: String,
        date: LocalDate,
        createdAt: Instant,
        /** The payment's own id, so a retry of the same attempt cannot move the money twice. */
        paymentId: String = com.instinctappsv8.koshari.ledger.newId(),
    ): Result<Loan> = runCatching {
        recogniseDueInterest(repo, loanId, date, createdAt)
        PayLoan(repo)(loanId, amount, fundingAccountId, date, createdAt, paymentId)
    }

    /**
     * Settles a loan against the amount the lender quoted, which is the figure the user is asked for
     * rather than the ledger's own outstanding: the quote can carry a charge the schedule does not.
     */
    fun payoff(
        repo: LedgerRepository,
        loanId: String,
        quotedAmount: Money,
        fundingAccountId: String,
        date: LocalDate,
        createdAt: Instant,
    ): Result<Loan> = runCatching {
        recogniseDueInterest(repo, loanId, date, createdAt)
        PayoffLoan(repo)(loanId, quotedAmount, fundingAccountId, date, createdAt)
    }

    /**
     * Recognises the interest that has come due on every open loan, which is what the ledger's model
     * says happens on a row's due date whether or not money moves. Returns how many rows it
     * recognised, so a caller that wants to re-read knows whether anything changed.
     */
    fun recogniseDueInterestForAll(
        repo: LedgerRepository,
        loans: List<Loan>,
        date: LocalDate,
        createdAt: Instant,
    ): RecognitionResult {
        var recognised = 0
        var failed = 0
        loans.forEach { loan ->
            dueInterestRows(loan, date).forEach { row ->
                // One loan the ledger will not accept a posting for — an archived loan account, for
                // instance — must not take the whole list down with it. The row keeps counting as owed
                // in loanOutstanding, so the figures stay right while its expense waits.
                try {
                    RecogniseLoanInterest(repo)(loan.id, row.id, createdAt)
                    recognised++
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed++
                }
            }
        }
        return RecognitionResult(recognised, failed)
    }

    private fun recogniseDueInterest(repo: LedgerRepository, loanId: String, date: LocalDate, createdAt: Instant) {
        var loan = repo.loadLoans().firstOrNull { it.id == loanId } ?: return
        dueInterestRows(loan, date).forEach { row ->
            loan = RecogniseLoanInterest(repo)(loanId, row.id, createdAt)
        }
    }

    /**
     * Writes the loan through [DisburseLoan], which posts the principal to the funding account, opens
     * the liability and stores the schedule in one transaction. A refusal from the ledger comes back
     * as [LoanError.REFUSED] with nothing written.
     */
    fun create(repo: LedgerRepository, form: LoanForm, createdAt: Instant, loanId: String): Result<Loan> {
        val principal = parseAmount(form.principalText) ?: return Result.failure(IllegalArgumentException("principal"))
        val interest = interest(form) ?: return Result.failure(IllegalArgumentException("interest"))
        val count = parseCount(form.countText) ?: return Result.failure(IllegalArgumentException("count"))
        val firstDue = form.firstDueDate ?: return Result.failure(IllegalArgumentException("first due date"))
        val loanAccountId = form.loanAccountId ?: return Result.failure(IllegalArgumentException("loan account"))
        val fundingAccountId = form.fundingAccountId ?: return Result.failure(IllegalArgumentException("funding account"))
        val categoryId = form.interestCategoryId ?: return Result.failure(IllegalArgumentException("interest category"))
        return runCatching {
            DisburseLoan(repo)(
                loanAccountId = loanAccountId,
                fundingAccountId = fundingAccountId,
                interestCategoryId = categoryId,
                principal = principal,
                interest = interest,
                timing = form.timing,
                count = count,
                firstDueDate = firstDue,
                date = form.date,
                createdAt = createdAt,
                loanId = loanId,
            )
        }
    }
}
