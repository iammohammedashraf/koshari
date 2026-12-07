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
import com.instinctappsv8.koshari.plans.IssuedStatement
import com.instinctappsv8.koshari.plans.Loan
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
    private val card = Account("acc-card", "Visa", AccountKind.CARD, statementDay = 10, dueDay = 25)
    private val cardNoCycle = Account("acc-card-plain", "Plain card", AccountKind.CARD)

    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private val ledger = Ledger(
        accounts = listOf(cash, recv, planAccount, other, card, cardNoCycle).associateBy { it.id },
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
        override fun load(): Ledger = ledger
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
        override fun savePostingWithLoan(ledger: Ledger, fromSeqExclusive: Int, loan: Loan) =
            throw UnsupportedOperationException()
        override fun savePostingWithInstalmentPlan(ledger: Ledger, fromSeqExclusive: Int, plan: InstalmentPlan) =
            throw UnsupportedOperationException()
        override fun loadDebts(): List<Debt> = debts
        override fun loadStatementMinimum(accountId: String, closing: LocalDate): Money? = null
        override fun loadIssuedStatement(accountId: String, closing: LocalDate): IssuedStatement? = null
    }

    @Test
    fun `a debt, a plan and a loan are found by the account they belong to`() {
        val repo = FakeRepo(
            debts = listOf(debt("d1", recv.id, 5, "500.00")),
            plans = listOf(plan(planAccount.id)),
            loans = listOf(loan(other.id)),
        )

        val onRecv = ListLinkedItems(repo)(recv.id)
        assertEquals(1, onRecv.size)
        assertTrue(onRecv.single() is LinkedItem.DebtItem)
        assertEquals(egp("500.00"), onRecv.single().figure)

        val onPlan = ListLinkedItems(repo)(planAccount.id)
        assertTrue(onPlan.single() is LinkedItem.InstalmentPlanItem)

        val onOther = ListLinkedItems(repo)(other.id)
        assertTrue(onOther.single() is LinkedItem.LoanItem)
    }

    @Test
    fun `an account with nothing attached is given nothing, not another account's records`() {
        val repo = FakeRepo(
            debts = listOf(debt("d1", recv.id, 5, "500.00")),
            plans = listOf(plan(planAccount.id)),
            loans = listOf(loan(other.id)),
        )
        assertTrue(ListLinkedItems(repo)(cash.id).isEmpty())
    }

    @Test
    fun `a card lists the statement that has closed, and a card with no cycle lists nothing`() {
        // 7 December with a statement day of 10: the cycle that closes on 10 December is still
        // running, so the statement shown is the one that closed on 10 November.
        val today = LocalDate.of(2026, 12, 7)
        val items = ListLinkedItems(FakeRepo())(card.id, today)
        val statement = (items.single() as LinkedItem.CardStatementItem).statement
        assertEquals(LocalDate.of(2026, 11, 10), statement.closing)
        assertEquals(LocalDate.of(2026, 11, 25), statement.dueDate.date)
        // Nothing has been posted, so nothing is due; the figure is the statement's own, not a guess.
        assertEquals(Money.zero(Currency.EGP), items.single().figure)

        assertTrue(ListLinkedItems(FakeRepo())(cardNoCycle.id, today).isEmpty())
    }

    @Test
    fun `debts are newest first and the kinds keep a stable order`() {
        // All three kinds on one account, so the order is asserted across every kind the list can
        // hold rather than only between debts and the kind that happens to be last.
        val repo = FakeRepo(
            debts = listOf(
                debt("old", recv.id, 1, "100.00"),
                debt("new", recv.id, 9, "200.00"),
            ),
            plans = listOf(plan(recv.id)),
            loans = listOf(loan(recv.id)),
        )
        val items = ListLinkedItems(repo)(recv.id)
        assertEquals(
            listOf("new", "old"),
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
