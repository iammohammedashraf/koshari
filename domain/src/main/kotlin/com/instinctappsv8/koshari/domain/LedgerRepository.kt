package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.IssuedStatement
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.plans.ExpectedIncome
import com.instinctappsv8.koshari.plans.InstalmentPlan
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.recogniseLoanInterest
import java.time.LocalDate
import java.util.concurrent.CancellationException

/**
 * Persistence port for the use cases (docs/03, layer 4). :data's LedgerStore
 * implements it; the use cases never see Room.
 *
 * Atomicity contract: [savePosting] must reject the save when the persisted
 * ledger has moved past [fromSeqExclusive] since [load] (a concurrent write),
 * and must commit the new tail atomically. A use case that fails partway must
 * leave the store untouched.
 */
interface LedgerRepository {
    /**
     * The ledger exactly as it is stored: accounts, categories and every event, with nothing
     * recognised and nothing caught up. The name says what it is, because this is the call a
     * snapshot reader reaches for by habit and it is the one that does not carry the interest that
     * has come due.
     *
     * A caller that is about to build a figure the person reads uses [loadAsOf] instead (issue 430).
     */
    fun readStored(): Ledger

    /**
     * The ledger a financial snapshot is built from: the stored ledger, with the interest that has
     * come due on every open loan recognised first, and re-read so the snapshot carries it.
     *
     * A loan's interest is an expense from the row's due date whether or not money moves, and
     * whether or not anyone opens the Loans screen. Recognising it in that screen's composition is
     * what made the account balances and the spending report short by it until someone happened to
     * open Loans (issue 430), so the catch-up lives at the read the snapshots are built from rather
     * than in each screen that builds one.
     *
     * [today] is the app's Cairo date and is required rather than defaulted: this read can write,
     * and a write behind an implicit clock is one a caller cannot reason about. The rule is the
     * schedule's - a row is caught up when its due date has arrived, and the expense is posted dated
     * the row's due date, not the day of the read. Nothing is recognised for a closed loan, for a
     * row already recognised, or for a row with no interest.
     *
     * A repository that does not carry plans has nothing to catch up and answers with the ledger it
     * has. The catch-up reads through [readStored] so it cannot recurse into itself.
     */
    fun loadAsOf(today: LocalDate): Ledger {
        var ledger = readStored()
        val openLoans = try {
            loadLoans()
        } catch (_: UnsupportedOperationException) {
            emptyList()
        }
        var caughtUp = false
        for (loan in openLoans) {
            if (loan.closed) continue
            var current = loan
            for (row in loan.rows) {
                if (row.interestRecognised || row.dueDate.isAfter(today) || row.interestDue.isZero()) continue
                // One loan the ledger will not accept a posting for must not take the whole read
                // down with it: its row keeps counting as owed in loanOutstanding, so the figures
                // stay right while its expense waits.
                val updated = try {
                    ledger.recogniseLoanInterest(current, row.id, java.time.Instant.now())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                try {
                    savePostingWithLoan(ledger, ledger.events.size - 1, updated, expectedVersion = current.snapshotVersion)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                current = updated
                caughtUp = true
            }
        }
        return if (caughtUp) readStored() else ledger
    }

    /**
     * The categories only, for a caller that needs the tree and nothing else.
     *
     * `AddCategory` needs the parent, its kind, the depth below it and the sibling order, and none of
     * that lives in the event trail: restoring the whole ledger to answer it reads every event the
     * user has ever posted, twice. The default keeps the old behaviour for a repository that cannot
     * express the difference; [com.instinctappsv8.koshari.data.LedgerStore] answers it from the
     * category table alone (issue 119, item 27).
     */
    fun loadCategories(): Map<String, Category> = readStored().categories

    /**
     * Persists the new events posted since [fromSeqExclusive] (inclusive of
     * seq fromSeqExclusive + 1), plus any reversals, protections and snapshot
     * versions the posting changed.
     */
    fun savePosting(ledger: Ledger, fromSeqExclusive: Int)

    fun saveAccounts(accounts: Collection<Account>, openingEventIds: Map<String, String> = emptyMap())

    /**
     * F-006 (D-047): writes a newly created account only when the ledger does not already hold its
     * id, and changes nothing when it does.
     *
     * A creation retry carries the same id, and the whole-row save would put back the flag values the
     * form was built with, clearing an exclusion the user set after the first attempt succeeded. The
     * default keeps the old behaviour for a repository that cannot express the difference; the
     * on-device store writes an insert that ignores a row that is already there.
     *
     * Answers whether the row was written. False means the ledger already held this id, and the
     * caller must not report the submission as a success without looking at what is stored.
     */
    fun insertAccountIfAbsent(account: Account): Boolean {
        saveAccounts(listOf(account))
        return true
    }

    /**
     * D-037: inserts [build]'s categories only when the ledger holds none, as one step.
     *
     * The emptiness test and the insert have to be one operation. Two startup workers that both
     * read an empty table would otherwise each write a full set with distinct ids, and the user
     * would end up with two of every default and no launch afterwards to repair it. This default
     * keeps the shape for repositories that cannot transact; [com.instinctappsv8.koshari.data.LedgerStore]
     * overrides it with a single Room transaction, which is what production uses.
     */
    fun seedCategoriesIfEmpty(build: () -> List<Category>): List<Category> {
        if (readStored().categories.isNotEmpty()) return emptyList()
        val categories = build()
        saveCategories(categories)
        return categories
    }

    /** F-001 edit: renames one account. Nothing else about it changes, and no event is touched. */
    fun setAccountName(accountId: String, name: String): Unit =
        throw UnsupportedOperationException("setAccountName is not supported by this repository")

    /** F-001: flips only the archived flag of one account (nothing else about it changes). */
    fun setAccountArchived(accountId: String, archived: Boolean): Unit =
        throw UnsupportedOperationException("setAccountArchived is not supported by this repository")

    /** D-015: flips only the statement and due day of one account. Forward-only; no event is touched. */
    fun setAccountCycle(accountId: String, statementDay: Int?, dueDay: Int?): Unit =
        throw UnsupportedOperationException("setAccountCycle is not supported by this repository")

    /**
     * F-002 (D-046): stores, or with a null [card] removes, the debit card linked to one bank
     * account. It touches the card and the link only: no balance, no event and no posting moves.
     */
    fun setAccountDebitCard(accountId: String, card: DebitCard?): Unit =
        throw UnsupportedOperationException("setAccountDebitCard is not supported by this repository")

    /**
     * F-006 (D-047): flips only the excluded flag of one account. No event, balance or other column
     * is touched, because the flag is a rule about which totals the balance enters, not about what
     * happened.
     */
    fun setAccountExcluded(accountId: String, excluded: Boolean): Unit =
        throw UnsupportedOperationException("setAccountExcluded is not supported by this repository")

    /**
     * DR-002 option 3: stores (or, with a null [minimum], clears) the minimum payment the user
     * typed from the issuer's statement for the statement closing on [closing]. The app never
     * computes this figure; this is its only source.
     */
    fun saveStatementMinimum(accountId: String, closing: java.time.LocalDate, minimum: Money?, enteredAtUtcMs: Long): Unit =
        throw UnsupportedOperationException("saveStatementMinimum is not supported by this repository")

    /** The user-entered minimum for that statement, or null when none was entered. */
    fun loadStatementMinimum(accountId: String, closing: java.time.LocalDate): Money? =
        throw UnsupportedOperationException("loadStatementMinimum is not supported by this repository")

    /**
     * D-017: stores the frozen cycle basis and due date of one issued statement. An existing
     * snapshot for the same (account, closing date) is never overwritten.
     */
    fun saveIssuedStatement(statement: IssuedStatement): Unit =
        throw UnsupportedOperationException("saveIssuedStatement is not supported by this repository")

    /** D-017: the frozen snapshot of that statement, or null when it has not been issued. */
    fun loadIssuedStatement(accountId: String, closing: java.time.LocalDate): IssuedStatement? =
        throw UnsupportedOperationException("loadIssuedStatement is not supported by this repository")

    /**
     * D-078: the most recent statement actually issued for this account, or null when none has been.
     * A screen quoting "the latest issued statement" must not fall back to a calculated one.
     */
    fun latestIssuedStatement(accountId: String): IssuedStatement? =
        throw UnsupportedOperationException("latestIssuedStatement is not supported by this repository")

    /**
     * Commits a new account, its opening-balance posting and the opening-event
     * link in ONE transaction, with the same watermark check as [savePosting].
     * Separate [saveAccounts] + [savePosting] calls would leave the account
     * persisted without its opening balance when the posting is rejected.
     * [openingEventId] is null only when there is no opening balance.
     */
    fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
    )

    /**
     * The same commit, plus any categories it needs, in ONE transaction. An opening-balance
     * category written ahead of an account that is then rejected is orphaned state the user can
     * see in their category list, so the category must roll back with the account and the posting.
     * Abstract on purpose: a repository that cannot commit the three together must say so when it
     * is written, not leave a caller to discover it at runtime.
     */
    fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
        newCategories: Collection<Category>,
    )

