package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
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
import com.instinctappsv8.koshari.ledger.postAdjustment
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.plans.IssuedStatement
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.min
import org.junit.Assert.assertEquals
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
        Category("adj", "Adjustment", CategoryKind.ADJUSTMENT),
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
            override fun loadStored(): Ledger = ledger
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

    /**
     * A zero as the screen writes it: moneyText isolates the digits, so this matches only a zero
     * and not 10.00 or 500.00, which a plain "0.00" substring would.
     */
    private val zeroFigure = "\u20660.00\u2069"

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
        // D-082 case (2): the row keeps its action while a figure is unavailable. A screen that
        // disabled the transaction actions whenever a figure could not be computed would leave the
        // text assertions above passing, so the action itself is asserted, on the only row this
        // fixture puts in the period: one row, one action.
        rule.onAllNodes(hasText(ctx.getString(R.string.detail_delete))).assertCountEquals(1)
        rule.onAllNodes(hasText(ctx.getString(R.string.detail_delete)))[0].assertIsEnabled()
        // The healthy closing figure is still drawn as a figure, not replaced by unavailable text.
        assertTrue("the closing figure's label is drawn", shown(ctx.getString(R.string.detail_closing_balance)))
        // The value inside the closing row itself. The transfer row carries the same 3.00, so the
        // closing row is matched with its own figure the way the account-page case does, and the
        // figure is matched with the isolate characters `amountText` puts around it
        // (MoneyText.kt:40-42), as `zeroFigure` is: a closing figure of 13.00 is drawn as
        // "\u206613.00\u2069" and does not contain "\u20663.00\u2069", so it cannot satisfy this.
        rule.onAllNodes(
            hasText(ctx.getString(R.string.detail_closing_balance)) and
                hasAnySibling(hasText("\u20663.00\u2069", substring = true)),
        ).onFirst().assertExists()
        assertTrue(
            "the closing figure is not turned into an unavailable one",
            !shown(ctx.getString(R.string.detail_closing_balance_unavailable)),
        )
        assertTrue(
            "the unavailable figure is not replaced by the limit or by zero",
            !shown("92,233,720,368,547,758") && !shown("0.00"),
        )
        // D-082: the period controls are still usable while one figure is unavailable. Last month
        // holds no row, so the transaction goes; the figure is read as of today and stays unavailable.
        rule.onNodeWithText(ctx.getString(R.string.detail_period_last_month)).assertIsEnabled().performClick()
        rule.waitUntil(timeoutMillis = 60_000) { !shown("Cash") }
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
        l.postExpense(cash.id, "f", piastres(Long.MAX_VALUE - 100), LocalDate.of(today.year + 1, 1, 1), t)
        l.postIncome(cash.id, "i", piastres(100), first, t)
        showDetail(repoOf(l), cash.id)

        rule.waitUntil(timeoutMillis = 60_000) {
            shown(ctx.getString(R.string.detail_closing_balance_unavailable))
        }
        assertTrue("the month's rows are still drawn", shown("Salary"))
        // D-082 case (1): the same, on the account page, before the period click removes the rows.
        // This fixture posts two incomes inside the month, so both rows' actions are asserted: an
        // assertion on the first match alone would pass if either row lost its action.
        rule.onAllNodes(hasText(ctx.getString(R.string.detail_delete))).assertCountEquals(2)
        rule.onAllNodes(hasText(ctx.getString(R.string.detail_delete)))[0].assertIsEnabled()
        rule.onAllNodes(hasText(ctx.getString(R.string.detail_delete)))[1].assertIsEnabled()
        assertTrue(
            "the all-event balance is not shown in place of the period's figure",
            !shown("1.98"),
        )
        // D-082: the period selector is still usable while the closing figure is unavailable. Last
        // month holds none of these events, so its closing figure is representable and the
        // unavailable state goes: that is the change the click is proved by, rather than a row that
        // the month view already drew.
        rule.onNodeWithText(ctx.getString(R.string.detail_period_last_month)).assertIsEnabled().performClick()
        // A page that failed to load would also be missing both of those, so the assertions are on
        // what a loaded last-month page shows: its own closing figure, and no screen-level error.
        rule.waitUntil(timeoutMillis = 60_000) {
            !shown(ctx.getString(R.string.detail_closing_balance_unavailable))
        }
        assertTrue(
            "the last-month page is the page that was read",
            !shown(ctx.getString(R.string.detail_unavailable)),
        )
        // The figure inside the closing row itself: last month's net movement is zero too, so a
        // screen-wide search for "0.00" would pass on the wrong row.
        rule.onAllNodes(
            hasText(ctx.getString(R.string.detail_closing_balance)) and
                hasAnySibling(hasText(zeroFigure, substring = true)),
        ).onFirst().assertExists()
        assertTrue(
            "and its closing figure is the representable one",
            !shown(ctx.getString(R.string.detail_closing_balance_unavailable)),
        )
        assertTrue("the month's rows are gone with it", !shown("Salary"))
    }

    /**
     * D-082 contains the liability negation and nothing else: a balance read that cannot be computed
     * for a cash account is still the list's read failure, not one row's missing figure.
     */
    @Test
    fun a_balance_read_that_cannot_be_computed_is_still_the_lists_failure() {
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val l = ledger(cash)
        l.postIncome(cash.id, "i", piastres(Long.MAX_VALUE - 2), today.minusDays(2), t)
        l.postExpense(cash.id, "f", piastres(Long.MAX_VALUE - 100), LocalDate.of(today.year + 1, 1, 1), t)
        l.postIncome(cash.id, "i", piastres(100), today.minusDays(3), t)

        showAccounts(repoOf(l))

        rule.waitUntil(timeoutMillis = 60_000) { shown(ctx.getString(R.string.accounts_read_failed)) }
        assertTrue(
            "one account's unreadable balance is not a row-level missing figure",
            !shown(ctx.getString(R.string.accounts_amount_unavailable)),
        )
    }

    /**
     * D-082: the statement's remaining due answers a different question from available credit, so it
     * is drawn when the statement has it even though the available figure cannot be represented.
     * Moving that row back inside the available-credit block fails this.
     */
    @Test
    fun the_statement_figure_survives_an_unavailable_available_credit() {
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val visa = card(piastres(Long.MAX_VALUE - 2))
        val l = ledger(cash, visa)
        l.postOpeningBalance(cash.id, egp("5000.00"), "o", today.minusDays(60), t)
        // The card's own cycle closing: the most recent 25th on or before today.
        val closing = LocalDate.of(today.year, today.month, 25).let {
            if (it.isAfter(today)) it.minusMonths(1) else it
        }
        // Owed at that closing, so the statement reports a figure.
        l.postExpense(visa.id, "f", egp("500.00"), closing.minusDays(5), t)
        // A credit adjustment, not a payment, so the card is in credit while its issued statement
        // still reports what it reported.
        l.postAdjustment(visa.id, piastres(5), "adj", today, t, "refund")
        assertEquals(piastres(5), l.balanceAsOf(visa.id, today))

        val statement = IssuedStatement(
            accountId = visa.id,
            closing = closing,
            statementDay = 25,
            dueDay = 10,
            dueDate = closing.plusDays(10),
            issuedAtUtcMs = 0L,
            owedAtClosing = egp("500.00"),
        )
        // The issued statement lives in the store, not in the ledger, so the read that supplies it is
        // the one the page asks.
        val repo = object : LedgerRepository by store() {
            override fun loadStored(): Ledger = l
            override fun latestIssuedStatement(accountId: String): IssuedStatement? =
                statement.takeIf { accountId == visa.id }

            override fun loadIssuedStatement(accountId: String, closing: LocalDate): IssuedStatement? =
                statement.takeIf { accountId == visa.id && closing == statement.closing }
        }
        showDetail(repo, visa.id)

        rule.waitUntil(timeoutMillis = 60_000) {
            shown(ctx.getString(R.string.detail_available_credit_unavailable))
        }
        assertTrue(
            "the statement's own figure is drawn beside it",
            shown(ctx.getString(R.string.detail_statement_due)),
        )
        // The row is the property under test: nested inside the available-credit block it is not
        // drawn at all, and the statement's own figure is the statement's arithmetic, tested with
        // the statement rather than here.
        // The row's own figure, matched inside the row: the adjustment posts 500.05 against the
        // card, so the remaining due is zero, and a screen-wide search would also match 500.00.
        rule.onAllNodes(
            hasText(ctx.getString(R.string.detail_statement_due)) and
                hasAnySibling(hasText(zeroFigure, substring = true)),
        ).onFirst().assertExists()
        assertTrue("and no screen-level failure beside it", !shown(ctx.getString(R.string.detail_unavailable)))
        assertTrue("the page still draws the account's closing figure", shown(ctx.getString(R.string.detail_closing_balance)))
    }

    /**
     * D-082's boundary on both screens: a ledger that cannot be loaded keeps its existing failure,
     * and is never dressed up as one figure's unavailability.
     */
    @Test
    fun a_ledger_that_cannot_be_loaded_is_still_the_screens_failure() {
        val failing = object : LedgerRepository by store() {
            override fun loadStored(): Ledger = throw IllegalStateException("storage is unavailable")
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
            override fun loadStored(): Ledger = throw IllegalStateException("storage is unavailable")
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
