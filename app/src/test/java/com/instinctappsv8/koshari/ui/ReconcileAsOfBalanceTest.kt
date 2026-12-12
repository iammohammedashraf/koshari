package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-080 under D-039: the balance the reconcile screen shows is the one the adjustment will be
 * computed against, read as of the date the reconciliation is for. A payment or expense dated after
 * that day has not happened on it and must not move the figure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class ReconcileAsOfBalanceTest {

    @get:Rule
    val rule = createComposeRule()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    @Test
    fun the_balance_shown_is_the_one_as_of_the_reconciliation_date() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("adj", "Reconciliation", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 12, 1), Instant.now())
        // 300.00 spent on 20 January, after the day being reconciled.
        AddExpense(store)(cash.id, "f", egp("300"), LocalDate.of(2027, 1, 20), Instant.now())

        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ReconcileScreen(
                        repo = store,
                        onSaved = {},
                        onCancel = {},
                        initialDate = LocalDate.of(2027, 1, 5),
                    )
                }
            }
        }

        // 1,000.00 on 5 January, not the 700.00 the all-event balance holds.
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("1,000", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the all-event figure must not be the one shown",
            rule.onAllNodesWithText("700", substring = true).fetchSemanticsNodes().isEmpty(),
        )
    }
}
