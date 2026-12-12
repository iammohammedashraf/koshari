package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.SplitPart
import com.instinctappsv8.koshari.ledger.postAdjustment
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postSplitExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * F-011 account detail as the screen reads it: which calendar period a strip choice means, that a
 * row names its category or its other account instead of showing an id, how a split and an
 * adjustment read, and that a reversed row stays visible and flagged.
 *
 * The ledger's own rules are tested in AccountHistoryTest. This is only what the screen adds on
 * top: the period choice and the names.
 */
class AccountDetailViewBuilderTest {

    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val fuel = Category("cat-fuel", "Fuel", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)

    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private var tick = 0L
    private fun t(): Instant = t0.plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private val today = LocalDate.of(2026, 12, 15)

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, food, fuel, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postOpeningBalance(bank.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        return l
    }

    @Test
    fun `the strip reads calendar periods, and all of them means the whole trail`() {
        assertEquals(
            LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 31),
            periodFor(HistoryPeriod.THIS_MONTH, today)?.let { it.from to it.to },
        )
        assertEquals(
            LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 11, 30),
            periodFor(HistoryPeriod.LAST_MONTH, today)?.let { it.from to it.to },
        )
        assertEquals(
            LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 12, 31),
            periodFor(HistoryPeriod.THIS_YEAR, today)?.let { it.from to it.to },
        )
        assertNull("all is the whole trail, not a bounded period", periodFor(HistoryPeriod.ALL, today))
    }

    @Test
    fun `this month excludes what is outside it and names the counterpart instead of an id`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t(), note = "Lunch")
        l.postTransfer(cash.id, bank.id, egp("200.00"), LocalDate.of(2026, 12, 3), t())

        val view = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_MONTH, today)
        assertEquals("Cash", view.accountName)
        assertEquals(listOf(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 2)), view.rows.map { it.date })
        assertEquals(Counterpart.Account("Bank"), view.rows[0].counterpart)
        assertEquals(Counterpart.Category("Food"), view.rows[1].counterpart)
        assertEquals("Lunch", view.rows[1].note)
        assertEquals("the expense and the transfer out, and the opening balance is outside this month", egp("-300.00"), view.netMovement)
        assertEquals(egp("5700.00"), view.closingBalance)
    }

    @Test
    fun `last month holds the opening balance and this year holds everything so far`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())

        val lastMonth = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.LAST_MONTH, today)
        assertEquals(listOf(egp("6000.00")), lastMonth.rows.map { it.amount })
        assertEquals(Counterpart.Category("Opening balance"), lastMonth.rows.single().counterpart)

        val year = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_YEAR, today)
        assertEquals(2, year.rows.size)
        val all = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.ALL, today)
        assertEquals(2, all.rows.size)
        assertNull(all.period)
    }

    @Test
    fun `a split says how many categories it went to, and an adjustment says nothing`() {
        val l = ledger()
        l.postSplitExpense(
            accountParts = listOf(SplitPart(cash.id, egp("400.00"))),
            categoryParts = listOf(SplitPart(food.id, egp("150.00")), SplitPart(fuel.id, egp("250.00"))),
            date = LocalDate.of(2026, 12, 4),
            createdAt = t(),
        )
        l.postAdjustment(cash.id, egp("6100.00"), food.id, LocalDate.of(2026, 12, 5), t(), reason = "Counted the drawer")

        val view = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_MONTH, today)
        val adjustment = view.rows.first { it.kind == EventKind.ADJUSTMENT }
        assertEquals(Counterpart.None, adjustment.counterpart)
        assertEquals("Counted the drawer", adjustment.note)
        val split = view.rows.first { it.kind == EventKind.EXPENSE }
        assertEquals(Counterpart.Split(2), split.counterpart)
    }

    @Test
    fun `a reversed row stays on the screen and its reversal sits beside it`() {
        val l = ledger()
        val expense = l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.reverse(expense.id, LocalDate.of(2026, 12, 3), t(), note = "Wrong account")

        val view = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_MONTH, today)
        val original = view.rows.first { it.eventId == expense.id }
        assertTrue("the original stays visible and says it no longer moves the balance", original.reversed)
        val reversal = view.rows.first { it.isReversal }
        assertEquals("the reversal puts the money back", egp("100.00"), reversal.amount)
        assertEquals("the two rows cancel in the movement", egp("0.00"), view.netMovement)
    }

    @Test
    fun `an unknown account fails instead of drawing an empty screen`() {
        val l = ledger()
        assertThrows(IllegalArgumentException::class.java) {
            AccountDetailViewBuilder.build(l, "acc-ghost", HistoryPeriod.ALL, today)
        }
    }

    @Test
    fun `a filter narrows the list without changing what the period moved`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.postIncome(cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 12, 3), t())
        l.postTransfer(cash.id, bank.id, egp("200.00"), LocalDate.of(2026, 12, 4), t())

        val all = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.THIS_MONTH, today)
        assertEquals("the period holds three rows", 3, all.periodRowCount)
        assertEquals("nothing is narrowed yet", 3, all.rows.size)
        assertFalse("the screen is not told the list is narrowed", all.isNarrowed)

        val spending = AccountDetailViewBuilder.build(
            l, cash.id, HistoryPeriod.THIS_MONTH, today, filter = RowFilter.SPENDING,
        )
        assertEquals("only the expense survives the spending filter", listOf(egp("-100.00")), spending.rows.map { it.amount })
        assertEquals("the period still holds three rows", 3, spending.periodRowCount)
        assertEquals("the movement is the period's, not the filtered subset's", egp("200.00"), spending.netMovement)
        assertEquals("the closing balance is the period's", egp("6200.00"), spending.closingBalance)
        assertTrue("the screen is told the list is narrowed", spending.isNarrowed)
    }

    @Test
    fun `the search reads notes and names, ignores case, and can find nothing`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t(), note = "Lunch with Dad")
        l.postExpense(cash.id, fuel.id, egp("300.00"), LocalDate.of(2026, 12, 3), t(), note = "Petrol")

        val byNote = AccountDetailViewBuilder.build(
            l, cash.id, HistoryPeriod.THIS_MONTH, today, query = "  lunch ",
        )
        assertEquals("one row, found by a lower-case fragment of its note", 1, byNote.rows.size)
        assertEquals("Lunch with Dad", byNote.rows.single().note)

        val byName = AccountDetailViewBuilder.build(
            l, cash.id, HistoryPeriod.THIS_MONTH, today, query = "fuel",
        )
        assertEquals("one row, found by its category's name", listOf(Counterpart.Category("Fuel")), byName.rows.map { it.counterpart })

        val nothing = AccountDetailViewBuilder.build(
            l, cash.id, HistoryPeriod.THIS_MONTH, today, query = "zzz",
        )
        assertTrue("an empty list that is not an empty period", nothing.rows.isEmpty())
        assertTrue("the screen can say the period holds rows", nothing.isNarrowedToNothing)
        assertEquals("the period's rows are still counted", 2, nothing.periodRowCount)
    }

    @Test
    fun `a search of two words finds a row whose note holds both, in either order`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t(), note = "Lunch with Dad")
        l.postExpense(cash.id, fuel.id, egp("300.00"), LocalDate.of(2026, 12, 3), t(), note = "Petrol")

        val both = AccountDetailViewBuilder.build(
            l, cash.id, HistoryPeriod.THIS_MONTH, today, query = "dad lunch",
        )
        assertEquals("both words, in the other order", 1, both.rows.size)
        assertEquals("Lunch with Dad", both.rows.single().note)

        val acrossTexts = AccountDetailViewBuilder.build(
            l, cash.id, HistoryPeriod.THIS_MONTH, today, query = "lunch food",
        )
        assertEquals("one word from the note, one from the category", 1, acrossTexts.rows.size)

        val oneMissing = AccountDetailViewBuilder.build(
            l, cash.id, HistoryPeriod.THIS_MONTH, today, query = "lunch petrol",
        )
        assertEquals("a word that is not there leaves nothing", 0, oneMissing.rows.size)
    }

    @Test
    fun `a filter and a search narrow together`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t(), note = "Lunch")
        l.postExpense(cash.id, fuel.id, egp("300.00"), LocalDate.of(2026, 12, 3), t(), note = "Petrol")
        l.postIncome(cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 12, 4), t(), note = "Lunch money back")

        val narrowed = AccountDetailViewBuilder.build(
            l, cash.id, HistoryPeriod.THIS_MONTH, today, filter = RowFilter.SPENDING, query = "lunch",
        )
        assertEquals("spending that also answers the search", listOf(egp("-100.00")), narrowed.rows.map { it.amount })
        assertEquals("the income row answers the search but not the filter", 3, narrowed.periodRowCount)
    }
    /**
     * D-078: available credit on a card is the limit plus its balance as of today, floored at zero
     * and capped at the limit, and a payment dated in the future does not raise it before its date.
     * The cache still counts that payment, which is the difference this test is built to catch.
     */
    @Test
    fun `available credit is read as of today, not from the cached balance`() {
        val card = Account(
            "acc-card",
            "Visa",
            AccountKind.CARD,
            creditLimit = egp("10000.00"),
            statementDay = 25,
            dueDay = 10,
        )
        val l = Ledger(
            listOf(card, cash).associateBy { it.id },
            listOf(opening, food).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("5000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postExpense(card.id, food.id, egp("3000.00"), LocalDate.of(2026, 12, 5), t())
        // A payment dated after today: it is in the ledger, and it must not raise the figure yet.
        l.postTransfer(cash.id, card.id, egp("1000.00"), LocalDate.of(2026, 12, 20), t())

        val view = AccountDetailViewBuilder.build(l, card.id, HistoryPeriod.ALL, today)

        assertEquals(
            "the cached balance counts the future-dated payment, which is D-078's recorded gap",
            egp("-2000.00"),
            l.balanceOf(card.id),
        )
        assertEquals(egp("7000.00"), view.availableCredit)
        assertNull("the statement figure is supplied by the screen, not invented here", view.statementRemainingDue)
    }

    @Test
    fun `a card in credit shows its limit, and an account without a limit shows nothing`() {
        val card = Account(
            "acc-card",
            "Visa",
            AccountKind.CARD,
            creditLimit = egp("10000.00"),
            statementDay = 25,
            dueDay = 10,
        )
        val l = Ledger(
            listOf(card, cash).associateBy { it.id },
            listOf(opening, food).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("5000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postExpense(card.id, food.id, egp("3000.00"), LocalDate.of(2026, 12, 5), t())
        // More paid into the card than it owes: a credit balance, not more credit.
        l.postTransfer(cash.id, card.id, egp("3500.00"), LocalDate.of(2026, 12, 10), t())

        val cardView = AccountDetailViewBuilder.build(l, card.id, HistoryPeriod.ALL, today)
        assertEquals("a card in credit never shows more than its limit", egp("10000.00"), cardView.availableCredit)

        val cashView = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.ALL, today)
        assertNull("a cash account has no credit limit and no available credit", cashView.availableCredit)
    }

    /**
     * D-082: a card whose available credit cannot be represented says so instead of showing zero,
     * the limit, or any other stand-in, and the rest of the page is untouched: the closing figure,
     * the rows and the actions are all still there. An account with no limit has nothing unavailable
     * about it, so the state cannot be read as "no credit limit".
     */
    @Test
    fun `available credit that cannot be represented is unavailable rather than a substitute`() {
        val card = Account(
            "acc-card",
            "Visa",
            AccountKind.CARD,
            creditLimit = Money.ofMinor(Long.MAX_VALUE - 2, Currency.EGP),
            statementDay = 25,
            dueDay = 10,
        )
        val l = Ledger(
            listOf(card, cash).associateBy { it.id },
            listOf(opening, food).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("5000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        // The card holds a credit balance, so the limit plus the balance passes the top of the range.
        l.postTransfer(cash.id, card.id, egp("100.00"), LocalDate.of(2026, 12, 5), t())

        val view = AccountDetailViewBuilder.build(l, card.id, HistoryPeriod.ALL, today)

        assertNull("the figure is unavailable, not zero and not the limit", view.availableCredit)
        assertTrue("the page knows a limit is set and the figure could not be read", view.availableCreditUnavailable)
        assertEquals("the page's other figures are untouched", egp("100.00"), view.closingBalance)
        assertEquals("and its rows are still there", 1, view.rows.size)

        val cashView = AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.ALL, today)
        assertFalse("an account with no limit has nothing unavailable about it", cashView.availableCreditUnavailable)
    }
}

/**
 * F-002 (D-046): the page carries the card of the account it is showing, and an account with no card
 * carries none. The card is drawn beside the account, so the view has to hold it; nothing here reads
 * it as a balance.
 */
class AccountDetailDebitCardViewTest {

    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)
    private val today = LocalDate.of(2026, 12, 15)
    private var tick = 0L
    private fun t(): Instant = Instant.parse("2026-12-01T10:00:00Z").plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    @Test
    fun `the page carries the card of the account and nothing for an account without one`() {
        val withCard = bank.copy(debitCard = DebitCard("Salary card", "4242"))
        val l = Ledger(
            listOf(cash, withCard).associateBy { it.id },
            listOf(opening).associateBy { it.id },
        )
        l.postOpeningBalance(bank.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())

        val view = AccountDetailViewBuilder.build(l, bank.id, HistoryPeriod.ALL, today)

        assertEquals("Salary card", view.debitCard?.label)
        assertEquals("4242", view.debitCard?.last4)
        assertEquals("the card adds no balance of its own", egp("1000.00"), view.closingBalance)
        assertNull(AccountDetailViewBuilder.build(l, cash.id, HistoryPeriod.ALL, today).debitCard)
    }



}
