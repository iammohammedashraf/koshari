package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.loanOutstanding
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.InterestTiming
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** F-064 and F-065 from the screen: open a loan, read its schedule, pay it, and pay it off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h780dp-xhdpi")
class LoansScreenTest {
    @get:Rule val rule = createComposeRule()

    private companion object {
        /** A payment the screen posts on an IO dispatcher: generous, and bounded. */
        const val LEDGER_WAIT_MILLIS: Long = 90_000L
        const val POLL_INTERVAL_MILLIS: Long = 25L
    }
    private val ctx = RuntimeEnvironment.getApplication()
    private val issued = LocalDate.of(2026, 11, 1)
    private val now = Instant.parse("2026-12-19T08:00:00Z")
    private val today = LocalDate.of(2026, 12, 19)
    private var db: KoshariDatabase? = null

    @After fun closeDatabase() { db?.close() }

    private data class Fixture(val store: LedgerStore, val cash: String, val card: String, val card2: String)

    private fun egp(input: String) = Money.ofMajor(input, Currency.EGP)

    private fun seed(): Fixture {
        val store = LedgerStore(Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build().also { db = it })
        store.saveCategories(listOf(
            Category("opening", "Opening", CategoryKind.OPENING_BALANCE),
            Category("interest", "Interest", CategoryKind.EXPENSE),
        ))
        val cash = AddAccount(store)("CIB", AccountKind.BANK, egp("5000"), "opening", issued, now).id
        val card = AddAccount(store)("Car loan", AccountKind.CARD, egp("0"), "opening", issued, now).id
        val card2 = AddAccount(store)("Car loan 2", AccountKind.CARD, egp("0"), "opening", issued, now).id
        return Fixture(store, cash, card, card2)
    }

    private fun str(id: Int, vararg args: Any) = ctx.getString(id, *args)

    private fun render(content: @Composable () -> Unit) = rule.setContent {
        MaterialTheme { Surface { content() } }
    }

    /**
     * The screen's day loop parked for the whole test: it only ever wakes to notice a new day, and a
     * test that does not move the clock must not leave it spinning against a fixed one.
     */
    private val holdDay: suspend (Long) -> Unit = { kotlinx.coroutines.awaitCancellation() }

    private fun waitFor(label: String, substring: Boolean = false) = rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
        rule.onAllNodesWithText(label, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    private fun field(index: Int) = rule.onAllNodes(hasSetTextAction())[index]

    /**
     * The payment form is closed until the loan's pending attempt has been settled against the
     * ledger: `formOpen` in the screen is false while the reconciliation is out, and every control
     * that moves money is disabled with it. A click that lands before that finishes does nothing, so
     * a test that clicks straight after the schedule appears is racing the reconciliation rather than
     * testing the payment. This waits for the state the click needs - issue 444.
     */
    private fun waitForPaymentForm() = rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
        rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
            .any { it.config.getOrNull(SemanticsProperties.Disabled) == null }
    }

    /**
     * Waits for the ledger to hold something the screen writes on an IO dispatcher, by polling it to
     * a generous ceiling. It replaces a fixed timeout, which bet on how long a Room write takes to
     * come back through that dispatcher instead of asserting what the test is about: the wait is
     * bounded, it keeps the Compose clock moving while it polls, and a screen that never posts the
     * payment still fails here - with what it was waiting for and how long it waited.
     */
    private fun waitForLedger(what: String, condition: () -> Boolean) {
        val startedAt = System.currentTimeMillis()
        while (true) {
            if (condition()) return
            val waited = System.currentTimeMillis() - startedAt
            if (waited > LEDGER_WAIT_MILLIS) {
                throw AssertionError("waited $waited ms for $what; the ledger still does not hold it")
            }
            rule.waitForIdle()
            Thread.sleep(POLL_INTERVAL_MILLIS)
        }
    }

    /** The form the screen would build, for the cases that need a loan to exist before it renders. */
    private fun loanForm(f: Fixture) = LoanForm(
        loanAccountId = f.card,
        fundingAccountId = f.cash,
        interestCategoryId = "interest",
        principalText = "1000",
        mode = LoanInterestMode.PERCENT,
        rateText = "10",
        yearsText = "1",
        timing = InterestTiming.SPREAD_EVENLY,
        countText = "12",
        firstDueDate = LocalDate.of(2026, 12, 1),
        date = issued,
    )

    /** The form's four figures, in the order the form draws them: principal, rate, years, rows. */
    private fun fillForm(principal: String = "1000", rate: String = "10", years: String = "1", rows: String = "12") {
        field(0).performScrollTo().performTextReplacement(principal)
        field(1).performScrollTo().performTextReplacement(rate)
        field(2).performScrollTo().performTextReplacement(years)
        field(3).performScrollTo().performTextReplacement(rows)
    }

