package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * F-011's query layer. These are the rules the account detail screen reads: what a row is, which
 * side of the event the account is on, what order rows come in, and where a period begins and ends.
 *
 * The screen is not tested here and does not have to be: everything it draws is decided in these
 * functions, so a wrong list is caught without a composable.
 */
class AccountHistoryTest {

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

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, food, fuel, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        return l
    }

    @Test
    fun `one row per event, newest first, carrying the account's own signed side`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.postIncome(cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 12, 4), t())
        l.postExpense(cash.id, food.id, egp("25.00"), LocalDate.of(2026, 12, 3), t())

        val history = l.accountHistory(cash.id)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 2), LocalDate.of(2026, 11, 30)),
            history.rows.map { it.date },
            "newest first, and the opening balance is a row like any other",
        )
        assertEquals(listOf(egp("500.00"), egp("-25.00"), egp("-100.00"), egp("6000.00")), history.rows.map { it.amount })
        assertEquals(egp("6375.00"), history.netMovement, "the rows add up to the movement they describe")
        assertEquals(l.balanceOf(cash.id), history.closingBalance, "the whole trail closes at the account's balance")
    }

    @Test
    fun `an expense names its category and a transfer names the other account`() {
        val l = ledger()
        l.postExpense(cash.id, fuel.id, egp("300.00"), LocalDate.of(2026, 12, 2), t(), note = "Petrol")
        l.postTransfer(cash.id, bank.id, egp("1000.00"), LocalDate.of(2026, 12, 3), t())

        val cashRows = l.accountHistory(cash.id).rows
        val expense = cashRows.first { it.kind == EventKind.EXPENSE }
        assertEquals(OtherSide.Category(fuel.id), expense.other)
        assertEquals("Petrol", expense.note)
        val out = cashRows.first { it.kind == EventKind.TRANSFER }
        assertEquals(OtherSide.Account(bank.id), out.other)
        assertEquals(egp("-1000.00"), out.amount, "the transfer leaves this account")

        // The same event, read from the other side: one row, the opposite sign, the opposite account.
        val bankRows = l.accountHistory(bank.id).rows
        assertEquals(1, bankRows.size)
        assertEquals(egp("1000.00"), bankRows.single().amount)
        assertEquals(OtherSide.Account(cash.id), bankRows.single().other)
    }

    @Test
    fun `a split is one row that says how many categories it went to`() {
        val l = ledger()
        l.postSplitExpense(
            accountParts = listOf(SplitPart(cash.id, egp("400.00"))),
            categoryParts = listOf(SplitPart(food.id, egp("150.00")), SplitPart(fuel.id, egp("250.00"))),
            date = LocalDate.of(2026, 12, 5),
            createdAt = t(),
        )
        val rows = l.accountHistory(cash.id).rows
        assertEquals(2, rows.size, "the opening balance and the split, not one row per category")
        val split = rows.first()
        assertEquals(egp("-400.00"), split.amount)
        assertEquals(OtherSide.Split(2), split.other)
    }

    @Test
    fun `a period includes both of its ends and nothing outside them`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("1.00"), LocalDate.of(2026, 11, 30), t())
        l.postExpense(cash.id, food.id, egp("2.00"), LocalDate.of(2026, 12, 1), t())
        l.postExpense(cash.id, food.id, egp("4.00"), LocalDate.of(2026, 12, 31), t())
        l.postExpense(cash.id, food.id, egp("8.00"), LocalDate.of(2027, 1, 1), t())

        val december = l.accountHistory(cash.id, ReportPeriod(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
        assertEquals(listOf(egp("-4.00"), egp("-2.00")), december.rows.map { it.amount })
        assertEquals(egp("-6.00"), december.netMovement)
        // The opening balance sits before the period, so it is not a row, but it is still the
        // balance the period started from and the closing balance includes it.
        assertEquals(egp("5993.00"), december.closingBalance)

        val whole = l.accountHistory(cash.id)
        assertEquals(5, whole.rows.size)
        assertEquals(egp("5985.00"), whole.closingBalance)
    }

    @Test
    fun `a reversed event stays in the list, flagged, and its reversal is a row of its own`() {
        val l = ledger()
        val expense = l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.reverse(expense.id, LocalDate.of(2026, 12, 6), t())

        val rows = l.accountHistory(cash.id).rows
        assertEquals(3, rows.size, "nothing is hidden: the account's balance is the sum of every row")
        val reversal = rows.first()
        assertTrue(reversal.isReversal)
        assertEquals(egp("100.00"), reversal.amount)
        val original = rows.first { it.eventId == expense.id }
        assertTrue(original.reversed, "the reversed event is flagged so the screen can say so")
        assertEquals(egp("-100.00"), original.amount)
        assertEquals(l.balanceOf(cash.id), rows.fold(egp("0.00")) { acc, row -> acc + row.amount })
    }

    @Test
    fun `another account's events never appear`() {
        val l = ledger()
        l.postExpense(bank.id, food.id, egp("70.00"), LocalDate.of(2026, 12, 2), t())
        assertTrue(l.accountHistory(cash.id).rows.none { it.kind == EventKind.EXPENSE })
        assertEquals(1, l.accountHistory(bank.id).rows.size)
    }

    @Test
    fun `an unknown account fails instead of drawing an empty history`() {
        val l = ledger()
        assertFailsWith<IllegalArgumentException> { l.accountHistory("acc-ghost") }
    }

    @Test
    fun `a shared-account expense names the category, not the other paying account`() {
        val l = ledger()
        l.postSplitExpense(
            accountParts = listOf(SplitPart(cash.id, egp("150.00")), SplitPart(bank.id, egp("250.00"))),
            categoryParts = listOf(SplitPart(food.id, egp("400.00"))),
            date = LocalDate.of(2026, 12, 5),
            createdAt = t(),
        )

        val row = l.accountHistory(cash.id).rows.first()
        assertEquals(egp("-150.00"), row.amount, "the account's own side of a shared expense")
        assertEquals(
            OtherSide.Category(food.id),
            row.other,
            "money spent on food is spending, not a transfer to the account that paid the rest",
        )
    }

    @Test
    fun `an adjustment reads as nothing on the other side`() {
        val l = ledger()
        l.postAdjustment(cash.id, egp("6100.00"), food.id, LocalDate.of(2026, 12, 5), t(), reason = "Counted the drawer")

        val row = l.accountHistory(cash.id).rows.first { it.kind == EventKind.ADJUSTMENT }
        assertEquals(egp("100.00"), row.amount)
        assertEquals(
            OtherSide.None,
            row.other,
            "the ledger records a reason category for an adjustment, but it is a label, not a counterpart",
        )
    }

    @Test
    fun `the balance at a date fails for an unknown account and is zero for an account with no activity`() {
        val l = ledger()
        assertFailsWith<IllegalArgumentException> {
            l.balanceThrough("acc-ghost")
        }
        assertEquals(egp("0.00"), l.balanceThrough(bank.id), "a known account with no events has no balance, not an invented one")
    }

    @Test
    fun `the balance at a date agrees with the ledger's own rebuilt balance`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.postTransfer(cash.id, bank.id, egp("1000.00"), LocalDate.of(2026, 12, 3), t())
        l.postIncome(bank.id, salary.id, egp("250.00"), LocalDate.of(2026, 12, 4), t())

        assertEquals(l.rebuildBalance(cash.id), l.balanceThrough(cash.id))
        assertEquals(l.rebuildBalance(bank.id), l.balanceThrough(bank.id))
    }

    @Test
    fun `an account at the numeric limit survives an event that nets to zero`() {
        val l = ledger()
        // Push cash to exactly Long.MAX_VALUE minor, the highest balance the ledger can hold.
        val topUp = Money(Long.MAX_VALUE - l.balanceOf(cash.id).minor, Currency.EGP)
        l.post(
            LedgerEvent(
                newId(), LocalDate.of(2026, 12, 2), t(), EventKind.ADJUSTMENT, newId(),
                legs = listOf(
                    LedgerLeg(id = newId(), accountId = cash.id, amount = topUp),
                    // An adjustment may carry only an adjustment or expense category (P-15/P-20).
                    LedgerLeg(id = newId(), categoryId = food.id, amount = -topUp),
                ),
            ),
        )
        assertEquals(Money(Long.MAX_VALUE, Currency.EGP), l.balanceOf(cash.id))
        // A valid event whose legs for this account are +1 and -1. The ledger posts it, and
        // rebuildBalance returns, so a read that flattened the legs into one running sum would be
        // rejecting a trail the ledger itself accepts.
        l.post(
            LedgerEvent(
                newId(), LocalDate.of(2026, 12, 3), t(), EventKind.ADJUSTMENT, newId(),
                legs = listOf(
                    LedgerLeg(id = newId(), accountId = cash.id, amount = Money(1, Currency.EGP)),
                    LedgerLeg(id = newId(), accountId = cash.id, amount = Money(-1, Currency.EGP)),
                ),
            ),
        )

        assertEquals(Money(Long.MAX_VALUE, Currency.EGP), l.balanceThrough(cash.id), "the balance at the limit still reads")
        val history = l.accountHistory(cash.id)
        assertEquals(Money(Long.MAX_VALUE, Currency.EGP), history.closingBalance)
        assertEquals(l.rebuildBalance(cash.id), history.closingBalance, "the read agrees with the ledger's own rebuild")
    }

    /**
     * D-045 (issue #141, option 2): a period can hold rows that are all readable while their total
     * is not. The rows stay, the closing balance stays, and only the total reports itself as
     * unavailable. It is never worked out from the closing and opening balances instead.
     */
    @Test
    fun `a period whose total does not fit keeps its rows and reports no total`() {
        val l = Ledger(listOf(cash).associateBy { it.id }, listOf(food, salary).associateBy { it.id })
        val max = Money(Long.MAX_VALUE, Currency.EGP)
        l.postExpense(cash.id, food.id, max, LocalDate.of(2026, 11, 30), t())
        l.postIncome(cash.id, salary.id, max, LocalDate.of(2026, 12, 2), t())
        l.postIncome(cash.id, salary.id, Money(1, Currency.EGP), LocalDate.of(2026, 12, 3), t())

        val december = l.accountHistory(cash.id, ReportPeriod(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
        assertEquals(listOf(Money(1, Currency.EGP), max), december.rows.map { it.amount }, "both rows are still readable")
        assertEquals(Money(1, Currency.EGP), december.closingBalance, "the closing balance is representable")
        assertNull(december.netMovement, "the total does not fit, so it reports itself unavailable")

        val whole = l.accountHistory(cash.id)
        assertEquals(Money(1, Currency.EGP), whole.netMovement, "the whole trail still adds up")
    }

    /**
     * D-082: a period whose closing figure cannot be represented loses that figure and nothing else.
     * The offsetting expense is dated outside the period and posted between the two incomes, so the
     * whole trail closes inside the money type's range while the period's own fold passes the top of
     * it: the rows are the same events either way, and only the figure goes.
     */
    @Test
    fun `a period whose closing figure is not representable keeps its rows`() {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, food, salary).associateBy { it.id },
        )
        val top = Money.ofMinor(Long.MAX_VALUE - 2, Currency.EGP)
        l.postIncome(cash.id, salary.id, top, LocalDate.of(2026, 12, 2), t())
        l.postExpense(cash.id, food.id, Money.ofMinor(Long.MAX_VALUE - 100, Currency.EGP), LocalDate.of(2027, 1, 5), t())
        l.postIncome(cash.id, salary.id, Money.ofMinor(100, Currency.EGP), LocalDate.of(2026, 12, 1), t())

        val december = l.accountHistory(cash.id, ReportPeriod.ofMonth(YearMonth.of(2026, 12)))
        assertNull(december.closingBalance, "the period's closing figure is unavailable")
        assertNull(december.netMovement, "D-045's total is contained the way it always was")
        assertEquals(
            listOf(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 1)),
            december.rows.map { it.date },
            "the rows are the events themselves and are untouched",
        )
        assertEquals(listOf(top, Money.ofMinor(100, Currency.EGP)), december.rows.map { it.amount })

        // The same account closes inside the range when the whole trail is read: the containment is
        // the period's, not a refusal to show a closing balance at all.
        assertEquals(egp("1.98"), l.accountHistory(cash.id).closingBalance, "the whole trail closes inside the range")
        assertEquals(l.balanceOf(cash.id), l.accountHistory(cash.id).closingBalance)
    }

}
