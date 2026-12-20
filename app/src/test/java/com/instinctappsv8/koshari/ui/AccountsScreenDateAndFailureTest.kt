package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.ledger.CategoryKind
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-080 at the account list: a read that cannot be computed says so, and the date the list reads is
 * the date the add form posts with.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class AccountsScreenDateAndFailureTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val deviceZone: TimeZone = TimeZone.getDefault()

    @Before
    fun useTokyo() {
        // A device whose own date is a day ahead of Cairo's at the fixed instant below.
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
    }

    @After
    fun restoreZone() {
        TimeZone.setDefault(deviceZone)
    }

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        return s
    }

    private fun render(repo: LedgerRepository, now: Instant = Instant.parse("2027-01-01T21:30:00Z")) {
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AccountsScreen(repo = repo, now = { now })
                }
            }
        }
    }

    /**
     * D-080: the rows are computed now rather than read from a cache, so a balance that cannot be
     * computed is a state the page has to name. Before the containment it left an empty list, which
     * reads as "you have no accounts".
     */
    @Test
    fun a_read_that_fails_says_so_and_clears_when_it_succeeds() {
        val store = store()
        // An account is on the books, so a read that answers has a row to draw: clearing the message
        // without the row would otherwise look the same as an account list with nothing in it.
        AddAccount(store)(
            "Cash", AccountKind.CASH, Money.ofMajor("1000", Currency.EGP), "o",
            LocalDate.of(2027, 1, 1), Instant.now(),
        )
        var failing = true
        val repo = object : LedgerRepository by store {
            override fun readStored() = if (failing) throw IllegalStateException("storage is unavailable") else store.readStored()
        }

        render(repo)

        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.accounts_read_failed)).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "an empty list must not be shown as if there were no accounts",
            rule.onAllNodesWithText(ctx.getString(R.string.accounts_empty)).fetchSemanticsNodes().isEmpty(),
        )

        // The next read answers: the line goes and the list draws.
        failing = false
        // The archived chip is one of the effect's keys, so toggling it twice reloads the list and
        // leaves the filter where it started, which is the state the empty message belongs to.
        rule.onNodeWithText(ctx.getString(R.string.accounts_show_archived)).performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.accounts_read_failed)).fetchSemanticsNodes().isEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.accounts_show_archived)).performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("Cash", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the account the store holds is drawn once the read works",
            rule.onAllNodesWithText("1,000", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "an account list with an account in it must not say there are none",
            rule.onAllNodesWithText(ctx.getString(R.string.accounts_empty)).fetchSemanticsNodes().isEmpty(),
        )
    }

    /**
     * D-080: the form's opening date is the list's Cairo date. At 21:30 UTC on 1 January it is
     * 22:30 in Cairo and already 2 January in Tokyo, so a form defaulting to the device's date posts
     * an opening balance the list then reads as zero until the next day.
     */
    @Test
    fun an_account_created_here_is_opened_on_the_cairo_date() {
        val store = store()
        render(store)

        // The list reads the ledger off the main thread, so the chips are drawn in a composition that
        // has no rows in it yet, and the list's own empty line is inserted above them when the read
        // lands. A tap that spans that insertion is cancelled with the row it started on, and the
        // form below never opens: that is the ComposeTimeoutException this test kept failing with
        // (issue 299), and it never resolves however long the wait is. So the tap is taken in the
        // state it is meant to be taken in, once the list has read the ledger.
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.accounts_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.add_account_action)).performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.add_account_title)).fetchSemanticsNodes().isNotEmpty()
        }
        val fields = rule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("Cash")
        fields[1].performTextInput("500")
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.account_add)).performClick()

        // The form closing is what makes the next wait mean the row rather than the field the name
        // was typed into.
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.add_account_title)).fetchSemanticsNodes().isEmpty()
        }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("Cash", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        val ledger = store.readStored()
        val cash = ledger.accounts.values.first { it.name == "Cash" }
        val opening = ledger.events.single()
        assertEquals(
            "the opening event is dated the Cairo day, not the Tokyo one",
            LocalDate.of(2027, 1, 1),
            opening.effectiveDate,
        )
        assertEquals(Money.ofMajor("500", Currency.EGP), ledger.balanceOf(cash.id))
        // And the row shows the money, rather than a zero dated tomorrow.
        assertTrue(
            "the new account's balance is on the row",
            rule.onAllNodesWithText("500", substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
