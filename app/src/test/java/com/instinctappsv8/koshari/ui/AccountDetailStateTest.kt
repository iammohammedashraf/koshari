package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How often the account detail reads the ledger, asserted without a device.
 *
 * The screen looked right while it restored the whole ledger on every keystroke, so the rule that
 * a narrowing edit must not re-read the data is tested here rather than left to the screen.
 */
class AccountDetailStateTest {

    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val wallet = Account("acc-wallet", "Wallet", AccountKind.CASH)
    private val today = LocalDate.of(2026, 12, 15)

    private fun t(): Instant = Instant.parse("2026-12-02T10:00:00Z")

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, food, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postExpense(cash.id, food.id, egp("100.00"), LocalDate.of(2026, 12, 2), t(), note = "Lunch")
        l.postIncome(cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 12, 3), t())
        return l
    }

    private fun walletLedger(): Ledger {
        val l = Ledger(
            listOf(wallet).associateBy { it.id },
            listOf(opening, food, salary).associateBy { it.id },
        )
        l.postOpeningBalance(wallet.id, egp("100.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        return l
    }

    /**
     * The race CodeRabbit found on the reviewed head: `apply` wrote the shared snapshot and then
     * read that field back to narrow it, so a call that was already inside `load()` could write its
     * older ledger between a newer call's write and its read, and the newer call then published the
     * older ledger's balances under the newer key.
     *
     * Ordering here comes from latches inside the fixture, not from elapsed time: the first read is
     * held inside `load()`, and the second call is started while it is there. On a version without
     * the monitor the second call reaches the ledger at once and this fails on the first assertion.
     */
    @Test
    fun `a call cannot narrow a ledger another call replaced under it`() {
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondAboutToCall = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val calls = AtomicInteger(0)
        val state = AccountDetailState {
            when (calls.getAndIncrement()) {
                0 -> {
                    firstEntered.countDown()
                    releaseFirst.await()
                    ledger()
                }
                else -> {
                    secondEntered.countDown()
                    walletLedger()
                }
            }
        }
        val cashView = AtomicReference<AccountDetailView?>()
        val walletView = AtomicReference<AccountDetailView?>()
        val older = thread {
            cashView.set(state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today))
        }
        try {
            assertTrue("the first read never started", firstEntered.await(10, TimeUnit.SECONDS))
            val newer = thread {
                secondAboutToCall.countDown()
                walletView.set(
                    state.apply("acc-wallet", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today),
                )
            }
            assertTrue(
                "the second call never started",
                secondAboutToCall.await(10, TimeUnit.SECONDS),
            )
            // Ask the JVM rather than the clock. The first call is inside `load()` holding the
            // monitor, so the second thread cannot be anything but BLOCKED if the monitor is
            // doing its job: that is a deterministic signal that it is attempting entry and
            // waiting, not a guess about how the scheduler placed it. On a version without the
            // monitor the thread enters `load()` instead of blocking, `secondEntered` fires at
            // once, and this fails here saying so.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (System.nanoTime() < deadline) {
                if (newer.state == Thread.State.BLOCKED) {
                    blocked = true
                    break
                }
                Thread.sleep(5)
            }
            assertTrue(
                "the second call was never blocked on the monitor (state: ${newer.state})",
                blocked,
            )
            assertEquals(
                "the second call read the ledger while the first was still inside it",
                1L,
                secondEntered.count,
            )
            releaseFirst.countDown()
            older.join(10_000)
            newer.join(10_000)
        } finally {
            releaseFirst.countDown()
        }
        assertTrue("the second read never happened", secondEntered.await(10, TimeUnit.SECONDS))
        assertEquals("the older call published the newer account's view", "Cash", cashView.get()?.accountName)
        assertEquals("the newer call published the older account's view", "Wallet", walletView.get()?.accountName)
        assertEquals("the page holds the newer call's view", "Wallet", state.view?.accountName)
    }

    @Test
    fun `typing in the search narrows the snapshot instead of reading the ledger again`() {
        var reads = 0
        val state = AccountDetailState { reads += 1; ledger() }

        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "l", today)
        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "lu", today)
        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "lun", today)

        assertEquals("the ledger is read once for four keystrokes", 1, reads)
        assertEquals("the state counts the same reads", 1, state.loads)
        assertEquals("the last query is the one shown", 1, state.view?.rows?.size)
        assertEquals("Lunch", state.view?.rows?.single()?.note)
    }

    @Test
    fun `a period or filter change narrows the same snapshot`() {
        var reads = 0
        val state = AccountDetailState { reads += 1; ledger() }

        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.SPENDING, "", today)
        state.apply("acc-cash", 0, HistoryPeriod.LAST_MONTH, RowFilter.ALL, "", today)

        assertEquals("the ledger is read once for three views", 1, reads)
    }

    @Test
    fun `a refresh or another account reads the ledger again`() {
        var reads = 0
        val state = AccountDetailState { reads += 1; ledger() }

        state.apply("acc-cash", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        state.apply("acc-cash", 1, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        state.apply("acc-cash", 1, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)

        assertEquals("a new refresh key reads once, and only once", 2, reads)
    }

    @Test
    fun `an account that is not in the ledger gives no view and does not throw`() {
        val state = AccountDetailState { ledger() }
        state.apply("acc-missing", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today)
        assertNull("no view for an unknown account", state.view)
        assertEquals("the read still happened", 1, state.loads)
    }

    /**
     * D-078: the statement figure is as of a date, so the day is part of what it is cached against.
     * A page left open across midnight must re-read it on the next look, while a search on the same
     * day must still cost nothing. Remove the day from the cache identity and the next-day
     * assertion fails: the second view keeps the first day's figure.
     */
    @Test
    fun `the statement figure is re-read when the day changes and not when the search does`() {
        var statementReads = 0
        val dayOne = LocalDate.of(2026, 12, 11)
        val dayTwo = LocalDate.of(2026, 12, 12)
        val state = AccountDetailState(
            statementDue = { _, today ->
                statementReads += 1
                if (today == dayOne) egp("3000.00") else egp("2000.00")
            },
            load = { ledger() },
        )

        val first = state.apply("acc-cash", refreshKey = 0, HistoryPeriod.ALL, RowFilter.ALL, "", dayOne)
        assertEquals(egp("3000.00"), first?.statementRemainingDue)
        assertEquals(1, state.loads)
        assertEquals(1, statementReads)

        // Same day, a search: the snapshot and the figure are reused, nothing is read again.
        val searched = state.apply("acc-cash", refreshKey = 0, HistoryPeriod.ALL, RowFilter.ALL, "Lunch", dayOne)
        assertEquals(egp("3000.00"), searched?.statementRemainingDue)
        assertEquals(1, state.loads)
        assertEquals(1, statementReads)

        // Midnight passed: the figure is read again for the new day, and the ledger is not.
        val nextDay = state.apply("acc-cash", refreshKey = 0, HistoryPeriod.ALL, RowFilter.ALL, "", dayTwo)
        assertEquals(egp("2000.00"), nextDay?.statementRemainingDue)
        assertEquals(1, state.loads)
        assertEquals(2, statementReads)
    }
}
