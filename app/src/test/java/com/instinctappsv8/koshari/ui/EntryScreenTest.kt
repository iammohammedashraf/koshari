package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.ReportPeriod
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

    private fun show(store: LedgerStore, accountName: String = cashName(), onSaved: () -> Unit = {}) {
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
        rule.waitUntil(timeoutMillis = 10_000) {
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
        show(store) { saved.set(true) }

        rule.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()

        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("120")
        // The form scrolls: without scrolling, the click lands on the button's bounds even when it
        // is below the fold, and the touch goes nowhere.
        rule.onNodeWithText("Save").performScrollTo().assertIsEnabled().performClick()

        rule.waitUntil(timeoutMillis = 15_000) { saved.get() }
        val report = store.load().spendingReport(ReportPeriod.ofMonth(YearMonth.of(2026, 12)))
        assertEquals(egp("120.00"), report.spending)
        assertEquals(today, store.load().events.last().effectiveDate)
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
    fun `the entry action is on the account list`() {
        // The screen is reached from the account list, over the shell: the two-item navigation is
        // unchanged, so the action has to be visible there rather than in the bar.
        val store = store()
        rule.setContent {
            MaterialTheme { Surface { AccountsScreen(repo = store, onAddEntry = {}) } }
        }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("Add entry").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Add entry").assertIsDisplayed()
    }
}
