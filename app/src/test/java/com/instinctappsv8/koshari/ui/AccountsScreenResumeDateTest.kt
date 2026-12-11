package com.instinctappsv8.koshari.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.Lifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddCardPurchase
import com.instinctappsv8.koshari.domain.SettleCard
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
 * D-080: a device that sleeps across Cairo midnight must not keep showing yesterday's figures.
 *
 * The midnight wait counts awake time, so on a real device the wait can finish long after the day
 * turned. Coming back to the screen re-reads the date, which is what this test drives: the clock
 * moves while the screen is stopped, and the list has to follow on resume.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class AccountsScreenResumeDateTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    @Test
    fun the_list_reads_the_date_again_when_the_screen_resumes() {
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
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2027, 1, 1), Instant.now())
        val card = AddAccount(
            store,
        )("Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2027, 1, 1), Instant.now())
        AddCardPurchase(store)(card.id, "f", egp("3000"), LocalDate.of(2027, 1, 10), Instant.now())
        // A payment that is in the ledger now but effective on 1 March.
        SettleCard(store)(card.id, bank.id, egp("1000"), LocalDate.of(2027, 3, 1), Instant.now())

        var clock = Instant.parse("2027-02-01T10:00:00Z")
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AccountsScreen(repo = store, now = { clock })
                }
            }
        }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("3,000", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        // The device sleeps through Cairo midnight and comes back on the day the payment lands.
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        clock = Instant.parse("2027-03-02T10:00:00Z")
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("2,000", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the row follows the date the user came back on",
            rule.onAllNodesWithText("2,000", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
