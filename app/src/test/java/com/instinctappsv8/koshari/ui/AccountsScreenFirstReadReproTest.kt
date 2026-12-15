package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TEMPORARY reproduction harness for issue 299. Not part of the fix; deleted before review.
 *
 * The account list reads the ledger on Dispatchers.IO, so the chips are drawn in a composition that
 * has no rows yet, and the list's own empty line is inserted above them when the read lands. These
 * tests report where the chip is, where a tap taken before the read lands, and what the screen looks
 * like when the add-account form does not open.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class AccountsScreenFirstReadReproTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        return s
    }

    private fun render(repo: LedgerRepository) {
        val now = Instant.parse("2027-01-01T21:30:00Z")
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AccountsScreen(repo = repo, now = { now })
                }
            }
        }
    }

    private fun formOpen(): Boolean =
        rule.onAllNodesWithText(ctx.getString(R.string.add_account_title)).fetchSemanticsNodes().isNotEmpty()

    private fun loadedList(): Boolean =
        rule.onAllNodesWithText(ctx.getString(R.string.accounts_empty)).fetchSemanticsNodes().isNotEmpty()

    /** A repository whose first read does not answer until the test says so. */
    private fun heldRead(store: LedgerStore, gate: CountDownLatch): LedgerRepository =
        object : LedgerRepository by store {
            override fun load(): Ledger {
                gate.await(10, TimeUnit.SECONDS)
                return store.load()
            }
        }

    /**
     * Where the chip is before the read lands, and where a tap taken at that position goes once the
     * list has drawn its empty line above the chips.
     */
    @Test
    fun a_tap_at_the_position_the_chip_held_before_the_read_lands_on_the_list_instead() {
        val store = store()
        val gate = CountDownLatch(1)
        render(heldRead(store, gate))

        val before = rule.onNodeWithText(ctx.getString(R.string.add_account_action))
            .fetchSemanticsNode().boundsInRoot.center
        gate.countDown()
        rule.waitUntil(timeoutMillis = 10_000) { loadedList() }
        val after = rule.onNodeWithText(ctx.getString(R.string.add_account_action))
            .fetchSemanticsNode().boundsInRoot.center
        println("REPRO chip centre before the read: $before; after the read: $after")

        // The tap the failing test takes: the position comes from the composition it was taken in.
        rule.onRoot().performTouchInput { click(before) }
        rule.waitForIdle()
        println("REPRO tap at the pre-read position opened the form: ${formOpen()}")
        assertTrue("the chip did not move when the list read the ledger", before != after)
        assertFalse("a tap at the position the chip held before the read opened the form", formOpen())

        // And the chip itself works, at the position it holds now.
        rule.onNodeWithText(ctx.getString(R.string.add_account_action)).performClick()
        rule.waitForIdle()
        println("REPRO tap at the current position opened the form: ${formOpen()}")
        assertTrue("the chip did not open the form even at its current position", formOpen())
    }

    /**
     * The failing test's own sequence, with no gate: tap the chip in the composition the screen is
     * first drawn in, then wait for the form. On a loaded runner the read lands late, so this is the
     * shape the CI failure takes.
     */
    @Test
    fun the_sequence_the_failing_test_takes() {
        val store = store()
        render(store)
        rule.onNodeWithText(ctx.getString(R.string.add_account_action)).performClick()
        try {
            rule.waitUntil(timeoutMillis = 10_000) { formOpen() }
            println("REPRO the form opened")
        } catch (failed: Throwable) {
            println("REPRO the form never opened; the list had read the ledger: ${loadedList()}")
            println("REPRO tree follows")
            println(rule.onRoot().printToString())
            throw failed
        }
    }
}
