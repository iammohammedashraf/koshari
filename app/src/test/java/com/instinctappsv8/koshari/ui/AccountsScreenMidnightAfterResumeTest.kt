package com.instinctappsv8.koshari.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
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

        // 23:58 in Cairo on 28 February, so the wait the screen starts with is two minutes and the
        // one the resumed ticker should ask for is one: a duration carried over from before the
        // resume is a different number, not the same one.
        var clock = Instant.parse("2027-02-28T21:58:00Z")
        // Every wait the screen asks for, in order, so the one the resumed ticker asks for can be
        // read before it is taken.
        val waits = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val crossMidnight = CompletableDeferred<Unit>()

        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AccountsScreen(
                        repo = store,
                        now = { clock },
                        waitForNextDay = { millis ->
                            // The first wait belongs to the ticker the composition started with: it is
                            // parked so the row can be seen at 23:59. The wait the resumed ticker asks
                            // for is recorded and held open, so the test can read it before taking it
                            // and then let it cross the boundary with no second lifecycle event.
                            waits += millis
                            when (waits.size) {
                                1 -> awaitCancellation()
                                2 -> {
                                    crossMidnight.await()
                                    clock = clock.plusMillis(millis)
                                }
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

        assertEquals("the screen starts two minutes before Cairo midnight", 120_000L, waits[0])

        // The minute passes while the screen is away, so the wait it would resume with is not the
        // wait it started with.
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        clock = Instant.parse("2027-02-28T21:59:00Z")
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        // The resumed ticker must ask for the minute to Cairo midnight, not reuse the two minutes it
        // started with: a stale wait would still reach the new day here, so the duration itself has
        // to be checked before it is taken.
        rule.waitUntil(timeoutMillis = 10_000) { waits.size >= 2 }
        assertEquals(
            "the resumed ticker recomputes the wait instead of reusing the one it started with",
            60_000L,
            waits[1],
        )

        // Then let the wait run out. No second lifecycle event after this.
        crossMidnight.complete(Unit)
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("2,000", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * D-080: a form opened before Cairo midnight and submitted after it posts on the new day. The
     * form takes its date from the list, so a form that kept the date it was opened with would post
     * an opening balance dated yesterday, and posted events cannot be edited.
     */
    @Test
    fun a_form_opened_before_midnight_posts_on_the_day_it_is_submitted() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))

        // 23:59 in Cairo on 28 February.
        var clock = Instant.parse("2027-02-28T21:59:00Z")
        val waits = AtomicInteger(0)
        val crossMidnight = CompletableDeferred<Unit>()

        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AccountsScreen(
                        repo = store,
                        now = { clock },
                        waitForNextDay = { millis ->
                            when (waits.getAndIncrement()) {
                                // The first wait is the minute to midnight, and it is held open so
                                // the form can be opened before the day turns.
                                0 -> {
                                    crossMidnight.await()
                                    clock = clock.plusMillis(millis)
                                }
                                else -> awaitCancellation()
                            }
                        },
                    )
                }
            }
        }
        // The list reads the ledger off the main thread, so the chips are drawn before it answers and
        // the list's own empty line is inserted above them when it does: the chip moves 72px down.
        // A tap computed in the earlier composition is dispatched at a position the chip no longer
        // holds and lands on the list instead, so the form never opens. Wait for the state the chip is
        // meant to be tapped in, which is the same rule the account-list test follows (issue 299).
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(rule.activity.getString(com.instinctappsv8.koshari.R.string.accounts_empty))
                .fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithText(rule.activity.getString(com.instinctappsv8.koshari.R.string.add_account_action)).performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(rule.activity.getString(com.instinctappsv8.koshari.R.string.add_account_title))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val fields = rule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Cash")
        fields[1].performTextInput("500")
        rule.waitForIdle()

        // Midnight passes with the form open, and only then is it submitted.
        crossMidnight.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithText(rule.activity.getString(com.instinctappsv8.koshari.R.string.account_add)).performClick()

        rule.waitUntil(timeoutMillis = 10_000) {
            store.readStored().accounts.values.any { it.name == "Cash" }
        }
        assertEquals(
            "the opening event is dated the day it was submitted, not the day the form opened",
            LocalDate.of(2027, 3, 1),
            store.readStored().events.single().effectiveDate,
        )
    }
}
