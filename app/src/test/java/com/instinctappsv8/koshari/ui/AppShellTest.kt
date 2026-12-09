package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.DeleteTransaction
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.ListTrash
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-125 at the shell: a first run shows the onboarding and nothing else, and a finished one shows
 * the app. Without this the gate could exist in the screen and still be bypassed by the shell.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class AppShellTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun repo(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        return LedgerStore(db)
    }

    private fun store(onboardingDone: Boolean): PrefsSettingsStore {
        val s = PrefsSettingsStore(ctx, "test-" + UUID.randomUUID())
        if (onboardingDone) s.finishOnboarding()
        return s
    }

    private fun render(onboardingDone: Boolean) {
        val s = store(onboardingDone)
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KoshariApp(
                        repo = repo(),
                        defaultCashAccountName = ctx.getString(R.string.default_cash_account),
                        defaultCategoryNames = DefaultCategoryNames.resolver(ctx),
                        settingsStore = s,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    /**
     * D-048: the 90-day window is a rule about what the app keeps. A launch sweeps the expired trash
     * whether or not anyone opens the Trash screen, so an entry past its window cannot sit in the
     * store, and in a backup, for as long as the app is never taken to that screen.
     */
    @Test
    fun an_expired_trash_entry_is_purged_at_launch() {
        val repo = repo()
        repo.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(repo)(
            "Cash", AccountKind.CASH, Money.ofMajor("1000", Currency.EGP), "o", LocalDate.now(), Instant.now(),
        )
        val spent = AddExpense(repo)(cash.id, "f", Money.ofMajor("250", Currency.EGP), LocalDate.now(), Instant.now())
        // Deleted 91 days ago: one day past the window.
        DeleteTransaction(repo)(spent.id, LocalDate.now().minusDays(91), Instant.now().minus(91L, ChronoUnit.DAYS))
        assertEquals(1, ListTrash(repo)().size)
        val eventsBefore = repo.load().events.size

        val s = store(onboardingDone = true)
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KoshariApp(
                        repo = repo,
                        defaultCashAccountName = ctx.getString(R.string.default_cash_account),
                        defaultCategoryNames = DefaultCategoryNames.resolver(ctx),
                        settingsStore = s,
                    )
                }
            }
        }

        rule.waitUntil(timeoutMillis = 5_000) { ListTrash(repo)().isEmpty() }
        // Only the trash entry went. The delete's reversal still stands, so the account reads what
        // it read before the expense was ever posted, and the ledger's event count is untouched.
        assertEquals(emptyList<String>(), ListTrash(repo)().map { it.id })
        assertEquals(Money.ofMajor("1000", Currency.EGP), repo.load().balanceOf(cash.id))
        assertEquals(eventsBefore, repo.load().events.size)
    }

    /**
     * A sweep that cannot finish must not take the app down: the entries stay where they are and the
     * app still draws. The next start, or the Trash screen, sweeps again.
     */
    @Test
    fun a_launch_sweep_that_fails_leaves_the_app_standing() {
        val store = repo()
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(store)(
            "Cash", AccountKind.CASH, Money.ofMajor("1000", Currency.EGP), "o", LocalDate.now(), Instant.now(),
        )
        val spent = AddExpense(store)(cash.id, "f", Money.ofMajor("250", Currency.EGP), LocalDate.now(), Instant.now())
        DeleteTransaction(store)(spent.id, LocalDate.now().minusDays(91), Instant.now().minus(91L, ChronoUnit.DAYS))
        val repo = object : LedgerRepository by store {
            override fun deleteTrashEntry(trashId: String) = throw IllegalStateException("storage is unavailable")
        }

        val s = store(onboardingDone = true)
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KoshariApp(
                        repo = repo,
                        defaultCashAccountName = ctx.getString(R.string.default_cash_account),
                        defaultCategoryNames = DefaultCategoryNames.resolver(ctx),
                        settingsStore = s,
                    )
                }
            }
        }
        rule.waitForIdle()

        // The app drew, and the entry it could not purge is still there for the next attempt.
        rule.onNodeWithText(ctx.getString(R.string.nav_statements)).assertExists()
        assertEquals(1, ListTrash(store)().size)
    }

    @Test
    fun a_first_run_shows_the_onboarding_instead_of_the_app() {
        render(onboardingDone = false)
        rule.onNodeWithText(ctx.getString(R.string.onboarding_title)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.nav_statements)).assertDoesNotExist()
    }

    @Test
    fun a_finished_onboarding_shows_the_app() {
        render(onboardingDone = true)
        rule.onNodeWithText(ctx.getString(R.string.onboarding_title)).assertDoesNotExist()
        rule.onNodeWithText(ctx.getString(R.string.nav_statements)).assertExists()
    }

    /**
     * D-037's seed runs after onboarding, so a first run holds no categories while the onboarding is
     * on screen and the full set once it is finished. Seeded before onboarding, as it was, this test
     * fails on the first assertion: the categories would already be in the ledger.
     */
    @Test
    fun the_default_categories_are_seeded_only_once_the_onboarding_finishes() {
        val repo = repo()
        val s = store(onboardingDone = false)
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KoshariApp(
                        repo = repo,
                        defaultCashAccountName = ctx.getString(R.string.default_cash_account),
                        defaultCategoryNames = DefaultCategoryNames.resolver(ctx),
                        settingsStore = s,
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.onboarding_title)).assertExists()
        assertTrue(
            "nothing may be seeded while the onboarding is still on screen",
            repo.load().categories.isEmpty(),
        )

        s.finishOnboarding()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { repo.load().categories.size == 17 }
        assertEquals(17, repo.load().categories.size)
    }
}
