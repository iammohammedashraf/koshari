package com.instinctappsv8.koshari.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-102: Back leaves the summary for the screen it was opened from, the same way the Close button
 * does. Without a BackHandler the route stayed open and Back left the app instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SummaryBackTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `back closes the summary`() {
        val now = Instant.parse("2026-12-15T09:00:00Z")
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, Money.ofMajor("1000", Currency.EGP), "o",
            LocalDate.of(2026, 1, 1), now.minusSeconds(900),
        )
        AddExpense(store)(cash.id, "f", Money.ofMajor("20", Currency.EGP), LocalDate.of(2026, 12, 4), now.minusSeconds(600), "Lunch")

        var closed = 0
        rule.setContent {
            Surface {
                SummaryScreen(repo = store, onClose = { closed++ }, today = { LocalDate.of(2026, 12, 15) })
            }
        }
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals("Back closes the summary the way the Close button does", 1, closed)
    }
}
