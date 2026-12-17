package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the three screens Slice 1's remainder adds, in both locales, so the Arabic layout and the
 * digit rules are looked at rather than assumed. Test-only; nothing ships.
 *
 * The ledger is the same in every render: CIB at 10,000.00, Cash at 500.00 and a Visa card, with a
 * Food expense category and an Adjustment category. The account chips therefore carry real figures,
 * which is what shows whether the money text sits inside its chip in Arabic.
 *
 * Each render waits for the seeded account to appear before it captures, and fails if it never
 * does: a screenshot of a form that has not finished loading proves nothing. The date is asserted as
 * text as well as drawn, because the defect the renders found was a date, and a picture of it is not
 * a check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Slice1ScreensScreenshotTest {

    @get:Rule
    val rule = createComposeRule()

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

    /** Draws the screen and waits until the seeded ledger is on it. */
    private fun show(screen: @androidx.compose.runtime.Composable () -> Unit, expect: String) {
        rule.setContent {
            MaterialTheme {
                Surface { screen() }
            }
        }
        // Substring, because a chip draws the account name and its balance as one line of text.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(expect, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $name was not written" }
    }

    private fun transfer(name: String) {
        val (repo, _) = seeded()
        show({ TransferScreen(repo = repo, onSaved = {}, onCancel = {}) }, "CIB")
        capture(name)
    }

    private fun reconcile(name: String) {
        val (repo, _) = seeded()
        show({ ReconcileScreen(repo = repo, onSaved = {}, onCancel = {}) }, "CIB")
        capture(name)
    }

    private fun editAccount(name: String) {
        val (repo, cardId) = seeded()
        show({ EditAccountScreen(repo = repo, accountId = cardId, onSaved = {}, onCancel = {}) }, "Visa")
        capture(name)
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


    /**
     * The Arabic-Indic form of a label, written here rather than taken from the screen's own
     * converter (issue 221): an expectation built with the function under test moves with it, so a
     * regression in digit conversion would leave both sides changed and the test green.
     */
    private fun arabicIndicIndependently(label: String): String =
        label.map { c -> if (c in '0'..'9') ('\u0660' + (c - '0')) else c }.joinToString("")

    /** The label the form should show, built without the screen's own formatter chain. */
    private fun expectedArabicDate(date: java.time.LocalDate): String {
        val base = date.format(
            java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
                .withLocale(java.util.Locale("ar")),
        )
        val expected = arabicIndicIndependently(base)
        assertTrue("the expectation itself must carry Arabic-Indic digits: $expected", expected.any { it in '\u0660'..'\u0669' })
        assertTrue("the expectation itself must carry no Western digits: $expected", expected.none { it in '0'..'9' })
        return expected
    }

    @Test
    @Config(qualifiers = "ar-rEG")
    fun the_arabic_date_is_localised_and_uses_arabic_indic_digits() {
        val (repo, _) = seeded()
        show({ TransferScreen(repo = repo, onSaved = {}, onCancel = {}) }, "CIB")
        val expected = expectedArabicDate(localDate(Instant.now()))
        assertTrue(
            "the transfer form does not show the Arabic date $expected",
            rule.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty(),
        )
        // The same day drawn as an ISO string would be Western digits, which is what the renders
        // caught and this holds shut.
        assertTrue(
            "the date is still the ISO string",
            rule.onAllNodesWithText(localDate(Instant.now()).toString()).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "ar-rEG")
    fun the_arabic_reconcile_date_is_localised_too() {
        val (repo, _) = seeded()
        show({ ReconcileScreen(repo = repo, onSaved = {}, onCancel = {}) }, "CIB")
        val expected = expectedArabicDate(localDate(Instant.now()))
        assertTrue(
            "the reconcile form does not show the Arabic date $expected",
            rule.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
