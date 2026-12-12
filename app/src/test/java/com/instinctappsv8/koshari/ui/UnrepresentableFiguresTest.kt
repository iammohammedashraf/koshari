package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.min
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-082 on the two screens: a figure that cannot be represented reports itself as unavailable and
 * takes nothing else with it. The rows, the other accounts and the other figures stay, no numeric
 * substitute reaches the UI, and a ledger that cannot be loaded is still the screen's failure
 * rather than one figure's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h640dp-xhdpi")
class UnrepresentableFiguresTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val t = Instant.parse("2026-12-01T10:00:00Z")
    // The screens read "today" themselves, so the fixtures are dated relative to it.
    private val today: LocalDate = localDate(Instant.now())
    private val month: YearMonth = YearMonth.from(today)

    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)
    private fun piastres(v: Long): Money = Money.ofMinor(v, Currency.EGP)

    private fun categories() = listOf(
        Category("o", "Opening", CategoryKind.OPENING_BALANCE),
        Category("f", "Food", CategoryKind.EXPENSE),
        Category("i", "Salary", CategoryKind.INCOME),
    )

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(ctx, KoshariDatabase::class.java)
            .allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(categories())
        return s
    }

    /** The screen reads this ledger whatever the store holds, so a fixture can be built directly. */
    private fun repoOf(ledger: Ledger): LedgerRepository =
        object : LedgerRepository by store() {
            override fun load(): Ledger = ledger
        }

    private fun ledger(vararg accounts: Account): Ledger =
        Ledger(accounts.associateBy { it.id }, categories().associateBy { it.id })

    private fun card(limit: Money) = Account(
        "acc-card", "Visa", AccountKind.CARD,
        creditLimit = limit, statementDay = 25, dueDay = 10,
    )

    // The list reads its own Cairo date from `now`, so it is given the same day the fixtures use.
    private fun showAccounts(repo: LedgerRepository, now: Instant = Instant.now()) {
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AccountsScreen(repo = repo, now = { now })
                }
            }
        }
    }

    private fun showDetail(repo: LedgerRepository, accountId: String) {
        rule.setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AccountDetailScreen(repo = repo, accountId = accountId)
                }
            }
        }
    }

    private fun shown(text: String) =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /**
     * D-082 case (3) on the list: the account owing the signed minimum keeps its row, with no number
     * and no owed-or-credit label, and the other account keeps its figure.
     */
    @Test
    fun the_account_list_keeps_a_row_whose_amount_cannot_be_shown() {
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val visa = card(egp("10000"))
        val l = ledger(cash, visa)
        l.postOpeningBalance(cash.id, egp("777.00"), "o", today.minusDays(10), t)
        l.postExpense(visa.id, "f", piastres(Long.MAX_VALUE), today.minusDays(5), t)
        l.postExpense(visa.id, "f", piastres(1), today.minusDays(4), t)
        showAccounts(repoOf(l))

        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.accounts_amount_unavailable)) }
        assertTrue("the row is still listed by name", shown("Visa"))
        assertTrue("the other account keeps its figure", shown("777"))
        assertTrue(
            "no substitute figure is shown for the unavailable row, and no zero either",
            !shown("92,233,720,368,547,758") && !shown("0.00"),
        )
        // D-082: the row stays usable, not just visible.
        rule.onNodeWithText("Visa", substring = true).assertHasClickAction()
    }

    /**
     * D-082 case (2) on the card page: available credit that cannot be computed says so, and the
     * account's closing figure and its transactions are still there.
     */
    @Test
    fun the_card_page_keeps_its_history_when_available_credit_cannot_be_computed() {
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val visa = card(piastres(Long.MAX_VALUE - 2))
        val l = ledger(cash, visa)
        l.postOpeningBalance(cash.id, egp("5000.00"), "o", today.minusDays(30), t)
        // Dated today, so the row is inside the month the page opens on whatever day this runs.
        // Three piastres of credit is enough: the limit is two piastres below the top of the range.
        l.postTransfer(cash.id, visa.id, egp("3.00"), today, t)

        showDetail(repoOf(l), visa.id)

        rule.waitUntil(timeoutMillis = 60_000) {
            shown(ctx.getString(R.string.detail_available_credit_unavailable))
        }
        assertTrue("the transactions are still drawn", shown("Cash"))
        // The healthy closing figure is still drawn as a figure, not replaced by unavailable text.
        assertTrue("the closing figure's label is drawn", shown(ctx.getString(R.string.detail_closing_balance)))
        assertTrue("and its value is drawn", shown("3.00"))
        assertTrue(
            "the closing figure is not turned into an unavailable one",
            !shown(ctx.getString(R.string.detail_closing_balance_unavailable)),
        )
        assertTrue(
            "the unavailable figure is not replaced by the limit or by zero",
            !shown("92,233,720,368,547,758") && !shown("0.00"),
        )
        // D-082: the period controls are still usable while one figure is unavailable.
        rule.onNodeWithText(ctx.getString(R.string.detail_period_this_year)).assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = 60_000) { shown("Cash") }
        assertTrue(shown(ctx.getString(R.string.detail_available_credit_unavailable)))
    }

    /**
     * D-082 case (1) on the account page: a period whose closing figure cannot be represented says
     * so, the period's rows stay, and the cached all-event balance is not put in its place.
     */
    @Test
    fun the_account_page_keeps_its_period_rows_when_the_closing_figure_cannot_be_computed() {
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val l = ledger(cash)
        val first = month.atDay(1)
        val second = month.atDay(min(2, month.lengthOfMonth()))
        l.postIncome(cash.id, "i", piastres(Long.MAX_VALUE - 2), second, t)
        // Dated outside this month and posted between the two incomes: the whole trail closes at
        // 1.98, which is exactly the figure a fallback would show, while this month's fold
        // overflows.
        l.postExpense(cash.id, "f", piastres(Long.MAX_VALUE - 100), month.plusMonths(1).atDay(1), t)
        l.postIncome(cash.id, "i", piastres(100), first, t)
        showDetail(repoOf(l), cash.id)

        rule.waitUntil(timeoutMillis = 60_000) {
            shown(ctx.getString(R.string.detail_closing_balance_unavailable))
        }
        assertTrue("the month's rows are still drawn", shown("Salary"))
        assertTrue(
            "the all-event balance is not shown in place of the period's figure",
            !shown("1.98"),
        )
        // D-082: the period selector is still usable while the closing figure is unavailable. This
        // year still ends before the offsetting expense, so the figure stays unavailable and the
        // rows stay; the whole-trail figure that comes back is asserted in AccountHistoryTest.
        rule.onNodeWithText(ctx.getString(R.string.detail_period_this_year)).assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = 60_000) { shown("Salary") }
        assertTrue(shown(ctx.getString(R.string.detail_closing_balance_unavailable)))
    }

    /**
     * D-082's boundary on both screens: a ledger that cannot be loaded keeps its existing failure,
     * and is never dressed up as one figure's unavailability.
     */
    @Test
    fun a_ledger_that_cannot_be_loaded_is_still_the_screens_failure() {
        val failing = object : LedgerRepository by store() {
            override fun load(): Ledger = throw IllegalStateException("storage is unavailable")
        }
        showAccounts(failing)
        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.accounts_read_failed)) }
        assertTrue(
            "an unloaded ledger is not one row's unrepresentable amount",
            !shown(ctx.getString(R.string.accounts_amount_unavailable)),
        )
    }

    @Test
    fun a_ledger_that_cannot_be_loaded_is_still_the_account_pages_failure() {
        val failing = object : LedgerRepository by store() {
            override fun load(): Ledger = throw IllegalStateException("storage is unavailable")
        }
        showDetail(failing, "acc-cash")
        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.detail_unavailable)) }
        assertTrue(
            "an unloaded ledger is not one figure's unrepresentable value",
            !shown(ctx.getString(R.string.detail_closing_balance_unavailable)),
        )
        assertTrue(!shown(ctx.getString(R.string.detail_available_credit_unavailable)))
    }
}
