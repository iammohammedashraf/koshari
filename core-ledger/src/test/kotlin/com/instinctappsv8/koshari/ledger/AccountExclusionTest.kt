package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * F-006 (D-047): the exclusion flag is a balance-inclusion rule.
 *
 * Excluding an account takes its balance out of net worth, out of the dated net worth and its series,
 * and out of the cash a plan starts from. It does not touch an event: an expense paid from that
 * account is still spending, and the account's own balance is exactly what it was. The point of
 * these tests is the difference between the two ledgers, which differ in one flag and nothing else.
 */
class AccountExclusionTest {

    private val opening = Category("cat-open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)
    private val visa = Account("acc-visa", "Visa", AccountKind.CARD, statementDay = 15, dueDay = 5)

    private var tick = 0L
    private fun t(): Instant = Instant.parse("2026-12-01T10:00:00Z").plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    /** The same ledger twice: cash 6,000 and bank 1,000 in, 300 spent from the bank, 200 on the
     * card, 500 income. Only the bank's flag differs between the two builds. */
    private fun ledger(excluded: Boolean): Ledger {
        val accounts = listOf(cash, if (excluded) bank.copy(excluded = true) else bank, visa)
        val l = Ledger(accounts.associateBy { it.id }, listOf(opening, food, salary).associateBy { it.id })
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postOpeningBalance(bank.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postExpense(bank.id, food.id, egp("300.00"), LocalDate.of(2026, 12, 3), t())
        l.postCardPurchase(visa.id, food.id, egp("200.00"), LocalDate.of(2026, 12, 4), t())
        l.postIncome(cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 12, 5), t())
        return l
    }

    @Test
    fun `excluding an account takes its balance out of the totals and leaves its spending counted`() {
        val included = ledger(excluded = false)
        val excluded = ledger(excluded = true)

        assertEquals(egp("7000.00"), included.netWorth())
        assertEquals(egp("6300.00"), excluded.netWorth(), "the bank's 700 leaves net worth")

        // The 300 paid from the bank is still spending from an excluded account: the flag moves no
        // event, so it cannot be a way to make real spending disappear.
        assertEquals(egp("500.00"), excluded.spendingByCategory()[food.id])
        assertEquals(included.spendingByCategory()[food.id], excluded.spendingByCategory()[food.id])

        // The cash a plan starts from loses the same balance, and never counts a liability.
        assertEquals(egp("7200.00"), included.liquidCash())
        assertEquals(egp("6500.00"), excluded.liquidCash())
        assertTrue(included.liquidCash() != included.netWorth(), "the card is a liability, not cash")

        // And the account's own balance is untouched: the ledger still knows what is in it.
        assertEquals(egp("700.00"), excluded.balanceOf(bank.id))
    }

    @Test
    fun `the dated net worth and its series read the same set of accounts as the total`() {
        val excluded = ledger(excluded = true)
        val last = LocalDate.of(2026, 12, 31)

        assertEquals(excluded.netWorth(), excluded.netWorthOn(last))
        assertEquals(
            excluded.netWorth(),
            excluded.netWorthSeries(LocalDate.of(2026, 12, 1), last).last().second,
        )
    }

    @Test
    fun `an archived account still counts and only the excluded one leaves the set`() {
        val accounts = listOf(cash, bank.copy(archived = true), visa.copy(excluded = true))
        val l = Ledger(accounts.associateBy { it.id }, listOf(opening, food).associateBy { it.id })

        assertEquals(setOf(cash.id, bank.id), l.accountsCountedInTotals())
    }
}
