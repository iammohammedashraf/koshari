package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.AddTransfer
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
 * D-100: a transfer and its fee are one transaction, so the row keeps the transfer's own figure and
 * the fee draws as its own line inside it. Rendered at phone width so the two figures are looked at
 * rather than assumed to be apart.
 *
 * Test-only. The image is written under `build/reports/tests/screenshots/` so it travels with the
 * test report the CI job already uploads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransferFeeRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private val now: Instant = Instant.parse("2026-12-15T09:00:00Z")

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    /** Cash 200.00, bank 50.00, one expense, and a 5.00 transfer with a 1.50 fee paid from cash. */
    private fun seeded(): LedgerStore {
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("fees", "Bank fees", CategoryKind.EXPENSE),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("200"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        val bank = AddAccount(store)("Bank", AccountKind.BANK, egp("50"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(800))
        AddExpense(store)(cash.id, "f", egp("12"), LocalDate.of(2026, 12, 5), now.minusSeconds(600))
        AddTransfer(
            store,
        )(
            cash.id, bank.id, egp("5"), LocalDate.of(2026, 12, 7), now.minusSeconds(400),
            fee = egp("1.50"), feeAccountId = cash.id, feeCategoryId = "fees",
        )
        return store
    }

    @Test
    fun `a transfer with a fee keeps its own figure and draws the fee on its own line`() {
        render("transfer-fee-360dp")
        // The fee is drawn inside the transfer's row, under its own category name.
        rule.onAllNodesWithText("Bank fees", substring = true).onFirst().assertExists()
    }

    /**
     * The same row in Arabic, which is the language the Owner reads. The digits, the separator and the
     * right-to-left placement of the line are what this looks at; a string test cannot.
     */
    @Test
    @Config(sdk = [29], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    fun `the fee line sits right in Arabic`() {
        render("transfer-fee-360dp-ar")
        // The label is ours and is Arabic; the category name beside it is the user's own data, so it
        // stays in whatever language it was written in.
        rule.onAllNodesWithText("الرسوم", substring = true).onFirst().assertExists()
        rule.onAllNodesWithText("Bank fees", substring = true).onFirst().assertExists()
    }

    private fun render(name: String) {
        val repo = seeded()
        rule.setContent {
            MaterialTheme {
                Surface {
                    AllTransactionsScreen(repo = repo, onClose = {})
                }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag(AllTransactionsTags.list(4)).fetchSemanticsNodes().isNotEmpty()
        }
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/tests/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
