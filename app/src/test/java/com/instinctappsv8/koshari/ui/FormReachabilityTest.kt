package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The primary action of a form must be reachable while the keyboard is up.
 *
 * On Android 15 and 16 edge-to-edge is enforced at targetSdk 36, so the window does not resize for
 * the IME: the keyboard is an overlay and the form has to shrink for it itself (imePadding). This
 * test composes the form in the height that leaves, at 360dp wide, in both locales, and asserts the
 * button can be brought fully into view. A form that merely scrolls while the button stays under
 * the keyboard fails the assertion, which is the point of checking the button's bounds and not just
 * that the container can scroll.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FormReachabilityTest {

    @get:Rule
    val rule = createComposeRule()

    /** What a 360x640dp screen has left above a keyboard that takes about half of it. */
    private val visibleHeight = 300.dp

    /**
     * A node's own bounds in the root, before any parent clips it. `boundsInRoot` is the clipped
     * rectangle, so a control that hangs half outside its container reports bounds inside it and an
     * assertion against the container can never fail.
     */
    private fun ownBounds(node: androidx.compose.ui.semantics.SemanticsNode) = androidx.compose.ui.geometry.Rect(
        node.positionInRoot,
        androidx.compose.ui.geometry.Size(node.size.width.toFloat(), node.size.height.toFloat()),
    )

    private fun check(tag: String) {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val repo = LedgerStore(db)
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.requiredHeight(visibleHeight).fillMaxWidth()) {
                        AddAccountScreen(repo = repo, today = java.time.LocalDate.of(2027, 1, 1), onCreated = {}, onCancel = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Wallet")
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("150")

        val add = rule.onNodeWithText(ctx.getString(R.string.account_add))
        val before = add.fetchSemanticsNode().boundsInRoot
        val scroll = rule.onNode(hasScrollAction()).fetchSemanticsNode()
        val range = scroll.config[SemanticsProperties.VerticalScrollAxisRange]
        val visiblePx0 = with(rule.density) { visibleHeight.toPx() }
        assertTrue(
            "$tag: the scroll container is ${scroll.boundsInRoot.height}px tall, not the $visiblePx0 px " +
                "the test asked for, so the squeeze did not apply",
            kotlin.math.abs(scroll.boundsInRoot.height - visiblePx0) <= 1f,
        )
        println("DIAG[$tag] scrollNode bounds=${scroll.boundsInRoot} max=${range.maxValue()} " +
            "buttonBefore=${before.top}..${before.bottom}")
        println("DIAG[$tag] TREE\n" + rule.onRoot().printToString(maxDepth = 4))
        add.performScrollTo()
        rule.waitForIdle()
        val after = add.fetchSemanticsNode().boundsInRoot
        val rangeAfter = rule.onNode(hasScrollAction()).fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
        println("DIAG[$tag] buttonAfter=${after.top}..${after.bottom} maxAfter=${rangeAfter.maxValue()}")
        add.assertIsDisplayed()
        // The visible area is what the keyboard leaves, not the whole window: measure against the
        // constrained box, otherwise the assertion passes on a full-height layout and proves nothing.
        // The visible area is the scroll container itself: that is the box the keyboard shrinks.
        val container = rule.onNode(hasScrollAction()).fetchSemanticsNode().boundsInRoot
        // The button's own bounds, not its clipped ones: a node's clipped bounds are cut to its
        // parent, so a button half outside the container reports bounds that are inside it by
        // definition and the assertion below could never fail (issue 122, item 60). `positionInRoot`
        // and `size` are the node's layout geometry before clipping; `unclippedBoundsInRoot` is
        // internal in this Compose version.
        val bounds = ownBounds(add.fetchSemanticsNode())
        println("REACH[$tag] container=${container.top}..${container.bottom} " +
            "button=${bounds.top}..${bounds.bottom}")
        assertTrue(
            "$tag: the Add button is not fully inside the scroll container: " +
                "button=${bounds.top}..${bounds.bottom} container=${container.top}..${container.bottom}",
            bounds.top >= container.top && bounds.bottom <= container.bottom,
        )
        db.close()
    }

    @Test
    fun english() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h640dp-xhdpi")
        check("en")
    }

    @Test
    fun arabic() {
        RuntimeEnvironment.setQualifiers("ar-rEG-w360dp-h640dp-xhdpi")
        check("ar")
    }

    /**
     * The budgets form is a form: its save button has to be reachable while the keyboard is up, which
     * on targetSdk 36 means the screen has to shrink for the keyboard itself.
     *
     * The keyboard is supplied as insets at full height rather than by shrinking the parent box the
     * way the account case above does. A box the test already shrank stays shrank whether or not the
     * screen shrinks itself, so it would keep passing with the form's keyboard padding removed. Here
     * the container the form scrolls in is measured against the window minus the inset, and the only
     * thing that can make it that much shorter is the screen's own padding.
     */
    private fun checkBudgets(tag: String) {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val repo = LedgerStore(db)
        repo.saveCategories(listOf(Category("f", "Food", CategoryKind.EXPENSE)))
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    BudgetsScreen(
                        repo = repo,
                        onClose = {},
                        today = { java.time.LocalDate.of(2026, 12, 15) },
                        keyboardInsets = WindowInsets(bottom = visibleHeight),
                    )
                }
            }
        }
        // The chips are drawn from the ledger read, so wait for the one this test selects.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Food").performScrollTo().performClick()
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("2500")

        val save = rule.onNodeWithText(ctx.getString(R.string.budgets_save))
        val insetPx = with(rule.density) { visibleHeight.toPx() }
        val windowPx = rule.onNode(isRoot()).fetchSemanticsNode().boundsInRoot.height
        val scroll = rule.onAllNodes(hasScrollAction()).onFirst().fetchSemanticsNode()
        assertTrue(
            "$tag: the budgets form scrolls in ${scroll.boundsInRoot.height}px, not the " +
                "${windowPx - insetPx}px the ${windowPx}px window leaves above a $visibleHeight keyboard, " +
                "so the form did not shrink for the keyboard",
            kotlin.math.abs(scroll.boundsInRoot.height - (windowPx - insetPx)) <= 1f,
        )
        save.performScrollTo()
        rule.waitForIdle()
        val container = rule.onAllNodes(hasScrollAction()).onFirst().fetchSemanticsNode().boundsInRoot
        // Unclipped, for the same reason as the account case: clipped bounds are inside the parent by
        // construction, so a partly hidden save button would pass this assertion.
        val bounds = ownBounds(save.fetchSemanticsNode())
        assertTrue(
            "$tag: the save button is not fully inside the scroll container: " +
                "button=${bounds.top}..${bounds.bottom} container=${container.top}..${container.bottom}",
            bounds.top >= container.top && bounds.bottom <= container.bottom,
        )
        db.close()
    }

    @Test
    fun budgets_english() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h640dp-xhdpi")
        checkBudgets("budgets-en")
    }

    @Test
    fun budgets_arabic() {
        RuntimeEnvironment.setQualifiers("ar-rEG-w360dp-h640dp-xhdpi")
        checkBudgets("budgets-ar")
    }
}
