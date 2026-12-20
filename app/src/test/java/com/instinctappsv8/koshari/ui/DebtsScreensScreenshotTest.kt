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
import com.instinctappsv8.koshari.domain.AddPerson
import com.instinctappsv8.koshari.domain.LendMoney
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
 * Renders the three screens debts journey A2 adds, in both locales, so the Arabic layout is looked
 * at rather than assumed. Test-only; nothing ships.
 *
 * The ledger is the same in every render: CIB with 10,000.00, Sara in the Family folder, Omar with
 * no folder, and a lent 150.00 to Sara that is past its due date, so the hub shows a real total, a
 * real due date and the Late flag. Each render waits for the ledger to appear before it captures,
 * and fails if it never does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DebtsScreensScreenshotTest {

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
        val day = LocalDate.of(2026, 11, 1)
        AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", day, t)
        val sara = AddPerson(s)("Sara", "Family")
        AddPerson(s)("Omar", null)
        // The debt's own tracking account: fresh and empty, which is what the ledger requires.
        val tracking = AddAccount(s)("Sara", AccountKind.CASH, egp("0"), "", day, t)
        val cib = s.readStored().accounts.values.first { it.name == "CIB" }
        LendMoney(s)("Sara", tracking.id, cib.id, egp("150"), day, t, sara.id, LocalDate.of(2026, 11, 20))
        return s
    }

    private fun show(screen: @androidx.compose.runtime.Composable () -> Unit, expect: String) {
        rule.setContent {
            MaterialTheme {
                Surface { screen() }
            }
        }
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

    private fun people(name: String) {
        val s = seeded()
        show({ PeopleScreen(repo = s, onClose = {}) }, "Sara")
        capture(name)
    }

    private fun hub(name: String) {
        val s = seeded()
        show({ DebtsScreen(repo = s, onClose = {}) }, "Sara")
        capture(name)
    }

    private fun entry(name: String) {
        val s = seeded()
        show({ DebtEntryScreen(repo = s, onSaved = {}, onCancel = {}) }, "CIB")
        capture(name)
    }

    @Test
    @Config(qualifiers = "en-rGB")
    fun people_english() = people("a2-people-en")

    @Test
    @Config(qualifiers = "ar-rEG")
    fun people_arabic() = people("a2-people-ar")

    @Test
    @Config(qualifiers = "en-rGB")
    fun hub_english() = hub("a2-hub-en")

    @Test
    @Config(qualifiers = "ar-rEG")
    fun hub_arabic() = hub("a2-hub-ar")

    @Test
    @Config(qualifiers = "en-rGB")
    fun entry_english() = entry("a2-entry-en")

    @Test
    @Config(qualifiers = "ar-rEG")
    fun entry_arabic() = entry("a2-entry-ar")
}
