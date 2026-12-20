package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SetBudget
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Budget
import com.instinctappsv8.koshari.plans.BudgetEntry
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * D-049 (F-042): what the budgets screen actually draws.
 *
 * The domain tests prove the figures; this checks the part a person reads: that each budget's month
 * is on screen with the limit, the spend and the remainder, that a carried amount is drawn only when
 * there is one, that Remove takes the row away, that a budget set through the form is stored and
 * drawn, and that the month at the top moves by calendar months because that is the whole period.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BudgetsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = RuntimeEnvironment.getApplication()
    private val now: Instant = Instant.parse("2026-12-15T09:00:00Z")
    private val dec = YearMonth.of(2026, 12)
    private val language = Locale.getDefault().language
    private val arabicDigits = usesArabicIndicDigits(AppSettings().digits, language)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    /** An amount as the screen draws it: the app's own pattern, with the setting's digits. */
    private fun shown(money: Money): String =
        amountText(money.format(), arabicDigits, ctx.getString(R.string.amount_with_currency))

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
                Category("t", "Transport", CategoryKind.EXPENSE),
            ),
        )
        return store
    }

    /** A ledger with 20,000 in cash and a 1,200 December expense on Food. */
    private fun spent(): Pair<LedgerStore, String> {
        val store = seeded()
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("20000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        AddExpense(store)(cash.id, "f", egp("1200"), LocalDate.of(2026, 12, 5), now.minusSeconds(600))
        return store to cash.id
    }

    private fun show(store: LedgerRepository) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    BudgetsScreen(repo = store, onClose = {}, today = { LocalDate.of(2026, 12, 15) })
                }
            }
        }
    }

    /**
     * Issue 443: a category that already has a budget used to be hidden from the picker, so the only
     * way to change a limit was to remove the budget and set it again. The picker now offers it, the
     * chip says it is a change, the field opens with the limit in force, and saving appends a new
     * version rather than a second budget.
     */
    @Test
    fun `a budgeted category is offered as a change, prefilled, and saving moves the limit`() {
        val (store, _) = spent()
        SetBudget(store) { dec.atDay(1) }("f", egp("3000"), rollover = false, startMonth = dec)
        show(store)

        val changeLabel = ctx.getString(R.string.budgets_chip_change, "Food")
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(changeLabel).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText(changeLabel)[0].performScrollTo().performClick()

        // The field opens with the figure in force, not an empty box.
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText("3000.00").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("4500")
        rule.onNodeWithText(ctx.getString(R.string.budgets_save_change)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            store.loadBudgetHistories().single { it.categoryId == "f" }.inForce(dec)?.limit == egp("4500")
        }
        // A change, not a second budget: one history for the category, with the new limit in force.
        assertEquals(1, store.loadBudgetHistories().count { it.categoryId == "f" })
        assertEquals(egp("4500"), store.loadBudgetHistories().single { it.categoryId == "f" }.inForce(dec)?.limit)
    }

    @Test fun `the budget choices follow the tree, not the flat sibling order`() {
        // Travel (top order 0) then Food (top order 1); Food's leaves carry low orders, which a flat
        // sort read as "before everything" (issue 304, finding 4915993817).
        val categories = listOf(
            Category("food", "Food", CategoryKind.EXPENSE, sortOrder = 1),
            Category("travel", "Travel", CategoryKind.EXPENSE, sortOrder = 0),
            Category("dining", "Dining", CategoryKind.EXPENSE, parentId = "food", sortOrder = 0),
            Category("flights", "Flights", CategoryKind.EXPENSE, parentId = "travel", sortOrder = 0),
            Category("salary", "Salary", CategoryKind.INCOME, sortOrder = 0),
        )

        assertEquals(
            listOf("travel" to "Travel", "flights" to "Flights", "food" to "Food", "dining" to "Dining"),
            budgetChoices(categories),
        )
    }

    @Test
    fun `a budget is drawn with the month's limit, spend and remainder, and removes from the screen`() {
        val (store, _) = spent()
        SetBudget(store) { dec.atDay(1) }("f", egp("3000"), rollover = false, startMonth = dec)
        show(store)

        val limit = ctx.getString(R.string.budgets_limit, shown(egp("3000")))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(limit).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(limit).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.budgets_spent, shown(egp("1200")))).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.budgets_remaining, shown(egp("1800")))).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.budgets_allowance, shown(egp("3000")))).assertIsDisplayed()
        // Roll-over is off, so there is no carried amount and no line claiming one.
        rule.onAllNodesWithText(ctx.getString(R.string.budgets_carried, shown(egp("0")))).assertCountEquals(0)

        rule.onNodeWithText(ctx.getString(R.string.budgets_remove)).performScrollTo().performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.budgets_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText(limit).assertCountEquals(0)
    }

    @Test
    fun `an overspent month is drawn as an overrun, not as a negative remainder`() {
        val (store, _) = spent()
        SetBudget(store) { dec.atDay(1) }("f", egp("1000"), rollover = false, startMonth = dec)
        show(store)

        val over = ctx.getString(R.string.budgets_over, shown(egp("200")))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(over).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(over).assertIsDisplayed()
        rule.onAllNodesWithText(ctx.getString(R.string.budgets_remaining, shown(egp("-200")))).assertCountEquals(0)
    }

    @Test
    fun `a budget set through the form is stored and drawn`() {
        val (store, _) = spent()
        show(store)

        // The form's categories come from the ledger read, so wait for that read to land before
        // touching the form: the title above it is drawn before the load finishes.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        // The form offers only categories without a budget: both expense categories are there.
        rule.onNodeWithText("Food").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("2500")
        rule.onNodeWithText(ctx.getString(R.string.budgets_save)).performScrollTo().performClick()

        val limit = ctx.getString(R.string.budgets_limit, shown(egp("2500")))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(limit).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(limit).assertIsDisplayed()
        // And it is in the store, on the month the screen was showing.
        val saved = store.loadBudgetHistories().single().inForce(dec)!!
        org.junit.Assert.assertEquals("f", saved.categoryId)
        org.junit.Assert.assertEquals(egp("2500"), saved.limit)
        org.junit.Assert.assertEquals(dec, saved.startMonth)
    }

    @Test
    @Config(sdk = [29], qualifiers = "w360dp-h780dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a scheduled budget can be cancelled without making a closed month editable`() {
        val (store, _) = spent()
        val next = dec.plusMonths(1)
        SetBudget(store) { dec.atDay(1) }("f", egp("3000"), false, next)
        show(store)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.budgets_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        val previous = ctx.getString(R.string.budgets_month_previous)
        val nextButton = ctx.getString(R.string.budgets_month_next)
        rule.onNodeWithText(previous).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.budgets_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.budgets_closed_read_only)).assertIsDisplayed()
        rule.onAllNodesWithText(ctx.getString(R.string.budgets_no_categories)).assertCountEquals(0)
        rule.onAllNodesWithText("Food").assertCountEquals(0)
        rule.onNodeWithText(nextButton).performClick()
        rule.onNodeWithText(nextButton).performClick()
        val remove = ctx.getString(R.string.budgets_cancel_scheduled)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(remove).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(remove).performScrollTo().assertIsDisplayed()
        val image = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/tests/screenshots/budget-cancel-scheduled.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        rule.onNodeWithText(remove).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            store.loadBudgetHistories().single().entries.size == 2
        }
        org.junit.Assert.assertNull(store.loadBudgetHistories().single().inForce(next))
    }

    @Test
    fun `a draft belongs to the month it was typed in and is not saved after navigating away`() {
        val (store, _) = spent()
        val jan = dec.plusMonths(1)
        SetBudget(store) { dec.atDay(1) }("f", egp("3000"), false, jan)
        show(store)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Food").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("1500")
        rule.onNodeWithText(ctx.getString(R.string.budgets_month_next)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.budgets_cancel_scheduled)).fetchSemanticsNodes().isNotEmpty()
        }
        val save = rule.onNodeWithText(ctx.getString(R.string.budgets_save))
        save.performScrollTo().assertIsNotEnabled()
        // Issue 443: the category is offered in January too, now labelled as a change, but the draft
        // does not come with it - the month it was typed in is the month it was meant for. Picking a
        // category is not enough on its own; the amount has to be entered again for this month.
        rule.onNodeWithText("Transport").performScrollTo().performClick()
        save.performScrollTo().assertIsNotEnabled()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("1500")
        save.performScrollTo().assertIsEnabled()
        // And nothing has been written: the screen was only navigated and typed into.
        assertEquals(1, store.loadBudgetHistories().single().entries.size)
    }

    @Test
    fun `an already open January switches cancel to remove as the Cairo month turns`() {
        val (store, _) = spent()
        val jan = dec.plusMonths(1)
        SetBudget(store) { dec.atDay(1) }("f", egp("3000"), false, jan)
        val date = AtomicReference(dec.atEndOfMonth())
        val firstWait = AtomicBoolean(true)
        val midnight = CompletableDeferred<Unit>()
        rule.setContent {
            MaterialTheme {
                Surface {
                    BudgetsScreen(store, {}, today = date::get, waitForNextDay = {
                        if (firstWait.getAndSet(false)) midnight.await() else awaitCancellation()
                    })
                }
            }
        }
        val nextButton = ctx.getString(R.string.budgets_month_next)
        val cancel = ctx.getString(R.string.budgets_cancel_scheduled)
        val remove = ctx.getString(R.string.budgets_remove)
        rule.onNodeWithText(nextButton).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(cancel).fetchSemanticsNodes().isNotEmpty()
        }
        rule.runOnIdle {
            date.set(jan.atDay(1))
            midnight.complete(Unit)
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(remove).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText(cancel).assertCountEquals(0)
        rule.onNodeWithText(ctx.getString(R.string.budgets_month_previous)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.budgets_closed_read_only)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    @Config(sdk = [29], qualifiers = "w360dp-h780dp-xhdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `an unreportable old budget can be ended without hiding a readable one`() {
        val (store, _) = spent()
        val old = YearMonth.of(1900, 1)
        SetBudget(store) { old.atDay(1) }("f", egp("1000"), true, old)
        SetBudget(store) { dec.atDay(1) }("t", egp("800"), false, dec)
        show(store)
        val failure = ctx.getString(R.string.budgets_figures_unavailable)
        val validLimit = ctx.getString(R.string.budgets_limit, shown(egp("800")))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(failure).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(validLimit).performScrollTo().assertIsDisplayed()
        val removeFirst = rule.onAllNodesWithText(ctx.getString(R.string.budgets_remove)).onFirst()
        removeFirst.performScrollTo()
        val out = File("build/reports/tests/screenshots/budget-unavailable-recovery.png")
        out.parentFile?.mkdirs()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        out.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        removeFirst.performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            store.loadBudgetHistories().single { it.categoryId == "f" }.inForce(dec) == null
        }
        assertEquals(egp("800"), store.loadBudgetHistories().single { it.categoryId == "t" }.inForce(dec)?.limit)
    }

    @Test
    fun `the month at the top moves by calendar months`() {
        val (store, _) = spent()
        show(store)

        val december = monthLabel(dec, Locale(language), arabicDigits)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(december).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(december).assertIsDisplayed()

        rule.onNodeWithText(ctx.getString(R.string.budgets_month_next)).performClick()
        val january = monthLabel(YearMonth.of(2027, 1), Locale(language), arabicDigits)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(january).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(january).assertIsDisplayed()

        rule.onNodeWithText(ctx.getString(R.string.budgets_month_previous)).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(december).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a rollover budget draws the amount it carried in`() {
        val (store, _) = spent()
        // Started in November with no November spending, so December carries a whole limit.
        SetBudget(store) { dec.minusMonths(1).atDay(1) }("f", egp("3000"), rollover = true, startMonth = YearMonth.of(2026, 11))
        show(store)

        val carried = ctx.getString(R.string.budgets_carried, shown(egp("3000")))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(carried).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(carried).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.budgets_allowance, shown(egp("6000")))).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.budgets_remaining, shown(egp("4800")))).assertIsDisplayed()
    }

    @Test
    fun `a month whose read failed does not keep the previous month's figures on screen`() {
        val (store, _) = spent()
        SetBudget(store) { dec.atDay(1) }("f", egp("3000"), rollover = false, startMonth = dec)
        val flaky = object : LedgerRepository by store {
            var fail = false
            override fun readStored(): Ledger {
                if (fail) throw IllegalStateException("the ledger could not be read")
                return store.readStored()
            }
        }
        show(flaky)

        val limit = ctx.getString(R.string.budgets_limit, shown(egp("3000")))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(limit).fetchSemanticsNodes().isNotEmpty()
        }

        flaky.fail = true
        rule.onNodeWithText(ctx.getString(R.string.budgets_month_next)).performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.budgets_load_failed)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText(limit).assertCountEquals(0)
    }

    /**
     * #272: a save whose reload fails must not leave the just-saved category on offer.
     *
     * The chips are drawn from the budget list, and the store replaces a budget on the same
     * category rather than refusing it, so a chip that survived a failed reload would let a second
     * save replace the budget the first one created. The screen drops the snapshot before re-reading
     * and now draws no chip until a read succeeds.
     */
    @Test
    fun `a save whose reload failed offers no category to save onto again`() {
        val (store, _) = spent()
        val flaky = object : LedgerRepository by store {
            /** The first read after a budget write fails, which is the reload that follows a save. */
            var failReadAfterWrite = false

            override fun appendBudgetEntry(categoryId: String, entry: BudgetEntry) {
                store.appendBudgetEntry(categoryId, entry)
                failReadAfterWrite = true
            }

            override fun readStored(): Ledger {
                if (failReadAfterWrite) {
                    failReadAfterWrite = false
                    throw IllegalStateException("the ledger could not be read")
                }
                return store.readStored()
            }
        }
        show(flaky)

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Food").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("2500")
        rule.onNodeWithText(ctx.getString(R.string.budgets_save)).performScrollTo().performClick()

        // The reload failed and the screen says so.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.budgets_load_failed)).fetchSemanticsNodes().isNotEmpty()
        }
        // The budget is in the store, and Food is not offered: a second save on it would replace
        // this budget instead of creating one.
        org.junit.Assert.assertEquals("f", store.loadBudgetHistories().single().inForce(dec)!!.categoryId)
        rule.onAllNodesWithText("Food").assertCountEquals(0)
        rule.onAllNodesWithText(ctx.getString(R.string.budgets_save)).assertCountEquals(0)
    }

    @Test
    fun `a month whose read is still running does not show the previous month's figures`() {
        val (store, _) = spent()
        SetBudget(store) { dec.atDay(1) }("f", egp("3000"), rollover = false, startMonth = dec)
        val release = CountDownLatch(1)
        val hold = AtomicBoolean(false)
        val slow = object : LedgerRepository by store {
            override fun readStored(): Ledger {
                if (hold.get()) release.await()
                return store.readStored()
            }
        }
        show(slow)

        val limit = ctx.getString(R.string.budgets_limit, shown(egp("3000")))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(limit).fetchSemanticsNodes().isNotEmpty()
        }

        // January's read is held open, so the screen is looked at while it is still running.
        hold.set(true)
        rule.onNodeWithText(ctx.getString(R.string.budgets_month_next)).performClick()
        rule.waitForIdle()

        // Neither December's figures nor the "no budgets" line may appear under January: the first
        // would be another month's money, the second would claim January has no budget before anyone
        // has read it.
        rule.onAllNodesWithText(limit).assertCountEquals(0)
        rule.onAllNodesWithText(ctx.getString(R.string.budgets_empty)).assertCountEquals(0)

        // Released, January's read lands: the budget started in December, so January has it too and
        // its figures appear. What was pending was the figures, not the absence of them.
        release.countDown()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(limit).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(limit).assertIsDisplayed()
    }

    @Test
    fun `a month with no budgets whose read is still running does not say there are none`() {
        // No budget is set: December's view is the empty one, and January's must not inherit it.
        val (store, _) = spent()
        val release = CountDownLatch(1)
        val hold = AtomicBoolean(false)
        val slow = object : LedgerRepository by store {
            override fun readStored(): Ledger {
                if (hold.get()) release.await()
                return store.readStored()
            }
        }
        show(slow)

        val empty = ctx.getString(R.string.budgets_empty)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(empty).fetchSemanticsNodes().isNotEmpty()
        }

        hold.set(true)
        rule.onNodeWithText(ctx.getString(R.string.budgets_month_next)).performClick()
        rule.waitForIdle()

        // January has not been read, so the screen says nothing about it rather than carrying
        // December's "no budgets" over to it.
        rule.onAllNodesWithText(empty).assertCountEquals(0)

        release.countDown()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(empty).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a save in flight disables the form and the month navigation`() {
        val (store, _) = spent()
        val release = CountDownLatch(1)
        val hold = AtomicBoolean(false)
        val slow = object : LedgerRepository by store {
            override fun appendBudgetEntry(categoryId: String, entry: BudgetEntry) {
                if (hold.get()) release.await()
                store.appendBudgetEntry(categoryId, entry)
            }
        }
        show(slow)

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Food").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("2500")

        // The write is held open, so the screen is looked at while it is in flight.
        hold.set(true)
        rule.onNodeWithText(ctx.getString(R.string.budgets_save)).performScrollTo().performClick()
        rule.waitForIdle()

        // Nothing the write depends on can be changed while it runs: not the category, not the
        // amount, not the roll-over, and not the month the budget is being filed under.
        rule.onNodeWithText(ctx.getString(R.string.budgets_save)).assertIsNotEnabled()
        rule.onNodeWithText("Food").assertIsNotEnabled()
        // The amount field is still on screen, and it takes no text while the write runs: Compose
        // drops a disabled field's text-entry semantics, so "present and disabled" is asserted as
        // presence by its label plus the absence of anything that accepts input. Revert the field's
        // disabling and an editable input appears, which fails this.
        rule.onAllNodesWithText(ctx.getString(R.string.budgets_amount_label)).onFirst().assertExists()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        rule.onNodeWithText(ctx.getString(R.string.budgets_month_next)).assertIsNotEnabled()
        rule.onNodeWithText(ctx.getString(R.string.budgets_month_previous)).assertIsNotEnabled()
        rule.onNode(isToggleable()).assertIsNotEnabled()

        release.countDown()
    }

    @Test
    fun `a refused save says so, keeps the form usable, and the retry lands`() {
        val (store, _) = spent()
        val refuse = AtomicBoolean(true)
        val refusing = object : LedgerRepository by store {
            override fun appendBudgetEntry(categoryId: String, entry: BudgetEntry) {
                if (refuse.get()) throw IllegalStateException("the write was refused")
                store.appendBudgetEntry(categoryId, entry)
            }
        }
        show(refusing)

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Food").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("2500")
        rule.onNodeWithText(ctx.getString(R.string.budgets_save)).performScrollTo().performClick()

        // The write was refused. The screen says the action failed rather than pretending, nothing
        // was stored, and the form is left usable with what the user typed so the same save can be
        // tried again. Revert the refusal handling and the failure message never appears; leave the
        // form disabled after a rejection and the retry below cannot be clicked.
        val failed = ctx.getString(R.string.budgets_action_failed)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(failed).fetchSemanticsNodes().isNotEmpty()
        }
        org.junit.Assert.assertEquals(0, store.loadBudgetHistories().count { it.categoryId == "f" })
        rule.onNodeWithText(ctx.getString(R.string.budgets_save)).assertIsEnabled()
        rule.onAllNodesWithText(ctx.getString(R.string.budgets_amount_label)).onFirst().assertExists()

        // The retry goes through and the budget is stored.
        refuse.set(false)
        rule.onNodeWithText(ctx.getString(R.string.budgets_save)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            store.loadBudgetHistories().any { it.categoryId == "f" }
        }
        val savedLimit = ctx.getString(R.string.budgets_limit, shown(egp("2500")))
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(savedLimit).fetchSemanticsNodes().isNotEmpty()
        }
        val entries = store.loadBudgetHistories().single { it.categoryId == "f" }.entries
        assertEquals(listOf(Budget("f", egp("2500"), rollover = false, startMonth = dec)), entries)
    }
}
