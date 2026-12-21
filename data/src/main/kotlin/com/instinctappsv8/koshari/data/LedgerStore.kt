@file:OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)

package com.instinctappsv8.koshari.data

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.PaymentAttemptAnswer
import com.instinctappsv8.koshari.domain.RecordedPaymentTerms
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.plans.ExpectedIncome
import com.instinctappsv8.koshari.plans.InstalmentPlan
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.CardStatements
import com.instinctappsv8.koshari.plans.IssuedStatement
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.Person
import com.instinctappsv8.koshari.plans.verifyRestoredDebt
import com.instinctappsv8.koshari.ledger.IssuedState
import com.instinctappsv8.koshari.ledger.TrashEntry
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate

/**
 * The data layer's bridge to core-ledger (docs/03 3.2, layer 3). A posting
 * writes its events + legs + version bump in one Room transaction; a load
 * replays the trail through [Ledger.restore], which recomputes balances from
 * the legs and re-arms every guard (reversal, protection, staleness).
 *
 * Synchronous on purpose: threading belongs to the domain layer (docs/03 3.2,
 * layer 4), which will call this off the main thread.
 */
class LedgerStore(private val db: KoshariDatabase) : LedgerRepository {

    /**
     * Persist freshly posted events. [fromSeqExclusive] is the caller's high-
     * water mark: the seq of the last event already persisted (-1 when the
     * trail was never saved, matching [EventDao.maxSeq] on an empty table).
     * The save re-derives the mark from the database inside the transaction and
     * refuses a mismatch, then inserts only rows strictly above it, so a stale
     * or off-by-one caller can never re-insert an old row. The caller updates
     * accounts/categories with [saveAccounts]/[saveCategories] when those
     * change; [load] needs them present before events reference them.
     * Everything here runs inside a single transaction, so a failed save
     * leaves the database exactly as it was.
     */
    override fun savePosting(ledger: Ledger, fromSeqExclusive: Int) {
        db.runInTransaction { savePostingInside(ledger, fromSeqExclusive) }
    }

