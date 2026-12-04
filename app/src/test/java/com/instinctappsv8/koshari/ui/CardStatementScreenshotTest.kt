package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.IssueStatement
import com.instinctappsv8.koshari.domain.SetStatementMinimum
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
 * Renders the card statement screen to PNG on the JVM (Robolectric native graphics), so the
 * screen can be inspected as an image with no emulator. Test-only: nothing here ships.
 *
 * Each test writes build/reports/screenshots/<name>.png. Both locales use the same synthetic
 * card: statement day 15, due day 5, two purchases in the January period, the statement issued
 * (frozen due date 5 Feb 2027) and a typed minimum of 375.50 EGP.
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
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Surface { CardStatementScreen(repo = store, today = LocalDate.of(2027, 1, 20)) }
            }
        }
        // The screen loads off the main thread; pump the looper until the rows are laid out.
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
}
