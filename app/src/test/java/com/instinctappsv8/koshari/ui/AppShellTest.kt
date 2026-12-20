package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.instinctappsv8.koshari.ledger.TrashEntry
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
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
     * store, and in a backup, for as long as the app is never taken to that screen. The launch holds
     * an entry inside its window as well: the sweep is the window, not a flush of whatever it finds.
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
        val recent = AddExpense(repo)(cash.id, "f", Money.ofMajor("100", Currency.EGP), LocalDate.now(), Instant.now())
        // One entry past the window and one well inside it: the sweep has to tell them apart, and a
        // test with only an expired entry passes a sweep that purges everything it finds.
        DeleteTransaction(repo)(spent.id, LocalDate.now().minusDays(91), Instant.now().minus(91L, ChronoUnit.DAYS))
        val kept = DeleteTransaction(repo)(
            recent.id, LocalDate.now().minusDays(10), Instant.now().minus(10L, ChronoUnit.DAYS),
        )
        assertEquals(2, ListTrash(repo)().size)
        // The ids, not only the count: two different events with the same net effect would satisfy a
        // count, and the claim is that the purge leaves the original and its reversal exactly where
        // they are.
        val eventsBefore = repo.readStored().events.map { it.id }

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

        // The expired entry goes and the one inside its window stays, restorable: the sweep is a
        // window, not a flush.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS, conditionDescription = "the trash holds only the kept entry") {
            ListTrash(repo)().map { it.id } == listOf(kept.id)
        }
        assertEquals(listOf(kept.id), ListTrash(repo)().map { it.id })
        // Only the trash entry went. The delete's reversal still stands, so the account reads what
        // it read before the expense was ever posted, and the ledger still holds the same events.
        // Both expenses are deleted, so both reversals stand and the account reads what it read
        // before either was posted. The purge removes recoverability metadata and moves no money.
        assertEquals(Money.ofMajor("1000", Currency.EGP), repo.readStored().balanceOf(cash.id))
        assertEquals(eventsBefore, repo.readStored().events.map { it.id })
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

        // The failure is raised by the sweep's own first read. A throw from deleteTrashEntry would be
        // swallowed inside PurgeExpiredTrash, which tolerates losing that race by design, so it would
        // prove nothing about the launch wrapper. Only the first read fails, so the retry at the end
        // runs against a store that answers.
        val reads = AtomicInteger(0)
        val repo = object : LedgerRepository by store {
            override fun loadTrash(): List<TrashEntry> {
                if (reads.getAndIncrement() == 0) throw IllegalStateException("storage is unavailable")
                return store.loadTrash()
            }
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

        // The failing read was reached and awaited before the app was judged to be standing: remove
        // the launch containment and this exception takes the composition down instead.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS, conditionDescription = "the shell has read the ledger") {
            reads.get() >= 1
        }
        rule.waitForIdle()

        // The app drew, and the entry it could not purge is still there for the next attempt.
        rule.onNodeWithText(ctx.getString(R.string.nav_statements)).assertExists()
        assertEquals(1, ListTrash(store)().size)

        // The next sweep is the one the Trash screen runs on open, against a store that now answers.
        rule.onNode(hasText(ctx.getString(R.string.nav_accounts)) and isSelectable()).performClick()
        rule.onNodeWithText(ctx.getString(R.string.settings_open)).performClick()
        rule.onNodeWithText(ctx.getString(R.string.trash_open)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS, conditionDescription = "the Trash screen's sweep empties the expired trash") {
            ListTrash(store)().isEmpty()
        }
        // 206: on the v2 rule the store read finishing is not the frame that draws its result, so the
        // empty state is waited for rather than assumed to be on screen the instant the store is empty.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS, conditionDescription = "the Trash screen draws its empty state") {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.trash_empty)).assertExists()
    }

    /**
     * D-048: the launch sweep reports a failure instead of vanishing.
     *
     * The sweep at launch is the one path where an entry past its window can sit in the store, and
     * in the next export, until the app is started again. Before this, a failure there looked
     * exactly like a clean sweep: the reason was dropped by the wrapper and nothing anywhere said
     * the entries were still there. The shell now hands the reason to its caller.
     */
    @Test
    fun a_launch_sweep_that_fails_reports_why() {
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

        // The sweep's own first read is what fails, so the failure comes out of PurgeExpiredTrash
        // rather than from the removal it tolerates losing.
        val failing = object : LedgerRepository by store {
            override fun loadTrash(): List<TrashEntry> = throw IllegalStateException("storage is unavailable")
        }
        val reported = AtomicReference<Throwable?>(null)

        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PurgeExpiredTrashOnLaunch(failing) { reported.set(it) }
                }
            }
        }

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS, conditionDescription = "the failed sweep is reported") {
            reported.get() != null
        }

        // The reason survives to the caller, and it is the sweep's own failure rather than a
        // stand-in: the message is the one the store raised.
        assertEquals("storage is unavailable", reported.get()?.message)
        // Reported, not retried into silence: the entry the sweep could not reach is still there.
        assertEquals(1, ListTrash(store)().size)
    }

    /**
     * D-048: a cancelled sweep is the composition ending, not a failed sweep.
     *
     * The launch sweep is keyed to the store, so it is cancelled whenever the screen goes away or a
     * restore replaces the ledger under it. Reporting that would put a failure in the log for the
     * normal end of a composition, and every adopted ledger would look broken.
     */
    @Test
    fun a_cancelled_launch_sweep_is_not_reported_as_a_failure() {
        val store = repo()
        val reads = AtomicInteger(0)
        val cancelling = object : LedgerRepository by store {
            override fun loadTrash(): List<TrashEntry> {
                reads.getAndIncrement()
                throw CancellationException("the composition went away")
            }
        }
        val reported = AtomicReference<Throwable?>(null)

        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PurgeExpiredTrashOnLaunch(cancelling) { reported.set(it) }
                }
            }
        }

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS, conditionDescription = "the sweep has read the trash") {
            reads.get() >= 1
        }
        rule.waitForIdle()

        // The cancellation was not turned into a report, and it did not take the composition down.
        assertNull(reported.get())
    }

    /**
     * D-048: a cancelled sweep propagates out of the sweep itself.
     *
     * The composable cannot show this: a cancelled effect ends whether the exception is rethrown or
     * swallowed, so asserting on the caller alone would pass with the rethrow deleted. Calling the
     * sweep directly makes the difference observable, and it is the difference that matters, because
     * a swallowed cancellation is a coroutine that carries on after it was told to stop.
     */
    @Test
    fun a_cancelled_sweep_propagates_instead_of_being_swallowed() = runBlocking {
        val store = repo()
        val cancelling = object : LedgerRepository by store {
            override fun loadTrash(): List<TrashEntry> = throw CancellationException("the composition went away")
        }
        val reported = AtomicReference<Throwable?>(null)

        val outcome = runCatching { sweepExpiredTrash(cancelling) { reported.set(it) } }

        assertTrue(
            "the cancellation must come out of the sweep, not be absorbed by it",
            outcome.exceptionOrNull() is CancellationException,
        )
        assertNull("a cancellation is not a failure to report", reported.get())
    }

    /**
     * D-048: a restored ledger is a different store and arrives with its own trash rows. Adopting it
     * must sweep it, or an entry already past its window comes back with the backup and can be
     * copied into the next export before anything else runs.
     */
    @Test
    fun a_replacement_ledger_is_swept_when_it_is_adopted() {
        val restored = repo()
        restored.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(restored)(
            "Cash", AccountKind.CASH, Money.ofMajor("1000", Currency.EGP), "o", LocalDate.now(), Instant.now(),
        )
        val spent = AddExpense(restored)(cash.id, "f", Money.ofMajor("250", Currency.EGP), LocalDate.now(), Instant.now())
        DeleteTransaction(restored)(spent.id, LocalDate.now().minusDays(91), Instant.now().minus(91L, ChronoUnit.DAYS))
        assertEquals(1, ListTrash(restored)().size)

        // The app starts on one ledger, then a restore replaces the store under it, which is what
        // MainActivity does when the database file is swapped.
        val adopted = mutableStateOf<LedgerRepository>(repo())
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PurgeExpiredTrashOnLaunch(adopted.value)
                }
            }
        }
        rule.waitForIdle()

        val reads = AtomicInteger(0)
        val counted = object : LedgerRepository by restored {
            override fun loadTrash(): List<TrashEntry> {
                reads.incrementAndGet()
                return restored.loadTrash()
            }
        }
        adopted.value = counted
        // The composition only sees the new store when it gets a frame. Without this the test sat
        // idle, the effect never relaunched, and the wait below timed out with the sweep never
        // having run: that is what made this test fail on some CI heads and pass on others. The
        // counter is the assertion that the sweep was reached at all, so a future regression that
        // stops the effect relaunching fails here instead of looking like a slow purge.
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 15_000, conditionDescription = "the sweep is reached after adoption") {
            reads.get() > 0
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS, conditionDescription = "the adopted ledger is swept") {
            ListTrash(restored)().isEmpty()
        }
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
            repo.readStored().categories.isEmpty(),
        )

        s.finishOnboarding()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { repo.readStored().categories.size == 17 }
        assertEquals(17, repo.readStored().categories.size)
    }

    /**
     * Issue 306: every route in the shell was a plain `remember` flag, so a configuration change
     * dropped the person back to the main tabs and lost the screen they were on. The routes are one
     * saveable stack now, and this is the assertion that the settings screen is still the screen on
     * display after the state is restored.
     */
    @Test
    fun a_configuration_change_keeps_the_settings_screen() {
        val repo = repo()
        val s = store(onboardingDone = true)
        val tester = StateRestorationTester(rule)
        tester.setContent {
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
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.settings_open)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.settings_open)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_open)).fetchSemanticsNodes().isNotEmpty()
        }

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        // The screen that was open is the screen on display, and the shell it was opened over is not.
        // The marker is the Settings screen's own title. It is the same word as the shell's button
        // that opens it, so the absence of the shell is asserted with it: together they separate
        // Settings from both the shell and the Trash screen, whose title is also the word on the
        // button that opens it.
        rule.onNodeWithText(ctx.getString(R.string.settings_title)).assertExists()
        assertTrue(
            "the configuration change dropped the person back to the main tabs",
            rule.onAllNodesWithText(ctx.getString(R.string.nav_statements)).fetchSemanticsNodes().isEmpty(),
        )
    }

    /**
     * The same, for a route opened over another: settings opens the Trash screen, so the stack holds
     * two entries and a change has to leave the person on the second one rather than on the first.
     */
    @Test
    fun a_configuration_change_keeps_a_route_opened_over_another() {
        val repo = repo()
        val s = store(onboardingDone = true)
        val tester = StateRestorationTester(rule)
        tester.setContent {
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
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.settings_open)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.settings_open)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_open)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.trash_open)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_empty)).fetchSemanticsNodes().isNotEmpty()
        }

        tester.emulateSavedInstanceStateRestore()

        // The Trash screen, not the settings screen underneath it. Its read answers after the
        // restore, so the empty state is waited for rather than assumed on the first frame: the
        // screen's own title is the same word as the button that opened it, so a check on that
        // would pass on the settings screen as well.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.trash_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the configuration change fell back to the shell",
            rule.onAllNodesWithText(ctx.getString(R.string.nav_statements)).fetchSemanticsNodes().isEmpty(),
        )
    }
}
