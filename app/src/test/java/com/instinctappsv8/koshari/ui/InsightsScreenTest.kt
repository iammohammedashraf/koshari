package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-102's screen. The behaviour test proves the month's total and its categories are on screen and
 * that a category opens its own months; the screenshot tests render both locales at a real phone
 * width so the pie, the rows and the trend can be looked at rather than assumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InsightsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val shownMonth = YearMonth.of(2026, 12)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    /**
     * @param foodName the category names as the user typed them. A category name is data, not a
     *   resource: there are no seeded categories (F-041 is held), so the only names a real ledger
     *   holds are the ones its owner wrote, and the Arabic render is given Arabic ones for exactly
     *   that reason.
     */
    private fun store(foodName: String = "Food", homeName: String = "Home"): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", foodName, CategoryKind.EXPENSE),
                Category("h", homeName, CategoryKind.EXPENSE),
            ),
        )
        val t = Instant.parse("2026-12-01T08:00:00Z")
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("5000"), "o", LocalDate.of(2026, 6, 1), t)
        AddExpense(store)(cash.id, "f", egp("120.00"), LocalDate.of(2026, 11, 10), t)
        AddExpense(store)(cash.id, "h", egp("480.00"), LocalDate.of(2026, 12, 2), t)
        AddExpense(store)(cash.id, "f", egp("60.00"), LocalDate.of(2026, 12, 3), t)
        return store
    }

    /** A second ledger, as a restore would leave behind: one 777.00 Home expense in December. */
    private fun restoredStore(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("h", "Home", CategoryKind.EXPENSE),
            ),
        )
        val t = Instant.parse("2026-12-01T08:00:00Z")
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("9000"), "o", LocalDate.of(2026, 6, 1), t)
        AddExpense(store)(cash.id, "h", egp("777.00"), LocalDate.of(2026, 12, 2), t)
        return store
    }

    /** A repository whose reads fail, as one left pointing at a database a restore closed would. */
    private class FailingReads(private val delegate: com.instinctappsv8.koshari.domain.LedgerRepository) :
        com.instinctappsv8.koshari.domain.LedgerRepository by delegate {
        override fun readStored(): com.instinctappsv8.koshari.ledger.Ledger =
            throw IllegalStateException("the database this store was opened on is closed")
    }

    /** A repository whose reads take a moment, as a large ledger's would. */
    private class SlowReads(
        private val delegate: com.instinctappsv8.koshari.domain.LedgerRepository,
        private val millis: Long,
    ) : com.instinctappsv8.koshari.domain.LedgerRepository by delegate {
        override fun readStored(): com.instinctappsv8.koshari.ledger.Ledger {
            Thread.sleep(millis)
            return delegate.readStored()
        }
    }

    /**
     * Issue 309: the year arrow must close behind the selection, not behind the report that has
     * loaded. Reading it from the loaded report leaves it enabled for as long as the read takes, and
     * a second tap inside that window takes the selection a year past today and draws that future
     * year's postings.
     */
    @Test
    fun `the year arrow closes as soon as the current year is selected, not when the read lands`() {
        val slow = SlowReads(store(), 400)
        rule.setContent { MaterialTheme { Surface { InsightsScreen(slow, onClose = {}, today = shownMonth) } } }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Home").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Year").performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("2026").fetchSemanticsNodes().isNotEmpty()
        }
        // Step back to 2025, and wait for that year's read to land, which is when the forward arrow
        // opens: that is the state a second tap can be issued from.
        rule.onNodeWithContentDescription("Previous month").performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            runCatching { rule.onNodeWithContentDescription("Next month").assertIsEnabled() }.isSuccess
        }

        rule.onNodeWithContentDescription("Next month").performClick()

        // The selection is back on the current year, so the arrow is closed now — while the read for
        // that year is still running.
        rule.onNodeWithContentDescription("Next month").assertIsNotEnabled()
        rule.onAllNodesWithText("2027").assertCountEquals(0)
    }

    /**
     * Issue 309's other half: a read that fails clears the report, and the forward arrow used to be
     * disabled with it, leaving the screen unable to move on from a period it could not read.
     */
    @Test
    fun `the forward arrow still works after a read fails`() {
        val first = store()
        val repo = androidx.compose.runtime.mutableStateOf<com.instinctappsv8.koshari.domain.LedgerRepository>(first)
        // One month after the month shown, so there is somewhere forward to go.
        rule.setContent { MaterialTheme { Surface { InsightsScreen(repo.value, onClose = {}, today = shownMonth.plusMonths(1)) } } }
        // The month it opens on is the empty one after the month with the ledger in it, so the wait
        // is for the screen itself rather than for a figure.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Year").fetchSemanticsNodes().isNotEmpty()
        }
        // Back one month, to a period that is in the past and can be moved forward from.
        rule.onNodeWithContentDescription("Previous month").performClick()
        rule.waitForIdle()

        repo.value = FailingReads(first)

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("could not be read", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Next month").assertIsEnabled()
    }

    /**
     * The read that lands on a closed handle fails, and the screen has to say so rather than throw
     * out of its effect and close the app. No figure is invented.
     */
    @Test
    fun `a read that fails says so instead of closing the app`() {
        val first = store()
        val repo = androidx.compose.runtime.mutableStateOf<com.instinctappsv8.koshari.domain.LedgerRepository>(first)
        rule.setContent { MaterialTheme { Surface { InsightsScreen(repo.value, onClose = {}, today = shownMonth) } } }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("540.00", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()

        repo.value = FailingReads(first)

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("could not be read", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("could not be read", substring = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText("540.00", substring = true).assertCountEquals(0)
    }

    /**
     * A restore replaces the store under the running app, so a screen already open has to re-read.
     * The summary had the same defect; this is the sibling case, and it is the restore path.
     */
    @Test
    fun `an open insights screen shows the restored ledger when the store is replaced`() {
        val first = store()
        val restored = restoredStore()
        val repo = androidx.compose.runtime.mutableStateOf<com.instinctappsv8.koshari.domain.LedgerRepository>(first)
        rule.setContent { MaterialTheme { Surface { InsightsScreen(repo.value, onClose = {}, today = shownMonth) } } }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("540.00", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()

        repo.value = restored

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("777.00", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("777.00", substring = true).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText("540.00", substring = true).assertCountEquals(0)
    }

    private fun show(store: LedgerStore, homeName: String = "Home") {
        rule.setContent { MaterialTheme { Surface { InsightsScreen(store, onClose = {}, today = shownMonth) } } }
        // The ledger read happens off the main thread; every assertion waits for a node that only
        // exists once it has landed, so nothing here depends on a fixed number of frames.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(homeName).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * Issue 121, item 54: the copy tells an empty month apart from an empty app. Both sentences are
     * the Owner's, in Modern Standard Arabic and its English match.
     */
    @Test
    fun `an empty app says how to start, and an empty month says only that it is empty`() {
        val bare = LedgerStore(
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
            ).allowMainThreadQueries().build(),
        )
        rule.setContent { MaterialTheme { Surface { InsightsScreen(bare, onClose = {}, today = shownMonth) } } }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("No records yet. Add your first entry.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "an empty app must not be told that this month is empty",
            rule.onAllNodesWithText("Nothing recorded in this month.").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `a month with nothing recorded in a ledger that has records keeps the month's copy`() {
        show(store())
        // October has nothing recorded in it; the ledger has November and December.
        rule.onNodeWithContentDescription("Previous month").performClick()
        rule.onNodeWithContentDescription("Previous month").performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Nothing recorded in this month.").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "a ledger with records must not be told it has none",
            rule.onAllNodesWithText("No records yet. Add your first entry.").fetchSemanticsNodes().isEmpty(),
        )
    }

    /**
     * Issue 121, item 52: the figures belong to the month they were read for. Changing the month
     * left the previous month's numbers under the new month's label until the read landed, so the
     * header said one month and everything under it was another.
     */
    @Test
    fun `the previous month's figures are not drawn under the new month's label`() {
        // A read that takes a moment, so the window the finding is about is open when it is checked.
        val repo = SlowReads(store(), 600)
        rule.setContent {
            MaterialTheme { Surface { InsightsScreen(repo, onClose = {}, today = shownMonth) } }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Home").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("540.00", substring = true).onFirst().assertIsDisplayed()
        rule.onNodeWithContentDescription("Previous month").performClick()
        assertTrue(
            "December's total must not stand under November's label",
            rule.onAllNodesWithText("540.00", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("120.00", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * Issue 121, item 55: a percentage follows the digit setting like every other figure on the
     * screen. In Arabic the shares came out in Western digits beside totals written in Arabic-Indic
     * ones, so the same screen offered two digit sets.
     */
    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h780dp-xxhdpi")
    fun `the shares are drawn in the digits the language asks for`() {
        show(store(foodName = "طعام", homeName = "منزل"), "منزل")
        // 480 of 540 is 89%, and 60 of 540 is 11%.
        rule.onNodeWithText("\u0668\u0669\u066A").performScrollTo().assertIsDisplayed()
        assertTrue(
            "a share must not be drawn in Western digits in Arabic",
            rule.onAllNodesWithText("89\u066A").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun `the month's total and its categories are on screen and a category opens its months`() {
        show(store())
        rule.onNodeWithText("Insights").assertIsDisplayed()
        // The month's total: it appears twice, once as the total and once in the trend row for the
        // same month, so the first of the two is the one asserted.
        rule.onAllNodesWithText("540.00", substring = true).onFirst().assertIsDisplayed()
        rule.onNodeWithText("Home").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Food").performScrollTo().assertIsDisplayed().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Food by month").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Food by month").performScrollTo().assertIsDisplayed()
    }

    private fun render(name: String, foodName: String = "Food", homeName: String = "Home") {
        show(store(foodName, homeName), homeName)
        capture("$name.png")
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun insights_screen_english() = render("insights-en")

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h780dp-xxhdpi")
    fun insights_screen_arabic() = render("insights-ar", foodName = "طعام", homeName = "منزل")

    private fun showYear(
        store: LedgerStore,
        homeName: String = "Home",
        yearChip: String = "Year",
        averageLabel: String = "Average month",
    ) {
        rule.setContent { MaterialTheme { Surface { InsightsScreen(store, onClose = {}, today = shownMonth) } } }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(homeName).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(yearChip).performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(averageLabel).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `the year view shows the year's figures and says how many months it counted`() {
        showYear(store())
        rule.onNodeWithText("Average month").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Median month").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Savings rate").performScrollTo().assertIsDisplayed()
        // No income is recorded in this ledger, so the rate is absent rather than 0%.
        rule.onNodeWithText("No income recorded").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("12 months counted").performScrollTo().assertIsDisplayed()
        // 120 + 480 + 60 over the year.
        rule.onAllNodesWithText("660.00", substring = true).onFirst().assertIsDisplayed()
    }

    private fun renderYear(
        name: String,
        foodName: String = "Food",
        homeName: String = "Home",
        yearChip: String = "Year",
        averageLabel: String = "Average month",
        monthsLabel: String = "By month",
    ) {
        showYear(store(foodName, homeName), homeName, yearChip, averageLabel)
        capture("$name.png")
        // The screen scrolls, and the twelve month bars sit below the fold: swiping to the bottom and
        // shooting again is the only way to look at them rather than assume them. Swipes rather than
        // a scroll-to-node because the last row's label is a localized month name.
        rule.onNodeWithText(monthsLabel).performScrollTo()
        repeat(4) {
            rule.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        }
        rule.waitForIdle()
        capture("$name-trend.png")
    }

    private fun capture(fileName: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/screenshots/$fileName")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $fileName was not written" }
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun year_view_english() = renderYear("insights-year-en")

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h780dp-xxhdpi")
    fun year_view_arabic() = renderYear(
            "insights-year-ar",
            foodName = "طعام",
            homeName = "منزل",
            yearChip = "سنة",
            averageLabel = "متوسط الشهر",
            monthsLabel = "حسب الشهر",
        )

    @Test
    fun `the year's categories are the rolled-up tree and a container opens to its subs`() {
        // A folder with a sub, so the year view has something to roll up: the folder's card must
        // carry the whole subtree and open in place, exactly as the month's summary does.
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("folder", "Household", CategoryKind.EXPENSE),
                Category("sub", "Repairs", CategoryKind.EXPENSE, parentId = "folder"),
            ),
        )
        val t = Instant.parse("2026-12-01T08:00:00Z")
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("5000"), "o", LocalDate.of(2026, 6, 1), t)
        AddExpense(store)(cash.id, "sub", egp("120.00"), LocalDate.of(2026, 11, 10), t)
        AddExpense(store)(cash.id, "folder", egp("80.00"), LocalDate.of(2026, 12, 2), t)

        showYear(store, homeName = "Household")
        // The folder's card carries 200, its own 80 and the sub's 120 together. Scoped to the card:
        // the year's total is also 200 and appears above it.
        val card = rule.onNodeWithContentDescription("Household").fetchSemanticsNode()
        assertTrue(
            "the Household card carries its subtree",
            card.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
                .any { it.text.contains("200.00") },
        )
        rule.onNodeWithContentDescription("Household").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Repairs").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Repairs").performScrollTo().assertIsDisplayed()
    }
}
