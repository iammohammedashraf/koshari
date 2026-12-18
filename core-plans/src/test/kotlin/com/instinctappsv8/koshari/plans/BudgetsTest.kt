package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import com.instinctappsv8.koshari.ledger.newId
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BudgetsTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun d(s: String) = LocalDate.parse(s)
    private val t0 = Instant.parse("2027-01-01T10:00:00Z")
    private val jan = YearMonth.of(2027, 1)
    private val feb = YearMonth.of(2027, 2)
    private val mar = YearMonth.of(2027, 3)

    private val cash = Account("cash", "Cash", AccountKind.CASH)
    private val bank = Account("bank", "Bank", AccountKind.BANK)
    private val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("food", "Food", CategoryKind.EXPENSE)
    private val groceries = Category("groc", "Groceries", CategoryKind.EXPENSE, parentId = "food")
    private val dairy = Category("dairy", "Dairy", CategoryKind.EXPENSE, parentId = "groc")
    private val fun_ = Category("fun", "Fun", CategoryKind.EXPENSE)
    private val recon = Category("recon", "Reconciliation", CategoryKind.ADJUSTMENT)
    private val noCount = Category("nc", "Not spending", CategoryKind.EXPENSE, countsAsSpending = false)

    /**
     * The month a budget card is about is the only month summed for it, and the months a status walk
     * reads are the ones between the budget's first entry and the month on screen. Spending from
     * years outside that span must not reach either figure (issue 119, item 29).
     */
    @Test
    fun `spending far outside the month asked for does not reach the figure`() {
        val l = ledger()
        l.postOpeningBalance(cash.id, egp("5000.00"), open.id, d("2019-01-01"), t0)
        l.postExpense(cash.id, food.id, egp("10.00"), d("2019-02-01"), t0)
        l.postExpense(cash.id, food.id, egp("20.00"), d("2020-02-01"), t0)
        l.postExpense(cash.id, food.id, egp("30.00"), d("2027-02-03"), t0)
        assertEquals(egp("30.00"), Budgets.spent(l, food.id, feb))
        assertEquals(egp("0.00"), Budgets.spent(l, food.id, jan))
        val budget = Budget(food.id, egp("100.00"), rollover = false, startMonth = feb)
        val status = Budgets.status(l, budget, feb)
        assertEquals(egp("30.00"), status.spent)
        assertEquals(egp("70.00"), status.remaining)
    }

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(open, food, groceries, dairy, fun_, recon, noCount).associateBy { it.id },
        )
        l.postOpeningBalance("cash", egp("100000"), "open", d("2027-01-01"), t0)
        return l
    }

    private fun Ledger.spend(cat: String, amount: String, date: String) =
        postExpense("cash", cat, egp(amount), d(date), t0)

    private val foodBudget = Budget("food", egp("4000"), rollover = true, startMonth = jan)

    // P-15 worked example: Food 4,000. Spent 3,100. Last month unused 400 with roll-over on.
    // Allowance 4,400, remaining 1,300.
    @Test fun worked_example_rollover() {
        val l = ledger()
        l.spend("food", "3600", "2027-01-10")  // January: 4,000 - 3,600 = 400 unused
        l.spend("food", "3100", "2027-02-10")
        val s = Budgets.status(l, foodBudget, feb)
        assertEquals(egp("400"), s.carried)
        assertEquals(egp("4400"), s.allowance)
        assertEquals(egp("3100"), s.spent)
        assertEquals(egp("1300"), s.remaining)
        assertEquals(egp("4000"), s.limit)
    }

    @Test fun rollover_off_ignores_last_month() {
        val l = ledger()
        l.spend("food", "3600", "2027-01-10")
        l.spend("food", "3100", "2027-02-10")
        val s = Budgets.status(l, foodBudget.copy(rollover = false), feb)
        assertEquals(egp("0"), s.carried)
        assertEquals(egp("4000"), s.allowance)
        assertEquals(egp("900"), s.remaining)
    }

    @Test fun rollover_compounds_and_overspend_does_not_carry_as_debt() {
        val l = ledger()
        l.spend("food", "3000", "2027-01-10")  // unused 1,000
        l.spend("food", "4500", "2027-02-10")  // allowance 5,000, unused 500
        l.spend("food", "5000", "2027-03-10")  // allowance 4,500, over by 500
        assertEquals(egp("1000"), Budgets.status(l, foodBudget, feb).carried)
        assertEquals(egp("500"), Budgets.status(l, foodBudget, mar).carried)
        assertEquals(egp("-500"), Budgets.status(l, foodBudget, mar).remaining)
        val apr = Budgets.status(l, foodBudget, YearMonth.of(2027, 4))
        assertEquals(egp("0"), apr.carried)
        assertEquals(egp("4000"), apr.allowance)
    }

    @Test fun nothing_carries_from_before_the_start_month() {
        val l = ledger()
        l.spend("food", "100", "2027-01-10")
        val b = foodBudget.copy(startMonth = feb)
        assertEquals(egp("0"), Budgets.status(l, b, feb).carried)
        assertFailsWith<IllegalArgumentException> { Budgets.status(l, b, jan) }
    }

    @Test fun sub_categories_roll_up_to_the_parent_but_not_sideways() {
        val l = ledger()
        l.spend("food", "100", "2027-01-05")
        l.spend("groc", "200", "2027-01-06")
        l.spend("dairy", "50", "2027-01-07")
        l.spend("fun", "999", "2027-01-08")
        assertEquals(egp("350"), Budgets.spent(l, "food", jan))
        assertEquals(egp("250"), Budgets.spent(l, "groc", jan))
        assertEquals(egp("50"), Budgets.spent(l, "dairy", jan))
        assertEquals(egp("999"), Budgets.spent(l, "fun", jan))
    }

    @Test fun split_transaction_counts_each_split_in_its_own_category() {
        val l = ledger()
        l.post(
            LedgerEvent(
                id = newId(), effectiveDate = d("2027-01-12"), createdAt = t0, kind = EventKind.EXPENSE, groupId = newId(),
                legs = listOf(
                    LedgerLeg(newId(), accountId = "cash", amount = egp("-300")),
                    LedgerLeg(newId(), categoryId = "dairy", amount = egp("120")),
                    LedgerLeg(newId(), categoryId = "fun", amount = egp("180")),
                ),
            ),
        )
        assertEquals(egp("120"), Budgets.spent(l, "food", jan))
        assertEquals(egp("180"), Budgets.spent(l, "fun", jan))
    }

    @Test fun transfers_fees_adjustments_and_non_spending_categories_are_not_counted() {
        val l = ledger()
        l.postTransfer("cash", "bank", egp("5000"), d("2027-01-09"), t0)
        l.spend("nc", "700", "2027-01-10")
        assertEquals(egp("0"), Budgets.spent(l, "food", jan))
        assertEquals(egp("0"), Budgets.spent(l, "nc", jan))
    }

    @Test fun reversal_belongs_to_the_original_month() {
        val l = ledger()
        val e = l.spend("food", "1000", "2027-01-20")
        l.spend("food", "200", "2027-02-02")
        l.reverse(e.id, d("2027-02-05"), t0)
        assertEquals(egp("0"), Budgets.spent(l, "food", jan))
        assertEquals(egp("200"), Budgets.spent(l, "food", feb))
        assertEquals(egp("0"), Budgets.spent(l, "food", mar))
    }

    @Test fun edit_moves_spending_to_the_replacement_month() {
        val l = ledger()
        val e = l.spend("food", "1000", "2027-01-20")
        l.edit(
            e.id,
            LedgerEvent(
                id = newId(), effectiveDate = d("2027-02-03"), createdAt = t0, kind = EventKind.EXPENSE, groupId = newId(),
                legs = listOf(
                    LedgerLeg(newId(), accountId = "cash", amount = egp("-900")),
                    LedgerLeg(newId(), categoryId = "food", amount = egp("900")),
                ),
            ),
            t0,
        )
        assertEquals(egp("0"), Budgets.spent(l, "food", jan))
        assertEquals(egp("900"), Budgets.spent(l, "food", feb))
    }

    @Test fun validation() {
        assertFailsWith<IllegalArgumentException> { Budget("food", egp("0"), true, jan) }
        assertFailsWith<IllegalArgumentException> { Budget("food", egp("-1"), true, jan) }
        val usd = Currency.entries.first { it != Currency.EGP }
        assertFailsWith<IllegalArgumentException> { Budget("food", Money.ofMajor("5", usd), true, jan) }
        assertFailsWith<IllegalArgumentException> { Budgets.spent(ledger(), "nope", jan) }
    }

    @Test fun very_long_span_is_refused() {
        assertFailsWith<IllegalArgumentException> {
            Budgets.status(ledger(), foodBudget, jan.plusMonths(1300))
        }
    }

    @Test fun huge_limit_is_refused_and_the_largest_allowed_limit_does_not_overflow() {
        assertFailsWith<IllegalArgumentException> { Budget("food", Money.ofMinor(Long.MAX_VALUE / 2 + 1, Currency.EGP), true, jan) }
        val big = Budget("food", Money.ofMinor(Long.MAX_VALUE / 2400, Currency.EGP), true, jan)
        val s = Budgets.status(ledger(), big, jan.plusMonths(1199))
        assertEquals(1200L * (Long.MAX_VALUE / 2400), s.allowance.minor)
    }

    @Test fun parent_cycle_is_refused() {
        val a = Category("a", "A", CategoryKind.EXPENSE, parentId = "b")
        val b = Category("b", "B", CategoryKind.EXPENSE, parentId = "a")
        val l = Ledger(listOf(cash).associateBy { it.id }, listOf(open, a, b).associateBy { it.id })
        assertFailsWith<IllegalArgumentException> { Budgets.subtree(l, "a") }
        assertFailsWith<IllegalArgumentException> { Budgets.spent(l, "b", jan) }
    }

    @Test fun transfer_or_opening_event_carrying_a_spending_category_leg_cannot_be_posted() {
        val l = ledger()
        for (kind in listOf(EventKind.TRANSFER, EventKind.OPENING_BALANCE)) {
            assertFailsWith<IllegalArgumentException> {
                l.post(
                    LedgerEvent(
                        id = newId(), effectiveDate = d("2027-01-12"), createdAt = t0, kind = kind, groupId = newId(),
                        legs = listOf(
                            LedgerLeg(newId(), accountId = "cash", amount = egp("-1000")),
                            LedgerLeg(newId(), categoryId = "food", amount = egp("1000")),
                        ),
                    ),
                )
            }
        }
        assertEquals(egp("0"), Budgets.spent(l, "food", jan))
    }

    @Test fun budget_needs_an_existing_spending_category() {
        val l = ledger()
        assertFailsWith<IllegalArgumentException> { Budgets.status(l, Budget("nope", egp("1"), true, jan), jan) }
        assertFailsWith<IllegalArgumentException> { Budgets.status(l, Budget("nc", egp("1"), true, jan), jan) }
        assertFailsWith<IllegalArgumentException> { Budgets.status(l, Budget("recon", egp("1"), true, jan), jan) }
    }
}
