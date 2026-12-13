package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.AddTransfer
import com.instinctappsv8.koshari.domain.IssueStatement
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.money.Money
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * D-078: the available-credit rows, rendered at phone width in both locales, so the labels, the
 * statement figure beside the figure it is not part of, and the Arabic layout are looked at rather
 * than assumed.
 *
 * Four renders, which are the four cases the ruling describes: a card with a limit and money owed; a
 * card in credit, where available credit stops at the limit; a card with no limit, where neither row
 * appears; and the first case again in Arabic.
 *
 * Test-only. The images are written under `build/reports/tests/screenshots/` so they travel with the
 * test report the CI job already uploads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AvailableCreditScreenshotTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val t = Instant.parse("2027-01-01T08:00:00Z")
    private val day = LocalDate.of(2026, 12, 1)

    /**
     * A card with the given limit, [owed] spent on it and [paid] transferred back to it. Null limit
     * makes the card carry none, which is the case where no available-credit row is drawn.
     */
    private fun card(limit: String?, owed: String, paid: String? = null): Pair<LedgerStore, String> {
        val s = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        s.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(s)("Cash", AccountKind.CASH, egp("20000"), "o", day, t)
        val card = AddAccount(s)(
            "Visa", AccountKind.CARD, egp("0"), "o", day, t,
            creditLimit = limit?.let { egp(it) }, statementDay = 25, dueDay = 10,
        )
        AddExpense(s)(card.id, "f", egp(owed), LocalDate.of(2026, 11, 10), t)
        paid?.let { AddTransfer(s)(cash.id, card.id, egp(it), LocalDate.of(2026, 11, 20), t) }
        // A statement that has actually been issued: the row quotes the latest issued one and never a
        // calculated figure for a cycle nobody issued.
        IssueStatement(s)(card.id, LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 26), t.toEpochMilli())
        return s to card.id
    }

    private fun show(repo: LedgerStore, accountId: String, expect: String) {
        rule.setContent {
            MaterialTheme {
                Surface { AccountDetailScreen(repo = repo, accountId = accountId) }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(expect, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun capture(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/tests/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $name was not written" }
    }

    /**
     * Every period and filter chip inside the screen's width. A row that scrolls puts its later
     * chips past the right edge, so this fails on the layout that clipped them and passes on the
     * wrapped one.
     */
    private fun assertChipsFit() {
        val screen = rule.onRoot().getUnclippedBoundsInRoot()
        val width = screen.right - screen.left
        // Every chip, with how many times its label must appear: "All" is one of each group.
        val expected = (HistoryPeriod.entries.map { ctx.getString(periodLabel(it)) } +
            RowFilter.entries.map { ctx.getString(filterLabel(it)) })
            .groupingBy { it }.eachCount()
        for ((label, count) in expected) {
            val matches = rule.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals("$label should be drawn $count time(s), found ${matches.size}", count, matches.size)
            for (index in 0 until count) {
                val bounds = rule.onAllNodesWithText(label, useUnmergedTree = true)[index]
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$label sits outside the screen: right ${bounds.right} > width $width",
                    bounds.right <= width,
                )
                assertTrue("$label starts off screen: left ${bounds.left}", bounds.left >= 0.dp)
            }
        }
    }

    /** The two rows and the information line, asserted before the picture is taken. */
    private fun assertRows() {
        rule.onNodeWithText(ctx.getString(R.string.detail_available_credit)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.detail_statement_due)).assertExists()
        rule.onNodeWithText(ctx.getString(R.string.detail_available_credit_note), substring = true)
            .assertExists()
        assertChipsFit()
    }

    private fun owed(name: String) {
        val (repo, cardId) = card(limit = "10000", owed = "3000")
        show(repo, cardId, "Visa")
        assertRows()
        capture(name)
    }

    private fun inCredit(name: String) {
        val (repo, cardId) = card(limit = "10000", owed = "3000", paid = "3500")
        show(repo, cardId, "Visa")
        assertRows()
        capture(name)
    }

    private fun noLimit(name: String) {
        val (repo, cardId) = card(limit = null, owed = "3000")
        show(repo, cardId, "Visa")
        // Neither row may appear on a card that carries no limit.
        rule.onNodeWithText(ctx.getString(R.string.detail_available_credit)).assertDoesNotExist()
        rule.onNodeWithText(ctx.getString(R.string.detail_statement_due)).assertDoesNotExist()
        capture(name)
    }

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h891dp")
    fun available_credit_owed_english() = owed("available-credit-owed-en")

    @Test
    @Config(qualifiers = "ar-rEG-w411dp-h891dp")
    fun available_credit_owed_arabic() = owed("available-credit-owed-ar")

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h891dp")
    fun available_credit_in_credit_english() = inCredit("available-credit-in-credit-en")

    @Test
    @Config(qualifiers = "en-rGB-w411dp-h891dp")
    fun available_credit_without_a_limit_english() = noLimit("available-credit-no-limit-en")
}
