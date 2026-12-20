package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.CategoryColours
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
 * The domain tests prove the tree rules; this checks the part a person reads. That a folder, its
 * parent and its sub are all on screen, that the screen carries no money at all (Owner, 18:46: the
 * figures belong to the summary screen), that the drag handle moves a row through its own
 * accessibility actions so the same result is reachable without a drag, that a category created on
 * the screen arrives in the tree, and that the picker draws every shipped icon.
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

    /** An amount as the app draws it, so "no money on this screen" is asserted in the real form. */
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

    /** The same tree with money in it, so the screen can be checked for not drawing any. */
    private fun spent(): LedgerStore {
        val store = tree()
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("20000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        AddExpense(store)(cash.id, "c", egp("30"), LocalDate.of(2026, 12, 5), now.minusSeconds(600))
        AddExpense(store)(cash.id, "g", egp("100"), LocalDate.of(2026, 12, 6), now.minusSeconds(300))
        return store
    }

    private fun show(store: LedgerRepository) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    CategoriesScreen(repo = store, onClose = {})
                }
            }
        }
    }

    private fun awaitText(text: String) {
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `the tree draws the folder, its parent and its sub, and no money at all`() {
        show(spent())
        awaitText("Food")

        rule.onNodeWithText("Food").assertIsDisplayed()
        rule.onNodeWithText("Eating out").assertIsDisplayed()
        rule.onNodeWithText("Cafe").assertIsDisplayed()
        rule.onNodeWithText("Groceries").assertExists()

        // F-040 (Owner, 18:46): no figure and no period control on this screen.
        assertTrue(
            "the category screen must not draw a figure",
            rule.onAllNodesWithText(shown(egp("30"))).fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "the category screen must not draw a figure",
            rule.onAllNodesWithText(shown(egp("100"))).fetchSemanticsNodes().isEmpty(),
        )
        // And no zero-valued figure either: removing the control but still drawing "0" on every
        // row would pass the two assertions above (CodeRabbit 4916914472).
        assertTrue(
            "the category screen must not draw a zero figure either",
            rule.onAllNodesWithText(shown(egp("0"))).fetchSemanticsNodes().isEmpty(),
        )
        rule.onNodeWithContentDescription(ctx.getString(R.string.insights_next_month)).assertDoesNotExist()
    }

    @Test
    fun `the drag handle moves a row within its sibling group through its own actions`() {
        val store = tree()
        show(store)
        awaitText("Food")

        // Food and Groceries are the two expense roots, Food first. The row carries the handle's
        // move up and move down as custom actions, which is the accessible route to what a drag
        // does, and the first row is Food.
        val firstRow = rule.onAllNodesWithContentDescription(ctx.getString(R.string.category_drag_handle))
            .onFirst()
            .fetchSemanticsNode()
        val moveDown = firstRow.config[SemanticsActions.CustomActions]
            .first { it.label == ctx.getString(R.string.category_move_down) }
        moveDown.action()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            store.readStored().categories.getValue("f").sortOrder == 1
        }
        assertEquals(1, store.readStored().categories.getValue("f").sortOrder)
        assertEquals(0, store.readStored().categories.getValue("g").sortOrder)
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
    fun `a parent that is not a root is offered as a destination`() {
        show(tree())
        awaitText("Food")

        rule.onNodeWithText(ctx.getString(R.string.category_new)).performScrollTo().performClick()
        // "Eating out" sits under Food: a sub under it is a valid destination, so it must be
        // offered rather than only the roots. Two nodes carry the name now - the row and the chip.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Eating out").fetchSemanticsNodes().size == 2
        }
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
        CategoryIcons.NAMES.forEach { name ->
            rule.onNodeWithContentDescription(ctx.getString(iconLabelRes(name))).assertExists()
        }
    }

    @Test
    fun `the icon picker names each icon in words, not by its storage token`() {
        // "basket" is the name of a drawable. Read out on an Arabic screen it is an English file
        // name, so the token must not reach accessibility services at all (issue 304, 4915993879).
        show(tree())
        awaitText("Food")

        rule.onNodeWithText(ctx.getString(R.string.category_new)).performScrollTo().performClick()
        CategoryIcons.NAMES.forEach { name ->
            assertEquals(
                "the $name token is read out as if it were a word",
                0,
                rule.onAllNodesWithContentDescription(name).fetchSemanticsNodes().size,
            )
        }
    }

    @Test
    fun `every colour swatch has a name and says whether it is the chosen one`() {
        show(tree())
        awaitText("Food")

        rule.onNodeWithText(ctx.getString(R.string.category_new)).performScrollTo().performClick()
        CategoryColours.PALETTE.forEach { hex ->
            rule.onNodeWithContentDescription(ctx.getString(colourLabelRes(hex))).assertExists()
        }

        // The swatch row scrolls sideways, and a pointer click on a control inside it lands on the
        // scroll container instead, so the click goes through the control's own action.
        val blue = ctx.getString(colourLabelRes("#1B5E9E"))
        rule.onNodeWithContentDescription(blue).performScrollTo().assertIsNotSelected()
        rule.onNodeWithContentDescription(blue).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithContentDescription(blue).assertIsSelected()
    }

    @Test
    fun `every shipped colour and icon has its own word in both languages`() {
        val names = CategoryIcons.NAMES.map { ctx.getString(iconLabelRes(it)) }
        assertEquals("two icons share a name", names.size, names.toSet().size)
        val colours = CategoryColours.PALETTE.map { ctx.getString(colourLabelRes(it)) }
        assertEquals("two colours share a name", colours.size, colours.toSet().size)
        assertTrue(
            "a shipped value has no label",
            names.none { it.isBlank() } && colours.none { it.isBlank() },
        )
    }

    @Test
    fun `a drop lands on the sibling under it when a subtree sits between two roots`() {
        // Food (with two children) then Groceries then Transport. Rows are 88px, so the displayed
        // tops are Food 0, its children 88 and 176, Groceries 264, Transport 352.
        val tops = listOf(0f, 264f, 352f)
        // Dragging Food down past its subtree and over Groceries: a distance of three rows, which
        // the old arithmetic read as three sibling moves and saved Transport-first.
        val landed = dropTargetIndex(
            siblingTops = tops,
            draggedTop = 0f,
            draggedHeight = 88f,
            dragOffset = 3 * 88f,
        )
        assertEquals("Food belongs after Groceries, not after Transport", 1, landed)

        // A small drag keeps it where it is, and a drag past the end clamps to the last slot.
        assertEquals(0, dropTargetIndex(tops, draggedTop = 0f, draggedHeight = 88f, dragOffset = 10f))
        assertEquals(2, dropTargetIndex(tops, draggedTop = 0f, draggedHeight = 88f, dragOffset = 900f))
    }
}
