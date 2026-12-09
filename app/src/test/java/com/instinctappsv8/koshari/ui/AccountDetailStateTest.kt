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
                // Signalled immediately before the call, so the window below is opened when the
                // second call is about to happen rather than when the test hopes it will.
                secondAboutToCall.countDown()
                walletView.set(
                    state.apply("acc-wallet", 0, HistoryPeriod.THIS_MONTH, RowFilter.ALL, "", today),
                )
            }
            // The second thread is about to call apply; without this handshake the no-entry
            // window below could pass because the thread was never scheduled, which would let
            // this test pass on exactly the code it exists to catch.
            assertTrue(
                "the second call never started",
                secondAboutToCall.await(10, TimeUnit.SECONDS),
            )
            // A call that can read the ledger while an older one is inside it can also be given
            // that older call's ledger to narrow.
            //
            // This waits for something that must NOT happen, and that is deliberate: it is a
            // lock assertion, not a sleep that orders two publishes. It is meaningful only
            // because the code this fix replaced enters the ledger at once and fails it
            // deterministically (the negative control on 45c12c8 fails right here). If it ever
            // flakes, replace it with an ordering signal from inside the fixture; do not raise
            // the timeout.
            assertTrue(
                "the second call read the ledger while the first was still inside it",
                !secondEntered.await(300, TimeUnit.MILLISECONDS),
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
}
