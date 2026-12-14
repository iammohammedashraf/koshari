package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performClick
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
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.ThemeChoice
import com.instinctappsv8.koshari.ui.theme.KoshariTheme
import java.io.File
import java.time.Instant
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-102: the summary screen rendered at phone size in both themes, so the donut and the cards are
 * looked at rather than only asserted on. One render is taken with a card open, because the
 * expansion is the part a screenshot can actually judge.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SummaryScreenRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private val now: Instant = Instant.parse("2026-12-15T09:00:00Z")
    private val today = LocalDate.of(2026, 12, 15)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun store(): LedgerStore {
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE, colour = "#C05621", icon = "basket", sortOrder = 0),
                Category("p", "Eating out", CategoryKind.EXPENSE, parentId = "f", sortOrder = 0),
                Category("c", "Cafe", CategoryKind.EXPENSE, parentId = "p", colour = "#8E2E5A", sortOrder = 0),
                Category("d", "Delivery", CategoryKind.EXPENSE, parentId = "p", sortOrder = 1),
                Category("g", "Groceries", CategoryKind.EXPENSE, parentId = "f", colour = "#2E6B30", icon = "basket", sortOrder = 1),
                Category("t", "Transport", CategoryKind.EXPENSE, colour = "#1B5E9E", icon = "bus", sortOrder = 2),
                Category("h", "Home", CategoryKind.EXPENSE, colour = "#7A5C3E", icon = "home", sortOrder = 3),
                Category("s", "Salary", CategoryKind.INCOME, colour = "#0F6E6E", icon = "wallet", sortOrder = 4),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("20000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        AddExpense(store)(cash.id, "c", egp("30"), LocalDate.of(2026, 12, 5), now.minusSeconds(600), "Coffee")
        AddExpense(store)(cash.id, "d", egp("145.50"), LocalDate.of(2026, 12, 6), now.minusSeconds(500), "Dinner")
        AddExpense(store)(cash.id, "g", egp("1280.25"), LocalDate.of(2026, 12, 7), now.minusSeconds(400), "Weekly shop")
        AddExpense(store)(cash.id, "t", egp("75"), LocalDate.of(2026, 12, 8), now.minusSeconds(300), "Metro")
        AddExpense(store)(cash.id, "h", egp("420"), LocalDate.of(2026, 12, 9), now.minusSeconds(200), "Lamp")
        return store
    }

    private fun render(theme: ThemeChoice, name: String, open: String? = null) {
        val store = store()
        rule.setContent {
            KoshariTheme(AppSettings(theme = theme)) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SummaryScreen(repo = store, onClose = {}, today = { today })
                }
            }
        }
        // The read is a coroutine on the IO dispatcher, so idle is not the same as loaded: wait for
        // the cards to be on screen before capturing, or the render is of an empty screen.
        rule.waitUntil(timeoutMillis = 20_000) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        if (open != null) {
            rule.onNodeWithContentDescription(open).performClick()
            rule.waitUntil(timeoutMillis = 20_000) {
                rule.onAllNodesWithText("Eating out").fetchSemanticsNodes().isNotEmpty()
            }
        }
        rule.waitForIdle()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        // A render with nothing on it would be a useless picture and a silent pass: assert the
        // captured screen carries more than one colour before writing it out.
        val seen = mutableSetOf<Int>()
        for (x in 0 until bitmap.width step 24) {
            for (y in 0 until bitmap.height step 24) seen += bitmap.getPixel(x, y)
        }
        assert(seen.size > 4) { "the render is blank: ${seen.size} colours on the screen" }
        val out = File("build/reports/render/$name.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `render the summary in the light theme`() = render(ThemeChoice.LIGHT, "summary-light")

    @Test
    fun `render the summary in the dark theme`() = render(ThemeChoice.DARK, "summary-dark")

    @Test
    fun `render the summary with a card open`() =
        render(ThemeChoice.LIGHT, "summary-light-expanded", open = "Food")
}