    private fun openLoan(f: Fixture): String {
        rule.onNodeWithText(str(R.string.loan_new)).performScrollTo().performClick()
        waitFor(str(R.string.loan_loan_account))
        rule.onNodeWithText("Car loan").performScrollTo().performClick()
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        rule.onNodeWithText("Interest").performScrollTo().performClick()
        fillForm()
        rule.onNodeWithText(str(R.string.loan_save)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { f.store.loadLoans().size == 1 }
        return f.store.loadLoans().single().id
    }

    @Test
    fun `a loan opened from the form is listed with what it owes and shows its schedule`() {
        val f = seed()
        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        openLoan(f)

        // The new loan opens on its own page, with the schedule the ledger stored.
        waitFor(str(R.string.loan_schedule))
        rule.onAllNodesWithText(str(R.string.loan_row_complete)).assertCountEquals(0)
        assertEquals(egp("1000"), f.store.loadLoans().single().principal)
        assertEquals(12, f.store.loadLoans().single().rows.size)

        rule.onNodeWithText(str(R.string.loan_back)).performScrollTo().performClick()
        waitFor(egp("1000").format(), substring = true)
        // The money arrives in the funding account: borrowing 1000 adds it to CIB and raises the
        // liability on the loan account.
        assertEquals(egp("6000"), f.store.readStored().balanceOf(f.cash))
    }

    @Test
    fun `a payment lowers what the loan owes`() {
        val f = seed()
        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        openLoan(f)
        waitFor(str(R.string.loan_schedule))

        rule.onNodeWithText("CIB").performScrollTo().performClick()
        field(0).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            f.store.loadLoans().single().rows.sumOf { it.paidPrincipal.minor } == 10_000L
        }
        waitFor(egp("900").format(), substring = true)
    }

    /**
     * A loan whose rows are all paid closes at no charge from the screen. The rule was covered by
     * the flow test and the screen path only by inspection; this is the screen.
     *
     * The quote field has to be given a zero rather than being left empty - the screen asks for the
     * figure instead of assuming it - and once it is there nothing else has to be filled in and
     * nothing is posted.
     */
    @Test
    fun `a fully paid loan closes at no charge with nothing typed`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        // Every row paid, so the loan has nothing left to owe and closing it posts nothing.
        LoanFlow.pay(f.store, loan.id, egp("1100"), f.cash, today, now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        val eventsBefore = f.store.readStored().events.size

        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        rule.onAllNodesWithText("Car loan")[0].performScrollTo().performClick()
        waitFor(str(R.string.loan_close_paid))

        // A zero close is asked for rather than assumed: with nothing in the quote field the button
        // is closed, and typing 0 is what offers it. The screen says so in its own copy once the
        // figure is there, and nothing else has to be filled in.
        rule.onNodeWithText(str(R.string.loan_close_loan)).performScrollTo().assertIsNotEnabled()
        field(1).performScrollTo().performTextReplacement("0")
        rule.onNodeWithText(str(R.string.loan_close_loan)).performScrollTo().assertIsEnabled().performClick()
        waitFor(str(R.string.loan_close_ask))
        rule.onNodeWithText(str(R.string.loan_payoff_yes)).performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { f.store.loadLoans().single().closed }
        // Nothing was posted: a zero close moves no money.
        assertEquals(eventsBefore, f.store.readStored().events.size)
    }

    /**
     * A payment whose save commits after the screen is recreated. The transfer is in the ledger and
     * the screen never heard, so the retry is the same payment arriving twice: it must not move the
     * money again, and the person must see their payment recorded rather than an error for tapping
     * Save twice.
     *
     * Known limit, noted rather than hidden: the replacement screen settles an attempt against what
     * the ledger holds at the moment it reads. A payment that commits after that read but before the
     * replacement composition is settled is not waited for - the restored screen shows the loan as it
     * read it, and the next open reconciles it. Closing that window is the ledger-owned answer in
     * #427, not a longer wait here.
     */
    @Test
    fun `a payment that lands while the screen is recreated is shown as recorded, not posted twice`() {
        val f = seed()
        val committed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = object : LedgerRepository by f.store {
            override fun savePostingWithLoan(
                ledger: Ledger,
                fromSeqExclusive: Int,
                loan: Loan,
                expectedVersion: Int?,
            ) {
                // Only the payment waits: the loan the form creates has to land first, or the test
                // would recreate the screen before there is a payment to lose.
                val isPayment = f.store.loadLoans().any { it.id == loan.id }
                f.store.savePostingWithLoan(ledger, fromSeqExclusive, loan, expectedVersion)
                if (isPayment) {
                    committed.countDown()
                    assertTrue(release.await(10, TimeUnit.SECONDS))
                }
            }
        }
        val restorer = StateRestorationTester(rule)
        restorer.setContent {
            MaterialTheme { Surface { LoansScreen(repo, onClose = {}, now = { now }, waitForNextDay = holdDay) } }
        }
        waitFor(str(R.string.loan_new))
        openLoan(f)
        waitFor(str(R.string.loan_schedule))

        rule.onNodeWithText("CIB").performScrollTo().performClick()
        field(0).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().performClick()
        // Waiting on the rule rather than on the thread: blocking here would stop the composition's
        // dispatcher, and the save that has to reach the repository runs on it.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { committed.count == 0L }
        // The composition that asked for the save is replaced before it can acknowledge it.
        restorer.emulateSavedInstanceStateRestore()
        release.countDown()
        waitFor(str(R.string.loan_schedule))

        // The restored detail settles the attempt against the ledger by itself: the person is told
        // their payment is recorded, without having to tap Save a second time to find out.
        waitFor(str(R.string.loan_pay_recorded))

        // One transfer, not two, and the payment was not reported as a failure.
        assertEquals(1, f.store.readStored().events.count { it.note == "Loan payment" })
        assertEquals(10_000L, f.store.loadLoans().single().rows.sumOf { it.paidPrincipal.minor })
        rule.onAllNodesWithText(str(R.string.loan_pay_failed)).assertCountEquals(0)
        // The attempt is finished, so the next payment starts from its own id: the one it was
        // recorded under is not the one left pending.
        val postedId = f.store.readStored().events.first { it.note == "Loan payment" }.id
        val settledAttempt = com.instinctappsv8.koshari.settings.PrefsSettingsStore
            .pendingLoanPayment(ctx, f.store.loadLoans().single().id)
        assertNotNull(settledAttempt)
        assertNotEquals(postedId, settledAttempt)
    }

