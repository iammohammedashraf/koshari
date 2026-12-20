package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.BorrowMoney
import com.instinctappsv8.koshari.domain.CorrectDebtSettlement
import com.instinctappsv8.koshari.domain.LendMoney
import com.instinctappsv8.koshari.domain.PreviewDebtCorrection
import com.instinctappsv8.koshari.domain.SettleDebt
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import java.io.File
import java.time.Instant
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h780dp-xhdpi")
class DebtSettlementScreenTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = RuntimeEnvironment.getApplication()
    private val issued = LocalDate.of(2026, 11, 1)
    private val now = Instant.parse("2026-12-19T08:00:00Z")
    private var db: KoshariDatabase? = null

    @After fun closeDatabase() { db?.close() }

    private data class Fixture(val store: LedgerStore, val cash: String, val debt: Debt)

    private fun seed(borrowed: Boolean = false): Fixture {
        val store = LedgerStore(Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build().also { db = it })
        store.saveCategories(listOf(Category("opening", "Opening", CategoryKind.OPENING_BALANCE)))
        val cash = AddAccount(store)("CIB", AccountKind.BANK, egp("1000"), "opening", issued, now).id
        val tracking = AddAccount(store)("Tracking", if (borrowed) AccountKind.CARD else AccountKind.CASH,
            egp("0"), "opening", issued, now).id
        val debt = if (borrowed) BorrowMoney(store)("Sara", tracking, cash, egp("150"), issued, now)
            else LendMoney(store)("Sara", tracking, cash, egp("150"), issued, now)
        return Fixture(store, cash, debt)
    }

    private fun egp(input: String) = Money.ofMajor(input, Currency.EGP)
    private fun text(id: Int) = ctx.getString(id)
    private fun historyKind(id: Int) = " · ${text(id)} · "

    private fun render(content: @Composable () -> Unit) = rule.setContent {
        MaterialTheme { Surface { content() } }
    }

    private fun waitFor(label: String, substring: Boolean = false) = rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
        rule.onAllNodesWithText(label, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    private fun enterAmount(text: String) = rule.onNode(hasSetTextAction()).performScrollTo().performTextReplacement(text)

    @Test
    fun `from the hub collect part then the balance and keep both in history`() {
        val f = seed()
        val before = f.store.readStored().events.size
        render { DebtsScreen(f.store, onClose = {}) }
        waitFor(text(R.string.debt_settlement_details))
        rule.onNodeWithText(text(R.string.debt_settlement_details)).performScrollTo().performClick()
        waitFor(text(R.string.debt_settlement_history_empty))
        rule.onAllNodesWithText("Tracking", substring = true).assertCountEquals(0)
        val save = rule.onNodeWithText(text(R.string.debt_settlement_save_collection))
        enterAmount("40")
        save.performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("CIB", substring = true).performScrollTo().performClick()
        enterAmount("151")
        save.performScrollTo().assertIsNotEnabled()
        assertEquals(before, f.store.readStored().events.size)
        enterAmount("40")
        save.performScrollTo().performClick()
        waitFor(historyKind(R.string.debt_settlement_received), substring = true)
        assertEquals(egp("110"), f.store.loadDebts().single().outstanding)
        assertEquals(egp("890"), f.store.readStored().balanceOf(f.cash))
        enterAmount("110")
        save.performScrollTo().performClick()
        waitFor(text(R.string.debts_closed))
        rule.onAllNodesWithText(text(R.string.debt_settlement_save_collection)).assertCountEquals(0)
        rule.onAllNodesWithText(historyKind(R.string.debt_settlement_received), substring = true).assertCountEquals(2)
        assertEquals(listOf(egp("40"), egp("110")), f.store.loadDebts().single().ordered.map { it.amount })
        assertEquals(listOf(EventKind.TRANSFER, EventKind.TRANSFER), f.store.readStored().events.drop(before).map { it.kind })
        rule.onNodeWithText(text(R.string.detail_close)).performScrollTo().performClick()
        waitFor(text(R.string.debts_closed))
    }

    @Test
    fun `a recreated screen carries no amount, so the same payment cannot be recorded twice`() {
        val f = seed()
        val restorer = StateRestorationTester(rule)
        restorer.setContent {
            MaterialTheme { Surface { DebtSettlementScreen(f.store, f.debt.id, onBack = {}, now = { now }) } }
        }
        waitFor(text(R.string.debt_settlement_title))
        waitFor(text(R.string.debt_settlement_history_empty))
        rule.onNodeWithText("CIB", substring = true).performScrollTo().performClick()
        enterAmount("40")
        rule.onNodeWithText(text(R.string.debt_settlement_save_collection)).performScrollTo().assertIsEnabled()

        restorer.emulateSavedInstanceStateRestore()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(text(R.string.debt_settlement_save_collection)).fetchSemanticsNodes().isNotEmpty()
        }
        // Both halves, stated: the amount is gone and the account is still chosen. The account
        // surviving is the premise of the guard - an amount that survived with it would leave Save
        // enabled against the already reduced balance.
        rule.onAllNodes(hasText("40")).assertCountEquals(0)
        rule.onNodeWithText("CIB", substring = true).performScrollTo().assertIsSelected()
        rule.onNodeWithText(text(R.string.debt_settlement_save_collection)).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `repayment leaves the chosen account and shows the earlier corrected row without counting it`() {
        val f = seed(borrowed = true)
        val prior = SettleDebt(f.store)(f.debt.id, egp("20"), f.cash, issued.plusDays(1), now)
        val preview = PreviewDebtCorrection(f.store)(f.debt.id, prior.settlements.single().id, issued.plusDays(2), "Duplicate")
        CorrectDebtSettlement(f.store)(preview, now.plusSeconds(1))
        render { DebtSettlementScreen(f.store, f.debt.id, onBack = {}, now = { now }) }
        waitFor(text(R.string.debt_settlement_repay_title))
        waitFor(text(R.string.debt_settlement_corrected).substringBefore("%1"), substring = true)
        rule.onNodeWithText("CIB", substring = true).performScrollTo().performClick()
        enterAmount("70")
        rule.onNodeWithText(text(R.string.debt_settlement_save_repayment)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { f.store.loadDebts().single().outstanding == egp("80") }
        assertEquals(egp("1080"), f.store.readStored().balanceOf(f.cash))
        assertEquals(2, f.store.loadDebts().single().settlements.size)
        assertEquals(1, f.store.loadDebts().single().active.size)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `render partial collection with its history in English`() = capture("debt-settlement-en")

    @Test
    @Config(sdk = [29], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `render partial collection with its history in Arabic`() = capture("debt-settlement-ar")

    private fun capture(name: String) {
        val f = seed()
        SettleDebt(f.store)(f.debt.id, egp("40"), f.cash, issued.plusDays(1), now)
        render { DebtSettlementScreen(f.store, f.debt.id, onBack = {}, now = { now }) }
        waitFor(historyKind(R.string.debt_settlement_received), substring = true)
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/tests/screenshots/$name.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0)
    }
}
