package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.loadAsOfWithPending
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.disburseLoan
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.LoanInterest
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Issue 434: a reconcile must not be computed from a balance the app knows is incomplete. When the
 * due-interest catch-up is refused by the ledger, the read reports which account is short by it, the
 * screen refuses to reconcile that account, and no adjustment is posted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class ReconcileInterestPendingTest {

    @get:Rule
    val rule = createComposeRule()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val today = LocalDate.of(2027, 1, 10)

    /**
     * A card with a loan whose first row came due before [today], and a repository that refuses every
     * loan save - which is the interest catch-up. The store's own writes still work, so the only
     * thing failing is the recognition.
     */
    private fun seeded(): Pair<LedgerStore, String> {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("i", "Interest", CategoryKind.EXPENSE),
                Category("adj", "Reconciliation", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("5000"), "o", LocalDate.of(2026, 12, 1), Instant.now())
        val card = AddAccount(store)("Card", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), Instant.now())
        val ledger = store.readStored()
        // The accounts were saved above, so the ledger already holds their opening events: the
        // disbursal is saved from the watermark they leave, not from the start of the trail.
        val watermark = ledger.events.size - 1
        val loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = "i",
            principal = egp("1000"), interest = LoanInterest.Fixed(egp("120")),
            timing = InterestTiming.SPREAD_EVENLY, count = 12,
            firstDueDate = LocalDate.of(2027, 1, 1), date = LocalDate.of(2026, 12, 1),
            createdAt = Instant.now(),
        )
        store.savePosting(ledger, fromSeqExclusive = watermark)
        store.saveLoan(loan)
        return store to card.id
    }

    /** The repository as the screen sees it when the ledger refuses the catch-up. */
    private fun refusing(store: LedgerStore): LedgerRepository = object : LedgerRepository by store {
        override fun savePostingWithLoan(
            ledger: Ledger,
            fromSeqExclusive: Int,
            loan: Loan,
            expectedVersion: Int?,
        ) {
            throw IllegalStateException("the ledger refused the interest")
        }
    }

    private fun adjustments(store: LedgerStore) =
        store.readStored().events.count { it.note == "Reconciliation" }

    @Test
    fun a_failed_catch_up_is_reported_for_its_account_and_posts_no_adjustment() {
        val (store, cardId) = seeded()
        val repo = refusing(store)

        // The read says which account it could not catch up, instead of answering as though it had.
        val asOf = repo.loadAsOfWithPending(today)
        assertTrue("the card is the account that is short by the interest", cardId in asOf.interestPendingOn)

        // A reconcile of that account is refused rather than computed from the short figure.
        val outcome = ReconcileFlow.submit(
            repo,
            ReconcileForm(
                accountId = cardId,
                realBalanceText = "-1500",
                reasonCategoryId = "adj",
                date = today,
                reason = "Counted the card statement",
            ),
            Instant.now(),
        )
        assertTrue("refused, not adjusted: $outcome", outcome is ReconcileOutcome.Refused)
        assertEquals(
            listOf(ReconcileError.INTEREST_PENDING),
            (outcome as ReconcileOutcome.Refused).errors,
        )
        // Nothing was posted: the account is left exactly as it was for when the interest can land.
        assertEquals(0, adjustments(store))
    }

    @Test
    fun the_screen_refuses_the_account_whose_catch_up_failed() {
        val (store, cardId) = seeded()
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ReconcileScreen(repo = refusing(store), onSaved = {}, onCancel = {}, initialDate = today)
                }
            }
        }
        // The card is the only account with a figure on this date, so the screen selects it.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Card", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(hasText("The real figure") and hasSetTextAction()).performTextInput("-1500")
        rule.onNode(hasText("Reason") and hasSetTextAction()).performTextInput("Counted the card statement")
        // Save is closed for this account, so nothing can be submitted against the short balance.
        rule.onNodeWithText("Save").assertIsNotEnabled()
        assertEquals(0, adjustments(store))
    }
}
