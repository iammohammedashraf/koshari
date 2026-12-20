package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.InstalmentPlan
import com.instinctappsv8.koshari.plans.InstalmentRow
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.LoanRow
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * F-011's linked items: an account's attached records are found by the account they belong to, and
 * an account with none of them is not given another account's.
 *
 * The repository is a fake rather than a database: what this decides is the filtering and the
 * figures, and both are pure. Persistence is proved where every other stored plan is proved.
 */
class ListLinkedItemsTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val recv = Account("acc-recv", "Owed by Sara", AccountKind.WALLET)
    private val planAccount = Account("acc-plan", "Phone plan", AccountKind.PAYLATER)
    private val other = Account("acc-other", "Other", AccountKind.BANK)

    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private val ledger = Ledger(
        accounts = listOf(cash, recv, planAccount, other).associateBy { it.id },
        categories = emptyMap<String, Category>(),
    )

    private fun debt(id: String, accountId: String, day: Int, principal: String) = Debt(
        id = id,
        direction = DebtDirection.LENT,
        counterparty = "Sara",
        trackingAccountId = accountId,
        principal = egp(principal),
        date = LocalDate.of(2026, 12, day),
    )

    private fun plan(accountId: String) = InstalmentPlan(
        id = "plan-1",
        paylaterAccountId = accountId,
        financeChargeCategoryId = "cat-fin",
        price = egp("1200.00"),
        fee = egp("120.00"),
        rows = listOf(
            InstalmentRow(
                id = "row-1",
                dueDate = LocalDate.of(2027, 1, 1),
                principalDue = egp("1200.00"),
                feeDue = egp("120.00"),
                paidFee = Money.zero(Currency.EGP),
                paidPrincipal = Money.zero(Currency.EGP),
            ),
        ),
    )

    private fun loan(accountId: String) = Loan(
        id = "loan-1",
        loanAccountId = accountId,
        interestCategoryId = "cat-int",
        principal = egp("12000.00"),
        interestTotal = egp("1200.00"),
        rows = emptyList(),
    )

    private inner class FakeRepo(
        private val debts: List<Debt> = emptyList(),
        private val plans: List<InstalmentPlan> = emptyList(),
        private val loans: List<Loan> = emptyList(),
    ) : LedgerRepository {
        override fun readStored(): Ledger = ledger
        override fun savePosting(ledger: Ledger, fromSeqExclusive: Int) = throw UnsupportedOperationException()
        override fun saveAccounts(accounts: Collection<Account>, openingEventIds: Map<String, String>) =
            throw UnsupportedOperationException()
        override fun saveAccountWithOpening(
            account: Account,
            openingEventId: String?,
            ledger: Ledger,
            fromSeqExclusive: Int,
        ) = throw UnsupportedOperationException()
        override fun saveAccountWithOpening(
            account: Account,
            openingEventId: String?,
            ledger: Ledger,
            fromSeqExclusive: Int,
            newCategories: Collection<Category>,
        ) = throw UnsupportedOperationException()
        override fun saveCategories(categories: Collection<Category>) = throw UnsupportedOperationException()
        override fun loadLoans(): List<Loan> = loans
        override fun loadInstalmentPlans(): List<InstalmentPlan> = plans
        override fun savePostingWithLoan(
            ledger: Ledger,
            fromSeqExclusive: Int,
            loan: Loan,
            expectedVersion: Int?,
        ) = throw UnsupportedOperationException()
        override fun savePostingWithInstalmentPlan(
            ledger: Ledger,
            fromSeqExclusive: Int,
            plan: InstalmentPlan,
            expectedVersion: Int?,
        ) = throw UnsupportedOperationException()
        override fun loadDebts(): List<Debt> = debts
    }

    @Test
    fun `a debt, a plan and a loan are found by the account they belong to`() {
        val repo = FakeRepo(
            debts = listOf(debt("d1", recv.id, 5, "500.00")),
            plans = listOf(plan(planAccount.id)),
            loans = listOf(loan(other.id)),
        )

        val onRecv = ListLinkedItems(repo)(recv.id, LocalDate.of(2026, 1, 1))
        assertEquals(1, onRecv.size)
        assertTrue(onRecv.single() is LinkedItem.DebtItem)
        assertEquals(egp("500.00"), onRecv.single().figure)

        val onPlan = ListLinkedItems(repo)(planAccount.id, LocalDate.of(2026, 1, 1))
        assertTrue(onPlan.single() is LinkedItem.InstalmentPlanItem)
        // The figure is what the plan can still absorb: unpaid principal plus a fee only once it is
        // recognised. The fixture's fee is unrecognised, so a selector that added it would read 1320
        // here and pass a test that asserted nothing but the item's type.
        assertEquals(egp("1200.00"), onPlan.single().figure)
        val recognised = (onPlan.single() as LinkedItem.InstalmentPlanItem).plan
            .copy(rows = (onPlan.single() as LinkedItem.InstalmentPlanItem).plan.rows.map { it.copy(feeRecognised = true) })
        assertEquals(egp("1320.00"), LinkedItem.InstalmentPlanItem(recognised).figure)

        val onOther = ListLinkedItems(repo)(other.id, LocalDate.of(2026, 1, 1))
        assertTrue(onOther.single() is LinkedItem.LoanItem)

        // The figure, not just the type: a selector that returned zero for every loan would pass an
        // assertion on the variant alone. 12,000 due, 1,000 paid, interest not yet recognised.
        val scheduled = loan(other.id).copy(
            rows = listOf(
                LoanRow(
                    id = "row-1",
                    dueDate = LocalDate.of(2026, 2, 1),
                    principalDue = egp("12000.00"),
                    interestDue = egp("1200.00"),
                    feesDue = Money.zero(Currency.EGP),
                    paidPrincipal = egp("1000.00"),
                    paidInterest = Money.zero(Currency.EGP),
                    paidFees = Money.zero(Currency.EGP),
                ),
            ),
        )
        val scheduledItem = ListLinkedItems(FakeRepo(loans = listOf(scheduled)))(other.id, LocalDate.of(2026, 1, 1)).single()
        assertEquals(egp("11000.00"), scheduledItem.figure)
        // Recognising the interest makes the commitment real, so the figure rises by the interest.
        val recognisedLoan = scheduled.copy(rows = scheduled.rows.map { it.copy(interestRecognised = true) })
        val recognisedItem = ListLinkedItems(FakeRepo(loans = listOf(recognisedLoan)))(other.id, LocalDate.of(2026, 1, 1)).single()
        assertEquals(egp("12200.00"), recognisedItem.figure)
    }

    @Test
    fun `an account with nothing attached is given nothing, not another account's records`() {
        val repo = FakeRepo(
            debts = listOf(debt("d1", recv.id, 5, "500.00")),
            plans = listOf(plan(planAccount.id)),
            loans = listOf(loan(other.id)),
        )
        assertTrue(ListLinkedItems(repo)(cash.id, LocalDate.of(2026, 1, 1)).isEmpty())
    }

    @Test
    fun `debts are newest first and the kinds keep a stable order`() {
        // All three kinds on one account, so the order is asserted across every kind the list can
        // hold rather than only between debts and the kind that happens to be last.
        // The ids sort the opposite way to the dates on purpose: "a-old" is the older debt and
        // sorts first by id, so a selector that ordered by id alone would produce a-old, z-new and
        // fail here. With ids "old" and "new" the two orders coincide and the test proves nothing.
        val repo = FakeRepo(
            debts = listOf(
                debt("a-old", recv.id, 1, "100.00"),
                debt("z-new", recv.id, 9, "200.00"),
            ),
            plans = listOf(plan(recv.id)),
            loans = listOf(loan(recv.id)),
        )
        val items = ListLinkedItems(repo)(recv.id, LocalDate.of(2026, 1, 1))
        assertEquals(
            listOf("z-new", "a-old"),
            items.filterIsInstance<LinkedItem.DebtItem>().map { it.debt.id },
        )
        assertEquals(
            listOf(
                LinkedItem.DebtItem::class,
                LinkedItem.DebtItem::class,
                LinkedItem.InstalmentPlanItem::class,
                LinkedItem.LoanItem::class,
            ),
            items.map { it::class },
        )
        assertTrue(items.last() is LinkedItem.LoanItem)
    }
}
