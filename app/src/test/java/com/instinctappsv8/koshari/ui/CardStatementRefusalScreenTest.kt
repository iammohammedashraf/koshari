package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.IssuedStatement
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * DIR-08: the refusal the store raises when the ledger has moved under the amount being issued has
 * to reach the person as a sentence on the statement screen, with nothing saved. The data test
 * covers the refusal itself; this one covers the path the claim is about, which is the screen.
 *
 * The race itself cannot be produced from the screen (the store reads the ledger and writes the
 * snapshot inside one transaction), so the repository is the real store with one method replaced:
 * saveIssuedStatement raises the same IllegalArgumentException the store raises. Everything else,
 * including the ledger read the screen and IssueStatement do, is the real implementation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardStatementRefusalScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    private val closing = LocalDate.of(2027, 1, 15)

    /** The refusal the store raises, word for word, so the screen is asserted against it. */
    private val refusal =
        "the ledger moved between reading the statement amount and storing it " +
            "(EGP 250.00 owed at closing, EGP 260.00 read); issue the statement again"

    /** A card whose statement day is the 15th, with one purchase inside the January cycle. */
    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(store)(
            "Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )
        AddExpense(store)(card.id, "f", egp("250"), LocalDate.of(2027, 1, 10), t)
        return store
    }

    private fun cardId(store: LedgerStore): String =
        store.readStored().accounts.values.first { it.statementDay != null }.id

    /** The real store, with only the statement write replaced by the store's own refusal. */
    private class RefusingRepository(
        private val inner: LedgerRepository,
        private val message: String,
    ) : LedgerRepository by inner {
        override fun saveIssuedStatement(statement: IssuedStatement) {
            throw IllegalArgumentException(message)
        }
    }

    @Test
    fun theRefusalIsDrawnOnTheScreenAndNoStatementIsStored() {
        val store = store()
        val id = cardId(store)
        val repo = RefusingRepository(store, refusal)

        rule.setContent {
            MaterialTheme {
                Surface {
                    CardStatementScreen(repo = repo, today = LocalDate.of(2027, 1, 20))
                }
            }
        }
        val issue = ctx.getString(R.string.statement_issue_action)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(issue).fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithText(issue).performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(refusal).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(refusal).performScrollTo().assertIsDisplayed()

        assertNull(store.loadIssuedStatement(id, closing))
    }
}
