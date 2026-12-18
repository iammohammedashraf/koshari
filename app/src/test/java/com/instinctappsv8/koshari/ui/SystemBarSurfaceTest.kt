package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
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
import androidx.compose.ui.unit.dp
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
 * Issue 121 item 53: the surface draws under the system bars.
 *
 * The app targets SDK 36, so the window is edge-to-edge on Android 15 and up and every screen has to
 * keep its content out of the bars itself. The shell's Scaffold did that for the two tab screens;
 * the screens opened over the shell return before the Scaffold is composed, so nothing applied the
 * insets to them. The first test asserts the surface's padding with insets a test can see, because
 * Robolectric draws with none, and the second renders the screen the audit named inside that surface
 * so the result is looked at rather than assumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SystemBarSurfaceTest {

    @get:Rule
    val rule = createComposeRule()

    /** The bars a phone actually has, as insets the test can assert against. */
    private val bars = WindowInsets(left = 0.dp, top = 24.dp, right = 0.dp, bottom = 48.dp)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("h", "Home", CategoryKind.EXPENSE),
            ),
        )
        val t = Instant.parse("2026-12-01T08:00:00Z")
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("5000"), "o", LocalDate.of(2026, 6, 1), t)
        AddExpense(store)(cash.id, "h", egp("480.00"), LocalDate.of(2026, 12, 2), t)
        return store
    }

    @Test
    fun `content sits inside the system bars and the bars are consumed below it`() {
        rule.setContent {
            MaterialTheme {
                SystemBarSurface(insets = bars) {
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                        Text("top")
                        Text("bottom")
                    }
                }
            }
        }

        val root = rule.onRoot().fetchSemanticsNode().size
        val top = rule.onNodeWithText("top").fetchSemanticsNode().boundsInRoot
        val bottom = rule.onNodeWithText("bottom").fetchSemanticsNode().boundsInRoot

        assertEquals("the top of the content clears the status bar", 24f, top.top, 0.5f)
        assertEquals("the bottom of the content clears the navigation bar", root.height - 48f, bottom.bottom, 0.5f)
    }

    @Test
    fun `the insights screen draws inside the system bars`() {
        val repo = store()
        val month = YearMonth.of(2026, 12)
        rule.setContent {
            MaterialTheme {
                SystemBarSurface(insets = bars) {
                    InsightsScreen(repo, onClose = {}, today = month)
                }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Home").fetchSemanticsNodes().isNotEmpty()
        }

        val title = rule.onNodeWithText("Insights").fetchSemanticsNode().boundsInRoot
        assertTrue("the title clears the status bar, and was ${title.top}", title.top >= 24f)

        val shot = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/screenshots/insights-inside-system-bars.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
