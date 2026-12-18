package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import androidx.compose.ui.test.onRoot
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postTransfer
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
 * Issue 393's render: one transfer with a 1 EGP fee, in the all-transactions list. The fee row says
 * it is the fee on the transfer above rather than reading as a second, unrelated spending.
 *
 * Rendered at 360dp wide, which is one of the two widths the audit covers, so the chips and the
 * figures are seen at the width a person actually has rather than at Robolectric's 320dp default.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransferFeeRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun repo(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        val t = Instant.parse("2026-12-10T09:00:00Z")
        val day = LocalDate.of(2026, 12, 10)
        val cash = Account(id = "cash", name = "Cash", kind = AccountKind.CASH)
        val bank = Account(id = "bank", name = "Bank", kind = AccountKind.CASH)
        val opening = Category("o", "Opening", CategoryKind.OPENING_BALANCE)
        val fees = Category("f", "Bank fees", CategoryKind.EXPENSE)
        store.saveCategories(listOf(opening, fees))
        store.saveAccounts(listOf(cash, bank))
        val ledger = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, fees).associateBy { it.id },
        )
        ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 12, 1), t)
        ledger.postOpeningBalance(bank.id, egp("0.00"), opening.id, LocalDate.of(2026, 12, 1), t)
        ledger.postTransfer(
            fromAccountId = cash.id, toAccountId = bank.id, amount = egp("100.00"),
            date = day, createdAt = t, fee = egp("1.00"),
            feeAccountId = cash.id, feeCategoryId = fees.id,
        )
        store.savePosting(ledger, -1)
        return store
    }

    @Test
    fun the_fee_reads_as_part_of_the_transfer() {
        val repo = repo()
        rule.setContent { MaterialTheme { Surface { AllTransactionsScreen(repo = repo) } } }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Bank fees").fetchSemanticsNodes().isNotEmpty()
        }
        // The picture is evidence, not the check: the sentence has to be on the screen.
        rule.onAllNodesWithText("The fee on the transfer above").fetchSemanticsNodes().let {
            org.junit.Assert.assertTrue("the fee row must say what it is", it.isNotEmpty())
        }
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/screenshots/transfer-fee-grouped.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
