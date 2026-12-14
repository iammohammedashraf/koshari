package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.CategoryIcons
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * F-040: what the category screen actually draws.
 *
 * The domain tests prove the tree rules and the roll-up arithmetic; this checks the part a person
 * reads. That a folder, its parent and its sub are all on screen, that a container's figure is what
 * sits under it for the month on screen while a leaf's is its own, that a month with nothing in it
 * reads as zero rather than as a blank that looks like a failed read, that the month moves, and that
 * a category created on the screen arrives in the tree.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CategoriesScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = RuntimeEnvironment.getApplication()
    private val now: Instant = Instant.parse("2026-12-15T09:00:00Z")
    private val language = Locale.getDefault().language
    private val arabicDigits = usesArabicIndicDigits(AppSettings().digits, language)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    /** An amount as the screen draws it: the app's own pattern, with the setting's digits. */
    private fun shown(money: Money): String =
        amountText(money.format(), arabicDigits, ctx.getString(R.string.amount_with_currency))

    /** Food > Eating out > Cafe, plus a top-level Groceries, all expense categories. */
    private fun tree(): LedgerStore {
        val store = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE, sortOrder = 0),
                Category("p", "Eating out", CategoryKind.EXPENSE, parentId = "f", sortOrder = 0),
                Category("c", "Cafe", CategoryKind.EXPENSE, parentId = "p", sortOrder = 0),
                Category("g", "Groceries", CategoryKind.EXPENSE, sortOrder = 1),
            ),
        )
        return store
    }

    /** 30 in December on the sub, 100 on the leaf. */
    private fun spent(): LedgerStore {
        val store = tree()
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("20000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        AddExpense(store)(cash.id, "c", egp("30"), LocalDate.of(2026, 12, 5), now.minusSeconds(600))
        AddExpense(store)(cash.id, "g", egp("100"), LocalDate.of(2026, 12, 6), now.minusSeconds(300))
        return store
    }

    private fun show(store: LedgerRepository, day: LocalDate = LocalDate.of(2026, 12, 15)) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    CategoriesScreen(repo = store, onClose = {}, today = { day })
                }
            }
        }
    }

    private fun awaitText(text: String) {
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun countOf(text: String): Int =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().size

    @Test
    fun `the tree draws the folder, its parent and its sub, each with the month's figure`() {
        show(spent())
        awaitText("Food")

        rule.onNodeWithText("Food").assertIsDisplayed()
        rule.onNodeWithText("Eating out").assertIsDisplayed()
        rule.onNodeWithText("Cafe").assertIsDisplayed()
        rule.onNodeWithText("Groceries").assertExists()

        // The container's figure is what sits under it: Food, Eating out and Cafe all read 30.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { countOf(shown(egp("30"))) == 3 }
        // The leaf outside that subtree reads its own 100.
        rule.onNodeWithText(shown(egp("100"))).assertExists()
    }

    @Test
    fun `a month with nothing in it reads as zero rather than as a blank`() {
        // January 2027 has no postings at all.
        show(spent(), day = LocalDate.of(2027, 1, 15))
        awaitText("Food")

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { countOf(shown(egp("0"))) >= 4 }
        rule.onAllNodesWithText(shown(egp("30"))).fetchSemanticsNodes().let {
            // Nothing from December leaks into January's column.
            assert(it.isEmpty()) { "December's figure must not be drawn under January" }
        }
    }

    @Test
    fun `the month control moves the figure, because the figure belongs to the month`() {
        show(spent())
        awaitText("Food")
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { countOf(shown(egp("30"))) == 3 }

        // The same reason the icon chip uses its own action: a coordinate click on a control that
        // sits near the edge of the harness's viewport can miss, and this asserts behaviour rather
        // than where a finger lands.
        rule.onNodeWithContentDescription(ctx.getString(R.string.insights_next_month))
            .performSemanticsAction(SemanticsActions.OnClick)

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { countOf(shown(egp("0"))) >= 4 }
        rule.onNodeWithContentDescription(ctx.getString(R.string.insights_previous_month))
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { countOf(shown(egp("30"))) == 3 }
    }

    @Test
    fun `a category created on the screen arrives in the tree`() {
        show(tree())
        awaitText("Food")

        rule.onNodeWithText(ctx.getString(R.string.category_new)).performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Snacks")
        rule.onNodeWithText(ctx.getString(R.string.entry_category_save)).performScrollTo().performClick()

        awaitText("Snacks")
        rule.onNodeWithText("Snacks").assertExists()
    }

    @Test
    fun `every shipped icon name has art behind it`() {
        // A name in the set without a drawable would draw nothing and look like a broken row.
        CategoryIcons.NAMES.forEach { name ->
            assertTrue("no drawable for $name", categoryIconRes(name) != 0)
        }
    }

    @Test
    fun `the icon picker offers every shipped icon`() {
        show(tree())
        awaitText("Food")

        rule.onNodeWithText(ctx.getString(R.string.category_new)).performScrollTo().performClick()
        // Every name in the set is drawn as a choice, so a name can never be selectable-but-invisible.
        // The store side of choosing one is SetCategoryAppearance's own test, where it is deterministic
        // rather than dependent on a click landing inside a scrolling editor.
        CategoryIcons.NAMES.forEach { name ->
            rule.onNodeWithContentDescription(name).assertExists()
        }
    }

    @Test
    fun `a parent that is not a root is offered as a destination`() {
        show(tree())
        awaitText("Food")

        rule.onNodeWithText(ctx.getString(R.string.category_new)).performScrollTo().performClick()
        // "Eating out" sits under Food: a sub under it is a valid fifth-level-bounded destination,
        // so it must be offered rather than only the roots. Two nodes carry the name now - the tree
        // row and the parent chip - which is exactly what the fix adds.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Eating out").fetchSemanticsNodes().size == 2
        }
    }

    @Test
    fun `a failed read for another month leaves no figure under its heading`() {
        val store = spent()
        var failNext = false
        // The failure this guards against is a read that never lands: December's figures must not
        // stay under a January heading because January's read threw.
        val flaky = object : LedgerRepository by store {
            override fun load(): com.instinctappsv8.koshari.ledger.Ledger {
                if (failNext) throw IllegalStateException("the read failed")
                return store.load()
            }
        }
        show(flaky)
        awaitText("Food")
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { countOf(shown(egp("30"))) == 3 }

        failNext = true
        rule.onNodeWithContentDescription(ctx.getString(R.string.insights_next_month)).performClick()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) { countOf(shown(egp("30"))) == 0 }
        // The heading moved and nothing from December followed it.
        rule.onNodeWithText(ctx.getString(R.string.category_action_failed)).assertExists()
    }
}
