package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.IssueStatement
import com.instinctappsv8.koshari.domain.SetStatementMinimum
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the card statement screen and its settle panel to PNG on the JVM (Robolectric native
 * graphics), so the screens can be inspected as images with no emulator. Test-only: nothing here
 * ships.
 *
 * Each test writes build/reports/screenshots/<name>.png. Both locales use the same synthetic
 * card: statement day 15, due day 5, two purchases in the January period, a typed minimum of
 * 375.50 EGP, and a bank account to pay from.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardStatementScreenshotTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    /**
     * A seeded in-memory ledger; allowMainThreadQueries is fine here because the test is the
     * caller. With [issue] false the January statement stays a draft (D-018), so the renders
     * cover both the draft state and the frozen state.
     */
    private fun seededStore(issue: Boolean): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        val t = Instant.parse("2027-01-01T08:00:00Z")
        AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(store)(
            "Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )
        AddExpense(store)(card.id, "f", egp("2500"), LocalDate.of(2027, 1, 10), t)
        AddExpense(store)(card.id, "f", egp("812.75"), LocalDate.of(2027, 1, 12), t)
        val closing = LocalDate.of(2027, 1, 15)
        if (issue) IssueStatement(store)(card.id, closing, LocalDate.of(2027, 1, 20), 500L)
        SetStatementMinimum(store)(card.id, closing, egp("375.50"), 501L)
        return store
    }

    private fun render(name: String, issue: Boolean) {
        val store = seededStore(issue)
        renderContent(name) {
            CardStatementScreen(repo = store, today = LocalDate.of(2027, 1, 20))
        }
    }

    /** Composes [content] at phone width, pumps the looper, and writes the pixels to a PNG. */
    private fun renderContent(name: String, content: @Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Surface { content() }
            }
        }
        // Screens load off the main thread; pump the looper until the rows are laid out.
        repeat(60) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        val view: View = activity.window.decorView
        val width = 1080
        val height = 1500
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        shadowOf(Looper.getMainLooper()).idle()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val out = File("build/reports/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $name was not written" }
    }

    /** The settle panel (F-070) as it appears when opened: amount, funding account, summary. */
    private fun renderSettle(name: String, amount: String, error: SettleError?) {
        renderContent(name) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                SettlePanel(
                    fundingAccounts = listOf(
                        Account("b", "CIB", AccountKind.BANK),
                        Account("c", "Cash", AccountKind.CASH),
                    ),
                    fromAccountId = "b",
                    amountText = amount,
                    remainingDue = egp("3312.75"),
                    date = LocalDate.of(2027, 1, 20),
                    error = error,
                    onAmountChange = {},
                    onPickAccount = {},
                    onConfirm = {},
                    onCancel = {},
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "en-rGB")
    fun statement_screen_draft_english() = render("statement-draft-en", issue = false)

    @Test
    @Config(qualifiers = "en-rGB")
    fun statement_screen_issued_english() = render("statement-issued-en", issue = true)

    @Test
    @Config(qualifiers = "ar-rEG")
    fun statement_screen_draft_arabic() = render("statement-draft-ar", issue = false)

    @Test
    @Config(qualifiers = "ar-rEG")
    fun statement_screen_issued_arabic() = render("statement-issued-ar", issue = true)

    @Test
    @Config(qualifiers = "en-rGB")
    fun settle_panel_english() = renderSettle("statement-settle-en", "3,312.75", null)

    @Test
    @Config(qualifiers = "ar-rEG")
    fun settle_panel_arabic() = renderSettle("statement-settle-ar", "3,312.75", null)

    @Test
    @Config(qualifiers = "en-rGB")
    fun settle_panel_english_overpay() = renderSettle("statement-settle-en-overpay", "5,000.00", null)

    @Test
    @Config(qualifiers = "ar-rEG")
    fun settle_panel_arabic_invalid_amount() =
        renderSettle("statement-settle-ar-invalid", "abc", SettleError.AMOUNT_INVALID)

    @Test
    @Config(qualifiers = "ar-rEG")
    fun settle_panel_arabic_funding_unavailable() =
        renderSettle("statement-settle-ar-funding", "3,312.75", SettleError.FUNDING_UNAVAILABLE)
}
