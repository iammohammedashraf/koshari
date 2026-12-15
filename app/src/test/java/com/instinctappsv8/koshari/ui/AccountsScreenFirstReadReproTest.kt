package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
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
 * two tests hold the read open, take the tap of the "add account" chip across that insertion, and
 * report whether the form opens.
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

    /** A repository whose first read does not answer until the test says so. */
    private fun heldRead(store: LedgerStore, gate: CountDownLatch): LedgerRepository =
        object : LedgerRepository by store {
            override fun load(): Ledger {
                gate.await(10, TimeUnit.SECONDS)
                return store.load()
            }
        }

    /**
     * The tap is taken while the first read is still in flight and released after it lands, so the
     * chip moves between the pointer going down and coming up. This is the shape the failing test
     * takes: it clicks the chip in the same frame the list is drawn, with nothing waited on.
     */
    @Test
    fun a_tap_taken_across_the_first_read_is_lost() {
        val store = store()
        val gate = CountDownLatch(1)
        render(heldRead(store, gate))

        val chip = rule.onNodeWithText(ctx.getString(R.string.add_account_action))
        chip.performTouchInput { down(center) }
        gate.countDown()
        rule.waitForIdle()
        chip.performTouchInput { up() }
        rule.waitForIdle()

        println("REPRO tap spanning the first read: form open = ${formOpen()}")
        println(
            "REPRO empty line present = " +
                rule.onAllNodesWithText(ctx.getString(R.string.accounts_empty)).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    /** The same tap, taken once the list has read the ledger: the state the chip is meant to be in. */
    @Test
    fun a_tap_taken_after_the_first_read_lands() {
        val store = store()
        val gate = CountDownLatch(1)
        render(heldRead(store, gate))
        gate.countDown()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.accounts_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.add_account_action)).performClick()
        rule.waitForIdle()
        println("REPRO tap after the first read: form open = ${formOpen()}")
    }
}
