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
 * Renders the three screens Slice 1's remainder adds, in both locales, so the Arabic layout and the
 * digit rules are looked at rather than assumed. Test-only; nothing ships.
 *
 * The ledger is the same in every render: CIB at 10,000.00, Cash at 500.00 and a Visa card, with a
 * Food expense category and an Adjustment category. The account chips therefore carry real figures,
 * which is what shows whether the money text sits inside its chip in Arabic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Slice1ScreensScreenshotTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    /** A ledger with the three accounts the screens need, and returns the card's id. */
    private fun seeded(): Pair<LedgerStore, String> {
        val s = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        s.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("adj", "Adjustment", CategoryKind.ADJUSTMENT),
            ),
        )
        val day = LocalDate.of(2026, 12, 1)
        AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", day, t)
        AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", day, t)
        val card = AddAccount(s)("Visa", AccountKind.CARD, egp("0"), "o", day, t, creditLimit = egp("20000"))
        return s to card.id
    }

    private fun render(name: String, screen: @androidx.compose.runtime.Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Surface { screen() }
            }
        }
        repeat(30) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        val view: View = activity.window.decorView
        val width = 1080
        val height = 1700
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

    private fun transfer(name: String) {
        val (repo, _) = seeded()
        render(name) { TransferScreen(repo = repo, onSaved = {}, onCancel = {}) }
    }

    private fun reconcile(name: String) {
        val (repo, _) = seeded()
        render(name) { ReconcileScreen(repo = repo, onSaved = {}, onCancel = {}) }
    }

    private fun editAccount(name: String) {
        val (repo, cardId) = seeded()
        render(name) { EditAccountScreen(repo = repo, accountId = cardId, onSaved = {}, onCancel = {}) }
    }

    @Test
    @Config(qualifiers = "en-rGB")
    fun transfer_english() = transfer("slice1-transfer-en")

    @Test
    @Config(qualifiers = "ar-rEG")
    fun transfer_arabic() = transfer("slice1-transfer-ar")

    @Test
    @Config(qualifiers = "en-rGB")
    fun reconcile_english() = reconcile("slice1-reconcile-en")

    @Test
    @Config(qualifiers = "ar-rEG")
    fun reconcile_arabic() = reconcile("slice1-reconcile-ar")

    @Test
    @Config(qualifiers = "en-rGB")
    fun edit_account_english() = editAccount("slice1-edit-account-en")

    @Test
    @Config(qualifiers = "ar-rEG")
    fun edit_account_arabic() = editAccount("slice1-edit-account-ar")
}
