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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoalsTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val cash = Account("cash", "Cash", AccountKind.CASH)
    private val card = Account("card", "Card", AccountKind.CARD)
    private val open = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("food", "Food", CategoryKind.EXPENSE)
    private val t0 = Instant.parse("2027-01-01T10:00:00Z")
    private val d0 = LocalDate.parse("2027-01-01")

    private fun ledger(): Ledger {
        val l = Ledger(listOf(cash, card).associateBy { it.id }, listOf(open, food).associateBy { it.id })
        l.postOpeningBalance("cash", egp("20000"), "open", d0, t0)
        return l
    }

    private val car = Goal("car", "Car", target = egp("50000"))

    // P-10 worked example: Cash 20,000. Goal "Car" earmark 5,000. Net worth 20,000, free 15,000, progress 5,000.
    @Test fun worked_example_earmark_does_not_move_cash_or_net_worth() {
        val l = ledger()
        val eventsBefore = l.events.size
        val book = l.earmarkGoal(GoalBook().withGoal(car), "car", "cash", egp("5000"))
        assertEquals(eventsBefore, l.events.size, "an earmark posts nothing")
        assertEquals(egp("20000"), l.balanceOf("cash"))
        assertEquals(egp("20000"), l.netWorth())
        assertEquals(egp("15000"), l.freeToSpend(book, "cash"))
        assertEquals(egp("5000"), book.progress("car"))
        assertEquals(egp("45000"), book.remaining("car"))
    }

    @Test fun cannot_earmark_more_than_is_free() {
        val l = ledger()
        var book = l.earmarkGoal(GoalBook().withGoal(car), "car", "cash", egp("15000"))
        book = book.withGoal(Goal("trip", "Trip"))
        assertFailsWith<IllegalArgumentException> { l.earmarkGoal(book, "trip", "cash", egp("5001")) }
        val ok = l.earmarkGoal(book, "trip", "cash", egp("5000"))
        assertEquals(egp("0"), l.freeToSpend(ok, "cash"))
    }

    @Test fun release_frees_the_money_and_cash_never_moved() {
        val l = ledger()
        var book = l.earmarkGoal(GoalBook().withGoal(car), "car", "cash", egp("5000"))
        book = book.release("car", "cash", egp("2000"))
        assertEquals(egp("3000"), book.progress("car"))
        assertEquals(egp("17000"), l.freeToSpend(book, "cash"))
        assertEquals(egp("20000"), l.netWorth())
        book = book.release("car", "cash", egp("3000"))
        assertTrue(book.earmarks().isEmpty())
        assertFailsWith<IllegalArgumentException> { book.release("car", "cash", egp("1")) }
    }

    @Test fun release_cannot_exceed_earmark() {
        val l = ledger()
        val book = l.earmarkGoal(GoalBook().withGoal(car), "car", "cash", egp("1000"))
        assertFailsWith<IllegalArgumentException> { book.release("car", "cash", egp("1000.01")) }
    }

    @Test fun spending_below_earmark_shows_over_earmarked_never_negative_free() {
        val l = ledger()
        val book = l.earmarkGoal(GoalBook().withGoal(car), "car", "cash", egp("15000"))
        l.postExpense("cash", "food", egp("8000"), d0.plusDays(1), t0)
        assertEquals(egp("12000"), l.balanceOf("cash"))
        assertEquals(egp("0"), l.freeToSpend(book, "cash"))
        assertTrue(book.isOverEarmarked("cash", l.balanceOf("cash")))
        assertFalse(book.isOverEarmarked("cash", egp("15000")))
    }

    @Test fun goal_spans_accounts_and_progress_sums() {
        val bank = Account("bank", "Bank", AccountKind.BANK)
        val l = Ledger(listOf(cash, bank).associateBy { it.id }, listOf(open).associateBy { it.id })
        l.postOpeningBalance("cash", egp("1000"), "open", d0, t0)
        l.postOpeningBalance("bank", egp("4000"), "open", d0, t0)
        var book = GoalBook().withGoal(car)
        book = l.earmarkGoal(book, "car", "cash", egp("600"))
        book = l.earmarkGoal(book, "car", "bank", egp("2500"))
        book = l.earmarkGoal(book, "car", "bank", egp("500"))
        assertEquals(egp("3600"), book.progress("car"))
        assertEquals(egp("3000"), book.earmarked("car", "bank"))
        assertEquals(egp("1000"), l.freeToSpend(book, "bank"))
        assertEquals(egp("5000"), l.netWorth())
    }

    @Test fun liability_account_cannot_fund_a_goal() {
        val l = ledger()
        assertFailsWith<IllegalArgumentException> { l.earmarkGoal(GoalBook().withGoal(car), "car", "card", egp("1")) }
        assertFailsWith<IllegalArgumentException> { l.earmarkGoal(GoalBook().withGoal(car), "car", "nope", egp("1")) }
    }

    @Test fun validation_and_snapshot_semantics() {
        val l = ledger()
        val empty = GoalBook().withGoal(car)
        assertFailsWith<IllegalArgumentException> { l.earmarkGoal(empty, "car", "cash", egp("0")) }
        assertFailsWith<IllegalArgumentException> { l.earmarkGoal(empty, "ghost", "cash", egp("1")) }
        assertFailsWith<IllegalArgumentException> { empty.withGoal(car) }
        assertFailsWith<IllegalArgumentException> { Goal("g", " ") }
        assertFailsWith<IllegalArgumentException> { Goal("g", "G", target = egp("0")) }
        val after = l.earmarkGoal(empty, "car", "cash", egp("100"))
        assertEquals(egp("0"), empty.progress("car"), "old book is an unchanged snapshot")
        assertEquals(egp("100"), after.progress("car"))
        assertNull(GoalBook().withGoal(Goal("g", "G")).remaining("g"))
    }

    @Test fun remaining_floors_at_zero_when_target_exceeded() {
        val l = ledger()
        val small = Goal("s", "Small", target = egp("1000"))
        val book = l.earmarkGoal(GoalBook().withGoal(small), "s", "cash", egp("1500"))
        assertEquals(egp("0"), book.remaining("s"))
    }

    @Test fun `CodeRabbit trivial goal map cannot be mutated through a cast`() {
        val book = GoalBook().withGoal(car)
        @Suppress("UNCHECKED_CAST")
        val leaked = book.goals as? MutableMap<String, Goal>
        runCatching { leaked?.clear() }
        val other = book.withGoal(Goal("trip", "Trip"))
        runCatching { (other.goals as? MutableMap<String, Goal>)?.remove("car") }
        assertTrue("car" in book.goals)
    }

    @Test
    fun `DeepSeek16 GoalBook exposed map cannot be mutated by a cast`() {
        val book = GoalBook().withGoal(car)
        @Suppress("UNCHECKED_CAST")
        assertFailsWith<UnsupportedOperationException> {
            (book.goals as MutableMap<String, Goal>)["x"] = Goal("x", "X")
        }
        assertEquals(setOf("car"), book.goals.keys)
    }
}
