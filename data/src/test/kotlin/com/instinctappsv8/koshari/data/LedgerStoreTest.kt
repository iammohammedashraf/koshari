package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.plans.CardStatements
import com.instinctappsv8.koshari.plans.IssuedStatement
import com.instinctappsv8.koshari.plans.createInstalmentPlan
import com.instinctappsv8.koshari.plans.disburseLoan
import com.instinctappsv8.koshari.plans.payLoan
import com.instinctappsv8.koshari.plans.payoffLoan
import com.instinctappsv8.koshari.plans.payInstalment
import com.instinctappsv8.koshari.plans.recogniseInstalmentFee
import com.instinctappsv8.koshari.plans.recogniseLoanInterest
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Room/SQLite execution coverage for the store (Auditor Brief section 2):
 * real database, real transactions, no emulator. The pure mapping rules stay
 * in ConvertersTest; the ledger invariants stay in core-ledger's tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class LedgerStoreTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val accounts = listOf(cash, bank).associateBy { it.id }
    private val categories = listOf(opening, food).associateBy { it.id }
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun newStore(): Pair<KoshariDatabase, LedgerStore> {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        return db to LedgerStore(db)
    }

    private fun LedgerStore.saveFixtures(ledger: Ledger, openingEventId: String) {
        saveAccounts(listOf(cash, bank), mapOf(cash.id to openingEventId))
        saveCategories(listOf(opening, food))
    }

    /** FINDING-7.1: the second save must not re-insert rows already stored. */
    @Test
    fun `two consecutive postings persist and reload in seq order`() {
        val (db, store) = newStore()
        val ledger = Ledger(accounts, categories)
        val openingEvent =
            ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveFixtures(ledger, openingEvent.id)
        store.savePosting(ledger, fromSeqExclusive = -1)

        ledger.postExpense(cash.id, food.id, egp("50.00"), LocalDate.of(2026, 1, 2), tick(1))
        store.savePosting(ledger, fromSeqExclusive = 0)

        val loaded = store.readStored()
        assertEquals(ledger.events, loaded.events)
        assertEquals(ledger.balanceOf(cash.id), loaded.balanceOf(cash.id))
        assertEquals(2, db.eventDao().count())
        db.close()
    }

    /** FINDING-7.1: a caller's stale watermark is refused, atomically. */
    @Test
    fun `a stale watermark is rejected and leaves the database untouched`() {
        val (db, store) = newStore()
        val ledger = Ledger(accounts, categories)
        val openingEvent =
            ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveFixtures(ledger, openingEvent.id)
        store.savePosting(ledger, fromSeqExclusive = -1)

        ledger.postExpense(cash.id, food.id, egp("50.00"), LocalDate.of(2026, 1, 2), tick(1))
        assertFailsWith<IllegalArgumentException> {
            store.savePosting(ledger, fromSeqExclusive = -1)
        }
        assertEquals(1, db.eventDao().count())
        assertEquals(1, store.readStored().events.size)
        db.close()
    }

    /** A reversal flips the earlier row's flag inside the same save. */
    @Test
    fun `a reversal save updates flags on the stored row and reloads armed guards`() {
        val (db, store) = newStore()
        val ledger = Ledger(accounts, categories)
        val openingEvent =
            ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveFixtures(ledger, openingEvent.id)
        store.savePosting(ledger, fromSeqExclusive = -1)

        val meal = ledger.postExpense(cash.id, food.id, egp("50.00"), LocalDate.of(2026, 1, 2), tick(1))
        store.savePosting(ledger, fromSeqExclusive = 0)

        ledger.reverse(meal.id, LocalDate.of(2026, 1, 3), tick(2))
        store.savePosting(ledger, fromSeqExclusive = 1)

        val loaded = store.readStored()
        assertEquals(ledger.events, loaded.events)
        assertEquals(ledger.persistedReversedEventIds, loaded.persistedReversedEventIds)
        assertEquals(ledger.balanceOf(cash.id), loaded.balanceOf(cash.id))
        // The guard survived the round trip: the meal cannot reverse twice.
        assertFailsWith<IllegalArgumentException> {
            loaded.reverse(meal.id, LocalDate.of(2026, 1, 4), tick(3))
        }
        db.close()
    }

    /** Snapshot versions persist with the posting and come back on load. */
    @Test
    fun `snapshot versions round trip with the trail`() {
        val (db, store) = newStore()
        val ledger = Ledger(accounts, categories)
        val openingEvent =
            ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveFixtures(ledger, openingEvent.id)
        ledger.nextSnapshotVersion("plan-1")
        ledger.nextSnapshotVersion("plan-1")
        store.savePosting(ledger, fromSeqExclusive = -1)

        val loaded = store.readStored()
        assertEquals(ledger.persistedSnapshotVersions, loaded.persistedSnapshotVersions)
        loaded.requireCurrentSnapshot("plan-1", 2)
        db.close()
    }

    /** FINDING-8.2: account + opening posting + link commit atomically. */
    @Test
    fun `saveAccountWithOpening persists account, link and event in one commit`() {
        val (db, store) = newStore()
        store.saveCategories(listOf(opening, food))
        val wallet = Account("acc-wallet", "Wallet", AccountKind.CASH)
        val all = accounts + (wallet.id to wallet)
        val ledger = Ledger(all, categories)
        val openingEvent =
            ledger.postOpeningBalance(wallet.id, egp("500.00"), opening.id, LocalDate.of(2026, 1, 1), t0)

        store.saveAccountWithOpening(wallet, openingEvent.id, ledger, fromSeqExclusive = -1)

        val loaded = store.readStored()
        assertEquals(egp("500.00"), loaded.balanceOf(wallet.id))
        assertEquals(1, loaded.events.size)
        val row = db.accountDao().all().single { it.id == wallet.id }
        assertEquals(openingEvent.id, row.openingEventId)
        db.close()
    }

    /** FINDING-8.2: a stale watermark rolls the account insert back too. */
    @Test
    fun `saveAccountWithOpening with a stale watermark rolls back the account row`() {
        val (db, store) = newStore()
        store.saveCategories(listOf(opening, food))
        // Seed one committed posting so a wrong watermark is observable.
        val seed = Ledger(accounts, categories)
        val seedEvent =
            seed.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveAccounts(listOf(cash), mapOf(cash.id to seedEvent.id))
        store.savePosting(seed, fromSeqExclusive = -1)
        val wallet = Account("acc-wallet", "Wallet", AccountKind.CASH)
        val ledger = Ledger(accounts + (wallet.id to wallet), categories)
        val openingEvent =
            ledger.postOpeningBalance(wallet.id, egp("500.00"), opening.id, LocalDate.of(2026, 1, 2), tick(1))

        assertFailsWith<IllegalArgumentException> {
            store.saveAccountWithOpening(wallet, openingEvent.id, ledger, fromSeqExclusive = 5)
        }

        // The account insert rolled back with the transaction; the trail is unchanged.
        assertEquals(listOf(cash.id), db.accountDao().all().map { it.id })
        assertEquals(1, db.eventDao().count())
        db.close()
    }

    /** Plan persistence: a disbursed loan round-trips with rows and version. */
    @Test
    fun `loan save and load round trips rows, paid amounts and snapshot version`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val loan = ledger.disburseLoan(
            loanAccountId = card.id,
            fundingAccountId = cash.id,
            interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6,
            firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1),
            createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveLoan(loan)

        val loaded = store.loadLoans().single()
        assertEquals(loan.rows, loaded.rows)
        assertEquals(loan.principal, loaded.principal)
        assertEquals(loan.snapshotVersion, loaded.snapshotVersion)
        assertEquals(6, loaded.rows.size)
        db.close()
    }

    /** Plan persistence: paid amounts survive an update save. */
    @Test
    fun `loan payment updates row paid amounts on re-save`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        var loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveLoan(loan)

        loan = ledger.payLoan(loan, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1))
        store.savePosting(ledger, fromSeqExclusive = 0)
        store.saveLoan(loan)

        val loaded = store.loadLoans().single()
        assertEquals(loan.rows.map { it.paidPrincipal }, loaded.rows.map { it.paidPrincipal })
        // The payment is dated the first row's due date, so that row's interest is owed on the day
        // it is paid: 100.00 clears it and 1000.00 clears the row's principal, leaving the next row
        // untouched (P-06 as corrected by issue 119, item 9: an unrecognised charge past its due date
        // is owed, not future).
        assertEquals(egp("100.00"), loaded.rows[0].paidInterest)
        assertEquals(egp("1000.00"), loaded.rows[0].paidPrincipal)
        assertEquals(egp("0.00"), loaded.rows[1].paidPrincipal)
        db.close()
    }

    /** Plan persistence: an instalment plan round-trips with fee state. */
    @Test
    fun `instalment plan save and load round trips fee recognition state`() {
        val (db, store) = newStore()
        val valu = Account("acc-valu", "ValU", AccountKind.PAYLATER)
        store.saveAccounts(listOf(cash, valu))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, valu.id to valu), categories)
        val plan = ledger.createInstalmentPlan(
            paylaterAccountId = valu.id,
            purchaseCategoryId = food.id,
            financeChargeCategoryId = food.id,
            price = egp("6000.00"),
            feeMode = com.instinctappsv8.koshari.plans.FeeMode.Fixed(egp("600.00")),
            count = 6,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 1),
            createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveInstalmentPlan(plan)

        val loaded = store.loadInstalmentPlans().single()
        assertEquals(plan, loaded)
        db.close()
    }
    /** FINDING-9.2: recognised and paid fee columns must survive SQLite. */
    @Test
    fun `instalment plan round trips recognised and paid fee state`() {
        val (db, store) = newStore()
        val valu = Account("acc-valu", "ValU", AccountKind.PAYLATER)
        store.saveAccounts(listOf(cash, valu))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, valu.id to valu), categories)
        var plan = ledger.createInstalmentPlan(
            paylaterAccountId = valu.id,
            purchaseCategoryId = food.id,
            financeChargeCategoryId = food.id,
            price = egp("6000.00"),
            feeMode = com.instinctappsv8.koshari.plans.FeeMode.Fixed(egp("600.00")),
            count = 6,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 1),
            createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveInstalmentPlan(plan)

        plan = ledger.recogniseInstalmentFee(plan, plan.rows[0].id, tick(1))
        plan = ledger.payInstalment(plan, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(2))
        store.savePosting(ledger, fromSeqExclusive = 0)
        store.saveInstalmentPlan(plan)

        val loaded = store.loadInstalmentPlans().single()
        assertTrue(loaded.rows[0].feeRecognised)
        assertEquals(egp("100.00"), loaded.rows[0].paidFee)
        assertEquals(egp("1000.00"), loaded.rows[0].paidPrincipal)
        assertEquals(plan.snapshotVersion, loaded.snapshotVersion)
        db.close()
    }
    /** FINDING-9.2 deferred: fresh reads through the store, then pay. */
    @Test
    fun `reload then pay loan hydrates the snapshot version and rejects stale copies`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val stale = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveLoan(stale)

        // The restart scenario: brand-new reads through the store.
        val ledger2 = store.readStored()
        val loan2 = store.loadLoans().single()
        val paid = ledger2.payLoan(loan2, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1))
        store.savePostingWithLoan(ledger2, fromSeqExclusive = 0, paid)

        assertEquals(egp("1000.00"), store.loadLoans().single().rows[0].paidPrincipal)
        assertFailsWith<IllegalArgumentException> {
            ledger2.payLoan(stale, egp("100.00"), cash.id, LocalDate.of(2026, 3, 1), tick(2))
        }
        db.close()
    }

    /**
     * The typed answer, from the event the ledger stored rather than from a message or a full
     * restore. The id is the event's id, so one row and its legs say whether the attempt is recorded
     * and whether it is this payment (issue 427).
     */
    @Test
    fun `the ledger answers a payment attempt from the event it stored`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveLoan(loan)

        val ledger2 = store.readStored()
        val loan2 = store.loadLoans().single()
        val paymentId = com.instinctappsv8.koshari.ledger.newId()
        val paid = ledger2.payLoan(loan2, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1), paymentId)
        store.savePostingWithLoan(ledger2, fromSeqExclusive = 0, paid)

        // Recorded, with the terms the ledger itself wrote - not the ones a caller handed in.
        val answer = store.answerPaymentAttempt(paymentId, card.id, cash.id, egp("1100.00"))
        assertTrue(answer is com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.Recorded)
        val terms = (answer as com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.Recorded).terms
        assertEquals(egp("1100.00"), terms.amount)
        assertEquals(cash.id, terms.debitedAccountId)
        assertEquals(LocalDate.of(2026, 2, 1), terms.date)

        // The id is real but this is not that payment: a different amount, and a different source.
        assertTrue(
            store.answerPaymentAttempt(paymentId, card.id, cash.id, egp("500.00")) is
                com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.HeldByAnotherPayment,
        )
        assertTrue(
            store.answerPaymentAttempt(paymentId, card.id, food.id, egp("1100.00")) is
                com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.HeldByAnotherPayment,
        )
        // Nothing under an id the ledger never saw.
        assertEquals(
            com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.NotRecorded,
            store.answerPaymentAttempt("pay-nothing-recorded", card.id, cash.id, egp("1100.00")),
        )

        // The same answer for a caller that has only the id: the terms come back from the event, so a
        // screen settling an attempt after a restart does not need to have kept any (issue 427).
        val byId = store.recordedPayment(paymentId)
        assertEquals(egp("1100.00"), byId?.terms?.amount)
        assertEquals(card.id, byId?.terms?.creditedAccountId)
        assertEquals(cash.id, byId?.terms?.debitedAccountId)
        assertEquals(LocalDate.of(2026, 2, 1), byId?.terms?.date)
        assertEquals(null, store.recordedPayment("pay-nothing-recorded"))
        db.close()
    }

    /**
     * Both legs of a payment are read, not only the credit. A credit in one currency with a debit in
     * another is not a payment this ledger can vouch for: an amount taken from the credit alone would
     * acknowledge, as one figure, money that never moved as one. The terms then state no amount, so
     * nothing settles on them - the reconcile refuses rather than acknowledging (issue 447).
     */
    @Test
    fun `a payment whose legs are in different currencies states no amount and settles nothing`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveLoan(loan)

        // A payment written by something other than this app: the credit is EGP, the debit is JPY.
        val paymentId = "pay-cross-currency"
        db.eventDao().insertEvents(
            listOf(
                com.instinctappsv8.koshari.data.LedgerEventEntity(
                    id = paymentId, effectiveDate = "2026-02-01", createdAt = t0.toEpochMilli(),
                    kind = "TRANSFER", groupId = paymentId, source = "test", seq = 9_000,
                ),
            ),
        )
        db.eventDao().insertLegs(
            listOf(
                com.instinctappsv8.koshari.data.LedgerLegEntity(
                    id = "leg-credit", eventId = paymentId, accountId = card.id,
                    amountMinor = 110_000, currency = "EGP",
                ),
                com.instinctappsv8.koshari.data.LedgerLegEntity(
                    id = "leg-debit", eventId = paymentId, accountId = cash.id,
                    amountMinor = -110_000, currency = "JPY",
                ),
            ),
        )

        val recorded = store.recordedPayment(paymentId)
        assertEquals(null, recorded?.terms?.amount)
        assertEquals(cash.id, recorded?.terms?.debitedAccountId)
        // The same id cannot be answered as this payment either: its legs do not match.
        assertTrue(
            store.answerPaymentAttempt(paymentId, card.id, cash.id, egp("1100.00")) is
                com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.HeldByAnotherPayment,
        )
        // And the reconcile refuses it instead of acknowledging money it cannot state.
        assertTrue(
            com.instinctappsv8.koshari.domain.ReconcileLoanPayment(store)(loan.id, paymentId) is
                com.instinctappsv8.koshari.domain.LoanPaymentReconciliation.IdTakenByAnotherPayment,
        )
        db.close()
    }

    /**
     * A currency this build does not know cannot be read, and reading it must not throw out of a
     * reconcile: the terms state no amount, and the attempt is refused like any other payment whose
     * legs do not agree.
     */
    @Test
    fun `a payment with an unreadable currency states no amount instead of throwing`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))

        val paymentId = "pay-unknown-currency"
        db.eventDao().insertEvents(
            listOf(
                com.instinctappsv8.koshari.data.LedgerEventEntity(
                    id = paymentId, effectiveDate = "2026-02-01", createdAt = t0.toEpochMilli(),
                    kind = "TRANSFER", groupId = paymentId, source = "test", seq = 9_001,
                ),
            ),
        )
        db.eventDao().insertLegs(
            listOf(
                com.instinctappsv8.koshari.data.LedgerLegEntity(
                    id = "leg-credit", eventId = paymentId, accountId = card.id,
                    amountMinor = 110_000, currency = "EGP",
                ),
                com.instinctappsv8.koshari.data.LedgerLegEntity(
                    id = "leg-debit", eventId = paymentId, accountId = cash.id,
                    amountMinor = -110_000, currency = "XYZ",
                ),
            ),
        )

        val recorded = store.recordedPayment(paymentId)
        assertEquals(null, recorded?.terms?.amount)
        assertTrue(
            store.answerPaymentAttempt(paymentId, card.id, cash.id, egp("1100.00")) is
                com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.HeldByAnotherPayment,
        )
        db.close()
    }

    /**
     * Two loans on one account. The account legs cannot say which loan a payment settled, so the
     * payment records the loan it was made for and both the attempt answer and the reconcile compare
     * it. A payment on the first loan must not settle an attempt on the second, even though the
     * accounts and the amount match (issue 434).
     */
    @Test
    fun `a payment on one of two loans sharing an account does not settle the other`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val first = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        val second = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("3000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("300.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0.plusSeconds(1),
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveLoan(first)
        store.saveLoan(second)

        val ledger2 = store.readStored()
        // Two disbursements are already stored, so the tail starts after the second one.
        val watermark = ledger2.events.size - 1
        val paid = ledger2.payLoan(
            store.loadLoans().single { it.id == first.id }, egp("100.00"), cash.id,
            LocalDate.of(2026, 2, 1), tick(1), "pay-on-first",
        )
        store.savePostingWithLoan(ledger2, fromSeqExclusive = watermark, paid, expectedVersion = null)

        // The payment names the first loan, and settles an attempt on it.
        assertEquals(first.id, store.recordedPayment("pay-on-first")?.terms?.loanId)
        assertTrue(
            store.answerPaymentAttempt("pay-on-first", card.id, cash.id, egp("100.00"), first.id) is
                com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.Recorded,
        )
        assertTrue(
            com.instinctappsv8.koshari.domain.ReconcileLoanPayment(store)(first.id, "pay-on-first") is
                com.instinctappsv8.koshari.domain.LoanPaymentReconciliation.Recorded,
        )

        // The same payment is not an attempt on the second loan, whatever the accounts say.
        assertTrue(
            store.answerPaymentAttempt("pay-on-first", card.id, cash.id, egp("100.00"), second.id) is
                com.instinctappsv8.koshari.domain.PaymentAttemptAnswer.HeldByAnotherPayment,
        )
        assertTrue(
            com.instinctappsv8.koshari.domain.ReconcileLoanPayment(store)(second.id, "pay-on-first") is
                com.instinctappsv8.koshari.domain.LoanPaymentReconciliation.IdTakenByAnotherPayment,
        )
        db.close()
    }

    /**
     * The reconcile used to answer with the loan it read before the payment, so an acknowledgement
     * carried a balance from before the money moved. It answers with the loan as the ledger holds it
     * (issue 434).
     */
    @Test
    fun `the reconcile answers with the loan as it stands after the payment`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveLoan(loan)

        val ledger2 = store.readStored()
        val before = store.loadLoans().single()
        val watermark = ledger2.events.size - 1
        val paid = ledger2.payLoan(before, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1), "pay-once")
        store.savePostingWithLoan(ledger2, fromSeqExclusive = watermark, paid, expectedVersion = null)

        val outcome = com.instinctappsv8.koshari.domain.ReconcileLoanPayment(store)(loan.id, "pay-once")
        val answered = (outcome as com.instinctappsv8.koshari.domain.LoanPaymentReconciliation.Recorded).loan
        // The row was paid, so the copy handed back is the one the ledger holds now, not the one read
        // before the payment.
        assertTrue(
            answered.rows.sumOf { it.paidPrincipal.minor + it.paidInterest.minor } > 0L,
            "the answered loan must carry the payment",
        )
        assertEquals(
            store.loadLoans().single().rows.sumOf { it.paidPrincipal.minor + it.paidInterest.minor },
            answered.rows.sumOf { it.paidPrincipal.minor + it.paidInterest.minor },
        )
        db.close()
    }

    /** docs/05 5.1(3): a late failure rolls the posting back with the plan save. */
    @Test
    fun `a failing plan save rolls back the posting in the same transaction`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        var loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.savePosting(ledger, fromSeqExclusive = -1)
        store.saveLoan(loan)

        loan = ledger.payLoan(loan, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1))
        // P-12 fires inside the transaction (after the event rows are written),
        // so Room must roll the whole commit back.
        val badLoan = loan.copy(principal = Money(loan.principal.minor, Currency.JPY))
        assertFailsWith<IllegalArgumentException> {
            store.savePostingWithLoan(ledger, fromSeqExclusive = 0, badLoan)
        }
        assertEquals(0, db.eventDao().maxSeq())
        assertEquals(
            listOf(egp("0.00"), egp("0.00")),
            store.loadLoans().single().rows.take(2).map { it.paidPrincipal },
        )
        db.close()
    }

    /** CodeRabbit PR #21: an unversioned loan row must not block the whole ledger load. */
    @Test
    fun `a loan row without a persisted version does not block loading and stays unissued`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        // Rows written straight to the table, as a database from before versions were persisted
        // holds them: no version row, so the loan loads and stays unissued. saveLoan cannot produce
        // this state any more, because it writes the rows and the version in one transaction
        // (issue 119, item 5).
        val (loanEntity, loanRowEntities) = loan.toEntities()
        db.planDao().upsertLoanWithRows(loanEntity, loanRowEntities)
        val loaded = store.readStored()
        val row = store.loadLoans().single()
        assertFailsWith<IllegalArgumentException> {
            loaded.payLoan(row, egp("100.00"), cash.id, LocalDate.of(2026, 2, 1), t0.plusSeconds(60))
        }
        db.close()
    }

    /**
     * Issue 119, items 5 and 39: a payment's events, its rows and its version land in one
     * transaction, and a save whose caller read a state that has moved on is refused.
     */
    @Test
    fun `a plan payment saves events rows and version together and refuses a stale caller`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        var loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("6000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("600.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.SPREAD_EVENLY,
            count = 6, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.saveLoanWithPosting(ledger, loan, fromSeqExclusive = -1, expectedVersion = 0)
        val issuedVersion = loan.snapshotVersion

        loan = ledger.payLoan(loan, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(1))
        // A caller that read the state before the payment is stale and is refused, and nothing lands.
        assertFailsWith<IllegalArgumentException> {
            store.saveLoanWithPosting(ledger, loan, fromSeqExclusive = 0, expectedVersion = 0)
        }
        // Only the disbursement is stored: the refused save wrote no event either.
        assertEquals(1, store.readStored().events.size)
        assertEquals(issuedVersion, store.loadLoans().single().snapshotVersion)
        // The caller that read the issued state saves, and the events, rows and version all land.
        store.saveLoanWithPosting(ledger, loan, fromSeqExclusive = 0, expectedVersion = issuedVersion)
        val loaded = store.loadLoans().single()
        assertEquals(loan.snapshotVersion, loaded.snapshotVersion)
        assertEquals(loan.rows.map { it.paidPrincipal }, loaded.rows.map { it.paidPrincipal })
        assertEquals(ledger.events.size, store.readStored().events.size)
        db.close()
    }

    /**
     * A correction on an archived account still works. The ledger allows a REVERSAL to touch an
     * archived account on purpose - the money is being undone, not spent - so the commit-time check
     * must not take that workflow away (issue 426).
     */
    @Test
    fun `a reversal on an archived account is still accepted`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val w0 = ledger.events.size - 1
        ledger.postOpeningBalance(cash.id, egp("5000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        val expense = ledger.postExpense(card.id, food.id, egp("100.00"), LocalDate.of(2026, 1, 2), t0)
        store.savePosting(ledger, fromSeqExclusive = w0)

        store.setAccountArchived(card.id, true)
        val w1 = ledger.events.size - 1
        ledger.reverse(expense.id, LocalDate.of(2026, 1, 3), tick(1))
        store.savePosting(ledger, fromSeqExclusive = w1)

        val reversed = store.readStored().events.filter { it.kind == EventKind.REVERSAL }
        assertEquals(1, reversed.size)
        db.close()
    }

    /**
     * F-001 at commit: an account archived after the caller read it cannot take a posting. The
     * archive moves neither the event watermark nor the loan version, so the only place that can
     * notice is the save, which re-reads the stored accounts before it writes (issue 426).
     */
    @Test
    fun `a posting is refused when its account was archived after the caller read it`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        // The ledger was read while the card was active; the card is archived underneath it.
        store.setAccountArchived(card.id, true)
        val loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("1000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("100.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.ALL_FIRST,
            count = 1, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        assertFailsWith<IllegalArgumentException> {
            store.saveLoanWithPosting(ledger, loan, fromSeqExclusive = -1)
        }
        // Nothing landed: no event, and no loan.
        assertEquals(0, store.readStored().events.size)
        assertEquals(0, store.loadLoans().size)
        db.close()
    }

    /**
     * Issue 426: a loan closed at no charge posts no event, so the event watermark cannot refuse a
     * writer that read the loan while it was still open - and such a writer's charged payoff would
     * append its charge to a closed loan. The version the close advanced is what refuses it, and a
     * posting from an older snapshot must never put the superseded version back either.
     */
    @Test
    fun `a charged payoff from a copy read before a zero close cannot land`() {
        val (db, store) = newStore()
        val card = Account("acc-card", "Card", AccountKind.CARD)
        store.saveAccounts(listOf(cash, card))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(mapOf(cash.id to cash, card.id to card), categories)
        val due = LocalDate.of(2026, 2, 1)

        val w0 = ledger.events.size - 1
        val disbursed = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = food.id,
            principal = egp("1000.00"),
            interest = com.instinctappsv8.koshari.plans.LoanInterest.Fixed(egp("100.00")),
            timing = com.instinctappsv8.koshari.plans.InterestTiming.ALL_FIRST,
            count = 1, firstDueDate = due,
            date = LocalDate.of(2026, 1, 1), createdAt = t0,
        )
        store.saveLoanWithPosting(ledger, disbursed, fromSeqExclusive = w0)
        // The row's interest is recognised before it is paid, so the schedule is settled with its
        // expense already posted: a settled schedule whose interest was never posted does not
        // close, which is its own rule and its own test.
        val w1 = ledger.events.size - 1
        val recognised = ledger.recogniseLoanInterest(disbursed, disbursed.rows.single().id, tick(1))
        store.saveLoanWithPosting(ledger, recognised, fromSeqExclusive = w1)
        // The one row is paid in full, so the schedule has discharged the obligation.
        val w2 = ledger.events.size - 1
        val paid = ledger.payLoan(recognised, egp("1100.00"), cash.id, due, tick(2))
        store.saveLoanWithPosting(ledger, paid, fromSeqExclusive = w2)
        assertTrue(store.loadLoans().single().rows.single().complete)

        // Three writers read the loan while it is open and fully paid: one closes it, one tries a
        // charged payoff, and one only posts an unrelated expense.
        val closer = store.readStored()
        val closerCopy = store.loadLoans().single()
        val charger = store.readStored()
        val chargeCopy = store.loadLoans().single()
        val poster = store.readStored()
        assertEquals(closerCopy.snapshotVersion, chargeCopy.snapshotVersion)
        val w3 = closer.events.size - 1

        // A signed quote is never a quote: on a fully paid schedule a negative one would credit the
        // funding account and book a negative expense, so it is refused where the zero close is not.
        // Checked on the copy as it was read, before the close moves the version, so a stale-snapshot
        // refusal cannot stand in for the quote rule.
        val refusal = assertFailsWith<IllegalArgumentException> {
            closer.payoffLoan(closerCopy, egp("-50.00"), cash.id, due, tick(3))
        }
        assertTrue(refusal.message.orEmpty().contains("payoff quote must be positive"))

        val closed = closer.payoffLoan(closerCopy, Money.zero(Currency.EGP), cash.id, due, tick(3))
        store.saveLoanWithPosting(
            closer, closed, fromSeqExclusive = w3, expectedVersion = closerCopy.snapshotVersion,
        )
        assertTrue(store.loadLoans().single().closed)
        val eventsAfterClose = store.readStored().events.size

        // The charged payoff computed from the older open copy is refused, and none of it lands.
        val charged = charger.payoffLoan(chargeCopy, egp("50.00"), cash.id, due, tick(4))
        // The production entry point for a payoff, so the regression covers the check the app uses.
        assertFailsWith<IllegalArgumentException> {
            store.savePostingWithLoan(
                charger, fromSeqExclusive = w3, loan = charged, expectedVersion = chargeCopy.snapshotVersion,
            )
        }
        assertEquals(eventsAfterClose, store.readStored().events.size)
        assertTrue(store.loadLoans().single().closed)
        assertEquals(closed.snapshotVersion, store.loadLoans().single().snapshotVersion)

        // A posting from a third copy read at the same older version still saves (its watermark is
        // current) and must not carry the superseded version of the loan back with it. A separate
        // ledger, because `charger` now holds the rejected payoff's event and saving it would
        // persist the very charge this test says never landed.
        poster.postExpense(cash.id, food.id, egp("25.00"), due, tick(5))
        store.savePosting(poster, fromSeqExclusive = w3)
        assertEquals(closed.snapshotVersion, store.loadLoans().single().snapshotVersion)
        // The refused charge is still absent: only the poster's expense joined the trail.
        assertEquals(eventsAfterClose + 1, store.readStored().events.size)
        db.close()
    }

    /**
     * DIR-08: a statement is never saved without the amount it was issued with, and an amount of
     * zero is an amount.
     *
     * The card is seeded because a store with no accounts refuses the save for an unknown account,
     * so the original version of this test passed whether or not a missing amount was refused at
     * all. With a real card the only reason left to throw is the missing figure.
     */
    @Test
    fun a_statement_is_never_saved_without_an_amount() {
        val (db, store) = newStore()
        try {
            val card = Account("acc-card", "Visa", AccountKind.CARD, statementDay = 15, dueDay = 5)
            store.saveAccounts(listOf(card), emptyMap())

            assertFailsWith<IllegalArgumentException> {
                store.saveIssuedStatement(
                    IssuedStatement(
                        accountId = card.id,
                        closing = LocalDate.parse("2027-01-15"),
                        statementDay = 15,
                        dueDay = 5,
                        dueDate = LocalDate.parse("2027-02-05"),
                        issuedAtUtcMs = 1L,
                        owedAtClosing = null,
                    ),
                )
            }
            assertNull(db.issuedStatementDao().find(card.id, "2027-01-15"), "nothing may be written")

            // An explicit zero is stored: nothing is owed on this card, and a statement saying so is
            // a real figure. Without this half the refusal above could be a refusal of zero.
            store.saveIssuedStatement(
                IssuedStatement(
                    accountId = card.id,
                    closing = LocalDate.parse("2027-01-15"),
                    statementDay = 15,
                    dueDay = 5,
                    dueDate = LocalDate.parse("2027-02-05"),
                    issuedAtUtcMs = 1L,
                    owedAtClosing = egp("0.00"),
                ),
            )
            assertEquals(0L, db.issuedStatementDao().find(card.id, "2027-01-15")?.owedAtClosingMinor ?: -1L)
        } finally {
            db.close()
        }
    }

    /** A negative stored amount cannot come from this app, so reading one is refused, not shown. */
    @Test
    fun a_negative_stored_amount_is_refused_when_the_statement_is_read() {
        val (db, store) = newStore()
        try {
            store.saveAccounts(listOf(cash), emptyMap())
            db.issuedStatementDao().insert(
                IssuedStatementEntity("acc-cash", "2027-01-15", 15, 5, "2027-02-05", 1L, -1L),
            )
            assertFailsWith<IllegalArgumentException> {
                store.loadIssuedStatement("acc-cash", LocalDate.parse("2027-01-15"))
            }
        } finally {
            db.close()
        }
    }

    /**
     * DIR-08: the amount is read from the ledger and stored by a second step, so a posting that
     * commits in between must be refused rather than frozen into the statement. This fails on the
     * two-step code, which stored whatever it was handed.
     */
    @Test
    fun a_statement_amount_the_ledger_no_longer_agrees_with_is_refused() {
        val (db, store) = newStore()
        try {
            val card = Account("acc-card", "Visa", AccountKind.CARD, statementDay = 15, dueDay = 5)
            store.saveAccounts(listOf(card), emptyMap())
            store.saveCategories(listOf(food))
            val ledger = Ledger(mapOf(card.id to card), categories)
            val closing = LocalDate.parse("2027-01-15")
            ledger.postExpense(card.id, food.id, egp("200.00"), LocalDate.parse("2027-01-10"), t0)
            store.savePosting(ledger, fromSeqExclusive = -1)
            // The amount is read here, as issuing a statement does.
            val read = CardStatements.statementFor(store.readStored(), card.id, closing, closing).owedAtClosing
            assertEquals(egp("200.00"), read)
            // A second pre-closing entry commits before the snapshot is written.
            ledger.postExpense(card.id, food.id, egp("100.00"), LocalDate.parse("2027-01-12"), tick(1))
            store.savePosting(ledger, fromSeqExclusive = 0)
            val refused = assertFailsWith<IllegalArgumentException> {
                store.saveIssuedStatement(
                    IssuedStatement(card.id, closing, 15, 5, LocalDate.parse("2027-02-05"), 1L, owedAtClosing = read),
                )
            }
            // The screen catches IllegalArgumentException and draws e.message, so the refusal has
            // to carry a message the user can read rather than an empty one.
            assertTrue((refused.message ?: "").isNotBlank(), "the refusal carries no message")
            assertNull(db.issuedStatementDao().find(card.id, closing.toString()), "nothing may be stored")
        } finally {
            db.close()
        }
    }

}
