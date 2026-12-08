package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.printToString
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.DebtDirection
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-011's account detail is one scroller. The linked records sit above the history and grow with
 * the account, so as fixed content they could take the room the history needs and leave a screen
 * that cannot be scrolled to reach it. This proves the page scrolls as one list: with a linked
 * section long enough to fill a short viewport, the records at the end of it and the history below
 * are both reachable by scrolling.
 */
/**
 * The page scroller, once the screen has drawn history rows into it.
 *
 * The history is read in the background, so the rows do not exist until that read answers, and a
 * scroll that runs before it has nothing to scroll to: the lazy list has no row to find, and the
 * scroll fails on a screen that is drawing correctly. Waiting on the drawn row count is also what
 * lets the test tell a right answer from a wrong one, because a screen that dropped the rows
 * leaves the count at zero.
 */
private val drewHistoryRows = SemanticsMatcher("the page scroller was drawn with history rows") { node ->
    val tag = node.config.getOrNull(SemanticsProperties.TestTag)
    tag != null && tag.startsWith(AccountDetailTags.historyPrefix) &&
        (tag.substringAfterLast(':').toIntOrNull() ?: 0) > 0
}

private val anyScroller = SemanticsMatcher("the page scroller, whatever it says it holds") { node ->
    val tag = node.config.getOrNull(SemanticsProperties.TestTag)
    tag != null && tag.startsWith(AccountDetailTags.historyPrefix)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccountDetailScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun diag(where: String) {
        runCatching {
            val nodes = rule.onAllNodes(anyScroller).fetchSemanticsNodes()
            println("DIAG[" + where + "] scrollers=" + nodes.size)
            nodes.forEach { n ->
                println(
                    "DIAG[" + where + "] tag=" + n.config.getOrNull(SemanticsProperties.TestTag) +
                        " collection=" + n.config.getOrNull(SemanticsProperties.CollectionInfo) +
                        " range=" + n.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) +
                        " children=" + n.children.size,
                )
            }
        }.onFailure { println("DIAG[" + where + "] node dump failed: " + it) }
        runCatching { println("DIAG[" + where + "] tree:\n" + rule.onRoot().printToString()) }
            .onFailure { println("DIAG[" + where + "] tree dump failed: " + it) }
    }

    private fun awaitUntil(where: String, condition: () -> Boolean) {
        try {
            rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS, condition = condition)
        } catch (t: Throwable) {
            diag("wait[" + where + "]")
            throw t
        }
    }

    private fun tryScrollBy(text: String) {
        val scroller = rule.onNode(anyScroller)
        val viewport = runCatching { scroller.fetchSemanticsNode().size.height.toFloat() }.getOrDefault(400f)
        var found = false
        for (step in 1..6) {
            var consumed = false
            runCatching {
                scroller.performSemanticsAction(SemanticsActions.ScrollBy) { consumed = it(0f, viewport) }
            }.onFailure { println("DIAG[scrollBy/" + step + "] action failed: " + it) }
            rule.waitForIdle()
            found = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            println("DIAG[scrollBy/" + step + "] consumed=" + consumed + " found=" + found)
            if (found || !consumed) break
        }
        println("DIAG[scrollBy] reached=" + found)
        diag("scrollBy/end")
    }

    private fun scrollToWithDiag(text: String) {
        val failure = runCatching {
            rule.onNode(drewHistoryRows).performScrollToNode(hasText(text))
        }.exceptionOrNull()
        if (failure == null) {
            println("DIAG scroll[" + text + "] ok")
            return
        }
        diag("scroll[" + text + "]/first")
        var recovered = false
        var frames = 0
        for (round in 1..10) {
            repeat(10) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
            }
            frames += 10
            val present = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            val nodes = runCatching { rule.onAllNodes(anyScroller).fetchSemanticsNodes() }.getOrNull()
            val line = if (nodes == null) {
                "dump-failed"
            } else {
                nodes.joinToString(";") { n ->
                    "tag=" + n.config.getOrNull(SemanticsProperties.TestTag) +
                        " collection=" + n.config.getOrNull(SemanticsProperties.CollectionInfo) +
                        " range=" + n.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) +
                        " children=" + n.children.size
                }
            }
            println("DIAG[recover/" + frames + "] present=" + present + " " + line)
            if (present) {
                recovered = true
                break
            }
        }
        println("DIAG[recover] recovered=" + recovered + " frames=" + frames)
        val second = runCatching { rule.onNode(drewHistoryRows).performScrollToNode(hasText(text)) }
        println("DIAG scroll[" + text + "]/second=" + second.isSuccess)
        if (second.isFailure) tryScrollBy(text)
        throw failure
    }

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        return store
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h400dp-xxhdpi")
    fun `a long linked section scrolls, and the history below it is reachable`() {
        val store = store()
        val today = LocalDate.now()
        AddAccount(store)(
            ctx.getString(R.string.default_cash_account), AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.load().accounts.values.first { it.kind == AccountKind.CASH }.id
        repeat(20) { i ->
            AddExpense(store)(
                cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z").plusSeconds(i.toLong()),
                null,
            )
        }
        // The linked section is what makes the page long: twelve records, each a row of its own.
        val repo = object : LedgerRepository by store {
            override fun loadDebts(): List<Debt> = (1..12).map { n ->
                Debt(
                    id = "d$n",
                    direction = DebtDirection.LENT,
                    counterparty = "Person $n",
                    trackingAccountId = cashId,
                    principal = egp("100.00"),
                    date = today,
                )
            }
        }

        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = cashId)
                }
            }
        }
        awaitUntil("test1/linked-title") {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_linked_title)).fetchSemanticsNodes().isNotEmpty()
        }

        awaitUntil("test1/history-rows") {
            rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isNotEmpty()
        }
        // The last linked record is below the fold on a 400dp viewport, and scrolling has to reach it.
        // All fixture debts share a date, so the order is by id as a string: d1, d10, d11, d12, d2 ...
        // d9. Person 9 is therefore last, and a screen that drew only the first four would fail here.
        scrollToWithDiag("Debt with Person 9")
        rule.onNodeWithText("Debt with Person 9").assertIsDisplayed()
        // And the history below it is reachable in the same scroller rather than buried under it.
        // The target is the row's own date line, which only a history row draws: the summary above
        // it draws the closing balance and the net movement, and the linked section draws names and
        // figures, so a matcher on 10.00 can be satisfied by the summary while every history row is
        // missing or unreachable. The date line is also the row itself rather than a count of rows,
        // which says what the screen was given and not what the list composed.
        val rowDate = today.format(
            java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("en-GB")),
        )
        scrollToWithDiag(rowDate)
        rule.onAllNodesWithText(rowDate)[0].assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h400dp-xxhdpi")
    fun `a failed linked read is reported, and the screen keeps its history`() {
        val store = store()
        val today = LocalDate.now()
        AddAccount(store)(
            ctx.getString(R.string.default_cash_account), AccountKind.CASH, egp("5000.00"), "o",
            today.minusMonths(2), Instant.parse("2026-12-01T08:00:00Z"),
        )
        val cashId = store.load().accounts.values.first { it.kind == AccountKind.CASH }.id
        AddExpense(store)(
            cashId, "f", egp("10.00"), today, Instant.parse("2026-12-05T07:00:00Z"), null,
        )
        // The history read succeeds and the linked read fails, which is the case the screen has to
        // survive: before the handler existed the exception left the LaunchedEffect and took the
        // whole screen with it, so this test fails on that code.
        val repo = object : LedgerRepository by store {
            override fun loadDebts(): List<Debt> =
                throw IllegalStateException("the debt table could not be read")
        }

        rule.setContent {
            MaterialTheme {
                Surface {
                    AccountDetailScreen(repo = repo, accountId = cashId)
                }
            }
        }

        awaitUntil("test2/linked-unavailable") {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_linked_unavailable))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.detail_linked_unavailable)).assertIsDisplayed()
        // And the section does not pretend the account has nothing attached: the failure is what is
        // drawn, not an empty list.
        assertTrue(
            "a failed read was drawn as an empty section",
            rule.onAllNodesWithText(ctx.getString(R.string.detail_linked_title))
                .fetchSemanticsNodes().isNotEmpty(),
        )
        // The history is still there, so the page is standing rather than crashed. The row sits
        // below the fold at this viewport, and the summary also draws 10.00, so the assertion
        // scrolls to the row's own date line: an assertion on the amount would pass even if every
        // history row had been dropped, and one on the date without scrolling would fail because a
        // lazy list never composes the items below the fold.
        val rowDate = today.format(
            java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("en-GB")),
        )
        // The history read answers after the linked read, so the rows are not in the list yet when
        // the failure above is on screen: without this wait the scroll runs against a list that has
        // nothing to scroll to, which is the failure this test was filed for.
        awaitUntil("test2/history-rows") {
            rule.onAllNodes(drewHistoryRows).fetchSemanticsNodes().isNotEmpty()
        }
        scrollToWithDiag(rowDate)
        rule.onNodeWithText(rowDate).assertIsDisplayed()
    }
}
