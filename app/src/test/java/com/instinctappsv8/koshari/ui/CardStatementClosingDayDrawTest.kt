package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.SetStatementMinimum
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * D-044: what the statement screen actually draws on the closing day, in both languages.
 *
 * These assert the composed screen rather than a helper: on the closing day the Issue statement
 * action is not on the screen, and the date the statement can first be issued is. On any other
 * day the action is there and the notice is not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardStatementClosingDayDrawTest {

    @get:Rule
    val compose = createComposeRule()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    /** A card with statement day 15 and two January purchases; the January statement stays a draft. */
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
        AddExpense(store)(card.id, "f", egp("2500"), LocalDate.of(2027, 1, 10), t)
        SetStatementMinimum(store)(card.id, LocalDate.of(2027, 1, 15), egp("375.50"), 501L)
        return store
    }

    /** The date the screen should print, formatted the way the screen formats dates. */
    private fun nextDateText(date: LocalDate): String {
        val context: Context = ApplicationProvider.getApplicationContext()
        val locale = context.resources.configuration.locales[0]
        return DateTimeFormatter.ofPattern("d MMM yyyy", locale).format(date)
    }

    private fun draw(today: LocalDate) {
        val store = store()
        compose.setContent {
            MaterialTheme {
                Surface { CardStatementScreen(repo = store, today = today) }
            }
        }
    }

    private fun waitForText(text: String) {
        compose.waitUntil(20_000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    @Config(qualifiers = "en-rGB")
    fun theClosingDayDrawsTheNextDateAndNoIssueActionInEnglish() {
        draw(LocalDate.of(2027, 1, 15))
        waitForText(nextDateText(LocalDate.of(2027, 1, 16)))
        compose.onNodeWithText(nextDateText(LocalDate.of(2027, 1, 16)), substring = true).assertIsDisplayed()
        val issueLabel = ApplicationProvider.getApplicationContext<Context>().getString(R.string.statement_issue_action)
        compose.onNodeWithText(issueLabel).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "ar")
    fun theClosingDayDrawsTheNextDateAndNoIssueActionInArabic() {
        draw(LocalDate.of(2027, 1, 15))
        waitForText(nextDateText(LocalDate.of(2027, 1, 16)))
        compose.onNodeWithText(nextDateText(LocalDate.of(2027, 1, 16)), substring = true).assertIsDisplayed()
        val issueLabel = ApplicationProvider.getApplicationContext<Context>().getString(R.string.statement_issue_action)
        compose.onNodeWithText(issueLabel).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-rGB")
    fun anOrdinaryDayDrawsTheIssueAction() {
        draw(LocalDate.of(2027, 1, 20))
        val issueLabel = ApplicationProvider.getApplicationContext<Context>().getString(R.string.statement_issue_action)
        waitForText(issueLabel)
        // The action sits below the statement rows, past the fold of the test viewport, so its
        // presence in the composed screen is what this asserts; the closing-day tests above prove
        // the notice itself is drawn where a person can see it.
        compose.onNodeWithText(issueLabel).assertExists()
        compose.onNodeWithText(nextDateText(LocalDate.of(2027, 1, 16)), substring = true).assertDoesNotExist()
    }
}
