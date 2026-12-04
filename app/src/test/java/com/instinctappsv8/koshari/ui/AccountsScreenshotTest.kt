package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddCardPurchase
import com.instinctappsv8.koshari.domain.ArchiveAccount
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
 * Renders the account list (F-001) to PNG on the JVM in both locales. Test-only; nothing ships.
 *
 * The fixture is the same in both: a bank at 10,000, cash at 500, a card owing 3,312.75, and an
 * archived wallet that must not appear in the list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountsScreenshotTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun seededStore(): LedgerStore {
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
        AddAccount(store)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(store)(
            "Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )
        AddCardPurchase(store)(card.id, "f", egp("3312.75"), LocalDate.of(2027, 1, 10), t)
        val old = AddAccount(store)("Old wallet", AccountKind.WALLET, egp("0"), "o", LocalDate.of(2026, 12, 1), t)
        ArchiveAccount(store)(old.id)
        return store
    }

    private fun render(name: String) {
        val store = seededStore()
        renderContent(name) { AccountsScreen(repo = store) }
    }

    private fun renderContent(name: String, content: @Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Surface { content() }
            }
        }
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
    fun accounts_screen_english() = render("accounts-en")

    @Test
    @Config(qualifiers = "ar-rEG")
    fun accounts_screen_arabic() = render("accounts-ar")

    // A real phone is about 360dp wide, not the 1080dp the two cases above render at on a 1x density,
    // so a row of chips has to be checked where it can actually overflow.
    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun accounts_screen_narrow_english() = render("accounts-narrow-en")

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h640dp-xxhdpi")
    fun accounts_screen_narrow_arabic() = render("accounts-narrow-ar")
}
