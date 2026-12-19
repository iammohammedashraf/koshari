package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The budget-edit ruling: an edit applies to the period it is made in, the value it replaces stays
 * in the history, a closed period never changes, and a removal stops the budget from now on without
 * erasing the months behind it.
 *
 * The history is built and read in memory here, with no store and no screen, because the rule is
 * arithmetic over the entries: which entry is in force in a month, and what that month's figures
 * are. Storage that keeps more than one entry per category is the following change, so nothing here
 * reads or writes a row.
 */
class BudgetHistoryTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t0 = Instant.parse("2026-10-01T10:00:00Z")
    private val oct = YearMonth.of(2026, 10)
    private val nov = YearMonth.of(2026, 11)
    private val dec = YearMonth.of(2026, 12)

    private val cash = Account("cash", "Cash", AccountKind.CASH)
    private val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("food", "Food", CategoryKind.EXPENSE)

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(open, food).associateBy { it.id },
        )
        l.postOpeningBalance("cash", egp("100000"), "open", LocalDate.parse("2026-10-01"), t0)
        return l
    }

    private fun Ledger.spend(amount: String, date: String) =
        postExpense("cash", "food", egp(amount), LocalDate.parse(date), t0)

    private val november = Budget("food", egp("3000"), rollover = false, startMonth = nov)

    @Test
    fun `an edit moves the month it is made in and leaves the closed month alone`() {
        val l = ledger()
        val history = BudgetHistory.of(november)

        val edited = Budgets.edit(history, target = dec, limit = egp("3500"), rollover = false, currentMonth = dec)

        // November has closed, so the edit cannot reach it: it still reports 3,000.
        assertEquals(egp("3000"), Budgets.status(l, edited, nov)?.limit)
        // December is the month the edit is made in, so it reports the new limit.
        assertEquals(egp("3500"), Budgets.status(l, edited, dec)?.limit)
    }

    @Test
    fun `the value an edit replaces stays in the history`() {
        val history = BudgetHistory.of(november)

        val edited = Budgets.edit(history, target = dec, limit = egp("3500"), rollover = true, currentMonth = dec)

        // The replaced value is still there, with its own month, beside the one that replaced it.
        assertEquals(
            listOf<BudgetEntry>(
                Budget("food", egp("3000"), rollover = false, startMonth = nov),
                Budget("food", egp("3500"), rollover = true, startMonth = dec),
            ),
            edited.entries,
        )
        // And the history the edit was made from is untouched.
        assertEquals(listOf<BudgetEntry>(november), history.entries)
    }

    @Test
    fun `an edit aimed at a closed month is refused rather than applied`() {
        val history = BudgetHistory.of(november)

        assertFailsWith<IllegalArgumentException> {
            Budgets.edit(history, target = nov, limit = egp("3500"), rollover = false, currentMonth = dec)
        }
        // Refused, not half-applied: the history is exactly as it was.
        assertEquals(listOf<BudgetEntry>(november), history.entries)
    }

    @Test
    fun `a removed budget keeps two closed months on their old limit and reports none now`() {
        val l = ledger()
        // The budget starts in October, so October and November have both closed by December.
        val history = BudgetHistory.of(Budget("food", egp("3000"), rollover = false, startMonth = oct))

        val ended = Budgets.end(history, from = dec, currentMonth = dec)

        assertEquals(egp("3000"), Budgets.status(l, ended, oct)?.limit, "October keeps the limit it was reported with")
        assertEquals(egp("3000"), Budgets.status(l, ended, nov)?.limit, "November keeps the limit it was reported with")
        assertNull(Budgets.status(l, ended, dec), "December reports no budget")
        // The removal is an entry, not an erasure: both months are still in the history.
        assertTrue(ended.entries.contains(BudgetEnd(dec)))
        assertEquals(2, ended.entries.size)
    }

    @Test
    fun `a budget set again after a month with no budget carries nothing across the gap`() {
        val l = ledger()
        l.spend("1000", "2026-10-10")
        // October under a 3,000 roll-over budget leaves 2,000 unused; the budget is removed in
        // November, so November has no budget and the 2,000 must not survive into December.
        val history = BudgetHistory.of(Budget("food", egp("3000"), rollover = true, startMonth = oct))
        val ended = Budgets.end(history, from = nov, currentMonth = nov)

        val again = Budgets.edit(ended, target = dec, limit = egp("2000"), rollover = true, currentMonth = dec)

        val december = Budgets.status(l, again, dec)
        assertEquals(egp("2000"), december?.limit)
        assertEquals(egp("0"), december?.carried, "allowance does not cross a month with no budget")
        assertEquals(egp("2000"), december?.allowance)
    }
    @Test
    fun `end and restart in the same month drops prior allowance but preserves the closed month`() {
        val ledger = ledger()
        val original = BudgetHistory.of(Budget("food", egp("1000"), true, nov))
        val ended = Budgets.end(original, dec, currentMonth = dec)
        val restarted = Budgets.edit(ended, dec, egp("2000"), true, currentMonth = dec)
        assertEquals(egp("1000"), Budgets.status(ledger, restarted, nov)?.allowance)
        assertEquals(egp("0"), Budgets.status(ledger, restarted, dec)?.carried)
        assertEquals(egp("2000"), Budgets.status(ledger, restarted, dec)?.allowance)
    }
}
