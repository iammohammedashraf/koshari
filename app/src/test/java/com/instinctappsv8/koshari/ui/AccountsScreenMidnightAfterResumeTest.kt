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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-080: resuming shortly before Cairo midnight and then crossing it, with no further lifecycle
 * event, still has to move the row. A resume that refreshed the date but kept the wait counting from
 * before the day turned would pass the resume test and fail this one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class AccountsScreenMidnightAfterResumeTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    @Test
    fun the_row_follows_midnight_after_a_resume_with_no_further_lifecycle_event() {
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
        val card = AddAccount(store)("Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2027, 1, 1), Instant.now())
        AddCardPurchase(store)(card.id, "f", egp("3000"), LocalDate.of(2027, 1, 10), Instant.now())
        SettleCard(store)(card.id, bank.id, egp("1000"), LocalDate.of(2027, 3, 1), Instant.now())

        // 23:59 in Cairo on 28 February.
        var clock = Instant.parse("2027-02-28T21:59:00Z")
        val waits = AtomicInteger(0)

        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AccountsScreen(
                        repo = store,
                        now = { clock },
                        waitForNextDay = { millis ->
                            // The first wait belongs to the ticker the composition started with: it is
                            // parked so the row can be seen at 23:59. The wait the resumed ticker asks
                            // for is the minute to midnight, and taking it is what crosses the
                            // boundary, with no second lifecycle event.
                            when (waits.getAndIncrement()) {
                                0 -> awaitCancellation()
                                1 -> clock = clock.plusMillis(millis)
                                else -> awaitCancellation()
                            }
                        },
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("3,000", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        // Resume at 23:59, then let the wait run out. No second lifecycle event after this.
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("2,000", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