    fun saveCategories(categories: Collection<Category>)

    /** Loads every loan with its rows in schedule order (snapshot versions included). */
    fun loadLoans(): List<Loan>

    /** Loads every instalment plan with its rows in schedule order. */
    fun loadInstalmentPlans(): List<InstalmentPlan>

    /**
     * Commits a posting tail and the updated loan in ONE transaction, with
     * the same watermark check as [savePosting]. A plan use case must never
     * persist ledger events without the plan rows they came from, or the
     * reverse: a mid-flight failure leaves the store untouched.
     */
    fun savePostingWithLoan(
        ledger: Ledger,
        fromSeqExclusive: Int,
        loan: Loan,
        /**
         * The snapshot version the caller read before it computed [loan], or null for a caller with
         * nothing to compare against. The store refuses the save when the database disagrees, which
         * is what stops a write computed from a superseded copy - a charged payoff from the copy a
         * caller read while the loan was still open - from landing after another write moved the
         * loan on (issue 426).
         */
        expectedVersion: Int? = null,
    )

    /**
     * The payment the ledger holds under an id, with the terms it was recorded with, or null when it
     * holds nothing there. The caller needs only the id: the terms come back from the event, so a
     * screen settling an attempt after a restart does not have to have kept any (issue 427).
     */
    fun recordedPayment(paymentId: String): RecordedPayment? {
        val event = readStored().events.firstOrNull { it.id == paymentId } ?: return null
        return event.recordedPayment()
    }

