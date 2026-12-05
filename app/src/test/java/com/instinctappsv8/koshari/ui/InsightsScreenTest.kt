package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-102's screen. The behaviour test proves the month's total and its categories are on screen and
 * that a category opens its own months; the screenshot tests render both locales at a real phone
 * width so the pie, the rows and the trend can be looked at rather than assumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InsightsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val shownMonth = YearMonth.of(2026, 12)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("h", "Home", CategoryKind.EXPENSE),
            ),
        )
        val t = Instant.parse("2026-12-01T08:00:00Z")
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("5000"), "o", LocalDate.of(2026, 6, 1), t)
        AddExpense(store)(cash.id, "f", egp("120.00"), LocalDate.of(2026, 11, 10), t)
        AddExpense(store)(cash.id, "h", egp("480.00"), LocalDate.of(2026, 12, 2), t)
        AddExpense(store)(cash.id, "f", egp("60.00"), LocalDate.of(2026, 12, 3), t)
        return store
    }

    private fun show(store: LedgerStore) {
        rule.setContent { MaterialTheme { Surface { InsightsScreen(store, onClose = {}, today = shownMonth) } } }
        // The ledger read happens off the main thread; every assertion waits for a node that only
        // exists once it has landed, so nothing here depends on a fixed number of frames.
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("Home").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `the month's total and its categories are on screen and a category opens its months`() {
        show(store())
        rule.onNodeWithText("Insights").assertIsDisplayed()
        // The month's total: it appears twice, once as the total and once in the trend row for the
        // same month, so the first of the two is the one asserted.
        rule.onAllNodesWithText("540.00", substring = true).onFirst().assertIsDisplayed()
        rule.onNodeWithText("Home").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Food").performScrollTo().assertIsDisplayed().performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("Food by month").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Food by month").performScrollTo().assertIsDisplayed()
    }

    private fun render(name: String) {
        show(store())
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $name was not written" }
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun insights_screen_english() = render("insights-en")

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h780dp-xxhdpi")
    fun insights_screen_arabic() = render("insights-ar")
}
