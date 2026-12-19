package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoansTest {

    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val loanAcc = Account("acc-loan", "Personal loan", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val interest = Category("cat-int", "Loan interest", CategoryKind.EXPENSE)
    private val ledger = Ledger(
        accounts = listOf(bank, loanAcc).associateBy { it.id },
        categories = listOf(opening, interest).associateBy { it.id },
    )
    /**
     * P-20: interest is an expense, so it has to land in a category the spending report counts. A
     * category the report leaves out would take the interest out of every report while the loan
     * still owed it, so the domain refuses one - which is what a loan restored from a backup meets,
     * whether or not a screen would have offered it.
     */
    /**
     * A payment can allocate due interest without it ever being posted (the base payment path could
     * leave that behind, and a restore keeps the paid amount and the recognition flag apart). A
     * fully paid schedule in that state must not close: the expense is missing, and a closed loan
     * refuses the recognition that would post it. Recognising first, then closing, works.
     */
    @Test
    fun `a fully paid loan with interest that was never posted cannot close until it is recognised`() {
        val single = ledger.disburseLoan(
            loanAccountId = loanAcc.id,
            fundingAccountId = bank.id,
            interestCategoryId = interest.id,
            principal = egp("1000.00"),
            interest = LoanInterest.Fixed(egp("100.00")),
            timing = InterestTiming.ALL_FIRST,
            count = 1,
            firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 1),
            createdAt = t0,
        )
        ledger.postOpeningBalance(bank.id, egp("5000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        // Paid in full on the due date, without recognising the row's interest first.
        val paid = ledger.payLoan(single, egp("1100.00"), bank.id, LocalDate.of(2026, 2, 1), tick(1))
        assertTrue(paid.rows.single().complete)
        assertFalse(paid.rows.single().interestRecognised)
        assertFailsWith<IllegalArgumentException> {
            ledger.payoffLoan(paid, Money.zero(Currency.EGP), bank.id, LocalDate.of(2026, 2, 1), tick(2))
        }
        // Recognising posts the missing expense, and then the loan closes at no charge.
        val recognised = ledger.recogniseLoanInterest(paid, paid.rows.single().id, tick(3))
        assertTrue(recognised.rows.single().interestRecognised)
        val closed = ledger.payoffLoan(recognised, Money.zero(Currency.EGP), bank.id, LocalDate.of(2026, 2, 1), tick(4))
        assertTrue(closed.closed)
    }

    @Test
    fun `a loan whose interest category does not count as spending is refused`() {
        val hidden = Category("cat-hidden", "Transfer fee", CategoryKind.EXPENSE, countsAsSpending = false)
        val hiddenLedger = Ledger(
            accounts = listOf(bank, loanAcc).associateBy { it.id },
            categories = listOf(opening, interest, hidden).associateBy { it.id },
        )
        hiddenLedger.postOpeningBalance(bank.id, egp("5000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        // The whole trail before the call, so the assertion is about what the ledger holds rather
        // than about how any event happens to be worded.
        val before = hiddenLedger.events.toList()
        assertFailsWith<IllegalArgumentException> {
            hiddenLedger.disburseLoan(
                loanAccountId = loanAcc.id,
                fundingAccountId = bank.id,
                interestCategoryId = hidden.id,
                principal = egp("12000.00"),
                interest = LoanInterest.Fixed(egp("1200.00")),
                timing = InterestTiming.SPREAD_EVENLY,
                count = 12,
                firstDueDate = LocalDate.of(2026, 2, 1),
                date = LocalDate.of(2026, 1, 1),
                createdAt = t0,
            )
        }
        // Nothing was written: the refusal happens before any posting.
        assertEquals(before, hiddenLedger.events.toList())
    }

    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    /** The P-06 loan: 12,000.00, 12 months, fixed interest 1,200.00 spread evenly. */
    private fun standardLoan(): Loan {
        ledger.postOpeningBalance(bank.id, egp("5000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
        return ledger.disburseLoan(
            loanAccountId = loanAcc.id,
            fundingAccountId = bank.id,
            interestCategoryId = interest.id,
            principal = egp("12000.00"),
            interest = LoanInterest.Fixed(egp("1200.00")),
            timing = InterestTiming.SPREAD_EVENLY,
            count = 12,
            firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 10),
            createdAt = tick(1),
        )
    }

    /**
     * Issue 119, item 9: a charge past its due date is owed, not future. The app had not recognised
     * it, and the two figures disagreed with each other: the commitment counted it as something that
     * had not happened while the outstanding figure left it out entirely.
     */
    @Test
    fun `an overdue charge is owed now rather than reported as future interest`() {
        val loan = standardLoan()
        // Before the first due date the whole 1,200.00 is ahead of the person.
        assertEquals(egp("1200.00"), loan.futureInterestCommitment(LocalDate.of(2026, 1, 15)))
        assertEquals(egp("12000.00"), ledger.loanOutstanding(loan, LocalDate.of(2026, 1, 15)))
        // Past the first two due dates (1 February and 1 March), with nothing recognised, their
        // 200.00 is owed: it leaves the future commitment and joins the outstanding figure.
        assertEquals(egp("1000.00"), loan.futureInterestCommitment(LocalDate.of(2026, 3, 15)))
        assertEquals(egp("12200.00"), ledger.loanOutstanding(loan, LocalDate.of(2026, 3, 15)))
        // And a payment can actually clear it: the allocation counts the same rows as the figure.
        // 200.00 fills the first overdue row's interest and principal and stops there, which it could
        // not do while that interest was counted as future.
        val paid = ledger.payLoan(loan, egp("200.00"), bank.id, LocalDate.of(2026, 3, 15), tick(20))
        assertEquals(egp("100.00"), paid.rows[0].paidInterest)
        assertEquals(egp("100.00"), paid.rows[0].paidPrincipal)
        assertEquals(egp("0.00"), paid.rows[1].paidInterest)
    }

    @Test
    fun `P-06 disbursement is not income and posts the principal liability`() {
        val loan = standardLoan()
        assertEquals(egp("17000.00"), ledger.balanceOf(bank.id))
        assertEquals(egp("-12000.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(egp("0.00"), ledger.spendingByCategory()[interest.id] ?: Money.zero(Currency.EGP))
        assertEquals(12, loan.rows.size)
        assertEquals(egp("1000.00"), loan.rows[0].principalDue)
        assertEquals(egp("100.00"), loan.rows[0].interestDue)
        assertEquals(egp("1200.00"), loan.futureInterestCommitment(LocalDate.of(2026, 1, 1)))
    }

    @Test
    fun `P-06 partial payment 600 allocates fees then interest then principal - row stays open`() {
        var loan = standardLoan()
        loan = ledger.recogniseLoanInterest(loan, loan.rows[0].id, tick(10))
        assertEquals(egp("-12100.00"), ledger.balanceOf(loanAcc.id))
        loan = ledger.payLoan(loan, egp("600.00"), bank.id, LocalDate.of(2026, 2, 1), tick(11))
        val row1 = loan.rows[0]
        assertEquals(egp("100.00"), row1.paidInterest)
        assertEquals(egp("500.00"), row1.paidPrincipal)
        assertFalse(row1.complete)
        assertEquals(egp("500.00"), row1.principalDue - row1.paidPrincipal)
        assertEquals(egp("-11500.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(egp("100.00"), ledger.spendingByCategory()[interest.id])
    }

    @Test
    fun `P-06 flat rate interest and all-first timing land on row one`() {
        ledger.postOpeningBalance(bank.id, egp("1000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
        val loan = ledger.disburseLoan(
            loanAccountId = loanAcc.id, fundingAccountId = bank.id,
            interestCategoryId = interest.id, principal = egp("10000.00"),
            interest = LoanInterest.FlatRate(BigDecimal("0.10"), BigDecimal("2")),
            timing = InterestTiming.ALL_FIRST, count = 4,
            firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 10), createdAt = tick(1),
        )
        assertEquals(egp("2000.00"), loan.interestTotal)
        assertEquals(egp("2000.00"), loan.rows[0].interestDue)
        assertEquals(egp("0.00"), loan.rows[3].interestDue)
    }

    @Test
    fun `P-07 payment above the remaining is rejected with the remaining figure`() {
        var loan = standardLoan()
        loan = ledger.payLoan(loan, egp("2000.00"), bank.id, LocalDate.of(2026, 1, 20), tick(10))
        val e = assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(loan, egp("10001.00"), bank.id, LocalDate.of(2026, 1, 21), tick(11))
        }
        assertTrue(e.message!!.contains("10,000.00"))
    }

    @Test
    fun `P-07 early payoff clears principal - expenses the quoted difference - ends future interest`() {
        var loan = standardLoan()
        // Pay rows 1-3 in full (recognise + pay 1,100.00 each).
        var minute = 10L
        repeat(3) { i ->
            loan = ledger.recogniseLoanInterest(loan, loan.rows[i].id, tick(minute++))
            loan = ledger.payLoan(loan, egp("1100.00"), bank.id, loan.rows[i].dueDate, tick(minute++))
        }
        assertEquals(egp("-9000.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(egp("900.00"), loan.futureInterestCommitment(LocalDate.of(2026, 1, 1)))
        // Lender quotes 9,300.00 to close: interest expense 300.00, net worth -300.00.
        val netWorthBefore = ledger.netWorth()
        loan = ledger.payoffLoan(loan, egp("9300.00"), bank.id, LocalDate.of(2026, 5, 1), tick(minute))
        assertTrue(loan.closed)
        assertEquals(egp("0.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(egp("300.00") + egp("300.00"), ledger.spendingByCategory()[interest.id])
        assertEquals(netWorthBefore - egp("300.00"), ledger.netWorth())
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `P-11 after three payments the liability is 9000 and the commitment 900 shown separately`() {
        var loan = standardLoan()
        var minute = 10L
        repeat(3) { i ->
            loan = ledger.recogniseLoanInterest(loan, loan.rows[i].id, tick(minute++))
            loan = ledger.payLoan(loan, egp("1100.00"), bank.id, loan.rows[i].dueDate, tick(minute++))
        }
        assertEquals(egp("9000.00"), ledger.loanOutstanding(loan, LocalDate.of(2026, 1, 1)))
        assertEquals(egp("900.00"), loan.futureInterestCommitment(LocalDate.of(2026, 1, 1)))
    }

    @Test
    fun `P-06 payments allocate oldest due row first across rows`() {
        var loan = standardLoan()
        loan = ledger.recogniseLoanInterest(loan, loan.rows[0].id, tick(10))
        loan = ledger.recogniseLoanInterest(loan, loan.rows[1].id, tick(11))
        // 1,500.00: row 1 interest 100 + principal 1,000 (row 1 complete),
        // then row 2 interest 100 + principal 300.
        loan = ledger.payLoan(loan, egp("1500.00"), bank.id, LocalDate.of(2026, 3, 1), tick(12))
        assertTrue(loan.rows[0].complete)
        assertEquals(egp("100.00"), loan.rows[1].paidInterest)
        assertEquals(egp("300.00"), loan.rows[1].paidPrincipal)
    }

    @Test
    fun `negative principal is rejected before any posting`() {
        ledger.postOpeningBalance(bank.id, egp("5000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
        val bankBefore = ledger.balanceOf(bank.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.disburseLoan(
                loanAccountId = loanAcc.id, fundingAccountId = bank.id,
                interestCategoryId = interest.id, principal = egp("-12000.00"),
                interest = LoanInterest.Fixed(egp("1200.00")), timing = InterestTiming.SPREAD_EVENLY,
                count = 12, firstDueDate = LocalDate.of(2026, 2, 1),
                date = LocalDate.of(2026, 1, 10), createdAt = tick(1),
            )
        }
        assertEquals(bankBefore, ledger.balanceOf(bank.id))
        assertEquals(egp("0.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `a fixed interest in another currency is rejected before disbursement`() {
        ledger.postOpeningBalance(bank.id, egp("5000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
        val bankBefore = ledger.balanceOf(bank.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.disburseLoan(
                loanAccountId = loanAcc.id, fundingAccountId = bank.id,
                interestCategoryId = interest.id, principal = egp("12000.00"),
                interest = LoanInterest.Fixed(Money.ofMajor("120000", Currency.JPY)),
                timing = InterestTiming.SPREAD_EVENLY,
                count = 12, firstDueDate = LocalDate.of(2026, 2, 1),
                date = LocalDate.of(2026, 1, 10), createdAt = tick(1),
            )
        }
        assertEquals(bankBefore, ledger.balanceOf(bank.id))
        assertEquals(egp("0.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `a paid off loan has no future interest commitment and recognises no more interest`() {
        var loan = standardLoan()
        var minute = 10L
        repeat(3) { i ->
            loan = ledger.recogniseLoanInterest(loan, loan.rows[i].id, tick(minute++))
            loan = ledger.payLoan(loan, egp("1100.00"), bank.id, loan.rows[i].dueDate, tick(minute++))
        }
        loan = ledger.payoffLoan(loan, egp("9300.00"), bank.id, LocalDate.of(2026, 5, 1), tick(minute))
        assertTrue(loan.closed)
        assertEquals(Money.zero(Currency.EGP), loan.futureInterestCommitment(LocalDate.of(2026, 1, 1)))
        assertFailsWith<IllegalArgumentException> {
            ledger.recogniseLoanInterest(loan, loan.rows[5].id, tick(minute + 1))
        }
        assertEquals(egp("0.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `a payment above this loan's own rows is rejected before posting when the account owes more`() {
        val first = standardLoan()
        // A second loan on the same account: the shared liability is now 24,000.
        ledger.disburseLoan(
            loanAccountId = loanAcc.id, fundingAccountId = bank.id,
            interestCategoryId = interest.id, principal = egp("12000.00"),
            interest = LoanInterest.Fixed(egp("1200.00")), timing = InterestTiming.SPREAD_EVENLY,
            count = 12, firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 11), createdAt = tick(2),
        )
        assertEquals(egp("-24000.00"), ledger.balanceOf(loanAcc.id))
        val bankBefore = ledger.balanceOf(bank.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(first, egp("12000.01"), bank.id, LocalDate.of(2026, 1, 20), tick(3))
        }
        assertEquals(egp("-24000.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(bankBefore, ledger.balanceOf(bank.id))
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `a loan payment transfer cannot be reversed`() {
        var loan = standardLoan()
        loan = ledger.recogniseLoanInterest(loan, loan.rows[0].id, tick(10))
        loan = ledger.payLoan(loan, egp("1100.00"), bank.id, loan.rows[0].dueDate, tick(11))
        val paymentEvent = ledger.events.last { it.kind == com.instinctappsv8.koshari.ledger.EventKind.TRANSFER }
        assertFailsWith<IllegalArgumentException> {
            ledger.reverse(paymentEvent.id, LocalDate.of(2026, 2, 2), tick(12))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.reverseGroup(paymentEvent.groupId, LocalDate.of(2026, 2, 2), tick(12))
        }
        assertEquals(egp("-11000.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(egp("11000.00"), ledger.loanOutstanding(loan, LocalDate.of(2026, 1, 1)))
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `a payoff event cannot be reversed`() {
        var loan = standardLoan()
        var minute = 10L
        repeat(3) { i ->
            loan = ledger.recogniseLoanInterest(loan, loan.rows[i].id, tick(minute++))
            loan = ledger.payLoan(loan, egp("1100.00"), bank.id, loan.rows[i].dueDate, tick(minute++))
        }
        loan = ledger.payoffLoan(loan, egp("9300.00"), bank.id, LocalDate.of(2026, 5, 1), tick(minute))
        val payoffEvent = ledger.events.last()
        assertFailsWith<IllegalArgumentException> {
            ledger.reverse(payoffEvent.id, LocalDate.of(2026, 5, 2), tick(minute + 1))
        }
        assertEquals(egp("0.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(Money.zero(Currency.EGP), ledger.loanOutstanding(loan, LocalDate.of(2026, 1, 1)))
        assertTrue(ledger.integrityCheck().isEmpty())
    }
}

class LoansGuardTest {

    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val loanAcc = Account("acc-loan", "Personal loan", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val interest = Category("cat-int", "Loan interest", CategoryKind.EXPENSE)
    private val ledger = Ledger(
        accounts = listOf(bank, loanAcc).associateBy { it.id },
        categories = listOf(opening, interest).associateBy { it.id },
    )
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun funded() {
        ledger.postOpeningBalance(bank.id, egp("5000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
    }

    private fun smallLoan(): Loan {
        funded()
        return ledger.disburseLoan(
            loanAccountId = loanAcc.id,
            fundingAccountId = bank.id,
            interestCategoryId = interest.id,
            principal = egp("100.00"),
            interest = LoanInterest.Fixed(egp("10.00")),
            timing = InterestTiming.SPREAD_EVENLY,
            count = 2,
            firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 10),
            createdAt = tick(1),
        )
    }

    @Test
    fun `negative fixed interest is rejected before disbursement`() {
        funded()
        assertFailsWith<IllegalArgumentException> {
            ledger.disburseLoan(loanAcc.id, bank.id, interest.id, egp("100.00"),
                LoanInterest.Fixed(egp("-10.00")), InterestTiming.SPREAD_EVENLY, 2,
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 10), tick(1))
        }
        assertEquals(egp("5000.00"), ledger.balanceOf(bank.id))
        assertEquals(egp("0.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `negative flat rate interest is rejected before disbursement`() {
        funded()
        assertFailsWith<IllegalArgumentException> {
            ledger.disburseLoan(loanAcc.id, bank.id, interest.id, egp("100.00"),
                LoanInterest.FlatRate(BigDecimal("-0.10"), BigDecimal("1")), InterestTiming.SPREAD_EVENLY, 2,
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 10), tick(1))
        }
        assertEquals(egp("0.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `a negative payoff quote is rejected and the loan stays open`() {
        val loan = smallLoan()
        assertFailsWith<IllegalArgumentException> {
            ledger.payoffLoan(loan, egp("-10.00"), bank.id, LocalDate.of(2026, 1, 20), tick(5))
        }
        assertFalse(loan.closed)
        assertEquals(egp("5100.00"), ledger.balanceOf(bank.id))
        assertEquals(egp("-100.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `a stale loan snapshot cannot post a second payment`() {
        var loan = smallLoan()
        val stale = loan
        loan = ledger.payLoan(loan, egp("100.00"), bank.id, LocalDate.of(2026, 2, 1), tick(10))
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(stale, egp("10.00"), bank.id, LocalDate.of(2026, 2, 2), tick(11))
        }
        assertEquals(egp("5000.00"), ledger.balanceOf(bank.id))
        assertEquals(egp("0.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `snapshot versions are ledger-assigned and strictly increasing, never content hashes`() {
        var l = smallLoan()
        assertEquals(1, l.snapshotVersion)
        l = ledger.payLoan(l, egp("10.00"), bank.id, LocalDate.of(2026, 2, 1), tick(10))
        assertEquals(2, l.snapshotVersion)
        // A hand-built copy of the current content at version 0 is not current:
        // staleness is tracked by the counter, not by comparing row content.
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(l.copy(snapshotVersion = 0), egp("10.00"), bank.id, LocalDate.of(2026, 2, 2), tick(11))
        }
    }

    @Test
    fun `a stale loan snapshot cannot post a second payoff`() {
        var loan = smallLoan()
        val stale = loan
        loan = ledger.payoffLoan(loan, egp("100.00"), bank.id, LocalDate.of(2026, 1, 20), tick(5))
        assertTrue(loan.closed)
        assertFailsWith<IllegalArgumentException> {
            ledger.payoffLoan(stale, egp("100.00"), bank.id, LocalDate.of(2026, 1, 21), tick(6))
        }
    }

    @Test
    fun `a disbursement cannot be reversed`() {
        smallLoan()
        val disbursement = ledger.events.first { it.note == "Loan disbursement" }
        assertFailsWith<IllegalArgumentException> { ledger.reverse(disbursement.id, LocalDate.of(2026, 1, 12), tick(9)) }
        assertEquals(egp("-100.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `an interest recognition cannot be reversed`() {
        var loan = smallLoan()
        loan = ledger.recogniseLoanInterest(loan, loan.rows[0].id, tick(10))
        val recognition = ledger.events.first { it.note == "Loan interest" }
        assertFailsWith<IllegalArgumentException> { ledger.reverse(recognition.id, LocalDate.of(2026, 2, 1), tick(11)) }
        assertEquals(egp("-105.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(egp("105.00"), ledger.loanOutstanding(loan, LocalDate.of(2026, 1, 1)))
    }
}

/** FINDING-4.2 / FINDING-4.3 regression tests: category validation, self-payoff, rebate and timing edge cases. */
class LoansPayoffEdgeCasesTest {

    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val loanAcc = Account("acc-loan", "Personal loan", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val interest = Category("cat-int", "Loan interest", CategoryKind.EXPENSE)
    private val refund = Category("cat-ref", "Refunds", CategoryKind.INCOME)
    private val ledger = Ledger(
        accounts = listOf(bank, loanAcc).associateBy { it.id },
        categories = listOf(opening, interest, refund).associateBy { it.id },
    )
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun fund() {
        ledger.postOpeningBalance(bank.id, egp("5000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
    }

    private fun disburse(
        interestCategoryId: String = interest.id,
        timing: InterestTiming = InterestTiming.SPREAD_EVENLY,
    ): Loan {
        fund()
        return ledger.disburseLoan(
            loanAccountId = loanAcc.id,
            fundingAccountId = bank.id,
            interestCategoryId = interestCategoryId,
            principal = egp("12000.00"),
            interest = LoanInterest.Fixed(egp("1200.00")),
            timing = timing,
            count = 12,
            firstDueDate = LocalDate.of(2026, 2, 1),
            date = LocalDate.of(2026, 1, 10),
            createdAt = tick(1),
        )
    }

    @Test
    fun `unknown or income interest category is rejected before disbursement`() {
        fund()
        assertFailsWith<IllegalArgumentException> { ledger.disburseLoan(loanAcc.id, bank.id, "cat-missing", egp("12000.00"), LoanInterest.Fixed(egp("1200.00")), InterestTiming.SPREAD_EVENLY, 12, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 10), tick(1)) }
        assertFailsWith<IllegalArgumentException> { ledger.disburseLoan(loanAcc.id, bank.id, refund.id, egp("12000.00"), LoanInterest.Fixed(egp("1200.00")), InterestTiming.SPREAD_EVENLY, 12, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 10), tick(1)) }
        // Only the opening balance was posted; no disbursement leaked through.
        assertEquals(egp("5000.00"), ledger.balanceOf(bank.id))
        assertEquals(Money.zero(Currency.EGP), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `payoff cannot be funded from the loan account itself`() {
        val loan = disburse()
        assertFailsWith<IllegalArgumentException> {
            ledger.payoffLoan(loan, egp("12000.00"), loanAcc.id, LocalDate.of(2026, 1, 20), tick(2))
        }
        assertFalse(loan.closed)
        assertEquals(egp("-12000.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(egp("17000.00"), ledger.balanceOf(bank.id))
    }

    @Test
    fun `P-07 early payoff with a lender rebate posts a negative interest charge`() {
        var loan = disburse()
        loan = ledger.recogniseLoanInterest(loan, loan.rows[0].id, tick(2))
        // Principal remaining 12,000.00; recognised unpaid interest 100.00.
        // Lender quotes 11,500.00, so the charge line is -600.00 (a rebate).
        loan = ledger.payoffLoan(loan, egp("11500.00"), bank.id, LocalDate.of(2026, 2, 1), tick(3))
        assertTrue(loan.closed)
        assertEquals(Money.zero(Currency.EGP), ledger.loanOutstanding(loan, LocalDate.of(2026, 1, 1)))
        assertEquals(egp("5500.00"), ledger.balanceOf(bank.id))
        assertEquals(Money.zero(Currency.EGP), ledger.balanceOf(loanAcc.id))
        // 100.00 recognised expense netted against the 600.00 rebate.
        assertEquals(egp("-500.00"), ledger.spendingByCategory()[interest.id])
        assertEquals(egp("5500.00"), ledger.netWorth())
        assertEquals(emptyList(), ledger.integrityCheck())
    }

    @Test
    fun `P-07 payoff quote equal to remaining principal plus recognised interest posts no charge leg`() {
        var loan = disburse()
        loan = ledger.recogniseLoanInterest(loan, loan.rows[0].id, tick(2))
        loan = ledger.payoffLoan(loan, egp("12100.00"), bank.id, LocalDate.of(2026, 2, 1), tick(3))
        assertTrue(loan.closed)
        assertEquals(Money.zero(Currency.EGP), ledger.loanOutstanding(loan, LocalDate.of(2026, 1, 1)))
        assertEquals(egp("4900.00"), ledger.balanceOf(bank.id))
        assertEquals(Money.zero(Currency.EGP), ledger.balanceOf(loanAcc.id))
        assertEquals(egp("100.00"), ledger.spendingByCategory()[interest.id])
        assertEquals(emptyList(), ledger.integrityCheck())
    }

    @Test
    fun `InterestTiming ALL_LAST puts the whole interest on the final row`() {
        var loan = disburse(timing = InterestTiming.ALL_LAST)
        assertEquals(Money.zero(Currency.EGP), loan.rows.first().interestDue)
        assertEquals(egp("1200.00"), loan.rows.last().interestDue)
        assertEquals(12, loan.rows.size)
        loan = ledger.recogniseLoanInterest(loan, loan.rows.last().id, tick(2))
        assertTrue(loan.rows.last().interestRecognised)
        assertEquals(egp("1200.00"), ledger.spendingByCategory()[interest.id])
        assertEquals(egp("-13200.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(emptyList(), ledger.integrityCheck())
    }

    @Test
    fun `DS-A1 a forged copy of a loan with edited rows is rejected at the current version`() {
        val loan = disburse()
        val forged = loan.copy(rows = loan.rows.map { it.copy(interestDue = egp("1000000.00")) })
        assertFailsWith<IllegalArgumentException> {
            ledger.recogniseLoanInterest(forged, forged.rows[0].id, tick(2))
        }
        val forgedPrincipal = loan.copy(rows = loan.rows.map { it.copy(principalDue = egp("999999.00")) })
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(forgedPrincipal, egp("5000.00"), bank.id, LocalDate.of(2026, 2, 1), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.payoffLoan(forgedPrincipal, egp("5000.00"), bank.id, LocalDate.of(2026, 2, 1), tick(2))
        }
        assertEquals(Money.zero(Currency.EGP), ledger.spendingByCategory()[interest.id] ?: Money.zero(Currency.EGP))
        assertEquals(egp("-12000.00"), ledger.balanceOf(loanAcc.id))
        assertEquals(emptyList(), ledger.integrityCheck())
        // the genuine object still works
        ledger.recogniseLoanInterest(loan, loan.rows[0].id, tick(3))
    }

    @Test
    fun `DS-A2 non EGP principal payment and payoff quote are rejected`() {
        fund()
        val usd = Money.ofMajor("1000", Currency.KWD)
        assertFailsWith<IllegalArgumentException> {
            ledger.disburseLoan(loanAcc.id, bank.id, interest.id, usd,
                LoanInterest.Fixed(Money.zero(Currency.KWD)), InterestTiming.SPREAD_EVENLY, 2,
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 10), tick(1))
        }
        val loan = disburse()
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(loan, usd, bank.id, LocalDate.of(2026, 2, 1), tick(2))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.payoffLoan(loan, usd, bank.id, LocalDate.of(2026, 2, 1), tick(2))
        }
    }

    @Test
    fun `DS-A4 a zero payoff quote is rejected instead of forgiving the loan`() {
        val loan = disburse()
        assertFailsWith<IllegalArgumentException> {
            ledger.payoffLoan(loan, egp("0.00"), bank.id, LocalDate.of(2026, 2, 1), tick(2))
        }
        assertEquals(egp("-12000.00"), ledger.balanceOf(loanAcc.id))
    }

    @Test
    fun `DS-A6 schedule row count is capped`() {
        fund()
        assertFailsWith<IllegalArgumentException> {
            ledger.disburseLoan(loanAcc.id, bank.id, interest.id, egp("1000.00"),
                LoanInterest.Fixed(egp("0.00")), InterestTiming.SPREAD_EVENLY, Int.MAX_VALUE,
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 1, 10), tick(1))
        }
    }

    @Test
    fun `DS-A5 a loan with an id the ledger never issued is rejected`() {
        fund()
        val evil = Loan(
            id = "evil", loanAccountId = loanAcc.id, interestCategoryId = interest.id,
            principal = egp("1.00"), interestTotal = egp("0.00"),
            rows = listOf(LoanRow("r", LocalDate.of(2026, 2, 1), egp("0.00"), egp("1000000.00"),
                egp("0.00"), false, egp("0.00"), egp("0.00"), egp("0.00"))),
        )
        assertFailsWith<IllegalArgumentException> { ledger.recogniseLoanInterest(evil, "r", tick(2)) }
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(evil, egp("1.00"), bank.id, LocalDate.of(2026, 2, 1), tick(2))
        }
        assertEquals(Money.zero(Currency.EGP), ledger.spendingByCategory()[interest.id] ?: Money.zero(Currency.EGP))
    }

    @Test
    fun `DS-A6b the public version bump cannot launder a forged loan`() {
        val loan = disburse()
        val forged = loan.copy(rows = loan.rows.map { it.copy(principalDue = egp("999999.00")) })
        val v = ledger.nextSnapshotVersion(loan.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(forged.copy(snapshotVersion = v), egp("50000.00"), bank.id,
                LocalDate.of(2026, 2, 1), tick(2))
        }
        assertEquals(egp("-12000.00"), ledger.balanceOf(loanAcc.id))
    }

    @OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)
    @Test
    fun `DS-A7 a restored ledger without the issued state fails closed and with it works`() {
        val loan = disburse()
        val without = com.instinctappsv8.koshari.ledger.Ledger.restore(
            ledger.accounts, ledger.categories, ledger.events, ledger.persistedReversedEventIds,
            ledger.persistedProtectedEventIds, ledger.persistedSnapshotVersions)
        assertFailsWith<IllegalArgumentException> {
            without.payLoan(loan, egp("100.00"), bank.id, LocalDate.of(2026, 2, 1), tick(2))
        }
        val with = com.instinctappsv8.koshari.ledger.Ledger.restoreWithIssuedStates(
            ledger.accounts, ledger.categories, ledger.events, ledger.persistedReversedEventIds,
            ledger.persistedProtectedEventIds, ledger.persistedSnapshotVersions,
            ledger.persistedEntityStates, emptyMap())
        with.payLoan(loan, egp("100.00"), bank.id, LocalDate.of(2026, 2, 1), tick(2))
    }

    @OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)
    @Test
    fun `DS-A8 restore rejects an issued state paired with a different version`() {
        disburse()
        val states = ledger.persistedEntityStates
        val skewed = states.mapValues { (_, st) ->
            com.instinctappsv8.koshari.ledger.IssuedState(st.version + 1, st.state)
        }
        assertFailsWith<IllegalArgumentException> {
            com.instinctappsv8.koshari.ledger.Ledger.restoreWithIssuedStates(
                ledger.accounts, ledger.categories, ledger.events, ledger.persistedReversedEventIds,
                ledger.persistedProtectedEventIds, ledger.persistedSnapshotVersions, skewed, emptyMap())
        }
    }

    @Test
    fun `DS-A9 a bare version bump leaves the loan unusable instead of re-pairing state`() {
        val loan = disburse()
        val v = ledger.nextSnapshotVersion(loan.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.payLoan(loan.copy(snapshotVersion = v), egp("100.00"), bank.id,
                LocalDate.of(2026, 2, 1), tick(2))
        }
    }

    @Test
    fun `DS-A10 an unknown loan row id is an IllegalArgumentException`() {
        val loan = disburse()
        assertFailsWith<IllegalArgumentException> { ledger.recogniseLoanInterest(loan, "nope", tick(2)) }
    }
}