    /**
     * The ledger's answer about one payment attempt: given the id and the terms the caller holds, is
     * it recorded, and is what is recorded this payment?
     *
     * The answer is a value, not an exception and not a message to match on, because the callers that
     * need it are settling an attempt that may or may not have landed. The default implementation
     * answers from [load], so a repository that cannot query a single event still answers correctly;
     * [com.instinctappsv8.koshari.data.LedgerStore] reads that event and its legs directly instead of
     * restoring every event the user has (issue 427).
     */
    fun answerPaymentAttempt(
        paymentId: String,
        loanAccountId: String,
        fundingAccountId: String,
        amount: Money,
    ): PaymentAttemptAnswer {
        val recorded = readStored().events.firstOrNull { it.id == paymentId }
            ?: return PaymentAttemptAnswer.NotRecorded
        return recorded.answerPaymentAttempt(paymentId, loanAccountId, fundingAccountId, amount)
    }

    /** The instalment-plan twin of [savePostingWithLoan]. */
    fun savePostingWithInstalmentPlan(
        ledger: Ledger,
        fromSeqExclusive: Int,
        plan: InstalmentPlan,
        expectedVersion: Int? = null,
    )

    /** Loads every expected-income row with its ledger-issued snapshot version. */
    fun loadExpectedIncomes(): List<ExpectedIncome> =
        throw UnsupportedOperationException("expected income is not supported by this repository")

    /**
     * Registers an expected income: the row and its snapshot version commit in
     * ONE transaction (a failure leaves neither behind).
     */
    fun saveExpectedIncome(ledger: Ledger, row: ExpectedIncome): Unit =
        throw UnsupportedOperationException("expected income is not supported by this repository")

    /**
     * Commits a confirm or unconfirm in ONE transaction: the new events and
     * legs, flags, the updated row, its version and any NEW protected-event
     * owner bindings, with the same watermark check as [savePosting]. A
     * rejected watermark or a failing step rolls everything back.
     */
    fun savePostingWithExpectedIncome(ledger: Ledger, fromSeqExclusive: Int, row: ExpectedIncome): Unit =
        throw UnsupportedOperationException("expected income is not supported by this repository")

