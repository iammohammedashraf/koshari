package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.SetAccountExcluded
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Throwaway capture for D-047's review: the account list with one account excluded, in both
 * languages, written where the CI artifact upload picks it up. Not part of the change under review;
 * this file exists only on this scratch branch and is never merged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExcludedRowCaptureTest {

    @get:Rule
    val rule = createComposeRule()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val t = Instant.parse("2027-01-01T08:00:00Z")

    private fun seeded(): LedgerStore {
        val s = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        s.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val day = LocalDate.of(2026, 12, 1)
        AddAccount(s)("CIB", AccountKind.BANK, egp("10000.00"), "o", day, t)
        val savings = AddAccount(s)("Savings", AccountKind.SAVINGS, egp("2500.00"), "o", day, t)
        AddAccount(s)("Cash", AccountKind.CASH, egp("500.00"), "o", day, t)
        // Savings is the excluded one: it stays in the list with its own balance and says so.
        SetAccountExcluded(s)(savings.id, true)
        return s
    }

    private fun capture(name: String) {
        val repo = seeded()
        rule.setContent {
            MaterialTheme {
                Surface { AccountsScreen(repo = repo) }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("CIB", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        // Under build/reports/tests, which the CI run uploads as its artifact.
        val out = File("build/reports/tests/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $name was not written" }
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h640dp-xxhdpi")
    fun excluded_row_english() = capture("d047-excluded-row-en")

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h640dp-xxhdpi")
    fun excluded_row_arabic() = capture("d047-excluded-row-ar")
}
