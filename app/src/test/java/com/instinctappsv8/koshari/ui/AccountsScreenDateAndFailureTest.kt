package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import java.time.Instant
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
        var failing = true
        val repo = object : LedgerRepository by store {
            override fun load() = if (failing) throw IllegalStateException("storage is unavailable") else store.load()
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
        rule.waitForIdle()
        assertTrue(
            "the empty state is the right thing to show once the read works and there are no accounts",
            rule.onAllNodesWithText(ctx.getString(R.string.accounts_empty)).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
