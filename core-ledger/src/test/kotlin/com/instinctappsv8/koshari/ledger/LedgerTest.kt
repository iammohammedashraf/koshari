package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Acceptance tests for P-02, P-03, P-04, P-19, P-20 from docs/05-test-plan.md
 * (branch phase0/pack). Amounts in the test names are EGP.
 */
class LedgerTest {

    private val opening = Category("cat-opening", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val groceries = Category("cat-groceries", "Groceries", CategoryKind.EXPENSE)
    private val electronics = Category("cat-electronics", "Electronics", CategoryKind.EXPENSE)
    private val fees = Category("cat-fees", "Fees", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)
    private val reconciliation = Category(
        "cat-recon", "Reconciliation difference", CategoryKind.ADJUSTMENT, countsAsSpending = false,
    )

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val cib = Account("acc-cib", "CIB", AccountKind.BANK)
    private val card = Account("acc-card", "Credit card", AccountKind.CARD, creditLimit = egp("20000.00"))

    private val ledger = Ledger(
        accounts = listOf(cash, cib, card).associateBy { it.id },
        categories = listOf(opening, groceries, electronics, fees, salary, reconciliation).associateBy { it.id },
    )

    private val day1: LocalDate = LocalDate.of(2026, 12, 1)
    private val day2: LocalDate = LocalDate.of(2026, 12, 2)
    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private fun tLater(): Instant = t0.plusSeconds(ledger.events.size * 60L + 60)

    private fun open(account: Account, amount: String) =
        ledger.postOpeningBalance(account.id, egp(amount), opening.id, day1, tLater())

    // P-02 -----------------------------------------------------------------

    @Test
    fun `P-02 correcting 300 to 350 reverses the original and moves the balance -50`() {
        open(cash, "1000.00")
        val original = ledger.postExpense(cash.id, groceries.id, egp("300.00"), day1, tLater())

        val replacement = LedgerEvent(
            id = newId(), effectiveDate = day1, createdAt = tLater(),
            kind = EventKind.EXPENSE, groupId = newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-350.00")),
                LedgerLeg(id = newId(), categoryId = groceries.id, amount = egp("350.00")),
            ),
        )
        ledger.edit(original.id, replacement, tLater())

        assertEquals(egp("650.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("350.00"), ledger.totalSpending())
        // The original stays visible in the audit trail, with its reversal.
        assertTrue(ledger.events.any { it.id == original.id })
        val reversal = ledger.events.single { it.reversesEventId == original.id }
        assertEquals(EventKind.REVERSAL, reversal.kind)
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `P-02 double reversal is rejected`() {
        open(cash, "100.00")
        val expense = ledger.postExpense(cash.id, groceries.id, egp("10.00"), day1, tLater())
        ledger.reverse(expense.id, day2, tLater())
        assertFailsWith<IllegalArgumentException> { ledger.reverse(expense.id, day2, tLater()) }
    }

    @Test
    fun `P-02 a reversal cannot itself be reversed`() {
        open(cash, "100.00")
        val expense = ledger.postExpense(cash.id, groceries.id, egp("10.00"), day1, tLater())
        val reversal = ledger.reverse(expense.id, day2, tLater())
        assertFailsWith<IllegalArgumentException> { ledger.reverse(reversal.id, day2, tLater()) }
        assertEquals(egp("100.00"), ledger.balanceOf(cash.id))
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    // P-03 -----------------------------------------------------------------

    @Test
    fun `P-03 transfer 5000 with fee 5 from CIB`() {
        open(cib, "20000.00")
        open(cash, "0.00")
        ledger.postTransfer(
            fromAccountId = cib.id, toAccountId = cash.id, amount = egp("5000.00"),
            date = day1, createdAt = tLater(),
            fee = egp("5.00"), feeAccountId = cib.id, feeCategoryId = fees.id,
        )
        assertEquals(egp("14995.00"), ledger.balanceOf(cib.id)) // -5,005.00
        assertEquals(egp("5000.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("5.00"), ledger.totalSpending()) // fee is an expense
        assertEquals(egp("19995.00"), ledger.netWorth()) // net worth -5.00
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `P-03 and P-18 reversing a transfer reverses the fee with it, all back to the start`() {
        open(cib, "20000.00")
        open(cash, "0.00")
        val posted = ledger.postTransfer(
            fromAccountId = cib.id, toAccountId = cash.id, amount = egp("5000.00"),
            date = day1, createdAt = tLater(),
            fee = egp("5.00"), feeAccountId = cib.id, feeCategoryId = fees.id,
        )
        ledger.reverseGroup(posted.first().groupId, day2, tLater())
        assertEquals(egp("20000.00"), ledger.balanceOf(cib.id))
        assertEquals(egp("0.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("0.00"), ledger.totalSpending())
        assertEquals(egp("20000.00"), ledger.netWorth())
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `P-18 a partially reversed group refuses a group reversal`() {
        open(cib, "20000.00")
        open(cash, "0.00")
        val posted = ledger.postTransfer(
            fromAccountId = cib.id, toAccountId = cash.id, amount = egp("5000.00"),
            date = day1, createdAt = tLater(),
            fee = egp("5.00"), feeAccountId = cib.id, feeCategoryId = fees.id,
        )
        ledger.reverse(posted[1].id, day2, tLater()) // reverse the fee alone
        assertFailsWith<IllegalArgumentException> {
            ledger.reverseGroup(posted.first().groupId, day2, tLater())
        }
    }

    // P-04 -----------------------------------------------------------------

    @Test
    fun `P-04 card purchase 2000 then repayment 2000 - expense once, net worth -2000 once`() {
        open(cib, "10000.00")
        ledger.postCardPurchase(card.id, electronics.id, egp("2000.00"), day1, tLater())
        assertEquals(egp("-2000.00"), ledger.balanceOf(card.id))
        assertEquals(egp("8000.00"), ledger.netWorth()) // net worth fell on purchase day

        ledger.postTransfer(cib.id, card.id, egp("2000.00"), day2, tLater())
        assertEquals(egp("0.00"), ledger.balanceOf(card.id))
        assertEquals(egp("8000.00"), ledger.balanceOf(cib.id))
        assertEquals(egp("2000.00"), ledger.totalSpending()) // no second expense
        assertEquals(egp("8000.00"), ledger.netWorth()) // unchanged at payment
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    // Category/event-kind compatibility (BUG-4) and amount sign (S-round) -----

    @Test
    fun `BUG-4 expense event with income category is rejected`() {
        open(cash, "100.00")
        assertFailsWith<IllegalArgumentException> {
            ledger.postExpense(cash.id, salary.id, egp("10.00"), day1, tLater())
        }
        assertEquals(egp("0.00"), ledger.totalSpending())
        assertEquals(egp("100.00"), ledger.balanceOf(cash.id))
    }

    @Test
    fun `BUG-4 income event with expense category is rejected`() {
        open(cash, "100.00")
        assertFailsWith<IllegalArgumentException> {
            ledger.postIncome(cash.id, groceries.id, egp("10.00"), day1, tLater())
        }
        assertEquals(egp("100.00"), ledger.balanceOf(cash.id))
    }

    @Test
    fun `BUG-4 transfer legs must not carry a category`() {
        open(cash, "100.00")
        open(cib, "0.00")
        assertFailsWith<IllegalArgumentException> {
            ledger.post(
                LedgerEvent(
                    id = "bad-transfer", effectiveDate = day1, createdAt = tLater(),
                    kind = EventKind.TRANSFER, groupId = "bad-transfer",
                    legs = listOf(
                        LedgerLeg(id = "l1", accountId = cash.id, amount = egp("-10.00")),
                        LedgerLeg(id = "l2", categoryId = groceries.id, amount = egp("10.00")),
                    ),
                ),
            )
        }
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `sign guard negative expense income and transfer amounts are rejected`() {
        open(cash, "100.00")
        open(cib, "0.00")
        assertFailsWith<IllegalArgumentException> {
            ledger.postExpense(cash.id, groceries.id, egp("-10.00"), day1, tLater())
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.postIncome(cash.id, salary.id, egp("-10.00"), day1, tLater())
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.postTransfer(cash.id, cib.id, egp("-10.00"), day1, tLater())
        }
        assertEquals(egp("100.00"), ledger.balanceOf(cash.id))
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `S-8 zero-difference adjustment posts no event`() {
        open(cash, "10200.00")
        val result = ledger.postAdjustment(
            accountId = cash.id, realBalance = egp("10200.00"),
            reasonCategoryId = reconciliation.id, date = day1, createdAt = tLater(),
            reason = "Bank statement matches",
        )
        assertEquals(null, result)
        assertEquals(egp("10200.00"), ledger.balanceOf(cash.id))
        assertTrue(ledger.events.none { it.kind == EventKind.ADJUSTMENT })
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    // P-19 -----------------------------------------------------------------

    @Test
    fun `P-19 app 10230 vs bank 10200 posts one adjustment of -30`() {
        open(cash, "10230.00")
        val adjustment = ledger.postAdjustment(
            accountId = cash.id, realBalance = egp("10200.00"),
            reasonCategoryId = reconciliation.id, date = day1, createdAt = tLater(),
            reason = "Bank statement 2026-12-01",
        )
        assertEquals(egp("10200.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("-30.00"), adjustment!!.legs.first { it.accountId == cash.id }.amount)
        // Counted in cash flow, not as spending (P-19/P-20).
        assertEquals(egp("0.00"), ledger.totalSpending())
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    // P-20 -----------------------------------------------------------------

    @Test
    fun `P-20 transfers and repayments are never income or expense`() {
        open(cib, "10000.00")
        // Explicit zero opening (S-9): P-02 says opening balances are events,
        // so no account balance appears from thin air, even 0.00.
        open(cash, "0.00")
        ledger.postTransfer(cib.id, cash.id, egp("1000.00"), day1, tLater())
        ledger.postIncome(cib.id, salary.id, egp("12000.00"), day1, tLater())
        // Only the explicit expense events count; the transfer created none.
        assertEquals(egp("0.00"), ledger.totalSpending())
        assertEquals(egp("22000.00"), ledger.netWorth()) // 10,000 + 12,000 income; the 1,000 transfer moves nothing
    }

    // Validation and property tests ----------------------------------------

    @Test
    fun `legs that do not sum to zero are refused`() {
        assertFailsWith<IllegalArgumentException> {
            ledger.post(
                LedgerEvent(
                    id = newId(), effectiveDate = day1, createdAt = tLater(),
                    kind = EventKind.EXPENSE, groupId = newId(),
                    legs = listOf(
                        LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-10.00")),
                        LedgerLeg(id = newId(), categoryId = groceries.id, amount = egp("9.99")),
                    ),
                ),
            )
        }
    }

    @Test
    fun `non-EGP legs are refused (P-12)`() {
        assertFailsWith<IllegalArgumentException> {
            ledger.post(
                LedgerEvent(
                    id = newId(), effectiveDate = day1, createdAt = tLater(),
                    kind = EventKind.EXPENSE, groupId = newId(),
                    legs = listOf(
                        LedgerLeg(id = newId(), accountId = cash.id, amount = Money.ofMajor("-10", Currency.JPY)),
                        LedgerLeg(id = newId(), categoryId = groceries.id, amount = Money.ofMajor("10", Currency.JPY)),
                    ),
                ),
            )
        }
    }

    @Test
    fun `property rebuilt balance always equals cached balance`() {
        val rng = Random(20261202)
        repeat(300) {
            when (rng.nextInt(4)) {
                0 -> ledger.postExpense(cash.id, groceries.id, egp(rng.nextInt(1, 5000).toString() + ".00"), day1, tLater())
                1 -> ledger.postIncome(cash.id, salary.id, egp(rng.nextInt(1, 9000).toString() + ".00"), day1, tLater())
                2 -> ledger.postTransfer(cash.id, cib.id, egp(rng.nextInt(1, 2000).toString() + ".00"), day1, tLater())
                else -> ledger.postCardPurchase(card.id, electronics.id, egp(rng.nextInt(1, 1500).toString() + ".00"), day1, tLater())
            }
        }
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `property reversal returns every balance to its prior value`() {
        val rng = Random(42)
        val posted = mutableListOf<LedgerEvent>()
        repeat(200) {
            posted += ledger.postExpense(cash.id, groceries.id, egp(rng.nextInt(1, 999).toString() + ".00"), day1, tLater())
        }
        posted.forEach { ledger.reverse(it.id, day2, tLater()) }
        assertEquals(egp("0.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("0.00"), ledger.totalSpending())
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    // P-04: a card holds a liability, so an opening balance that would make its balance positive is
    // refused here rather than stored. This is the guard behind the screen's sign, not a substitute
    // for it: the use case negates what the user types, and this refuses the sign that got through.
    @Test
    fun `P-04 a card opening balance cannot be posted positive`() {
        val e = assertFailsWith<IllegalArgumentException> { open(card, "3000.00") }
        assertTrue(e.message!!.contains("card or pay-later"))
        assertEquals(Money.zero(Currency.EGP), ledger.balanceOf(card.id))

        // The liability's own sign posts, and the account carries what is owed.
        open(card, "-3000.00")
        assertEquals(egp("-3000.00"), ledger.balanceOf(card.id))
    }

    // P-04 at the posting boundary: the rule is not the helper's alone. A caller that builds the
    // event by hand and posts it through Ledger.post is refused too, so no path can leave a card
    // holding a positive opening balance.
    @Test
    fun `P-04 an opening balance built by hand is refused on a card too`() {
        val e = assertFailsWith<IllegalArgumentException> {
            ledger.post(
                LedgerEvent(
                    id = newId(), effectiveDate = day1, createdAt = tLater(),
                    kind = EventKind.OPENING_BALANCE, groupId = newId(),
                    legs = listOf(
                        LedgerLeg(id = newId(), accountId = card.id, amount = egp("3000.00")),
                        LedgerLeg(id = newId(), categoryId = opening.id, amount = egp("-3000.00")),
                    ),
                ),
            )
        }
        assertTrue(e.message!!.contains("card or pay-later"))
        assertEquals(Money.zero(Currency.EGP), ledger.balanceOf(card.id))
    }

    private fun egp(amount: String): Money = Money.ofMajor(amount, Currency.EGP)
}

class LedgerRobustnessTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val fees = Category("cat-fees", "Transfer fees", CategoryKind.EXPENSE)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")

    private fun newLedger(): Ledger {
        val l = Ledger(
            accounts = listOf(cash, bank).associateBy { it.id },
            categories = listOf(opening, fees).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        l.postOpeningBalance(bank.id, egp("2000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        return l
    }

    @Test
    fun `caller-held mutable maps cannot change membership after construction`() {
        val accounts = mutableMapOf(cash.id to cash)
        val categories = mutableMapOf(opening.id to opening)
        val l = Ledger(accounts, categories)
        accounts[bank.id] = bank
        assertFailsWith<IllegalArgumentException> { l.balanceOf(bank.id) }
    }

    @Test
    fun `caller-held mutable leg list cannot change a stored event`() {
        val l = newLedger()
        val legs = mutableListOf(
            LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-10.00")),
            LedgerLeg(id = newId(), categoryId = fees.id, amount = egp("10.00")),
        )
        l.post(
            LedgerEvent(newId(), LocalDate.of(2026, 1, 2), t0, EventKind.EXPENSE, newId(), legs = legs)
        )
        legs.clear()
        assertTrue(l.integrityCheck().isEmpty())
        assertEquals(egp("990.00"), l.balanceOf(cash.id))
    }

    @Test
    fun `a bad replacement leaves the original event and balances untouched`() {
        val l = newLedger()
        val original = l.postExpense(cash.id, fees.id, egp("50.00"), LocalDate.of(2026, 1, 2), t0)
        val bad = LedgerEvent(
            original.id, LocalDate.of(2026, 1, 3), t0, EventKind.EXPENSE, newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-60.00")),
                LedgerLeg(id = newId(), categoryId = fees.id, amount = egp("60.00")),
            ),
        )
        assertFailsWith<IllegalArgumentException> { l.edit(original.id, bad, t0) }
        assertEquals(egp("950.00"), l.balanceOf(cash.id))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `a bad fee leaves the transfer unposted`() {
        val l = newLedger()
        assertFailsWith<IllegalArgumentException> {
            l.postTransfer(cash.id, bank.id, egp("100.00"), LocalDate.of(2026, 1, 2), t0,
                fee = egp("5.00"), feeAccountId = cash.id, feeCategoryId = "no-such-category")
        }
        assertEquals(egp("1000.00"), l.balanceOf(cash.id))
        assertEquals(egp("2000.00"), l.balanceOf(bank.id))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `an overflowing conservation sum rejects the event without recording it`() {
        val l = newLedger()
        val half = Money(Long.MAX_VALUE / 2 + 2, Currency.EGP)
        val negHalf = Money(-(Long.MAX_VALUE / 2 + 2), Currency.EGP)
        val overflowing = LedgerEvent(
            newId(), LocalDate.of(2026, 1, 2), t0, EventKind.EXPENSE, newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = cash.id, amount = half),
                LedgerLeg(id = newId(), accountId = bank.id, amount = half),
                LedgerLeg(id = newId(), categoryId = fees.id, amount = negHalf),
                LedgerLeg(id = newId(), categoryId = fees.id, amount = negHalf),
            ),
        )
        assertFailsWith<ArithmeticException> { l.post(overflowing) }
        assertEquals(egp("1000.00"), l.balanceOf(cash.id))
        assertEquals(egp("2000.00"), l.balanceOf(bank.id))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `an overflowing cached balance rejects the event without recording it and the id can be retried`() {
        val l = newLedger()
        // Bank already holds 200,000 minor from the opening balance; leave 1,000,000 of headroom.
        val nearMax = Money(Long.MAX_VALUE - 1_000_000, Currency.EGP)
        // Push bank near the top: bank +nearMax, cash -nearMax (legs still sum to zero).
        l.post(
            LedgerEvent(
                newId(), LocalDate.of(2026, 1, 2), t0, EventKind.ADJUSTMENT, newId(),
                legs = listOf(
                    LedgerLeg(id = newId(), accountId = bank.id, amount = nearMax),
                    LedgerLeg(id = newId(), accountId = cash.id, amount = -nearMax),
                ),
            ),
        )
        val bankBefore = l.balanceOf(bank.id)
        val cashBefore = l.balanceOf(cash.id)
        val eventsBefore = l.events.size

        // +10,000.00 EGP (1,000,000 minor) more to bank overflows the cached balance;
        // the deltas themselves are small and the legs still sum to zero.
        val overflowId = newId()
        val overflowing = LedgerEvent(
            overflowId, LocalDate.of(2026, 1, 3), t0, EventKind.ADJUSTMENT, newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = bank.id, amount = egp("10000.00")),
                LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-10000.00")),
            ),
        )
        assertFailsWith<ArithmeticException> { l.post(overflowing) }
        assertEquals(eventsBefore, l.events.size)
        assertEquals(bankBefore, l.balanceOf(bank.id))
        assertEquals(cashBefore, l.balanceOf(cash.id))
        assertTrue(l.integrityCheck().isEmpty())

        // The failed post left no residue: the same id posts fine with a valid amount.
        val retry = LedgerEvent(
            overflowId, LocalDate.of(2026, 1, 3), t0, EventKind.ADJUSTMENT, newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = bank.id, amount = egp("500.00")),
                LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-500.00")),
            ),
        )
        l.post(retry)
        assertEquals(eventsBefore + 1, l.events.size)
        assertEquals(bankBefore + egp("500.00"), l.balanceOf(bank.id))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `a failed group reversal leaves every member active and the group unchanged`() {
        val l = newLedger()
        val groupId = newId()
        val cashBefore = l.balanceOf(cash.id)
        val bankBefore = l.balanceOf(bank.id)
        val transfer = l.post(
            LedgerEvent(
                newId(), LocalDate.of(2026, 1, 2), t0, EventKind.TRANSFER, groupId,
                legs = listOf(
                    LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-100.00")),
                    LedgerLeg(id = newId(), accountId = bank.id, amount = egp("100.00")),
                ),
            ),
        )
        // A member whose negation overflows: MIN_VALUE + 1 + MAX_VALUE sums to zero.
        l.post(
            LedgerEvent(
                newId(), LocalDate.of(2026, 1, 2), t0, EventKind.ADJUSTMENT, groupId,
                legs = listOf(
                    LedgerLeg(id = newId(), accountId = cash.id, amount = Money(Long.MIN_VALUE, Currency.EGP)),
                    LedgerLeg(id = newId(), categoryId = fees.id, amount = Money(1, Currency.EGP)),
                    LedgerLeg(id = newId(), categoryId = fees.id, amount = Money(Long.MAX_VALUE, Currency.EGP)),
                ),
            ),
        )
        assertFailsWith<ArithmeticException> {
            l.reverseGroup(groupId, LocalDate.of(2026, 1, 3), t0)
        }
        // Nothing was reversed: balances and trail are exactly as before the call.
        assertEquals(cashBefore - egp("100.00") + Money(Long.MIN_VALUE, Currency.EGP), l.balanceOf(cash.id))
        assertEquals(bankBefore + egp("100.00"), l.balanceOf(bank.id))
        assertTrue(l.events.none { it.kind == EventKind.REVERSAL })
        assertTrue(l.integrityCheck().isEmpty())
        // The group members are still reversible individually.
        l.reverse(transfer.id, LocalDate.of(2026, 1, 3), t0)
        assertEquals(cashBefore + Money(Long.MIN_VALUE, Currency.EGP), l.balanceOf(cash.id))
    }

    @Test
    fun `an overflowing replacement leaves the original event active`() {
        val l = newLedger()
        // Push bank to exactly Long.MAX_VALUE minor.
        val topUp = Money(Long.MAX_VALUE - 200_000, Currency.EGP)
        l.post(
            LedgerEvent(
                newId(), LocalDate.of(2026, 1, 2), t0, EventKind.ADJUSTMENT, newId(),
                legs = listOf(
                    LedgerLeg(id = newId(), accountId = bank.id, amount = topUp),
                    LedgerLeg(id = newId(), accountId = cash.id, amount = -topUp),
                ),
            ),
        )
        val original = l.postExpense(cash.id, fees.id, egp("50.00"), LocalDate.of(2026, 1, 3), t0)
        val overflowing = LedgerEvent(
            newId(), LocalDate.of(2026, 1, 3), t0, EventKind.EXPENSE, newId(),
            legs = listOf(
                LedgerLeg(id = newId(), accountId = bank.id, amount = Money(1, Currency.EGP)),
                LedgerLeg(id = newId(), categoryId = fees.id, amount = Money(-1, Currency.EGP)),
            ),
        )
        assertFailsWith<ArithmeticException> { l.edit(original.id, overflowing, t0) }
        // The original was NOT reversed and no replacement was posted.
        assertTrue(l.events.none { it.kind == EventKind.REVERSAL })
        assertEquals(Money(Long.MAX_VALUE, Currency.EGP), l.balanceOf(bank.id))
        assertTrue(l.integrityCheck().isEmpty())
        l.reverse(original.id, LocalDate.of(2026, 1, 4), t0)
        assertTrue(l.events.any { it.reversesEventId == original.id })
    }

    @Test
    fun `an overflowing fee balance leaves the transfer unposted`() {
        val l = newLedger()
        // Push bank to MIN_VALUE + 200001 minor so a 3,000.00 fee underflows it.
        l.post(
            LedgerEvent(
                newId(), LocalDate.of(2026, 1, 2), t0, EventKind.ADJUSTMENT, newId(),
                legs = listOf(
                    LedgerLeg(id = newId(), accountId = bank.id, amount = Money(-Long.MAX_VALUE, Currency.EGP)),
                    LedgerLeg(id = newId(), categoryId = fees.id, amount = Money(Long.MAX_VALUE, Currency.EGP)),
                ),
            ),
        )
        val bankBefore = l.balanceOf(bank.id)
        val cashBefore = l.balanceOf(cash.id)
        val eventsBefore = l.events.size
        assertFailsWith<ArithmeticException> {
            l.postTransfer(cash.id, bank.id, egp("100.00"), LocalDate.of(2026, 1, 3), t0,
                fee = egp("3000.00"), feeAccountId = bank.id, feeCategoryId = fees.id)
        }
        assertEquals(bankBefore, l.balanceOf(bank.id))
        assertEquals(cashBefore, l.balanceOf(cash.id))
        assertEquals(eventsBefore, l.events.size)
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `a protected payment event cannot be reversed directly or through its group`() {
        val l = newLedger()
        val posted = l.postTransfer(cash.id, bank.id, egp("100.00"), LocalDate.of(2026, 1, 2), t0,
            fee = egp("5.00"), feeAccountId = cash.id, feeCategoryId = fees.id)
        l.protectFromReversal(posted[0].id)
        assertFailsWith<IllegalArgumentException> {
            l.reverse(posted[0].id, LocalDate.of(2026, 1, 3), t0)
        }
        assertFailsWith<IllegalArgumentException> {
            l.reverseGroup(posted[0].groupId, LocalDate.of(2026, 1, 3), t0)
        }
        assertEquals(egp("895.00"), l.balanceOf(cash.id))
        assertEquals(egp("2100.00"), l.balanceOf(bank.id))
        // The unprotected fee event can still be reversed on its own.
        l.reverse(posted[1].id, LocalDate.of(2026, 1, 3), t0)
        assertEquals(egp("900.00"), l.balanceOf(cash.id))
        assertTrue(l.integrityCheck().isEmpty())
    }

    @Test
    fun `postAll rejects a non-reversal event carrying a reversal link`() {
        val l = newLedger()
        val linked = LedgerEvent(
            newId(), LocalDate.of(2026, 1, 2), t0, EventKind.EXPENSE, newId(),
            reversesEventId = "some-target",
            legs = listOf(
                LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-10.00")),
                LedgerLeg(id = newId(), categoryId = fees.id, amount = egp("10.00")),
            ),
        )
        assertFailsWith<IllegalArgumentException> { l.postAll(listOf(linked)) }
        assertEquals(egp("1000.00"), l.balanceOf(cash.id))
    }

    @Test
    fun `edit rejects a replacement carrying a reversal link`() {
        val l = newLedger()
        val posted = l.post(
            LedgerEvent(
                newId(), LocalDate.of(2026, 1, 2), t0, EventKind.EXPENSE, newId(),
                legs = listOf(
                    LedgerLeg(id = newId(), accountId = cash.id, amount = egp("-10.00")),
                    LedgerLeg(id = newId(), categoryId = fees.id, amount = egp("10.00")),
                ),
            )
        )
        val replacement = posted.copy(id = newId(), reversesEventId = "some-target")
        assertFailsWith<IllegalArgumentException> {
            l.edit(posted.id, replacement, t0.plusSeconds(60))
        }
        // A rejected edit leaves the original active, not reversed.
        assertEquals(egp("990.00"), l.balanceOf(cash.id))
        assertTrue(l.integrityCheck().isEmpty())
    }
}

class TransferGuardTest {

    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun newLedger(): Ledger {
        val bank = Account("acc-bank", "CIB", AccountKind.BANK)
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
        val fees = Category("cat-fees", "Fees", CategoryKind.EXPENSE)
        val income = Category("cat-inc", "Salary", CategoryKind.INCOME)
        val l = Ledger(
            accounts = listOf(bank, cash).associateBy { it.id },
            categories = listOf(opening, fees, income).associateBy { it.id },
        )
        l.postOpeningBalance("acc-bank", egp("1000.00"), "cat-open", LocalDate.of(2026, 1, 1), t0)
        return l
    }

    @Test
    fun `a transfer between the same account is rejected`() {
        val l = newLedger()
        assertFailsWith<IllegalArgumentException> {
            l.postTransfer("acc-bank", "acc-bank", egp("100.00"), LocalDate.of(2026, 1, 2),
                t0.plusSeconds(60))
        }
        assertEquals(egp("1000.00"), l.balanceOf("acc-bank"))
    }

    @Test
    fun `a transfer fee needs an expense category`() {
        val l = newLedger()
        assertFailsWith<IllegalArgumentException> {
            l.postTransfer("acc-bank", "acc-cash", egp("100.00"), LocalDate.of(2026, 1, 2),
                t0.plusSeconds(60), fee = egp("5.00"), feeAccountId = "acc-bank",
                feeCategoryId = "cat-inc")
        }
        assertEquals(egp("1000.00"), l.balanceOf("acc-bank"))
        assertEquals(egp("0.00"), l.balanceOf("acc-cash"))
    }

    @Test
    fun `postAll returns events whose leg lists cannot be mutated`() {
        val l = newLedger()
        val posted = l.postTransfer("acc-bank", "acc-cash", egp("100.00"), LocalDate.of(2026, 1, 2),
            t0.plusSeconds(60))
        assertFailsWith<UnsupportedOperationException> {
            @Suppress("UNCHECKED_CAST")
            (posted[0].legs as MutableList<LedgerLeg>).clear()
        }
        assertEquals(egp("900.00"), l.balanceOf("acc-bank"))
    }

    @Test
    fun `reversal events have legs that cannot be mutated`() {
        val l = newLedger()
        val posted = l.postTransfer("acc-bank", "acc-cash", egp("100.00"), LocalDate.of(2026, 1, 2),
            t0.plusSeconds(60))
        val reversal = l.reverse(posted[0].id, LocalDate.of(2026, 1, 3), t0.plusSeconds(120))
        assertFailsWith<UnsupportedOperationException> {
            @Suppress("UNCHECKED_CAST")
            (reversal.legs as MutableList<LedgerLeg>).clear()
        }
        // The reversal itself is intact and effective.
        assertEquals(egp("1000.00"), l.balanceOf("acc-bank"))
        assertEquals(egp("0.00"), l.balanceOf("acc-cash"))
        assertTrue(l.integrityCheck().isEmpty())
    }

    // Claude specialist review 2026-12-03, LOW: a bad card limit fails at
    // creation, not at statement-display time.
    @Test fun account_rejects_bad_credit_limit() {
        assertFailsWith<IllegalArgumentException> {
            Account("card", "Card", AccountKind.CARD, creditLimit = egp("-1"))
        }
        assertFailsWith<IllegalArgumentException> {
            Account("card2", "Card", AccountKind.CARD,
                creditLimit = Money.ofMajor("100", Currency.JPY))
        }
        // a valid limit still builds
        Account("card3", "Card", AccountKind.CARD, creditLimit = egp("5000"))
    }

    // Claude MEDIUM 4, reverse direction: an id that already holds a snapshot
    // cannot be bound as a debt entity.
    @Test fun bind_rejects_id_with_existing_snapshot() {
        val l = Ledger(mapOf("a" to Account("a", "A", AccountKind.BANK)), emptyMap())
        val v = l.nextSnapshotVersion("same-id")
        assertEquals(1, v)
        assertFailsWith<IllegalArgumentException> {
            l.bindEntityAccount("same-id", "a", "fp")
        }
    }
}

/**
 * D-077 conditions and exclusions: of the three guards it names, the statement cycle and the
 * debit card are enforced and the credit limit was not. A limit belongs to a liability kind,
 * so a bank or cash account carrying one is refused at construction rather than stored.
 */
class AccountCreditLimitKindTest {

    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    // D-077 names this guard as the one of three that does not exist: a credit limit
    // belongs to a liability kind, so a bank or cash account cannot carry one.
    @Test fun account_rejects_credit_limit_on_a_non_liability() {
        assertFailsWith<IllegalArgumentException> {
            Account("bank", "Bank", AccountKind.BANK, creditLimit = egp("5000"))
        }
        assertFailsWith<IllegalArgumentException> {
            Account("cash", "Cash", AccountKind.CASH, creditLimit = egp("5000"))
        }
        // the liability kinds still take one
        Account("card", "Card", AccountKind.CARD, creditLimit = egp("5000"))
        Account("later", "Later", AccountKind.PAYLATER, creditLimit = egp("5000"))
    }
}