    /**
     * The ledger holds the attempt's id for a different payment. The attempt can never settle under
     * that id, so it moves to a new one and the form opens: keeping the occupied id would let a later
     * payment of the same amount be acknowledged without posting.
     */
    @Test
    fun `an attempt whose id is held by another payment moves to a new id`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        // The id has to be held by a payment on a *different* loan: a payment recorded on this loan
        // is this loan's payment, and the reconcile would rightly call it recorded rather than taken.
        val otherLoan = LoanFlow.create(
            f.store, loanForm(f).copy(loanAccountId = f.card2, countText = "1"), now,
            com.instinctappsv8.koshari.ledger.newId(),
        ).getOrThrow()
        val takenId = com.instinctappsv8.koshari.ledger.newId()
        LoanFlow.pay(f.store, otherLoan.id, egp("300"), f.cash, today, now, takenId).getOrThrow()
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.putPendingLoanPayment(
            ctx, loan.id,
            takenId,
        )

        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        rule.onAllNodesWithText("Car loan")[0].performScrollTo().performClick()
        waitFor(str(R.string.loan_schedule))

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanPayment(ctx, loan.id) != takenId
        }
        val rotated = com.instinctappsv8.koshari.settings.PrefsSettingsStore
            .pendingLoanPayment(ctx, loan.id)!!
        // The id it moved to is one the ledger holds nothing under.
        assertNull(f.store.recordedPayment(rotated))

        // The form opens, and the payment goes under the id the attempt moved to.
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        field(0).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            f.store.readStored().events.count { it.note == "Loan payment" } == 2
        }
        assertTrue(f.store.readStored().events.any { it.id == rotated && it.note == "Loan payment" })
    }

    /**
     * The ledger does not answer, so nothing is known about the attempt. The form stays closed until
     * it does: a payment made now would overwrite the terms the next reconcile has to match, and the
     * person would be paying under an id nobody has checked.
     */
    @Test
    fun `a reconcile that fails keeps the form closed until it is checked again`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        val pendingId = com.instinctappsv8.koshari.ledger.newId()
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.putPendingLoanPayment(
            ctx, loan.id,
            pendingId,
        )
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        val thrown = java.util.concurrent.atomic.AtomicBoolean(false)
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val repo = object : LedgerRepository by f.store {
            override fun loadLoans(): List<Loan> {
                calls.incrementAndGet()
                if (armed.get() && !thrown.getAndSet(true)) throw IllegalStateException("ledger unavailable")
                return f.store.loadLoans()
            }
        }
        // A day before the first row is due, so the interest recognition pass posts nothing and the
        // list is not re-read underneath the click.
        render { LoansScreen(repo, onClose = {}, now = { now }, today = { issued }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))

        armed.set(true)
        rule.onAllNodesWithText("Car loan")[0].performScrollTo().performClick()
        waitFor(str(R.string.loan_schedule))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { thrown.get() }
        waitFor(str(R.string.loan_pay_reconcile_failed))

        // The attempt keeps its id - the same one, not a replacement - and nothing can be submitted
        // over it.
        assertEquals(
            pendingId,
            com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanPayment(ctx, loan.id),
        )
        field(0).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText("CIB").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().assertIsNotEnabled()

        // Checking again settles it, and the form opens. The attempt keeps its terms, so a payment
        // that commits after the check is still recognised rather than swallowed.
        rule.onNodeWithText(str(R.string.loan_pay_reconcile_retry)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            runCatching { rule.onNodeWithText("CIB").performScrollTo().assertIsEnabled() }.isSuccess
        }
        assertEquals(
            pendingId,
            com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanPayment(ctx, loan.id),
        )
    }

    /**
     * The order the reconcile is most likely to get wrong: the screen asks, the ledger has nothing
     * under the id, and the payment commits afterwards. Submitting the same payment then acknowledges
     * what the ledger recorded and posts nothing second. Without the id being kept on `NotRecorded`,
     * the retry would post the money twice (issue 427).
     */
    @Test
    fun `a payment that commits after the reconcile read is acknowledged, not posted again`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        val pendingId = com.instinctappsv8.koshari.ledger.newId()
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.putPendingLoanPayment(ctx, loan.id, pendingId)

        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        rule.onAllNodesWithText("Car loan")[0].performScrollTo().performClick()
        waitFor(str(R.string.loan_schedule))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            runCatching { rule.onNodeWithText("CIB").performScrollTo().assertIsEnabled() }.isSuccess
        }
        // The reconcile answered, and the answer was that nothing is recorded under the id.
        assertNull(f.store.recordedPayment(pendingId))

        // The payment commits underneath the screen, under that same id.
        LoanFlow.pay(f.store, loan.id, egp("100"), f.cash, today, now, pendingId).getOrThrow()

        // The retry is the same payment arriving twice: it is acknowledged, and the money moves once.
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        field(0).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().performClick()
        // The save path clears the amount when it finishes, whichever way it finished; the assertion
        // below then decides whether it finished by acknowledging the recorded payment.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("100").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(1, f.store.readStored().events.count { it.note == "Loan payment" })
        rule.onAllNodesWithText(str(R.string.loan_pay_failed)).assertCountEquals(0)
    }

    /**
     * The reconcile runs when the loan opens, and a payment must not be made underneath it: a
     * submission made while it is in flight would replace the terms of the attempt it is settling,
     * which is how a committed payment loses its id. So the form is closed until it settles, and
     * opens again afterwards.
     */
    @Test
    fun `a payment cannot be saved while an unacknowledged attempt is still being reconciled`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        // An attempt that was submitted and never acknowledged. The ledger does not hold it, so the
        // reconcile finishes by clearing its terms - but not before this test lets it.
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.putPendingLoanPayment(
            ctx,
            loan.id,
            com.instinctappsv8.koshari.ledger.newId(),
        )
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = object : LedgerRepository by f.store {
            override fun loadLoans(): List<Loan> {
                val loans = f.store.loadLoans()
                if (armed.get()) {
                    entered.countDown()
                    assertTrue(release.await(10, TimeUnit.SECONDS))
                }
                return loans
            }
        }
        render { LoansScreen(repo, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))

        armed.set(true)
        rule.onAllNodesWithText("Car loan")[0].performScrollTo().performClick()
        // Waits on the condition it needs - the reconcile is in flight - rather than on a clock. It
        // used to assert a ten-second await here, which failed under CI load on the head that made
        // the reconcile start when the loan opens: the behaviour is unchanged in what it guards (the
        // form is closed while the ledger is being asked, and the payment posts under the attempt's
        // own id once it answers), but the entry into the latch is now one composition later than
        // the fixed budget assumed.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { entered.count == 0L }

        // The reconcile is in flight: nothing can be submitted underneath it.
        field(0).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText("CIB").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().assertIsNotEnabled()

        release.countDown()
        // Once it has settled, the form opens and the payment posts under the attempt's own id.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            runCatching { rule.onNodeWithText("CIB").performScrollTo().assertIsEnabled() }.isSuccess
        }
        val attemptId = com.instinctappsv8.koshari.settings.PrefsSettingsStore
            .pendingLoanPayment(ctx, loan.id)!!
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            f.store.readStored().events.count { it.note == "Loan payment" } == 1
        }
        assertEquals(attemptId, f.store.readStored().events.single { it.note == "Loan payment" }.id)
    }

    /**
     * Two loans on one loan account, opened one after the other. Each loan's payment attempt is its
     * own: opening the second must not replace the first one's id (which is how a committed payment
     * lost its id and could be recorded twice), and coming back to the first must find the attempt it
     * already had rather than mint a second one. The payment that follows is one transfer under the
     * attempt's own id, not two.
     */
    @Test
    fun `each loan keeps its own payment attempt across opening another loan`() {
        val f = seed()
        val a = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow().id
        val b = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow().id
        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))

        fun attemptFor(id: String) =
            com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanPayment(ctx, id)

        fun openRow(index: Int) {
            rule.onAllNodesWithText("Car loan")[index].performScrollTo().performClick()
            waitFor(str(R.string.loan_schedule))
        }

        fun back() {
            rule.onNodeWithText(str(R.string.loan_back)).performScrollTo().performClick()
            waitFor(str(R.string.loan_new))
        }

        openRow(0)
        waitForPaymentForm()
        val first = listOf(a, b).single { attemptFor(it) != null }
        val firstId = attemptFor(first)!!
        // Opening the form mints an id, not a payment: the ledger holds nothing under it yet.
        assertNull(f.store.recordedPayment(firstId))
        back()

        openRow(1)
        waitForPaymentForm()
        val second = listOf(a, b).single { it != first }
        assertNotNull(attemptFor(second))
        assertEquals(2, com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanPayments(ctx).size)
        assertNotEquals(firstId, attemptFor(second))
        back()

        // Back on the first loan: the attempt it already had, not a second id.
        openRow(if (first == a) 0 else 1)
        waitForPaymentForm()
        assertEquals(firstId, attemptFor(first))
        assertEquals(2, com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanPayments(ctx).size)

        rule.onNodeWithText("CIB").performScrollTo().performClick()
        field(0).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().performClick()
        waitForLedger("the loan payment event") {
            f.store.readStored().events.count { it.note == "Loan payment" } == 1
        }
        assertEquals(firstId, f.store.readStored().events.single { it.note == "Loan payment" }.id)
        // The other loan's attempt is untouched by this loan's payment.
        assertNull(f.store.recordedPayment(attemptFor(second)!!))
    }

    @Test
    fun `a payoff settles the loan at the quote the user confirms`() {
        val f = seed()
        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        val loanId = openLoan(f)
        waitFor(str(R.string.loan_schedule))

        rule.onNodeWithText("CIB").performScrollTo().performClick()
        // The lender's quote is the user's figure (P-07), typed on the screen and then confirmed.
        // It is deliberately not what the loan still owes, so a screen that ignored the typed figure
        // and paid the outstanding amount could not pass this test.
        field(1).performScrollTo().performTextReplacement("1150")
        rule.onNodeWithText(str(R.string.loan_payoff)).performScrollTo().performClick()
        waitFor(str(R.string.loan_payoff_yes))
        // The confirmation says the figure it is about to pay, and it is the typed one.
        waitFor(egp("1150").format(), substring = true)
        rule.onNodeWithText(str(R.string.loan_payoff_yes)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { f.store.loadLoans().single { it.id == loanId }.closed }
        waitFor(str(R.string.loan_closed))
        assertEquals(egp("0"), f.store.readStored().loanOutstanding(f.store.loadLoans().single(), today))
        // The quote left the funding account: 5000 opening plus the 1000 principal, less 1150.
        assertEquals(egp("4850"), f.store.readStored().balanceOf(f.cash))
    }

    @Test
    fun `a payment over what is owed cannot be saved`() {
        val f = seed()
        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        openLoan(f)
        waitFor(str(R.string.loan_schedule))
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        field(0).performScrollTo().performTextReplacement("1001")
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().assertIsNotEnabled()
        field(0).performScrollTo().performTextReplacement("1000")
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo()
    }

    @Test
    fun `a recreated form keeps its choices but not the figures, so it cannot post a second loan`() {
        val f = seed()
        val restorer = StateRestorationTester(rule)
        restorer.setContent {
            MaterialTheme { Surface { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) } }
        }
        waitFor(str(R.string.loan_new))
        rule.onNodeWithText(str(R.string.loan_new)).performScrollTo().performClick()
        waitFor(str(R.string.loan_loan_account))
        rule.onNodeWithText("Car loan").performScrollTo().performClick()
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        rule.onNodeWithText("Interest").performScrollTo().performClick()
        fillForm()
        rule.onNodeWithText(str(R.string.loan_save)).performScrollTo().assertIsEnabled()

        restorer.emulateSavedInstanceStateRestore()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(str(R.string.loan_save)).fetchSemanticsNodes().isNotEmpty()
        }
        // The choices are still there; the figures are not, so Save has nothing to post and says
        // what is missing rather than posting the loan a second time.
        rule.onNodeWithText("Car loan").performScrollTo()
        rule.onNodeWithText("CIB").performScrollTo()
        rule.onNodeWithText(str(R.string.loan_save)).performScrollTo().performClick()
        waitFor(str(R.string.loan_err_principal))
        assertEquals(0, f.store.loadLoans().size)
    }

    @Test
    fun `a payment after the Cairo day turns is dated the new day`() {
        val f = seed()
        var clock = LocalDate.of(2027, 1, 18)
        var passes = 0
        // The day loop is released only once the detail is open, so the detail captures the day it
        // was opened on and the turn happens underneath it. Releasing it during startup would let a
        // detail that never re-reads the day pass this test.
        val detailOpen = kotlinx.coroutines.CompletableDeferred<Unit>()
        val turnOnce: suspend (Long) -> Unit = {
            detailOpen.await()
            if (passes++ == 0) clock = LocalDate.of(2027, 1, 20) else kotlinx.coroutines.awaitCancellation()
        }
        render { LoansScreen(f.store, onClose = {}, now = { now }, today = { clock }, waitForNextDay = turnOnce) }
        waitFor(str(R.string.loan_new))
        openLoan(f)
        waitFor(str(R.string.loan_schedule))
        detailOpen.complete(Unit)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { passes > 1 }

        rule.onNodeWithText("CIB").performScrollTo().performClick()
        field(0).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { f.store.readStored().events.any { it.note == "Loan payment" } }
        assertEquals(LocalDate.of(2027, 1, 20), f.store.readStored().events.last { it.note == "Loan payment" }.effectiveDate)
    }

    /**
     * The list must survive a loan the ledger will not post interest for. An archived loan account is
     * the case that proves it: the row's interest is still owed, so it must count, and the list must
     * say so rather than turning the whole read into a failure.
     */
    @Test
    fun `an archived loan account leaves the list readable and says the interest is still owed`() {
        val f = seed()
        val loan = LoanFlow.create(
            f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId(),
        ).getOrThrow()
        f.store.setAccountArchived(f.card, true)
        val due = LocalDate.of(2026, 12, 19)

        render { LoansScreen(f.store, onClose = {}, now = { now }, today = { due }, waitForNextDay = holdDay) }

        waitFor(str(R.string.loan_new))
        waitFor(str(R.string.loan_recognition_pending))
        // The list draws what is still owed, not the principal: 1100, not 1000.
        waitFor(egp("1100").format(), substring = true)
        rule.onAllNodesWithText(str(R.string.loan_read_failed)).assertCountEquals(0)
        // Nothing was posted, and the interest still counts in what the loan owes.
        assertEquals(0, f.store.readStored().events.count { it.kind == com.instinctappsv8.koshari.ledger.EventKind.EXPENSE })
        assertEquals(egp("1100"), f.store.readStored().loanOutstanding(f.store.loadLoans().single(), due))
        assertEquals(loan.id, f.store.loadLoans().single().id)
    }

    /**
     * A save that commits after the recreated screen has already read the loans. The callback cannot
     * run — the composition it belonged to is gone — so the form comes back empty. Re-entering the
     * figures must not post a second principal: the form keeps the id the loan is stored under, and
     * the ledger refuses an id it already holds.
     */
    @Test
    fun `a save that commits while the screen is recreated cannot post the principal twice`() {
        val f = seed()
        val committed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = object : LedgerRepository by f.store {
            override fun savePostingWithLoan(
                ledger: Ledger,
                fromSeqExclusive: Int,
                loan: Loan,
                expectedVersion: Int?,
            ) {
                f.store.savePostingWithLoan(ledger, fromSeqExclusive, loan, expectedVersion)
                committed.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        val restorer = StateRestorationTester(rule)
        restorer.setContent {
            MaterialTheme { Surface { LoansScreen(repo, onClose = {}, now = { now }, waitForNextDay = holdDay) } }
        }
        waitFor(str(R.string.loan_new))
        rule.onNodeWithText(str(R.string.loan_new)).performScrollTo().performClick()
        waitFor(str(R.string.loan_loan_account))
        rule.onNodeWithText("Car loan").performScrollTo().performClick()
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        rule.onNodeWithText("Interest").performScrollTo().performClick()
        fillForm()
        rule.onNodeWithText(str(R.string.loan_save)).performScrollTo().performClick()

        // The write is in the ledger; the screen that asked for it is replaced before it can react.
        assertTrue(committed.await(10, TimeUnit.SECONDS))
        restorer.emulateSavedInstanceStateRestore()
        release.countDown()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(str(R.string.loan_save)).fetchSemanticsNodes().isNotEmpty()
        }

        // The restored form has no figures; re-enter them and save again.
        fillForm()
        rule.onNodeWithText(str(R.string.loan_save)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(str(R.string.loan_schedule)).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, f.store.loadLoans().size)
        // The funding account moved once: 5,000 plus the single principal of 1,000.
        assertEquals(egp("6000"), f.store.readStored().balanceOf(f.cash))
    }

    /**
     * A borrowing attempt's id belongs to the attempt, not to the screen: it is read from the app's
     * settings file, so a save that committed while the screen was gone is matched by the next form
     * instead of posting the principal again under a fresh id. It is cleared once a loan is stored.
     */
    @Test
    fun `a new form uses the draft id the settings file holds, and clears it once stored`() {
        val f = seed()
        val pending = com.instinctappsv8.koshari.ledger.newId()
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.setPendingLoanDraft(ctx, pending)

        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        openLoan(f)
        // The loan is in the store before the screen's callback runs; the detail proves the callback
        // ran, which is what clears the key.
        waitFor(str(R.string.loan_schedule))

        assertEquals(pending, f.store.loadLoans().single().id)
        assertNull(com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanDraft(ctx))
    }

    /**
     * A creation that commits after the recreated screen has already read the loans. The restored
     * form has nothing to save, and cancelling it has to show the loan that was stored in the
     * meantime: without the re-read the list is the one read before the commit, and the loan is
     * missing until something else causes a read.
     */
    @Test
    fun `a loan that commits before the form is cancelled is listed when the form returns`() {
        val f = seed()
        val release = CountDownLatch(1)
        var writeProceeded = false
        // What the screen's reads saw, so the test can prove the restored read happened before the
        // write landed rather than assuming it.
        val reads = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val repo = object : LedgerRepository by f.store {
            override fun loadLoans(): List<Loan> {
                val loaded = f.store.loadLoans()
                reads += loaded.size
                return loaded
            }

            override fun savePostingWithLoan(
                ledger: Ledger,
                fromSeqExclusive: Int,
                loan: Loan,
                expectedVersion: Int?,
            ) {
                // The write waits, so the recreated screen reads the loans before it lands.
                if (release.await(10, TimeUnit.SECONDS)) writeProceeded = true
                f.store.savePostingWithLoan(ledger, fromSeqExclusive, loan, expectedVersion)
            }
        }
        val restorer = StateRestorationTester(rule)
        restorer.setContent {
            MaterialTheme { Surface { LoansScreen(repo, onClose = {}, now = { now }, waitForNextDay = holdDay) } }
        }
        waitFor(str(R.string.loan_new))
        rule.onNodeWithText(str(R.string.loan_new)).performScrollTo().performClick()
        waitFor(str(R.string.loan_loan_account))
        rule.onNodeWithText("Car loan").performScrollTo().performClick()
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        rule.onNodeWithText("Interest").performScrollTo().performClick()
        fillForm()
        rule.onNodeWithText(str(R.string.loan_save)).performScrollTo().performClick()

        // The screen is replaced while the write is still waiting. The restored form is drawn only
        // after its own read of the loans, which is the read that must not be trusted afterwards.
        reads.clear()
        restorer.emulateSavedInstanceStateRestore()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(str(R.string.loan_save)).fetchSemanticsNodes().isNotEmpty()
        }
        // The restored screen read the loans and found none: the commit had not landed yet.
        assertTrue(reads.isNotEmpty() && reads.all { it == 0 })
        release.countDown()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { f.store.loadLoans().size == 1 }
        assertTrue(writeProceeded)

        rule.onNodeWithText(str(R.string.loan_close)).performScrollTo().performClick()
        waitFor(str(R.string.loan_new))
        // The list draws the loan the cancelled form had already stored, not the empty read it
        // came back with.
        waitFor("Car loan")
        rule.onAllNodesWithText(str(R.string.loan_empty)).assertCountEquals(0)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `render the loans list in English`() = capture("loans-en")

    @Test
    @Config(sdk = [29], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `render the loans list in Arabic`() = capture("loans-ar")

    /**
     * A borrowing is not created when its draft id cannot be made durable. The marker is the
     * borrowing's identity: a loan posted under an id that never reached the disk can be entered
     * again under a fresh one, and its principal posts twice. So creation waits on the write and
     * refuses when it fails, rather than posting money under an identity it cannot keep (issue 447).
     */
    @Test
    fun `a draft id that cannot be written blocks the borrowing`() {
        val f = seed()
        render {
            LoansScreen(
                f.store,
                onClose = {},
                now = { now },
                waitForNextDay = holdDay,
                persistDraft = { false },
            )
        }
        waitFor(str(R.string.loan_new))
        rule.onNodeWithText(str(R.string.loan_new)).performScrollTo().performClick()
        waitFor(str(R.string.loan_loan_account))
        rule.onNodeWithText("Car loan").performScrollTo().performClick()
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        rule.onNodeWithText("Interest").performScrollTo().performClick()
        fillForm()
        rule.onNodeWithText(str(R.string.loan_save)).performScrollTo().performClick()
        waitFor(str(R.string.loan_save_failed))

        assertEquals(0, f.store.loadLoans().size)
        // Nothing moved: the funding account is as it was before the refused save.
        assertEquals(egp("5000"), f.store.readStored().balanceOf(f.cash))
    }

    /**
     * The order the occupied-id path used to get wrong. An attempt holds an id; a payment of 100
     * commits under that id without the screen hearing about it; the person retries 200, and the
     * ledger answers that the id is held by a different payment. That 100 is money that moved on this
     * loan, so it is acknowledged before the attempt rotates. Rotating first left it recorded with
     * nothing on screen acknowledging it (issue 447).
     */
    @Test
    fun `a payment that lands under the occupied id is acknowledged before the attempt moves on`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        val pendingId = com.instinctappsv8.koshari.ledger.newId()
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.putPendingLoanPayment(ctx, loan.id, pendingId)
        val outstandingBefore = f.store.readStored().loanOutstanding(loan, today)

        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        rule.onAllNodesWithText("Car loan")[0].performScrollTo().performClick()
        waitFor(str(R.string.loan_schedule))
        waitForPaymentForm()
        // The reconcile that ran on open found nothing under the id.
        assertNull(f.store.recordedPayment(pendingId))

        // The 100 commits underneath the screen, under the id the attempt still holds.
        LoanFlow.pay(f.store, loan.id, egp("100"), f.cash, today, now, pendingId).getOrThrow()

        // The person retries a different amount under the same attempt.
        field(0).performScrollTo().performTextReplacement("200")
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.loan_pay_save)).performScrollTo().performClick()

        // The attempt moves off the occupied id, and the 200 is not posted: exactly one payment.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanPayment(ctx, loan.id) != pendingId
        }
        assertEquals(1, f.store.readStored().events.count { it.note == "Loan payment" })
        assertEquals(egp("100"), f.store.recordedPayment(pendingId)?.terms?.amount)

        // And that one payment is acknowledged on screen: the recorded line appears, which is what
        // "settled" draws. Without the reconcile-before-rotate this line never appears - the screen
        // moves to a fresh id and the money that landed is never spoken for.
        waitFor(str(R.string.loan_pay_recorded))

        // The loan it was paid on owes less than it did. It is read again first: the copy in hand
        // predates the payment, and asking it what is owed would answer from the rows as they were
        // before the money moved. How the 100 splits between principal and interest is the ledger's
        // decision, so the test pins that the balance moved, not the exact split.
        val paidLoan = f.store.loadLoans().single { it.id == loan.id }
        val outstandingAfter = f.store.readStored().loanOutstanding(paidLoan, today)
        assertTrue(outstandingAfter.minor < outstandingBefore.minor)
    }

    /**
     * The payoff is a second writer on the same loan, so it waits on the same thing the payment
     * button waits on: while an attempt is being reconciled, or the ledger refused to answer, a
     * payoff could change the terms of the attempt underneath it. Nothing pinned that guard before,
     * so it could have been dropped without a test noticing (issue 447).
     */
    @Test
    fun `the payoff stays disabled while the attempt is being reconciled`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.putPendingLoanPayment(
            ctx,
            loan.id,
            com.instinctappsv8.koshari.ledger.newId(),
        )
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = object : LedgerRepository by f.store {
            override fun loadLoans(): List<Loan> {
                val loans = f.store.loadLoans()
                if (armed.get()) {
                    entered.countDown()
                    assertTrue(release.await(10, TimeUnit.SECONDS))
                }
                return loans
            }
        }
        render { LoansScreen(repo, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))

        armed.set(true)
        rule.onAllNodesWithText("Car loan")[0].performScrollTo().performClick()
        waitFor(str(R.string.loan_schedule))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { entered.count == 0L }

        // A quote is typed while the reconcile is out, and the payoff is still closed: the same
        // quote opens it once the attempt has settled, so the state follows the reconcile.
        field(1).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText(str(R.string.loan_payoff)).performScrollTo().assertIsNotEnabled()

        release.countDown()
        // The funding chips are closed by the same flags, so the account is chosen after the settle
        // and the quote is untouched by that.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            runCatching { rule.onNodeWithText("CIB").performScrollTo().assertIsEnabled() }.isSuccess
        }
        rule.onNodeWithText("CIB").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            runCatching {
                rule.onNodeWithText(str(R.string.loan_payoff)).performScrollTo().assertIsEnabled()
            }.isSuccess
        }
    }

    /**
     * The other half of the same guard: when the ledger refuses to answer the reconcile, nothing is
     * known about the attempt, so a payoff must not be opened over it either.
     */
    @Test
    fun `the payoff stays disabled when the reconcile failed`() {
        val f = seed()
        val loan = LoanFlow.create(f.store, loanForm(f).copy(countText = "1"), now, com.instinctappsv8.koshari.ledger.newId())
            .getOrThrow()
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.putPendingLoanPayment(
            ctx,
            loan.id,
            com.instinctappsv8.koshari.ledger.newId(),
        )
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        val repo = object : LedgerRepository by f.store {
            override fun loadLoans(): List<Loan> {
                if (armed.get()) throw IllegalStateException("the ledger did not answer")
                return f.store.loadLoans()
            }
        }
        render { LoansScreen(repo, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))

        armed.set(true)
        rule.onAllNodesWithText("Car loan")[0].performScrollTo().performClick()
        waitFor(str(R.string.loan_schedule))
        // The screen says the check failed and offers to try again; the form stays closed.
        waitFor(str(R.string.loan_pay_reconcile_retry))
        field(1).performScrollTo().performTextReplacement("100")
        rule.onNodeWithText(str(R.string.loan_payoff)).performScrollTo().assertIsNotEnabled()
    }

    private fun capture(name: String) {
        val f = seed()
        render { LoansScreen(f.store, onClose = {}, now = { now }, waitForNextDay = holdDay) }
        waitFor(str(R.string.loan_new))
        openLoan(f)
        waitFor(str(R.string.loan_schedule))
        rule.onNodeWithText(str(R.string.loan_back)).performScrollTo().performClick()
        waitFor(str(R.string.loan_title))
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