    /**
     * F-060: the people debts are with (docs/03 3.3 `person | id, name, folder`).
     *
     * Defaulted to empty rather than refusing, because a repository that predates people holds
     * none: the debts that exist there are the pre-people kind, and every one of them has no
     * person, which is a state this model already allows.
     */
    fun loadPeople(): List<com.instinctappsv8.koshari.plans.Person> = emptyList()

    /** F-060: stores one person (add or rename). A person holds no money, so nothing is posted. */
    fun savePerson(person: com.instinctappsv8.koshari.plans.Person): Unit =
        throw UnsupportedOperationException("people are not supported by this repository")

    /** P-08 debts (Step 2.2a). */
    fun loadDebts(): List<com.instinctappsv8.koshari.plans.Debt> =
        throw UnsupportedOperationException("debts are not supported by this repository")

    /** Commits the posting tail and the debt (settlements, corrections) in ONE transaction. */
    fun savePostingWithDebt(ledger: Ledger, fromSeqExclusive: Int, debt: com.instinctappsv8.koshari.plans.Debt): Unit =
        throw UnsupportedOperationException("debts are not supported by this repository")

    /**
     * F-061: commits a lent or borrowed entry in ONE transaction — the person it is with, the
     * tracking account the debt lives on, the posting tail and the debt itself. Written as
     * separate calls, a debt the ledger refuses leaves behind the person and the zero-balance
     * tracking account the entry created, which the user never asked for and has no way to
     * remove. [person] is null when the debt names a person the store already holds.
     */
    fun saveDebtEntry(
        person: com.instinctappsv8.koshari.plans.Person?,
        account: Account,
        ledger: Ledger,
        fromSeqExclusive: Int,
        debt: com.instinctappsv8.koshari.plans.Debt,
    ): Unit = throw UnsupportedOperationException("debt entries are not supported by this repository")

    /** P-18: loads every trash entry with its trashed events in trail order. */
    fun loadTrash(): List<com.instinctappsv8.koshari.ledger.TrashEntry> =
        throw UnsupportedOperationException("trash is not supported by this repository")

    /**
     * Commits the posting tail (the reversal events) and the new trash entry
     * in ONE transaction, with the same watermark check as [savePosting]. A
     * delete must never persist the reversal without the trash entry, or the
     * reverse: a mid-flight failure leaves the store untouched (P-18).
     */
    fun savePostingWithTrashEntry(ledger: Ledger, fromSeqExclusive: Int, entry: com.instinctappsv8.koshari.ledger.TrashEntry): Unit =
        throw UnsupportedOperationException("trash is not supported by this repository")

    /**
     * Commits the posting tail (the restored events) and removes the trash
     * entry in ONE transaction, with the same watermark check as
     * [savePosting]. A restore must never persist the restored events while
     * the trash entry survives, or the reverse (P-18).
     */
    fun savePostingWithTrashRemoval(ledger: Ledger, fromSeqExclusive: Int, trashId: String): Unit =
        throw UnsupportedOperationException("trash is not supported by this repository")

    /**
     * P-18/F-026 purge: permanently deletes ONLY the trash entry and its
     * event links. The original (reversed) events stay in the append-only
     * trail; the reversal history is never rewritten.
     */
    fun deleteTrashEntry(trashId: String): Unit =
        throw UnsupportedOperationException("trash is not supported by this repository")

    /**
     * D-049 with D-094: every category's budget history, oldest entry first.
     *
     * A budget is a history rather than one row, so a month that has closed keeps the limit it was
     * reported with after the budget has changed or been removed.
     */
    fun loadBudgetHistories(): List<com.instinctappsv8.koshari.plans.BudgetHistory> =
        throw UnsupportedOperationException("budgets are not supported by this repository")

    /** D-094: appends one entry to a category's history and rewrites none. */
    fun appendBudgetEntry(
        categoryId: String,
        entry: com.instinctappsv8.koshari.plans.BudgetEntry,
    ): Unit =
        throw UnsupportedOperationException("budgets are not supported by this repository")
}
