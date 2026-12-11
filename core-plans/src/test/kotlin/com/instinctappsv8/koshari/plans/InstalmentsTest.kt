package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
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

class InstalmentsTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val plan = Account("acc-plan", "Phone plan", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val electronics = Category("cat-elec", "Electronics", CategoryKind.EXPENSE)
    private val finance = Category("cat-fin", "Finance charges", CategoryKind.EXPENSE)
    private val ledger = Ledger(
        accounts = listOf(cash, plan).associateBy { it.id },
        categories = listOf(opening, electronics, finance).associateBy { it.id },
    )
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)

    /**
     * D-080: the account-wide liability is what is owed today, not what will be owed after a payment
     * dated later.
     */
    @Test
    fun `account liability reads as of today and ignores a payment dated later`() {
        val plan = phonePlan()
        val owed = ledger.accountLiability(plan.paylaterAccountId, LocalDate.of(2026, 1, 15))
        ledger.payInstalment(plan, egp("1000.00"), cash.id, LocalDate.of(2026, 2, 15), tick(30))

        assertEquals(
            owed,
            ledger.accountLiability(plan.paylaterAccountId, LocalDate.of(2026, 1, 15)),
            "a payment dated later does not reduce what is owed today",
        )
        assertTrue(ledger.integrityCheck().isEmpty(), "the cache and its rebuild still agree")
        assertTrue(
            ledger.balanceOf(plan.paylaterAccountId) != -owed,
            "the cache still holds the payment, which is what the ledger is for",
        )
        assertEquals(
            owed - egp("1000.00"),
            ledger.accountLiability(plan.paylaterAccountId, LocalDate.of(2026, 2, 15)),
            "from its date the payment reduces what is owed",
        )
    }

    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun funded() {
        ledger.postOpeningBalance(cash.id, egp("50000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
    }

    /** The P-05 acceptance test: 12,000.00 phone, 10% flat fee, 12 months. */
    private fun phonePlan(): InstalmentPlan {
        funded()
        return ledger.createInstalmentPlan(
            paylaterAccountId = plan.id,
            purchaseCategoryId = electronics.id,
            financeChargeCategoryId = finance.id,
            price = egp("12000.00"),
            feeMode = FeeMode.Percent(BigDecimal("0.10")),
            count = 12,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 15),
            createdAt = tick(1),
        )
    }

    private fun InstalmentPlan.recogniseRow(i: Int, minute: Long) =
        ledger.recogniseInstalmentFee(this, rows[i].id, tick(minute))

    private fun InstalmentPlan.pay(amount: String, day: LocalDate, minute: Long) =
        ledger.payInstalment(this, egp(amount), cash.id, day, tick(minute))

    @Test
    fun `P-05 day one posts the price expense and the liability, fee not yet recognised`() {
        val p = phonePlan()
        assertEquals(egp("12000.00"), ledger.spendingByCategory()[electronics.id])
        assertEquals(egp("-12000.00"), ledger.balanceOf(plan.id))
        // The plan's day-one effect on net worth is -12,000.00 (opening 50,000 -> 38,000).
        assertEquals(egp("38000.00"), ledger.netWorth())
        assertEquals(egp("13200.00"), p.totalExpense())
        assertEquals(egp("1000.00"), p.rows[0].principalDue)
        assertEquals(egp("100.00"), p.rows[0].feeDue)
    }

    @Test
    fun `P-05 on-time months - fee expense on each due date, total expense 13200 over the plan`() {
        var p = phonePlan()
        var minute = 10L
        repeat(12) { i ->
            p = p.recogniseRow(i, minute++)
            p = p.pay("1100.00", p.rows[i].dueDate, minute++)
        }
        assertTrue(p.rows.all { it.settled })
        assertEquals(egp("0.00"), ledger.balanceOf(plan.id))
        assertEquals(egp("12000.00"), ledger.spendingByCategory()[electronics.id])
        assertEquals(egp("1200.00"), ledger.spendingByCategory()[finance.id])
        // Net worth: -12,000.00 on day one, -100.00 each due date, payments neutral.
        assertEquals(egp("50000.00") - egp("13200.00"), ledger.netWorth())
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `P-05 late payment - fee still expensed on the due date, later payment creates no second expense`() {
        var p = phonePlan()
        // Months 1 and 2 on time.
        p = p.recogniseRow(0, 10); p = p.pay("1100.00", p.rows[0].dueDate, 11)
        p = p.recogniseRow(1, 12); p = p.pay("1100.00", p.rows[1].dueDate, 13)
        assertEquals(egp("-10000.00"), ledger.balanceOf(plan.id))
        // Month 3 falls due and is NOT paid.
        p = p.recogniseRow(2, 14)
        assertEquals(egp("200.00") + egp("100.00"), ledger.spendingByCategory()[finance.id])
        assertEquals(egp("-10100.00"), ledger.balanceOf(plan.id))
        val expenseBefore = ledger.spendingByCategory().values.fold(Money.zero(Currency.EGP)) { a, m -> a + m }
        // A week later the user pays 1,100.00.
        p = p.pay("1100.00", LocalDate.of(2026, 4, 8), 15)
        assertEquals(egp("-9000.00"), ledger.balanceOf(plan.id))
        val expenseAfter = ledger.spendingByCategory().values.fold(Money.zero(Currency.EGP)) { a, m -> a + m }
        assertEquals(expenseBefore, expenseAfter)
        assertEquals(egp("13200.00"), p.totalExpense())
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `P-05 overpayment is rejected with the remaining figure`() {
        val p = phonePlan()
        val e = assertFailsWith<IllegalArgumentException> {
            p.pay("12001.00", LocalDate.of(2026, 1, 20), 10)
        }
        assertTrue(e.message!!.contains("12,000.00"))
    }

    @Test
    fun `P-05 paying early touches principal only, fee still recognises on the due date`() {
        var p = phonePlan()
        // Pay 1,100.00 before the first due date: no fee is recognised yet,
        // so the payment covers 1,000.00 principal of row 1 and 100.00 of row 2.
        p = p.pay("1100.00", LocalDate.of(2026, 1, 20), 10)
        assertEquals(egp("-10900.00"), ledger.balanceOf(plan.id))
        assertEquals(egp("1000.00"), p.rows[0].paidPrincipal)
        assertEquals(egp("100.00"), p.rows[1].paidPrincipal)
        assertEquals(egp("0.00"), p.rows[0].paidFee)
        // Row 1's due date arrives: its fee still becomes an expense then.
        p = p.recogniseRow(0, 11)
        assertEquals(egp("100.00"), ledger.spendingByCategory()[finance.id])
        assertEquals(egp("-11000.00"), ledger.balanceOf(plan.id))
    }

    @Test
    fun `P-05 fixed fee mode and odd piastres split exactly`() {
        funded()
        val p = ledger.createInstalmentPlan(
            paylaterAccountId = plan.id,
            purchaseCategoryId = electronics.id,
            financeChargeCategoryId = finance.id,
            price = egp("1000.00"),
            feeMode = FeeMode.Fixed(egp("100.00")),
            count = 3,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 15),
            createdAt = tick(1),
        )
        assertEquals(egp("1100.00"), p.totalExpense())
        assertEquals(100000L, p.rows.sumOf { it.principalDue.minor })
        assertEquals(10000L, p.rows.sumOf { it.feeDue.minor })
        assertEquals(listOf(3334L, 3333L, 3333L), p.rows.map { it.feeDue.minor })
    }

    @Test
    fun `P-05 down payment reduces the liability and the scheduled principal`() {
        funded()
        var p = ledger.createInstalmentPlan(
            paylaterAccountId = plan.id,
            purchaseCategoryId = electronics.id,
            financeChargeCategoryId = finance.id,
            price = egp("12000.00"),
            feeMode = FeeMode.Percent(BigDecimal("0.10")),
            count = 12,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 15),
            createdAt = tick(1),
            downPayment = egp("2000.00"),
            downPaymentAccountId = cash.id,
        )
        assertEquals(egp("-10000.00"), ledger.balanceOf(plan.id))
        assertEquals(1000000L, p.rows.sumOf { it.principalDue.minor })
        assertEquals(egp("48000.00"), ledger.balanceOf(cash.id))
    }

    @Test
    fun `a fixed fee in another currency is rejected before the purchase posts`() {
        funded()
        val cashBefore = ledger.balanceOf(cash.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.createInstalmentPlan(
                paylaterAccountId = plan.id, purchaseCategoryId = electronics.id,
                financeChargeCategoryId = finance.id, price = egp("12000.00"),
                feeMode = FeeMode.Fixed(Money.ofMajor("120000", Currency.JPY)),
                count = 12, firstDueDate = LocalDate.of(2026, 2, 1),
                purchaseDate = LocalDate.of(2026, 1, 15), createdAt = tick(1),
            )
        }
        assertEquals(egp("0.00"), ledger.balanceOf(plan.id))
        assertEquals(cashBefore, ledger.balanceOf(cash.id))
    }

    @Test
    fun `a down payment without a funding account is rejected before the purchase posts`() {
        funded()
        val cashBefore = ledger.balanceOf(cash.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.createInstalmentPlan(
                paylaterAccountId = plan.id, purchaseCategoryId = electronics.id,
                financeChargeCategoryId = finance.id, price = egp("12000.00"),
                feeMode = FeeMode.Percent(BigDecimal("0.10")),
                count = 12, firstDueDate = LocalDate.of(2026, 2, 1),
                purchaseDate = LocalDate.of(2026, 1, 15), createdAt = tick(1),
                downPayment = egp("3000.00"),
            )
        }
        assertEquals(egp("0.00"), ledger.balanceOf(plan.id))
        assertEquals(cashBefore, ledger.balanceOf(cash.id))
    }

    @Test
    fun `a down payment reduces the liability once and is not allocated to the reduced schedule`() {
        funded()
        val p = ledger.createInstalmentPlan(
            paylaterAccountId = plan.id, purchaseCategoryId = electronics.id,
            financeChargeCategoryId = finance.id, price = egp("12000.00"),
            feeMode = FeeMode.Percent(BigDecimal("0.10")),
            count = 12, firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 15), createdAt = tick(1),
            downPayment = egp("8000.00"), downPaymentAccountId = cash.id,
        )
        // Purchase 12,000 posted, down payment 8,000 transferred once: liability 4,000.
        assertEquals(egp("-4000.00"), ledger.balanceOf(plan.id))
        assertEquals(egp("42000.00"), ledger.balanceOf(cash.id))
        // The scheduled principal is price - downPayment, and no row consumed the down payment.
        assertEquals(egp("4000.00"), p.rows.fold(egp("0.00")) { acc, r -> acc + r.principalDue })
        assertTrue(p.rows.all { it.paidPrincipal.isZero() && it.paidFee.isZero() })
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `a payment is limited by its own plan when two plans share the pay-later account`() {
        funded()
        val first = ledger.createInstalmentPlan(
            paylaterAccountId = plan.id, purchaseCategoryId = electronics.id,
            financeChargeCategoryId = finance.id, price = egp("1000.00"),
            feeMode = FeeMode.Fixed(egp("0.00")), count = 10,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 15), createdAt = tick(1),
        )
        val second = ledger.createInstalmentPlan(
            paylaterAccountId = plan.id, purchaseCategoryId = electronics.id,
            financeChargeCategoryId = finance.id, price = egp("1000.00"),
            feeMode = FeeMode.Fixed(egp("0.00")), count = 10,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 16), createdAt = tick(2),
        )
        assertEquals(egp("-2000.00"), ledger.balanceOf(plan.id))
        // 1,500 fits the account-wide liability but not the first plan: rejected before posting.
        val cashBefore = ledger.balanceOf(cash.id)
        assertFailsWith<IllegalArgumentException> {
            ledger.payInstalment(first, egp("1500.00"), cash.id, LocalDate.of(2026, 1, 20), tick(3))
        }
        assertEquals(egp("-2000.00"), ledger.balanceOf(plan.id))
        assertEquals(cashBefore, ledger.balanceOf(cash.id))
        // Each plan can still be paid off in full.
        val paidFirst = ledger.payInstalment(first, egp("1000.00"), cash.id, LocalDate.of(2026, 1, 20), tick(4))
        assertTrue(paidFirst.rows.all { it.settled })
        val paidSecond = ledger.payInstalment(second, egp("1000.00"), cash.id, LocalDate.of(2026, 1, 21), tick(5))
        assertTrue(paidSecond.rows.all { it.settled })
        assertEquals(egp("0.00"), ledger.balanceOf(plan.id))
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `an instalment payment transfer cannot be reversed`() {
        val p = phonePlan()
        val paid = p.pay("1100.00", LocalDate.of(2026, 2, 1), 10)
        assertFalse(paid.rows[0].settled) // fee not yet recognised, only principal absorbed it
        val paymentEvent = ledger.events.last { it.kind == EventKind.TRANSFER }
        assertFailsWith<IllegalArgumentException> {
            ledger.reverse(paymentEvent.id, LocalDate.of(2026, 2, 2), tick(11))
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.reverseGroup(paymentEvent.groupId, LocalDate.of(2026, 2, 2), tick(11))
        }
        // Purchase 12,000 less the 1,100 payment; the fee is not in the liability until recognised.
        assertEquals(egp("-12000.00") + egp("1100.00"), ledger.balanceOf(plan.id))
        assertTrue(ledger.integrityCheck().isEmpty())
    }

    @Test
    fun `DS-A1 a forged copy of an instalment plan is rejected at the current version`() {
        val p = phonePlan()
        val forged = p.copy(rows = p.rows.map { it.copy(feeDue = egp("1000000.00")) })
        assertFailsWith<IllegalArgumentException> {
            ledger.recogniseInstalmentFee(forged, forged.rows[0].id, tick(2))
        }
        val forgedPay = p.copy(rows = p.rows.map { it.copy(principalDue = egp("999999.00")) })
        assertFailsWith<IllegalArgumentException> {
            forgedPay.pay("50000.00", LocalDate.of(2026, 2, 1), 3)
        }
        assertEquals(emptyList(), ledger.integrityCheck())
        p.recogniseRow(0, 4)
    }

    @Test
    fun `DS-A3 purchase category must exist and be an expense`() {
        funded()
        for (bad in listOf(opening.id, "nope")) {
            assertFailsWith<IllegalArgumentException> {
                ledger.createInstalmentPlan(plan.id, bad, finance.id, egp("1200.00"),
                    FeeMode.Percent(BigDecimal("0.10")), 3, LocalDate.of(2026, 2, 1),
                    LocalDate.of(2026, 1, 15), tick(1))
            }
        }
    }

    @Test
    fun `DS-A6 instalment count is capped`() {
        funded()
        assertFailsWith<IllegalArgumentException> {
            ledger.createInstalmentPlan(plan.id, electronics.id, finance.id, egp("1200.00"),
                FeeMode.Percent(BigDecimal("0.10")), Int.MAX_VALUE, LocalDate.of(2026, 2, 1),
                LocalDate.of(2026, 1, 15), tick(1))
        }
    }
}

class InstalmentsGuardTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val plan = Account("acc-plan", "Phone plan", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val electronics = Category("cat-elec", "Electronics", CategoryKind.EXPENSE)
    private val finance = Category("cat-fin", "Finance charges", CategoryKind.EXPENSE)
    private val ledger = Ledger(
        accounts = listOf(cash, plan).associateBy { it.id },
        categories = listOf(opening, electronics, finance).associateBy { it.id },
    )
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun smallPlan(): InstalmentPlan {
        ledger.postOpeningBalance(cash.id, egp("5000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
        return ledger.createInstalmentPlan(
            paylaterAccountId = plan.id,
            purchaseCategoryId = electronics.id,
            financeChargeCategoryId = finance.id,
            price = egp("100.00"),
            feeMode = FeeMode.Fixed(egp("10.00")),
            count = 2,
            firstDueDate = LocalDate.of(2026, 2, 1),
            purchaseDate = LocalDate.of(2026, 1, 15),
            createdAt = tick(1),
        )
    }

    @Test
    fun `a negative fixed finance charge is rejected before posting`() {
        ledger.postOpeningBalance(cash.id, egp("5000.00"), opening.id,
            LocalDate.of(2026, 1, 1), t0)
        assertFailsWith<IllegalArgumentException> {
            ledger.createInstalmentPlan(plan.id, electronics.id, finance.id, egp("100.00"),
                FeeMode.Fixed(egp("-10.00")), 2, LocalDate.of(2026, 2, 1),
                LocalDate.of(2026, 1, 15), tick(1))
        }
        assertEquals(egp("0.00"), ledger.balanceOf(plan.id))
    }

    @Test
    fun `a stale plan snapshot cannot post a second payment`() {
        var p = smallPlan()
        val stale = p
        p = ledger.payInstalment(p, egp("100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(10))
        assertFailsWith<IllegalArgumentException> {
            ledger.payInstalment(stale, egp("10.00"), cash.id, LocalDate.of(2026, 2, 2), tick(11))
        }
        assertEquals(egp("4900.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("0.00"), ledger.balanceOf(plan.id))
    }

    @Test
    fun `snapshot versions are ledger-assigned and strictly increasing, never content hashes`() {
        var p = smallPlan()
        assertEquals(1, p.snapshotVersion)
        p = ledger.payInstalment(p, egp("50.00"), cash.id, LocalDate.of(2026, 2, 1), tick(10))
        assertEquals(2, p.snapshotVersion)
        p = ledger.payInstalment(p, egp("25.00"), cash.id, LocalDate.of(2026, 3, 1), tick(11))
        assertEquals(3, p.snapshotVersion)
        // 25.00 principal remains payable, so only the version check can fail below.
        // A hand-built copy of the current content at version 0 is not current:
        // staleness is tracked by the counter, not by comparing row content.
        assertFailsWith<IllegalArgumentException> {
            ledger.payInstalment(p.copy(snapshotVersion = 0), egp("10.00"), cash.id, LocalDate.of(2026, 3, 2), tick(12))
        }
    }
}

/** FINDING-4.1 / FINDING-4.2 regression tests: creation-time validation and atomicity. */
class InstalmentsCreationAtomicityTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val plan = Account("acc-plan", "Phone plan", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val electronics = Category("cat-elec", "Electronics", CategoryKind.EXPENSE)
    private val finance = Category("cat-fin", "Finance charges", CategoryKind.EXPENSE)
    private val cashback = Category("cat-cb", "Cashback", CategoryKind.INCOME)
    private val ledger = Ledger(
        accounts = listOf(cash, plan).associateBy { it.id },
        categories = listOf(opening, electronics, finance, cashback).associateBy { it.id },
    )
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun createPlan(
        financeChargeCategoryId: String = finance.id,
        downPayment: Money = Money.zero(Currency.EGP),
        downPaymentAccountId: String? = null,
        price: Money = egp("12000.00"),
    ) = ledger.createInstalmentPlan(
        paylaterAccountId = plan.id,
        purchaseCategoryId = electronics.id,
        financeChargeCategoryId = financeChargeCategoryId,
        price = price,
        feeMode = FeeMode.Percent(BigDecimal("0.10")),
        count = 12,
        firstDueDate = LocalDate.of(2026, 2, 1),
        purchaseDate = LocalDate.of(2026, 1, 15),
        createdAt = t0,
        downPayment = downPayment,
        downPaymentAccountId = downPaymentAccountId,
    )

    @Test
    fun `down payment funded from the plan account itself is rejected and nothing posts`() {
        assertFailsWith<IllegalArgumentException> {
            createPlan(downPayment = egp("2000.00"), downPaymentAccountId = plan.id)
        }
        assertEquals(Money.zero(Currency.EGP), ledger.balanceOf(plan.id))
        assertEquals(null, ledger.spendingByCategory()[electronics.id])
    }

    @Test
    fun `unknown or income finance charge category is rejected before posting`() {
        assertFailsWith<IllegalArgumentException> { createPlan(financeChargeCategoryId = "cat-missing") }
        assertFailsWith<IllegalArgumentException> { createPlan(financeChargeCategoryId = cashback.id) }
        assertEquals(Money.zero(Currency.EGP), ledger.balanceOf(plan.id))
        assertEquals(null, ledger.spendingByCategory()[electronics.id])
    }

    @Test
    fun `zero price is rejected before posting`() {
        assertFailsWith<IllegalArgumentException> { createPlan(price = Money.zero(Currency.EGP)) }
        assertEquals(Money.zero(Currency.EGP), ledger.balanceOf(plan.id))
        assertEquals(null, ledger.spendingByCategory()[electronics.id])
    }

    @Test
    fun `purchase expense and down payment are both protected from reversal and edit`() {
        val p = createPlan(downPayment = egp("2000.00"), downPaymentAccountId = cash.id)
        val purchase = ledger.events.single { it.note == "Instalment purchase" }
        val down = ledger.events.single { it.note == "Instalment down payment" }
        assertFailsWith<IllegalArgumentException> {
            ledger.reverse(purchase.id, LocalDate.of(2026, 1, 16), t0)
        }
        assertFailsWith<IllegalArgumentException> {
            ledger.reverse(down.id, LocalDate.of(2026, 1, 16), t0)
        }
        assertFailsWith<IllegalArgumentException> { ledger.edit(purchase.id, purchase, t0) }
        // The plan itself is unaffected: liability = 12,000 purchase - 2,000 down payment.
        assertEquals(egp("-10000.00"), ledger.balanceOf(plan.id))
        assertEquals(12, p.rows.size)
    }

}
