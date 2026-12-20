package com.instinctappsv8.koshari.ui

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.AddIncome
import com.instinctappsv8.koshari.domain.AddTransfer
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
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * F-029: what the all-transactions list actually draws.
 *
 * The builder tests prove the rules; this checks the part a person reads: that every transaction is
 * on the list once with its accounts, its category and its figure, that the type chips and the
 * filter panel narrow it, that a filter matching nothing says so instead of looking like an empty
 * ledger, and that an empty ledger says it is empty.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AllTransactionsScreenTest {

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
                Category("fout", "Eating out", CategoryKind.EXPENSE, parentId = "f"),
                Category("s", "Salary", CategoryKind.INCOME),
            ),
        )
        return store
    }

    /** Five events: two openings, a food expense, a salary and a transfer between the accounts. */
    private fun spent(): LedgerStore {
        val store = seeded()
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("20000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900))
        val bank = AddAccount(store)("Bank", AccountKind.BANK, egp("5000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(800))
        AddExpense(store)(cash.id, "f", egp("120"), LocalDate.of(2026, 12, 5), now.minusSeconds(600))
        AddIncome(store)(bank.id, "s", egp("3000"), LocalDate.of(2026, 12, 6), now.minusSeconds(500))
        AddTransfer(store)(cash.id, bank.id, egp("250"), LocalDate.of(2026, 12, 7), now.minusSeconds(400))
        return store
    }

    /** Two events in a ledger of its own, so a replacement has rows the first one never had. */
    private fun small(): LedgerStore {
        val store = seeded()
        val wallet = AddAccount(store)(
            "Wallet", AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 1, 1), now.minusSeconds(900),
        )
        AddExpense(store)(wallet.id, "f", egp("45"), LocalDate.of(2026, 12, 5), now.minusSeconds(600))
        return store
    }

    private fun show(repo: LedgerRepository) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    AllTransactionsScreen(repo = repo, onClose = {})
                }
            }
        }
    }

    private fun waitForRows(rows: Int) {
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithTag(AllTransactionsTags.list(rows)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `every transaction is drawn once, with its accounts, its category and its figure`() {
        show(spent())
        waitForRows(5)

        rule.onNodeWithTag(AllTransactionsTags.list(5)).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.all_transactions_title)).assertIsDisplayed()
        // The expense names its category and its account, and carries its own figure.
        // The rows live in a lazy list, so a row below the fold is not in the composition until the
        // list is scrolled to it: the row is scrolled to by its tag, and the text is read after.
        val list = rule.onNodeWithTag(AllTransactionsTags.list(5))
        // Newest first: the transfer, then the salary, then the food expense.
        list.performScrollToNode(hasTestTag(AllTransactionsTags.row(2)))
        rule.onAllNodesWithText("Food").onFirst().assertIsDisplayed()
        rule.onAllNodesWithText(shown(egp("-120"))).onFirst().assertIsDisplayed()
        // The transfer is one row naming both ends rather than one row per account.
        list.performScrollToNode(hasTestTag(AllTransactionsTags.row(0)))
        rule.onAllNodesWithText("Cash - Bank").onFirst().assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.all_transactions_showing, 5, 5)).assertExists()
    }

    @Test
    fun `the type chips narrow the list`() {
        show(spent())
        waitForRows(5)

        rule.onNodeWithText(ctx.getString(R.string.detail_filter_income)).performScrollTo().performClick()
        waitForRows(1)
        rule.onNodeWithText(ctx.getString(R.string.all_transactions_showing, 1, 1)).assertExists()
        // The expense is gone, the salary is not.
        rule.onAllNodesWithText(shown(egp("-120"))).assertCountEquals(0)
        rule.onAllNodesWithText(shown(egp("3000"))).onFirst().assertIsDisplayed()

        rule.onNodeWithText(ctx.getString(R.string.detail_filter_all)).performScrollTo().performClick()
        waitForRows(5)
    }

    @Test
    fun `the account filter keeps what touches the account, and clearing brings the rest back`() {
        val store = spent()
        val bankId = store.readStored().accounts.values.first { it.name == "Bank" }.id
        show(store)
        waitForRows(5)

        rule.onNodeWithText(ctx.getString(R.string.all_transactions_filters)).performClick()
        rule.onNodeWithTag(AllTransactionsTags.option("account", bankId)).performScrollTo().performClick()

        // The bank is on its opening balance, the salary and the transfer.
        waitForRows(3)
        rule.onNodeWithText(ctx.getString(R.string.all_transactions_showing, 3, 3)).assertExists()

        rule.onNodeWithText(ctx.getString(R.string.all_transactions_clear)).performClick()
        waitForRows(5)
    }

    @Test
    fun `a parent category keeps its sub-categories on the screen too`() {
        show(spent())
        waitForRows(5)

        rule.onNodeWithText(ctx.getString(R.string.all_transactions_filters)).performClick()
        // "Food" is the parent of "Eating out"; choosing it keeps the food expense. The option is
        // clicked by its tag, because "Food" is also drawn on the row it narrows.
        rule.onNodeWithTag(AllTransactionsTags.option("category", "f")).performScrollTo().performClick()
        waitForRows(1)
        // The panel takes the list's room while it is open, so the row is drawn but has no space to
        // be seen in until the panel is closed. Closing it is what a person does next anyway.
        rule.onNodeWithText(ctx.getString(R.string.all_transactions_filters)).performClick()
        rule.onAllNodesWithText(shown(egp("-120"))).onFirst().assertIsDisplayed()
    }

    @Test
    fun `typing in the search narrows the list, and clearing it brings the trail back`() {
        show(spent())
        waitForRows(5)

        rule.onNodeWithTag(AllTransactionsTags.SEARCH).performTextInput("salary")
        waitForRows(1)
        rule.onAllNodesWithText(shown(egp("3000"))).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText(shown(egp("-120"))).assertCountEquals(0)

        rule.onNodeWithTag(AllTransactionsTags.SEARCH).performTextClearance()
        waitForRows(5)
    }

    @Test
    fun `a parent category keeps an expense filed only under its child`() {
        val store = spent()
        val cashId = store.readStored().accounts.values.first { it.name == "Cash" }.id
        // Filed under "fout" and nowhere else: only the tree walk reaches it from "f".
        AddExpense(store)(cashId, "fout", egp("45"), LocalDate.of(2026, 12, 8), now.minusSeconds(300))
        show(store)
        waitForRows(6)

        rule.onNodeWithText(ctx.getString(R.string.all_transactions_filters)).performClick()
        rule.onNodeWithTag(AllTransactionsTags.option("category", "f")).performScrollTo().performClick()
        // The parent's own expense and the child-only one, and nothing else.
        waitForRows(2)
        rule.onNodeWithText(ctx.getString(R.string.all_transactions_filters)).performClick()
        // The search field sits above the list, so the two rows are not both in view at once:
        // each figure is read with its own row scrolled to, rather than assuming both fit.
        // The row tag is what the scroll acts on, so the display assertion is made on the row: a
        // figure inside a row that is half under the fold is present and readable to the test, but
        // not "displayed", and that is a property of the viewport rather than of the filter.
        val two = rule.onNodeWithTag(AllTransactionsTags.list(2))
        two.performScrollToNode(hasTestTag(AllTransactionsTags.row(0)))
        rule.onNodeWithTag(AllTransactionsTags.row(0)).assertIsDisplayed()
        two.performScrollToNode(hasTestTag(AllTransactionsTags.row(1)))
        rule.onNodeWithTag(AllTransactionsTags.row(1)).assertIsDisplayed()
        rule.onAllNodesWithText(shown(egp("-120"))).onFirst().assertExists()
        rule.onAllNodesWithText(shown(egp("-45"))).onFirst().assertExists()
    }

    @Test
    fun `a filter that matches nothing says so, and is not read as an empty ledger`() {
        show(spent())
        waitForRows(5)

        rule.onNodeWithText(ctx.getString(R.string.detail_filter_adjustments)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.detail_no_matches)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText(ctx.getString(R.string.all_transactions_empty)).assertCountEquals(0)
    }

    @Test
    fun `an empty ledger says it is empty`() {
        show(seeded())
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.all_transactions_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText(ctx.getString(R.string.detail_no_matches)).assertCountEquals(0)
    }

    @Test
    fun `a replaced repository is read again without a filter change`() {
        val repo = mutableStateOf<LedgerRepository>(spent())
        rule.setContent {
            MaterialTheme {
                Surface {
                    AllTransactionsScreen(repo = repo.value, onClose = {})
                }
            }
        }
        waitForRows(5)

        rule.runOnUiThread { repo.value = small() }

        // The ledger in hand belongs to a repository that is no longer the one the screen was given:
        // it has to be read again, or the rows of a replaced ledger stay on screen until a filter
        // change hides them. The rows are checked by what they say, not only by how many there are,
        // so a count that happens to match cannot stand in for the ledger that was asked for.
        waitForRows(2)
        rule.onAllNodesWithTag(AllTransactionsTags.list(5)).assertCountEquals(0)
        rule.onAllNodesWithText(shown(egp("-45"))).onFirst().assertIsDisplayed()
        rule.onAllNodesWithText(shown(egp("-120"))).assertCountEquals(0)
    }

    @Test
    fun `the date bounds are written in the app's language, not the device's`() {
        val device = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            // Two different months, so each bound has its own text to be found by: a December date
            // on both sides would let one correct label satisfy the assertion for the other.
            val from = LocalDate.of(2026, 12, 5)
            val to = LocalDate.of(2027, 1, 7)
            val arabic = Locale("ar")
            rule.setContent {
                val base = LocalConfiguration.current
                val appLanguage = remember(base) { Configuration(base).apply { setLocale(arabic) } }
                CompositionLocalProvider(LocalConfiguration provides appLanguage) {
                    MaterialTheme {
                        Surface {
                            DateBoundsRow(from = from, to = to, onPickFrom = {}, onPickTo = {})
                        }
                    }
                }
            }

            fun label(date: LocalDate, locale: Locale): String =
                date.format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))

            assertNotEquals(
                "the fixture is only meaningful if the two languages write the day differently",
                label(from, Locale.ENGLISH),
                label(from, arabic),
            )
            // Each bound reads in the app's language, and each is checked on its own text: the
            // device default is English, so a bound that fell back to it would not be found here.
            rule.onAllNodesWithText(label(from, arabic), substring = true).assertCountEquals(1)
            rule.onAllNodesWithText(label(to, arabic), substring = true).assertCountEquals(1)
            rule.onAllNodesWithText(label(from, Locale.ENGLISH), substring = true).assertCountEquals(0)
            rule.onAllNodesWithText(label(to, Locale.ENGLISH), substring = true).assertCountEquals(0)
        } finally {
            Locale.setDefault(device)
        }
    }

    @Test
    fun `a filter change narrows the snapshot instead of reading the ledger again`() {
        val store = spent()
        val state = AllTransactionsState { store.readStored() }

        state.apply(TransactionFilter(), refreshKey = 0)
        assertEquals(1, state.loads)
        state.apply(TransactionFilter(type = TransactionTypeFilter.INCOME), refreshKey = 0)
        assertEquals("a filter change must not restore the whole trail", 1, state.loads)
        state.apply(TransactionFilter(), refreshKey = 1)
        assertEquals("a write elsewhere has to be read again", 2, state.loads)
    }
}
