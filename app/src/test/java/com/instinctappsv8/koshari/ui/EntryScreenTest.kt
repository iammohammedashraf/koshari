package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.ledger.spendingReport
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-020's screen: the form draws what the flow decides, and a filled form posts.
 *
 * The screenshot tests render both locales at a phone width so the switch, the fields and the
 * pickers can be looked at rather than assumed; the behaviour test proves that what the user types
 * becomes the posting, and that an empty form cannot be saved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EntryScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 5)
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun settings() = PrefsSettingsStore(ctx, "test-" + java.util.UUID.randomUUID())

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    /**
     * The account is named from the same resource the seeded default uses (D-019), so the render
     * shows the name an Arabic user actually sees rather than an English fixture string.
     */
    private fun cashName(): String = ctx.getString(R.string.default_cash_account)

    private fun store(foodName: String = "Food", salaryName: String = "Salary"): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", foodName, CategoryKind.EXPENSE),
                Category("s", salaryName, CategoryKind.INCOME),
            ),
        )
        AddAccount(store)(cashName(), AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 6, 1), Instant.parse("2026-12-01T08:00:00Z"))
        return store
    }

    private fun show(
        store: LedgerStore,
        accountName: String = cashName(),
        settingsStore: PrefsSettingsStore = settings(),
        onSaved: () -> Unit = {},
        onCancel: () -> Unit = {},
    ) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    EntryScreen(
                        repo = store,
                        settingsStore = settingsStore,
                        today = today,
                        onSaved = onSaved,
                        onCancel = onCancel,
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(accountName).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $name was not written" }
    }

    @Test
    fun `an empty form cannot be saved and a filled one posts an expense`() {
        val store = store()
        val saved = java.util.concurrent.atomic.AtomicBoolean(false)
        show(store, onSaved = { saved.set(true) })

        rule.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()

        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("120")
        // The form scrolls: without scrolling, the click lands on the button's bounds even when it
        // is below the fold, and the touch goes nowhere.
        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { saved.get() }
        val report = store.readStored().spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12)))
        assertEquals(egp("120.00"), report.spending)
        assertEquals(today, store.readStored().events.last().effectiveDate)
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun entry_screen_english() {
        show(store())
        capture("entry-en")
    }

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h780dp-xxhdpi")
    fun entry_screen_arabic() {
        show(store(foodName = "طعام", salaryName = "راتب"))
        capture("entry-ar")
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun entry_screen_empty_english() {
        showEmpty(emptyStore())
        rule.onNodeWithText("Create category").performScrollTo().performClick()
        capture("entry-empty-en")
    }

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h780dp-xxhdpi")
    fun entry_screen_empty_arabic() {
        showEmpty(emptyStore())
        rule.onNodeWithText(ctx.getString(R.string.entry_category_create)).performScrollTo().performClick()
        capture("entry-empty-ar")
    }

    @Test
    fun `the entry action is on the account list`() {
        // The screen is reached from the account list, over the shell: the two-item navigation is
        // unchanged, so the action has to be visible there rather than in the bar.
        val store = store()
        rule.setContent {
            MaterialTheme { Surface { AccountsScreen(repo = store, onAddEntry = {}) } }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Add entry").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Add entry").assertIsDisplayed()
    }

    // ---------------------------------------------------------------------------------------
    // D-030: creating a category from the entry form.
    // ---------------------------------------------------------------------------------------

    /** An account and no categories at all, which is what a fresh install has. */
    private fun emptyStore(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        AddAccount(store)(cashName(), AccountKind.CASH, egp("0.00"), "o", LocalDate.of(2026, 6, 1), Instant.parse("2026-12-01T08:00:00Z"))
        return store
    }

    private fun showEmpty(store: LedgerStore, onSaved: () -> Unit = {}) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    EntryScreen(
                        repo = store,
                        settingsStore = settings(),
                        today = today,
                        onSaved = onSaved,
                        onCancel = {},
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(cashName()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Types a category name into the inline form and saves it, the way a user would. */
    private fun createCategoryInline(name: String) {
        rule.onNodeWithText("Create category").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction())[1].performTextInput(name)
        rule.onNodeWithText("Save category").performScrollTo().performClick()
        // The inline form closes once the category is written and the ledger re-read, so that is
        // the signal that the new category is on screen.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Save category").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun `a fresh install says a category is needed and the one created from the form posts the entry`() {
        val store = emptyStore()
        val saved = java.util.concurrent.atomic.AtomicBoolean(false)
        showEmpty(store, onSaved = { saved.set(true) })

        rule.onNodeWithText("No category yet. Create one to record this entry.").assertIsDisplayed()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("120")
        // With no category there is nothing to post to, so Save must stay unavailable.
        rule.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()

        createCategoryInline("Food")

        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { saved.get() }
        val report = store.readStored().spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12)))
        assertEquals(egp("120.00"), report.spending)
    }

    @Test
    fun `creating a category keeps what was typed and selects the new one`() {
        val store = store()
        show(store)

        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("55")
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("lunch")
        createCategoryInline("Coffee")

        // Everything else the form held is still there, and the new category is the selected one.
        rule.onNodeWithText("55").assertExists()
        rule.onNodeWithText("lunch").assertExists()
        rule.onNodeWithText("Coffee").assertExists().assertIsSelected()
        rule.onNodeWithText("Food").assertIsNotSelected()

        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled()
    }

    @Test
    fun `cancelling the entry after creating a category posts nothing`() {
        val store = emptyStore()
        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        rule.setContent {
            MaterialTheme {
                Surface {
                    EntryScreen(
                        repo = store,
                        settingsStore = settings(),
                        today = today,
                        onSaved = {},
                        onCancel = { cancelled.set(true) },
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(cashName()).fetchSemanticsNodes().isNotEmpty()
        }
        createCategoryInline("Food")
        rule.onNodeWithText("Cancel").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { cancelled.get() }
        assertEquals(0, store.readStored().events.size)
        // The category itself stays: creating it was a real save, and only the entry was abandoned.
        assertEquals(listOf("Food"), store.readStored().categories.values.filter { it.kind == CategoryKind.EXPENSE }.map { it.name })
    }

    @Test
    fun `switching to income offers income categories and posts income`() {
        val store = store()
        val saved = java.util.concurrent.atomic.AtomicBoolean(false)
        show(store, onSaved = { saved.set(true) })

        rule.onNodeWithText("Income").performScrollTo().performClick()
        rule.onNodeWithText("Salary").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Food").fetchSemanticsNodes().size)

        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("5000")
        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { saved.get() }
        val report = store.readStored().spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12)))
        assertEquals(egp("5000.00"), report.income)
        assertEquals(egp("0.00"), report.spending)
    }

    @Test
    fun `the form starts on the account the last entry used`() {
        val store = store()
        val bank = AddAccount(store)("Bank", AccountKind.BANK, egp("0.00"), "o", LocalDate.of(2026, 6, 1), Instant.parse("2026-12-01T08:00:00Z"))
        val prefs = settings()
        prefs.setLastUsedAccountId(bank.id)
        show(store, settingsStore = prefs, accountName = "Bank")
        rule.onNodeWithText("Bank").assertIsSelected()
        rule.onNodeWithText(cashName()).assertIsNotSelected()
    }

    @Test
    fun `a last used account that was archived since does not stay the default`() {
        val store = store()
        val bank = AddAccount(store)("Bank", AccountKind.BANK, egp("0.00"), "o", LocalDate.of(2026, 6, 1), Instant.parse("2026-12-01T08:00:00Z"))
        store.setAccountArchived(bank.id, true)
        val prefs = settings()
        prefs.setLastUsedAccountId(bank.id)
        show(store, settingsStore = prefs)
        rule.onNodeWithText(cashName()).assertIsSelected()
        assertEquals(0, rule.onAllNodesWithText("Bank").fetchSemanticsNodes().size)
    }

    @Test
    fun `the date starts on the app's Cairo date, not the device's`() {
        // The device is put in a zone that is on a different date from Cairo right now, so a screen
        // that fell back to the device's zone would show the wrong day. At any instant some zone on
        // Earth is on a different date from Cairo's, so one of these always qualifies.
        val cairo = localDate(Instant.now())
        val otherZone = listOf("Pacific/Kiritimati", "Pacific/Midway", "Pacific/Pago_Pago", "Pacific/Auckland")
            .map { java.time.ZoneId.of(it) }
            .firstOrNull { LocalDate.now(it) != cairo }
            ?: error("no zone is on a different date from Cairo")
        val deviceDate = LocalDate.now(otherZone)
        assertTrue("the chosen zone is on the same date as Cairo", deviceDate != cairo)

        val original = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(otherZone))
        try {
            val store = store()
            rule.setContent {
                MaterialTheme {
                    Surface {
                        EntryScreen(
                            repo = store,
                            settingsStore = settings(),
                            onSaved = {},
                            onCancel = {},
                        )
                    }
                }
            }
            rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
                rule.onAllNodesWithText(cashName()).fetchSemanticsNodes().isNotEmpty()
            }

            // The screen reads the Cairo date itself, so a run that crosses Cairo midnight between the
            // two reads above and the screen's own read would fail on a correct screen. Both readings
            // are accepted, and the device-date check is skipped only when the rollover has made the
            // device's date one of them, which is the one case where it is not the wrong answer.
            val cairoAfter = localDate(Instant.now())
            val cairoDates = listOf(cairo, cairoAfter).distinct()
            assertTrue(
                "the form shows neither Cairo date $cairoDates",
                cairoDates.any { date ->
                    rule.onAllNodesWithText(EntryFlow.dateLabel(date, java.util.Locale.ENGLISH, false))
                        .fetchSemanticsNodes().isNotEmpty()
                },
            )
            if (deviceDate !in cairoDates) {
                assertTrue(
                    "the form shows the device's date instead of the Cairo date",
                    rule.onAllNodesWithText(EntryFlow.dateLabel(deviceDate, java.util.Locale.ENGLISH, false))
                        .fetchSemanticsNodes().isEmpty(),
                )
            }
        } finally {
            java.util.TimeZone.setDefault(original)
        }
    }

    @Test
    fun `opening the date picker and confirming without a change keeps the same day`() {
        // Cairo is ahead of UTC, which is the zone where a local-midnight picker value moves the day
        // back. The device is put in Cairo so the test would fail on the old code.
        val original = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Africa/Cairo"))
        try {
            val store = store()
            val day = LocalDate.of(2026, 12, 6)
            rule.setContent {
                MaterialTheme {
                    Surface {
                        EntryScreen(
                            repo = store,
                            settingsStore = settings(),
                            today = day,
                            onSaved = {},
                            onCancel = {},
                        )
                    }
                }
            }
            rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
                rule.onAllNodesWithText(cashName()).fetchSemanticsNodes().isNotEmpty()
            }

            val label = EntryFlow.dateLabel(day, java.util.Locale.ENGLISH, false)
            rule.onNodeWithText(label).performClick()
            // The dialog's own Save, not the form's: the form's is behind the dialog and disabled.
            rule.onNode(hasText(ctx.getString(R.string.entry_save)) and hasAnyAncestor(isDialog()))
                .performClick()

            rule.onNodeWithText(label).assertExists()
            assertTrue(
                "confirming the picker moved the date back a day",
                rule.onAllNodesWithText(EntryFlow.dateLabel(day.minusDays(1), java.util.Locale.ENGLISH, false))
                    .fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            java.util.TimeZone.setDefault(original)
        }
    }

    /**
     * F-028: a draft that matches an entry already recorded is not saved on the first tap. The
     * warning names every entry it matches by that entry's own date, the button changes to "Save
     * anyway", and the second tap posts exactly one more entry. The first tap is the one that must
     * not write, and a row showing the draft's date instead of the match's would fail here.
     */
    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun `a repeated entry warns before it is saved and saves on the second tap`() {
        val store = store()
        val cashId = store.readStored().accounts.values.first { it.kind == AccountKind.CASH }.id
        val yesterday = today.minusDays(1)
        AddExpense(store)(cashId, "f", egp("120.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null)
        AddExpense(store)(cashId, "f", egp("120.00"), yesterday, Instant.parse("2026-12-04T07:00:00Z"), null)
        val saved = java.util.concurrent.atomic.AtomicInteger(0)
        show(store, onSaved = { saved.incrementAndGet() })

        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("120")
        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()

        val warning = ctx.getString(R.string.entry_duplicate_warning)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(warning).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, saved.get())
        assertEquals(2, store.readStored().events.count { it.kind == EventKind.EXPENSE })

        // One row per match, each carrying the date of the entry it matches rather than the draft's.
        // The date alone is not enough to identify a row: the form shows the draft's own date too,
        // so a row is matched by its date together with the amount, which only the warning carries.
        val english = java.util.Locale("en")
        val todayLabel = EntryFlow.dateLabel(today, english, arabicDigits = false)
        val yesterdayLabel = EntryFlow.dateLabel(yesterday, english, arabicDigits = false)
        fun warningRowsFor(label: String) =
            rule.onAllNodes(hasText(label, substring = true) and hasText("120", substring = true))
                .fetchSemanticsNodes().size
        assertEquals(1, warningRowsFor(todayLabel))
        assertEquals(1, warningRowsFor(yesterdayLabel))

        rule.onNodeWithText(ctx.getString(R.string.entry_save_anyway)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { saved.get() == 1 }
        assertEquals(3, store.readStored().events.count { it.kind == EventKind.EXPENSE })
    }

    /**
     * F-028: the confirmation belongs to the draft the warning was shown on. Editing the draft and
     * putting it back exactly as it was has to ask again rather than save, because the user has not
     * seen the warning since they changed it, and the procedure says an edit withdraws the warning.
     */
    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun `an edited and restored draft warns again before it saves`() {
        val store = store()
        val cashId = store.readStored().accounts.values.first { it.kind == AccountKind.CASH }.id
        AddExpense(store)(cashId, "f", egp("120.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null)
        val saved = java.util.concurrent.atomic.AtomicInteger(0)
        show(store, onSaved = { saved.incrementAndGet() })

        val warning = ctx.getString(R.string.entry_duplicate_warning)
        fun warningShown() = rule.onAllNodesWithText(warning).fetchSemanticsNodes().isNotEmpty()
        fun amountField() = rule.onAllNodes(hasSetTextAction()).onFirst()

        amountField().performTextInput("120")
        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { warningShown() }
        assertEquals(0, saved.get())

        // Change the draft and put it back. The warning goes when the draft changes, and it must not
        // come back on its own when the same value is restored.
        amountField().performTextClearance()
        amountField().performTextInput("130")
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { !warningShown() }
        amountField().performTextClearance()
        amountField().performTextInput("120")
        rule.waitForIdle()
        assertTrue("the warning came back on its own after the draft was restored", !warningShown())
        assertEquals(0, saved.get())

        // The next tap asks again rather than posting.
        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { warningShown() }
        assertEquals(0, saved.get())
        assertEquals(1, store.readStored().events.count { it.kind == EventKind.EXPENSE })
    }

    /**
     * F-028: the entry that posts is the draft that was checked, not whatever the form holds when
     * the posting effect starts. Nothing disables the fields while a save is in flight, so an edit
     * that lands between the confirming tap and the effect is a case a real tap can hit. The clock
     * is held still across that gap so the edit is guaranteed to land inside it.
     */
    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun `the entry that posts is the draft that was checked, not a later edit`() {
        val store = store()
        val cashId = store.readStored().accounts.values.first { it.kind == AccountKind.CASH }.id
        AddExpense(store)(cashId, "f", egp("120.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null)
        val saved = java.util.concurrent.atomic.AtomicInteger(0)
        show(store, onSaved = { saved.incrementAndGet() })

        val warning = ctx.getString(R.string.entry_duplicate_warning)
        fun warningShown() = rule.onAllNodesWithText(warning).fetchSemanticsNodes().isNotEmpty()
        fun amountField() = rule.onAllNodes(hasSetTextAction()).onFirst()

        amountField().performTextInput("120")
        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { warningShown() }
        assertEquals(0, saved.get())

        // Confirm, then change the amount before the posting effect can start. The confirmed draft
        // is 120.00 and that is what must be written; 999 must never reach the ledger.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText(ctx.getString(R.string.entry_save_anyway)).performScrollTo().performClick()
        amountField().performTextClearance()
        amountField().performTextInput("999")
        rule.mainClock.autoAdvance = true

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { saved.get() == 1 }
        val expenses = store.readStored().events.filter { it.kind == EventKind.EXPENSE }
        assertEquals(2, expenses.size)
        // Both rows must be the checked draft. The old assertion was any { 120 } && none { 999 } over a
        // fixture that already held one 120.00, so a new 130.00 row passed it: the fixture satisfied
        // any { 120 } and nothing was 999.00 to fail none { 999 }.
        assertEquals(
            "both expenses must be the checked 120.00 draft, not the abandoned one: " +
                expenses.map { EntryFlow.duplicateAmount(it, cashId).toString() },
            listOf(egp("120.00"), egp("120.00")),
            expenses.map { EntryFlow.duplicateAmount(it, cashId) },
        )
    }
}
