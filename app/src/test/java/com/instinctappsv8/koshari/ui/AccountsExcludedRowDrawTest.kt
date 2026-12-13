package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.SetAccountExcluded
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-006 (D-047): the account list draws the excluded account with the tag that says its balance is
 * not in the totals.
 *
 * A builder test can see the flag on the row but not what the row draws, and the ruling asks for a
 * clear indicator, so the assertion here is on the text the screen actually composed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountsExcludedRowDrawTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h400dp-xxhdpi")
    fun `an excluded account draws the tag that says it is out of the totals`() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val bank = AddAccount(store)(
            "CIB", AccountKind.BANK, egp("1000.00"), "o",
            LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T08:00:00Z"),
        )
        SetAccountExcluded(store)(bank.id, true)

        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountsScreen(repo = store)
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("CIB").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithText("CIB").assertIsDisplayed()
        rule.onNode(hasText(ctx.getString(R.string.accounts_excluded_tag), substring = true))
            .assertIsDisplayed()
    }
}