    override fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
    ) {
        // One transaction: a rejected watermark must not leave the account
        // persisted without its opening balance (LedgerRepository contract).
        db.runInTransaction {
            db.accountDao().upsertAll(listOf(account.toEntity(openingEventId)))
            savePostingInside(ledger, fromSeqExclusive)
        }
    }

    /**
     * The same one transaction, with the opening-balance category inside it: a rejected account
     * write must not leave a category behind (LedgerRepository contract).
     */
    override fun saveAccountWithOpening(
        account: Account,
        openingEventId: String?,
        ledger: Ledger,
        fromSeqExclusive: Int,
        newCategories: Collection<Category>,
    ) {
        db.runInTransaction {
            if (newCategories.isNotEmpty()) db.categoryDao().upsertAll(newCategories.map { it.toEntity() })
            db.accountDao().upsertAll(listOf(account.toEntity(openingEventId)))
            savePostingInside(ledger, fromSeqExclusive)
        }
    }

    /** Caller must already be inside a Room transaction. */
    private fun savePostingInside(ledger: Ledger, fromSeqExclusive: Int, checkOwnership: Boolean = true) {
        // The staleness check comes first. The database is the source of truth for what is already
        // stored, and a caller whose watermark disagrees with it is refused before this method
        // converts the whole trail - every event the user has, with its legs - into rows it is about
        // to throw away. That conversion used to happen inside the write transaction ahead of the
        // check, so a stale caller paid for the entire ledger and then learned it was stale
        // (issue 119, item 26).
        val persistedMax = db.eventDao().maxSeq()
        require(fromSeqExclusive == persistedMax) {
            "caller watermark fromSeqExclusive=$fromSeqExclusive does not match persisted maxSeq=$persistedMax"
        }
        val events = ledger.events
        val reversed = ledger.persistedReversedEventIds
        val nonReversible = ledger.persistedProtectedEventIds
        val rows = events.mapIndexed { index, event ->
            // Event flags persist on the event row; seq comes from the trail position.
            event.toEntities(seq = index, reversed = event.id in reversed,
                nonReversible = event.id in nonReversible)
        }
        val newRows = rows.filter { it.first.seq > persistedMax }
        // F-001 at commit: the caller read the accounts when it built this posting, and an account
        // can be archived between that read and this write. The archive moves neither the event
        // watermark nor an entity's version, so nothing else here would notice; re-reading the
        // stored rows is what refuses a posting to an account archived in the meantime (issue 426).
        // A REVERSAL copies the original legs, account ids included, and the ledger deliberately
        // allows a correction on an archived account; refusing those here would take away the
        // correction workflow the app has at base. Only new postings are checked.
        val touchedAccounts = newRows
            .filter { it.first.kind != EventKind.REVERSAL.name }
            .flatMap { it.second }.mapNotNull { it.accountId }.toSet()
        if (touchedAccounts.isNotEmpty()) {
            val archived = db.accountDao().all()
                .firstOrNull { it.archived && it.id in touchedAccounts }
            require(archived == null) {
                "account ${archived?.name} is archived; nothing can be posted to it"
            }
        }
        db.eventDao().insertPosting(
            newRows.map { it.first },
            newRows.flatMap { it.second },
            // Reversal/protection flags only ever flip false -> true, so a
            // save touches flagged rows and the rows it just inserted
            // instead of rewriting every historical event.
            flags = rows.filter { it.first.reversed || it.first.nonReversible || it.first.seq > persistedMax }
                .map { it.first },
        )
        // Only ever raise a stored version. A ledger restored before another writer closed a loan
        // at zero still carries that loan's older version, and republishing the whole map would put
        // the superseded version back - re-opening the window the close had shut (issue 426).
        val storedVersions = db.versionDao().all().associate { it.entityId to it.version }
        db.versionDao().upsertAll(
            ledger.persistedSnapshotVersions
                .filter { (id, v) -> v > (storedVersions[id] ?: 0) }
                .map { (id, v) -> EntityVersionEntity(id, v) },
        )
        // Verified whenever a protected INCOME event is posted or any owner exists (an unconfirm
        // through a plain path would otherwise leave a reversed confirmation the row still names).
        // A protected INCOME event is only valid with its owner binding, which only the
        // expected-income path writes (it passes checkOwnership = false and verifies after
        // the owner insert). Any other path posting one rolls back here instead of
        // leaving a ledger that fails to load.
        if (checkOwnership &&
            (newRows.any { it.first.nonReversible && it.first.kind == EventKind.INCOME.name } ||
                db.expectedIncomeDao().allOwners().isNotEmpty())
        ) {
            verifyStoredIntegrity()
        }
    }

    override fun saveAccounts(accounts: Collection<Account>, openingEventIds: Map<String, String>) {
        db.accountDao().upsertAll(accounts.map { it.toEntity(openingEventIds[it.id]) })
    }

    override fun insertAccountIfAbsent(account: Account): Boolean =
        db.accountDao().insertIfAbsent(account.toEntity()) != -1L

    override fun setAccountName(accountId: String, name: String) {
        check(db.accountDao().setName(accountId, name) == 1) { "unknown account $accountId" }
    }

    override fun setAccountArchived(accountId: String, archived: Boolean) {
        check(db.accountDao().setArchived(accountId, archived) == 1) { "unknown account $accountId" }
    }

    override fun setAccountCycle(accountId: String, statementDay: Int?, dueDay: Int?) {
        check(db.accountDao().setCycle(accountId, statementDay, dueDay) == 1) { "unknown account $accountId" }
    }

    override fun setAccountDebitCard(accountId: String, card: DebitCard?) {
        check(db.accountDao().setDebitCard(accountId, card.storedLabel(), card.storedLast4()) == 1) {
            "no bank account $accountId to carry a debit card"
        }
    }

    override fun setAccountExcluded(accountId: String, excluded: Boolean) {
        check(db.accountDao().setExcluded(accountId, excluded) == 1) { "unknown account $accountId" }
    }

    override fun saveStatementMinimum(accountId: String, closing: LocalDate, minimum: Money?, enteredAtUtcMs: Long) {
        val dao = db.statementMinimumDao()
        if (minimum == null) {
            dao.delete(accountId, closing.toString())
        } else {
            dao.upsert(StatementMinimumEntity(accountId, closing.toString(), minimum.minor, enteredAtUtcMs))
        }
    }

    override fun loadStatementMinimum(accountId: String, closing: LocalDate): Money? =
        db.statementMinimumDao().find(accountId, closing.toString())?.let { Money(it.minimumMinor, Currency.EGP) }

    override fun saveIssuedStatement(statement: IssuedStatement) {
        val dao = db.issuedStatementDao()
        // DIR-08: a statement issued now always stores the amount it was issued with. A row
        // without one would fall back to a derived figure that a later backdated entry can move.
        val owed = requireNotNull(statement.owedAtClosing) {
            "statement ${statement.closing} for ${statement.accountId} must store the amount owed at closing"
        }
        // The caller reads the amount from the ledger and this stores it, so the two steps have to be
        // ONE transaction: a posting or an edit that commits between them would be missing from a
        // figure that is then frozen for good. Inside the transaction the ledger is read again, and an
        // amount that no longer matches what is committed is refused instead of stored. The closing
        // date having ended (D-044) stops new entries being dated there, not a backdated one landing.
        db.runInTransaction {
            // Refuse to rewrite a frozen statement: the primary key already exists, so this is a
            // programming error, not a user action (D-017).
            check(dao.find(statement.accountId, statement.closing.toString()) == null) {
                "statement ${statement.closing} for ${statement.accountId} is already issued and frozen"
            }
            val committed = CardStatements.statementFor(
                ledger = readStored(),
                accountId = statement.accountId,
                closing = statement.closing,
                asOf = statement.closing,
            ).owedAtClosing
            // IllegalArgumentException, not IllegalStateException: the screen that issues a
            // statement catches IllegalArgumentException and draws its message, so a ledger that
            // moved under the read is shown as "issue the statement again" instead of crashing.
            require(committed == owed) {
                "the ledger moved between reading the statement amount and storing it " +
                    "(${committed.format()} owed at closing, ${owed.format()} read); issue the statement again"
            }
            dao.insert(
                IssuedStatementEntity(
                    accountId = statement.accountId,
                    closingDate = statement.closing.toString(),
                    statementDay = statement.statementDay,
                    dueDay = statement.dueDay,
                    dueDate = statement.dueDate.toString(),
                    issuedAt = statement.issuedAtUtcMs,
                    owedAtClosingMinor = owed.minor,
                ),
            )
        }
    }

    override fun latestIssuedStatement(accountId: String): IssuedStatement? =
        db.issuedStatementDao().latestFor(accountId)?.let { row ->
            loadIssuedStatement(row.accountId, LocalDate.parse(row.closingDate))
        }

    override fun loadIssuedStatement(accountId: String, closing: LocalDate): IssuedStatement? =
        db.issuedStatementDao().find(accountId, closing.toString())?.let {
            IssuedStatement(
                accountId = it.accountId,
                closing = LocalDate.parse(it.closingDate),
                statementDay = it.statementDay,
                dueDay = it.dueDay,
                dueDate = LocalDate.parse(it.dueDate),
                issuedAtUtcMs = it.issuedAt,
                owedAtClosing = it.owedAtClosingMinor?.let { minor ->
                    // A negative issued amount is not something this app can produce, so a row
                    // carrying one came from a backup it did not write. Refuse it at the boundary
                    // rather than showing a negative statement.
                    require(minor >= 0) { "stored issued-statement amount $minor is negative" }
                    Money(minor, Currency.EGP)
                },
            )
        }

    /** The category table alone: no event is read to answer a question about the tree. */
    override fun loadCategories(): Map<String, Category> =
        db.categoryDao().all().map { it.toModel() }.associateBy { it.id }

    override fun saveCategories(categories: Collection<Category>) {
        db.categoryDao().upsertAll(categories.map { it.toEntity() })
    }

    /**
     * D-037: the emptiness check and the insert in ONE transaction. Room serialises writers, so a
     * second startup worker that raced the first reads the committed set and inserts nothing. The
     * read-then-write the domain default does cannot promise that: both callers can read an empty
     * table before either writes.
     */
    override fun seedCategoriesIfEmpty(build: () -> List<Category>): List<Category> {
        var seeded: List<Category> = emptyList()
        db.runInTransaction {
            if (db.categoryDao().count() == 0) {
                seeded = build()
                db.categoryDao().upsertAll(seeded.map { it.toEntity() })
            }
        }
        return seeded
    }

    /**
     * Commits the posting tail and the updated loan in ONE transaction
     * (LedgerRepository contract): a rejected watermark or a failing upsert
     * rolls back both sides, so events and plan rows never diverge.
     */
    override fun savePostingWithLoan(
        ledger: Ledger,
        fromSeqExclusive: Int,
        loan: Loan,
        expectedVersion: Int?,
    ) {
        db.runInTransaction {
            // The version the caller read is checked before anything is written: a copy that has
            // been superseded - a charged payoff from the loan as it was before another writer
            // closed it - must not append its events or its rows (issue 426).
            requireExpectedVersion(loan.id, expectedVersion)
            savePostingInside(ledger, fromSeqExclusive)
            requireIdNotExpectedIncome(loan.id)
            val (entity, rows) = loan.toEntities()
            db.planDao().upsertLoanWithRows(entity, rows)
        }
    }

    /** The same direct read, for a caller that has only the id and needs the terms back. */
    override fun recordedPayment(paymentId: String): com.instinctappsv8.koshari.domain.RecordedPayment? {
        val event = db.eventDao().eventById(paymentId) ?: return null
        val legs = db.eventDao().legsOf(paymentId)
        val credited = legs.firstOrNull { it.accountId != null && it.amountMinor > 0 }
        val debited = legs.firstOrNull { it.accountId != null && it.amountMinor < 0 }
        return com.instinctappsv8.koshari.domain.RecordedPayment(
            terms = RecordedPaymentTerms(
                paymentId = paymentId,
                creditedAccountId = credited?.accountId,
                debitedAccountId = debited?.accountId,
                // Both legs are read, and they have to agree. A credit in one currency with a debit in
                // another is not a payment this ledger can vouch for, and an amount taken from the
                // credit alone would acknowledge as one figure money that never moved as one. Where
                // the legs disagree the terms carry no amount, so nothing settles on them.
                amount = matchedAmount(credited, debited),
                date = LocalDate.parse(event.effectiveDate),
                loanId = event.groupId,
            ),
            kind = EventKind.valueOf(event.kind),
        )
    }

    /**
     * The amount a pair of legs states, or null when they do not state one: the credit and the debit
     * must be the same currency and the same magnitude. A leg whose currency this build does not know
     * cannot be read either, so it answers null rather than throwing out of a reconcile.
     */
    private fun matchedAmount(
        credited: com.instinctappsv8.koshari.data.LedgerLegEntity?,
        debited: com.instinctappsv8.koshari.data.LedgerLegEntity?,
    ): Money? {
        val credit = credited?.storedMoneyOrNull() ?: return null
        val debit = debited?.storedMoneyOrNull() ?: return null
        return if (debit.currency == credit.currency && debit.minor == -credit.minor) credit else null
    }

    /**
     * Answers the attempt from the event the ledger already wrote, not from a message and not by
     * restoring the trail: the payment's id is the event's id, so one row and its legs are enough to
     * say whether it is recorded and whether it is this payment (issue 427).
     */
    override fun answerPaymentAttempt(
        paymentId: String,
        loanAccountId: String,
        fundingAccountId: String,
        amount: Money,
        loanId: String?,
    ): PaymentAttemptAnswer {
        val event = db.eventDao().eventById(paymentId) ?: return PaymentAttemptAnswer.NotRecorded
        val legs = db.eventDao().legsOf(paymentId)
        // The stored currency is read and compared, not assumed: a leg recorded in another currency
        // must not answer as this payment because its minor units happen to match (issue 427).
        val loanLeg = legs.firstOrNull { it.accountId == loanAccountId && it.storedMoneyOrNull() == amount }
        val fundingLeg = legs.firstOrNull { it.accountId == fundingAccountId && it.storedMoneyOrNull() == -amount }
        // The event's own terms, independent of what matched: a payment recorded as something else
        // still has an account, an amount and a date, and the caller is owed them.
        val credited = legs.firstOrNull { it.accountId != null && it.amountMinor > 0 }
        val debited = legs.firstOrNull { it.accountId != null && it.amountMinor < 0 }
        val terms = RecordedPaymentTerms(
            paymentId = paymentId,
            creditedAccountId = credited?.accountId,
            debitedAccountId = debited?.accountId,
            amount = credited?.storedMoney(),
            date = java.time.LocalDate.parse(event.effectiveDate),
            loanId = event.groupId,
        )
        // One account can carry several loans, so the legs are not enough: the loan the payment
        // names is compared too. A payment written before the loan id was recorded names no loan at
        // all, and that is an older record rather than another loan's payment (issue 434).
        val sameLoan = loanId == null || com.instinctappsv8.koshari.domain.loanIdAgrees(
            event.groupId,
            loanId,
            loadLoans().map { it.id }.toSet(),
        )
        return if (event.kind == EventKind.TRANSFER.name && loanLeg != null && fundingLeg != null && sameLoan) {
            PaymentAttemptAnswer.Recorded(terms)
        } else {
            PaymentAttemptAnswer.HeldByAnotherPayment(terms)
        }
    }

    override fun savePostingWithInstalmentPlan(
        ledger: Ledger,
        fromSeqExclusive: Int,
        plan: InstalmentPlan,
        expectedVersion: Int?,
    ) {
        db.runInTransaction {
            requireExpectedVersion(plan.id, expectedVersion)
            savePostingInside(ledger, fromSeqExclusive)
            requireIdNotExpectedIncome(plan.id)
            val (entity, rows) = plan.toEntities()
            db.planDao().upsertInstalmentPlanWithRows(entity, rows)
        }
    }

    /**
     * Commits the posting tail and the debt (its settlements and corrections) in ONE
     * transaction. The debt must be the version the ledger holds, and its id must not
     * belong to any other record kind (I6).
     */
    override fun savePostingWithDebt(ledger: Ledger, fromSeqExclusive: Int, debt: Debt) {
        db.runInTransaction {
            val version = requireNotNull(ledger.persistedSnapshotVersions[debt.id]) { "debt ${debt.id} was not issued by the ledger" }
            require(version == debt.snapshotVersion) { "debt ${debt.id} is not the version the ledger holds" }
            val boundAt = requireNotNull(ledger.persistedEntityBoundAt[debt.id]) { "debt ${debt.id} is not bound in the ledger" }
            val personId = debt.personId
            require(personId == null || db.personDao().countById(personId) == 1) {
                "debt ${debt.id} names person $personId, who is not stored"
            }
            require(db.expectedIncomeDao().allRows().none { it.id == debt.id } &&
                db.planDao().allLoans().none { it.id == debt.id } &&
                db.planDao().allInstalmentPlans().none { it.id == debt.id }) { "id ${debt.id} already belongs to another record" }
            // The same checks the load runs: a tampered copy with a matching version never reaches storage.
            ledger.verifyRestoredDebt(debt)
            savePostingInside(ledger, fromSeqExclusive)
            val (entity, settlements, corrections) = debt.toEntities(boundAt)
            db.debtDao().upsertDebtWithRows(entity, settlements, corrections)
        }
    }

    /**
     * F-061: the person, the tracking account, the posting tail and the debt in ONE transaction.
     *
     * The person row and the account row have to exist before the debt is written (the debt write
     * checks both), and they are inside this transaction, so a refusal at any step leaves none of
     * them behind. [person] is null when the debt names a person already stored.
     */
    override fun saveDebtEntry(person: Person?, account: Account, ledger: Ledger, fromSeqExclusive: Int, debt: Debt) {
        db.runInTransaction {
            person?.let { db.personDao().upsertAll(listOf(PersonEntity(it.id, it.name, it.folder))) }
            db.accountDao().upsertAll(listOf(account.toEntity()))
            savePostingWithDebt(ledger, fromSeqExclusive, debt)
        }
    }

    /**
     * F-060 people, as stored. A row that cannot rebuild into a [Person] (a blank name, an
     * over-long folder) fails the load closed with ids only, the same rule the debts follow.
     */
    override fun loadPeople(): List<Person> = db.runInTransaction(java.util.concurrent.Callable {
        db.personDao().all().map {
            try {
                Person(id = it.id, name = it.name, folder = it.folder)
            } catch (e: RuntimeException) {
                throw LedgerIntegrityException("integrity: person ${it.id} cannot be read")
            }
        }
    })

    /**
     * F-060: writes one person (add or rename). A person holds no money, so no event, leg, version
     * or fingerprint is touched: the write is the row and nothing else.
     */
    override fun savePerson(person: Person) {
        db.runInTransaction { db.personDao().upsertAll(listOf(PersonEntity(person.id, person.name, person.folder))) }
    }

    override fun loadDebts(): List<Debt> = db.runInTransaction(java.util.concurrent.Callable {
        val versions = db.versionDao().all().associate { it.entityId to it.version }
        val settlements = db.debtDao().allSettlements().groupBy { it.debtId }
        val corrections = db.debtDao().allCorrections().groupBy { it.debtId }
        val people = db.personDao().all().mapTo(HashSet()) { it.id }
        val debts = db.debtDao().allDebts().map {
            try {
                it.toModel(settlements[it.id] ?: emptyList(), corrections[it.id] ?: emptyList(), versions[it.id] ?: 0)
            } catch (e: RuntimeException) {
                throw LedgerIntegrityException("integrity: debt ${it.id} cannot be read")
            }
        }
        // F-060: a debt that names a person who is not there has lost the name the user gave it.
        // Fail closed with ids only, the way the tracking-account binding does.
        for (debt in debts) {
            val personId = debt.personId ?: continue
            if (personId !in people) {
                throw LedgerIntegrityException("integrity: debt ${debt.id} names a person who is not stored")
            }
        }
        debts
    })

    /**
     * Brings the debts' ledger-side state back and re-verifies every debt against the
     * restored trail. Any mismatch fails the load closed with ids only (no amounts,
     * names or dates): a trustworthy state cannot be built, and nothing is guessed.
     */
    private fun restoreDebts(ledger: Ledger, versions: Map<String, Int>) {
        val rows = db.debtDao().allDebts()
        if (rows.isEmpty()) return
        verifyDebtIntegrity(
            rows, db.accountDao().all().mapTo(HashSet()) { it.id }, versions,
            otherIds = db.planDao().allLoans().map { it.id } + db.planDao().allInstalmentPlans().map { it.id } +
                db.expectedIncomeDao().allRows().map { it.id },
        )
        val debts = loadDebts()
        val boundAt = rows.associate { it.id to it.boundAtSeq }
        for (debt in debts) {
            try {
                ledger.restoreEntityBinding(
                    entityId = debt.id,
                    accountId = debt.trackingAccountId,
                    fingerprint = debt.fingerprint,
                    boundAtSeq = boundAt.getValue(debt.id),
                    children = debt.settlements.map { Triple(it.id, it.eventId, it.meta) },
                    correctedChildIds = debt.corrections.map { it.settlementId }.toSet(),
                )
            } catch (e: RuntimeException) {
                throw LedgerIntegrityException("integrity: debt ${debt.id} binding does not match the ledger")
            }
        }
        for (debt in debts) {
            try {
                ledger.verifyRestoredDebt(debt)
            } catch (e: RuntimeException) {
                throw LedgerIntegrityException("integrity: debt ${debt.id} does not match the ledger")
            }
        }
    }

    /** Re-verifies the stored ownership invariants; inside a transaction a violation rolls the write back. */
    private fun verifyStoredIntegrity() {
        verifyExpectedIncomeIntegrity(
            db.eventDao().allEvents(), db.expectedIncomeDao().allRows(), db.expectedIncomeDao().allOwners(),
            loanIds = db.planDao().allLoans().mapTo(HashSet()) { it.id },
            instalmentPlanIds = db.planDao().allInstalmentPlans().mapTo(HashSet()) { it.id },
        )
    }

    private fun requireIssuedRow(ledger: Ledger, row: ExpectedIncome) {
        require(ledger.persistedEntityStates[row.id] == IssuedState(row.snapshotVersion, row.copy(snapshotVersion = 0))) {
            "expected income ${row.id} is not the state the ledger issued"
        }
    }

    /** I6 on the loan and plan write paths: their ids must not collide with an expected-income row. */
    private fun requireIdNotExpectedIncome(id: String) {
        require(db.expectedIncomeDao().allRows().none { it.id == id }) { "id $id already belongs to an expected income" }
        require(db.debtDao().allDebts().none { it.id == id }) { "id $id already belongs to a debt" }
    }

    override fun saveExpectedIncome(ledger: Ledger, row: ExpectedIncome) {
        db.runInTransaction {
            requireIssuedRow(ledger, row)
            val version = requireNotNull(ledger.persistedSnapshotVersions[row.id]) {
                "expected income ${row.id} was not registered with the ledger"
            }
            // Registration persists only a fresh, unconfirmed row: a confirmed
            // row must arrive with its events through savePostingWithExpectedIncome.
            require(!row.isReceived) { "register persists an unconfirmed row only" }
            // Registration never overwrites: an existing row id, or a loan/plan with the same id, is refused.
            require(db.expectedIncomeDao().allRows().none { it.id == row.id } &&
                db.planDao().allLoans().none { it.id == row.id } &&
                db.planDao().allInstalmentPlans().none { it.id == row.id } &&
                db.debtDao().allDebts().none { it.id == row.id }) { "id ${row.id} already exists" }
            db.expectedIncomeDao().upsertRows(listOf(row.toEntity()))
            db.versionDao().upsertAll(listOf(EntityVersionEntity(row.id, version)))
            verifyStoredIntegrity()
        }
    }

    override fun savePostingWithExpectedIncome(ledger: Ledger, fromSeqExclusive: Int, row: ExpectedIncome) {
        db.runInTransaction {
            // Confirm and unconfirm only update a registered row; registration is saveExpectedIncome.
            require(db.expectedIncomeDao().allRows().any { it.id == row.id }) { "expected income ${row.id} is not registered" }
            // The stored row must be exactly the state the ledger issued; a forged row is never
            // stored under a legitimate version.
            requireIssuedRow(ledger, row)
            savePostingInside(ledger, fromSeqExclusive, checkOwnership = false)
            db.expectedIncomeDao().upsertRows(listOf(row.toEntity()))
            // Owner inserts only for bindings not stored yet (ABORT strategy:
            // a duplicate owner must fail the whole transaction, never overwrite).
            val storedOwners = db.expectedIncomeDao().allOwners().associate { it.eventId to it.entityId }
            val bound = ledger.persistedProtectedEventOwners
            bound.forEach { (eventId, entityId) ->
                require(storedOwners[eventId] == null || storedOwners[eventId] == entityId) {
                    "event $eventId is already bound to another owner"
                }
            }
            val fresh = bound
                .filterKeys { it !in storedOwners }
                .map { (eventId, entityId) -> ProtectedEventOwnerEntity(eventId, entityId) }
            db.expectedIncomeDao().insertOwners(fresh)
            verifyStoredIntegrity()
        }
    }

    // Callers load the ledger and the rows in two reads; a change between them is
    // caught by the snapshot check and the watermark, never silently accepted.
    override fun loadExpectedIncomes(): List<ExpectedIncome> = db.runInTransaction(java.util.concurrent.Callable {
        val versions = db.versionDao().all().associate { it.entityId to it.version }
        db.expectedIncomeDao().allRows().map {
            try {
                it.toModel(versions[it.id] ?: 0)
            } catch (e: RuntimeException) {
                throw LedgerIntegrityException("integrity: expected income ${it.id} cannot be read")
            }
        }
    })

    /** Persists a loan and its fixed schedule in one transaction. */
    /**
     * Persists a loan, its rows and its version in one transaction.
     *
     * [expectedVersion] is the version the caller believes is stored, and the save is refused when
     * the database disagrees: two saves from copies of the same state would otherwise both land, the
     * later one silently replacing the earlier one's paid amounts. The rows and the version are
     * written together so a row state and the version that names it can never be separated by a
     * failure in between (issue 119, items 5 and 39).
     */
    fun saveLoan(loan: Loan, expectedVersion: Int? = null) {
        db.runInTransaction {
            requireIdNotExpectedIncome(loan.id)
            requireExpectedVersion(loan.id, expectedVersion)
            val (entity, rows) = loan.toEntities()
            db.planDao().upsertLoanWithRows(entity, rows)
        }
    }

    /**
     * Persists an instalment plan, its rows and its version in one transaction. [expectedVersion]
     * works exactly as it does for [saveLoan].
     */
    fun saveInstalmentPlan(plan: InstalmentPlan, expectedVersion: Int? = null) {
        db.runInTransaction {
            requireIdNotExpectedIncome(plan.id)
            requireExpectedVersion(plan.id, expectedVersion)
            val (entity, rows) = plan.toEntities()
            db.planDao().upsertInstalmentPlanWithRows(entity, rows)
        }
    }

    /**
     * Refuses a save whose caller read a row state that has since moved on.
     *
     * [expectedVersion] is the version the caller read before computing the state it is saving, and
     * the database has to agree. A version that was never stored reads as 0, which is what a
     * never-posted record carries. Null skips the check for a caller that has nothing to compare
     * against (issue 119, items 5 and 39).
     */
    /**
     * A stored leg's amount, with the currency it was recorded in. The currency is read from the row
     * rather than assumed: a leg in another currency is not the same money, and a conversion that
     * cannot be trusted must fail here rather than answer a question about a payment.
     */
    private fun com.instinctappsv8.koshari.data.LedgerLegEntity.storedMoney(): Money =
        Money.ofMinor(amountMinor, Currency.valueOf(currency))

    /** The same, or null for a currency this build does not know: an unreadable leg matches nothing. */
    private fun com.instinctappsv8.koshari.data.LedgerLegEntity.storedMoneyOrNull(): Money? =
        runCatching { storedMoney() }.getOrNull()

    private fun requireExpectedVersion(entityId: String, expectedVersion: Int?) {
        if (expectedVersion == null) return
        val stored = db.versionDao().versionOf(entityId) ?: 0
        if (expectedVersion != stored) throw com.instinctappsv8.koshari.domain.StaleRowVersion(entityId, expectedVersion, stored)
    }

    /**
     * One transaction for a loan payment: the new events, the loan's rows and the version that names
     * them all land together, or none of them do. Splitting these across two transactions left a
     * window where the events were stored and the rows were not, and a retry in that window would
     * post the payment twice (issue 119, items 5 and 39).
     */
    fun saveLoanWithPosting(ledger: Ledger, loan: Loan, fromSeqExclusive: Int, expectedVersion: Int? = null) {
        db.runInTransaction {
            requireIdNotExpectedIncome(loan.id)
            requireExpectedVersion(loan.id, expectedVersion)
            savePostingInside(ledger, fromSeqExclusive)
            val (entity, rows) = loan.toEntities()
            db.planDao().upsertLoanWithRows(entity, rows)
        }
    }

    /** The same one transaction for an instalment plan. */
    fun saveInstalmentPlanWithPosting(
        ledger: Ledger,
        plan: InstalmentPlan,
        fromSeqExclusive: Int,
        expectedVersion: Int? = null,
    ) {
        db.runInTransaction {
            requireIdNotExpectedIncome(plan.id)
            requireExpectedVersion(plan.id, expectedVersion)
            savePostingInside(ledger, fromSeqExclusive)
            val (entity, rows) = plan.toEntities()
            db.planDao().upsertInstalmentPlanWithRows(entity, rows)
        }
    }

    /**
     * Loads every loan with its rows in schedule order. The snapshot version
     * comes from entity_version (0 when the plan was never posted), so the
     * staleness guard survives restarts.
     */
    override fun loadLoans(): List<Loan> = db.runInTransaction(java.util.concurrent.Callable {
        val versions = db.versionDao().all().associate { it.entityId to it.version }
        val rowsByLoan = db.planDao().allLoanRows().groupBy { it.loanId }
        db.planDao().allLoans().map { it.toModel(rowsByLoan[it.id] ?: emptyList(), versions[it.id] ?: 0) }
    })

    override fun loadInstalmentPlans(): List<InstalmentPlan> = db.runInTransaction(java.util.concurrent.Callable {
        val versions = db.versionDao().all().associate { it.entityId to it.version }
        val rowsByPlan = db.planDao().allInstalmentRows().groupBy { it.planId }
        db.planDao().allInstalmentPlans().map { it.toModel(rowsByPlan[it.id] ?: emptyList(), versions[it.id] ?: 0) }
    })

    /**
     * D-049 with D-094: every category's budget history, oldest entry first.
     *
     * A category with no entries is not in the list at all. The entries of one category come back in
     * the order they were made, so the last one in force in a month is the one that month reads.
     */
    override fun loadBudgetHistories(): List<com.instinctappsv8.koshari.plans.BudgetHistory> =
        db.runInTransaction(java.util.concurrent.Callable {
            db.budgetEntryDao().all()
                .groupBy { it.categoryId }
                .map { (categoryId, rows) ->
                    budgetHistory(categoryId, rows)
                }
                .sortedBy { it.categoryId }
        })

    private fun budgetHistory(categoryId: String, rows: List<BudgetEntryEntity>): com.instinctappsv8.koshari.plans.BudgetHistory {
        require(rows.zipWithNext().all { (a, b) -> a.sequence < b.sequence } && rows.all { it.sequence >= 0 }) {
            "budget entries on $categoryId have ambiguous order"
        }
        return com.instinctappsv8.koshari.plans.BudgetHistory(categoryId, rows.map { it.toModel() })
    }

    /**
     * D-094: appends one entry to a category's history and rewrites none.
     *
     * The sequence orders entries made in the same month, so an edit in a month is the entry that
     * month reads: it is written after the one it replaces and neither row is changed.
     */
    override fun appendBudgetEntry(
        categoryId: String,
        entry: com.instinctappsv8.koshari.plans.BudgetEntry,
    ) {
        db.runInTransaction(java.util.concurrent.Callable {
            val dao = db.budgetEntryDao()
            if (entry is com.instinctappsv8.koshari.plans.BudgetCancel) {
                require(budgetHistory(categoryId, dao.forCategory(categoryId)).hasSetAt(entry.effectiveFrom)) {
                    "no scheduled budget to cancel"
                }
            }
            val sequence = Math.addExact(dao.maxSequence(), 1L)
            db.budgetEntryDao().insert(entry.toEntity(id = newId(), categoryId = categoryId, sequence = sequence))
        })
    }

    /** P-18: every trash entry with its trashed events in trail order. */
    override fun loadTrash(): List<TrashEntry> = db.runInTransaction(java.util.concurrent.Callable {
        val legsByEvent = db.eventDao().allLegs().groupBy { it.eventId }
        val eventsById = db.eventDao().allEvents()
            .associate { row -> row.id to row.toModel(legsByEvent[row.id] ?: emptyList()) }
        val links = db.trashDao().allLinks()
        db.trashDao().allEntries().map { row ->
            try {
                row.toModel(links, eventsById)
            } catch (e: NoSuchElementException) {
                throw LedgerIntegrityException("integrity: trash entry ${row.id} names an event outside the trail")
            }
        }
    })

    /** P-18 delete: reversal tail and trash entry commit in ONE transaction. */
    override fun savePostingWithTrashEntry(ledger: Ledger, fromSeqExclusive: Int, entry: TrashEntry) {
        db.runInTransaction {
            savePostingInside(ledger, fromSeqExclusive)
            val (row, links) = entry.toEntity()
            db.trashDao().insertEntryWithLinks(row, links)
            // A trashed event that is not reversed exactly once would persist a database
            // that can never load again, so the check runs here too, inside the transaction.
            verifyStoredIntegrity()
            verifyTrashIntegrity(db.eventDao().allEvents(), db.trashDao().allEntries(), db.trashDao().allLinks())
        }
    }

    /** P-18 restore: restored-events tail and trash-entry removal commit in ONE transaction. */
    override fun savePostingWithTrashRemoval(ledger: Ledger, fromSeqExclusive: Int, trashId: String) {
        db.runInTransaction {
            // Purge appends no ledger event, so the watermark cannot tell a restore of an
            // already-purged entry from a fresh one; the affected row count must.
            require(db.trashDao().deleteEntry(trashId) == 1) { "unknown or already removed trash entry $trashId" }
            savePostingInside(ledger, fromSeqExclusive)
        }
    }

    /** P-18/F-026 purge: removes ONLY the trash entry (links cascade); the trail is untouched. */
    override fun deleteTrashEntry(trashId: String) {
        db.runInTransaction { db.trashDao().deleteEntry(trashId) }
    }

    /**
     * Rebuild the full ledger from the trail. Balances are derived, never
     * stored. All reads share one transaction snapshot: a save committing
     * between the leg and event queries could otherwise pair new events with
     * no legs.
     */
    override fun readStored(): Ledger = db.runInTransaction(java.util.concurrent.Callable {
        val accounts = db.accountDao().all().map { it.toModel() }.associateBy { it.id }
        val categories = db.categoryDao().all().map { it.toModel() }.associateBy { it.id }
        val legsByEvent = db.eventDao().allLegs().groupBy { it.eventId }
        val eventRows = db.eventDao().allEvents()
        val events = eventRows.map { row -> row.toModel(legsByEvent[row.id] ?: emptyList()) }
        val persistedVersions = db.versionDao().all().associate { it.entityId to it.version }
        val expectedRows = db.expectedIncomeDao().allRows()
        val ownerRows = db.expectedIncomeDao().allOwners()
        // Fail closed BEFORE a writable ledger exists (Director ruling 55964039).
        verifyExpectedIncomeIntegrity(
            eventRows, expectedRows, ownerRows,
            loanIds = db.planDao().allLoans().mapTo(HashSet()) { it.id },
            instalmentPlanIds = db.planDao().allInstalmentPlans().mapTo(HashSet()) { it.id },
        )
        verifyTrashIntegrity(eventRows, db.trashDao().allEntries(), db.trashDao().allLinks())
        // I5: an expected row with no stored version would stay unissued and
        // could never be confirmed; a missing version is corruption, not a default.
        expectedRows.firstOrNull { (persistedVersions[it.id] ?: 0) <= 0 }?.let {
            throw LedgerIntegrityException("integrity: expected income ${it.id} has no valid snapshot version")
        }
        val expectedStates = expectedRows.map { r ->
            val model = try {
                r.toModel(persistedVersions.getValue(r.id))
            } catch (e: RuntimeException) {
                throw LedgerIntegrityException("integrity: expected income ${r.id} cannot be read")
            }
            r.id to IssuedState(model.snapshotVersion, model.copy(snapshotVersion = 0))
        }
        val restored = Ledger.restoreWithIssuedStates(
            accounts = accounts,
            categories = categories,
            events = events,
            reversedEventIds = eventRows.filter { it.reversed }.map { it.id }.toSet(),
            protectedEventIds = eventRows.filter { it.nonReversible }.map { it.id }.toSet(),
            snapshotVersions = persistedVersions,
            // The persisted loan/plan rows ARE the issued row state: the same
            // transaction reads them, so the restored ledger can verify later
            // copies against what was stored (version-neutral, as issued).
            // A row with no persisted version stays unissued (fails closed later);
            // restoring it would throw and block the whole ledger load.
            entityStates = (loadLoans().map { it.id to IssuedState(it.snapshotVersion, it.copy(snapshotVersion = 0)) } +
                loadInstalmentPlans().map { it.id to IssuedState(it.snapshotVersion, it.copy(snapshotVersion = 0)) })
                .filter { (id, st) -> persistedVersions[id] == st.version }.toMap() + expectedStates,
            protectedEventOwners = ownerRows.associate { it.eventId to it.entityId },
        )
        restoreDebts(restored, persistedVersions)
        restored
    })
}
