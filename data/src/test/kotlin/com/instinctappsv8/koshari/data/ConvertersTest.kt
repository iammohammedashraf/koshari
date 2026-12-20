package com.instinctappsv8.koshari.data

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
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

/** Entity <-> core-model mapping round trips (pure JVM: no Room, no Android). */
class ConvertersTest {

    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    @Test
    fun `account round trip keeps kind and credit limit`() {
        val account = Account("acc-1", "CIB card", AccountKind.CARD, creditLimit = egp("5000.00"))
        val back = account.toEntity(openingEventId = "ev-9").toModel()
        assertEquals(account, back)
        assertEquals("ev-9", account.toEntity(openingEventId = "ev-9").openingEventId)
    }

    // D-077's rule is refused where an account is recorded and declined on the hydration path: a
    // row saved before the boundary was closed carries a limit on a bank account, and it loads
    // without that limit rather than failing the whole ledger. The stored row is untouched - this
    // is a read-time strip, never a rewrite or a migration - which is why the entity below still
    // holds the figure after the model has declined it.
    @Test
    fun `a stored bank account with a credit limit hydrates without the limit`() {
        val legacy = AccountEntity(
            id = "acc-legacy",
            name = "Old bank",
            kind = AccountKind.BANK.name,
            currency = Currency.EGP.code,
            creditLimitMinor = 500_000,
        )
        val model = legacy.toModel()
        assertEquals(AccountKind.BANK, model.kind)
        assertEquals("Old bank", model.name)
        assertNull(model.creditLimit)
        // The entity is what the strip leaves alone: the figure is still in the row it was read from.
        assertEquals(500_000, legacy.creditLimitMinor)
        // A rewrite through the model drops it, which is the only way it can leave storage and only
        // happens when the person edits the account themselves.
        assertNull(model.toEntity().creditLimitMinor)
    }

    @Test
    fun `account without a limit round trips as null`() {
        val account = Account("acc-2", "Cash", AccountKind.CASH)
        val entity = account.toEntity()
        assertNull(entity.creditLimitMinor)
        assertNull(entity.openingEventId)
        assertEquals(account, entity.toModel())
    }

    @Test
    fun `a wallet phone number round trips and an absent one stays null`() {
        val wallet = Account("acc-w", "Vodafone Cash", AccountKind.WALLET, phoneNumber = "0100 123 4567")
        assertEquals(wallet, wallet.toEntity().toModel())
        assertEquals("0100 123 4567", wallet.toEntity().phoneNumber)
        val plain = Account("acc-c", "Cash", AccountKind.CASH)
        assertNull(plain.toEntity().phoneNumber)
        assertNull(plain.toEntity().toModel().phoneNumber)
    }

    @Test
    fun `category round trip keeps parent and spending flag`() {
        val parent = Category("cat-p", "Food", CategoryKind.EXPENSE)
        val child = Category("cat-c", "Fast food", CategoryKind.EXPENSE, parentId = "cat-p")
        assertEquals(parent, parent.toEntity().toModel())
        assertEquals(child, child.toEntity().toModel())
        val adjustment = Category("cat-a", "Fix", CategoryKind.ADJUSTMENT)
        assertFalse(adjustment.toEntity().countsAsSpending)
        assertEquals(adjustment, adjustment.toEntity().toModel())
    }

    @Test
    fun `event with account and category legs round trips with flags and order`() {
        val event = LedgerEvent(
            id = "ev-1",
            effectiveDate = LocalDate.of(2026, 1, 15),
            createdAt = t0,
            kind = EventKind.EXPENSE,
            groupId = "g-1",
            note = "Koshari Abou Tarek",
            source = EventSource.MANUAL,
            legs = listOf(
                LedgerLeg(id = "l-1", accountId = "acc-2", amount = -egp("60.00")),
                LedgerLeg(id = "l-2", categoryId = "cat-p", amount = egp("60.00")),
            ),
        )
        val (row, legRows) = event.toEntities(seq = 41, reversed = true, nonReversible = true)
        assertEquals(41, row.seq)
        assertTrue(row.reversed)
        assertTrue(row.nonReversible)
        assertEquals("2026-01-15", row.effectiveDate)
        assertEquals(t0.toEpochMilli(), row.createdAt)
        assertEquals(-6000L, legRows[0].amountMinor)
        assertEquals("EGP", legRows[0].currency)
        val back = row.toModel(legRows)
        assertEquals(event, back)
    }

    @Test
    fun `a non-EGP account row fails loudly instead of loading as EGP`() {
        val row = Account(
            "acc-3", "Card", AccountKind.CARD, creditLimit = egp("1000.00"),
        ).toEntity().copy(currency = "USD")
        assertFailsWith<IllegalArgumentException> { row.toModel() }
    }

    @Test
    fun `a non-EGP leg row fails loudly instead of loading as EGP`() {
        val (row, legRows) = LedgerEvent(
            id = "ev-9",
            effectiveDate = LocalDate.of(2026, 1, 15),
            createdAt = t0,
            kind = EventKind.EXPENSE,
            groupId = "g-9",
            source = EventSource.MANUAL,
            legs = listOf(
                LedgerLeg(id = "l-9", accountId = "acc-3", amount = -egp("10.00")),
                LedgerLeg(id = "l-10", categoryId = "cat-p", amount = egp("10.00")),
            ),
        ).toEntities(seq = 1, reversed = false, nonReversible = false)
        val tampered = legRows.map { it.copy(currency = "USD") }
        assertFailsWith<IllegalArgumentException> { row.toModel(tampered) }
    }

    @Test
    fun `reversal event keeps its target link`() {
        val reversal = LedgerEvent(
            id = "ev-2",
            effectiveDate = LocalDate.of(2026, 1, 16),
            createdAt = t0.plusSeconds(60),
            kind = EventKind.REVERSAL,
            groupId = "g-1",
            reversesEventId = "ev-1",
            source = EventSource.MANUAL,
            legs = listOf(LedgerLeg(id = "l-3", accountId = "acc-2", amount = egp("60.00"))),
        )
        val (row, legRows) = reversal.toEntities(seq = 42, reversed = false, nonReversible = false)
        assertEquals("ev-1", row.reversesEventId)
        assertEquals(reversal, row.toModel(legRows))
    }
}

class PlanConvertersTest {
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun loan() = com.instinctappsv8.koshari.plans.Loan(
        id = "loan-1",
        loanAccountId = "acc-loan",
        interestCategoryId = "cat-interest",
        principal = egp("12000.00"),
        interestTotal = egp("1200.00"),
        closed = false,
        rows = listOf(
            com.instinctappsv8.koshari.plans.LoanRow(
                id = "row-1", dueDate = LocalDate.of(2026, 2, 1),
                principalDue = egp("1000.00"), interestDue = egp("100.00"), feesDue = egp("0.00"),
                interestRecognised = true,
                paidPrincipal = egp("1000.00"), paidInterest = egp("100.00"), paidFees = egp("0.00"),
            ),
            com.instinctappsv8.koshari.plans.LoanRow(
                id = "row-2", dueDate = LocalDate.of(2026, 3, 1),
                principalDue = egp("1000.00"), interestDue = egp("100.00"), feesDue = egp("0.00"),
                interestRecognised = false,
                paidPrincipal = egp("0.00"), paidInterest = egp("0.00"), paidFees = egp("0.00"),
            ),
        ),
        snapshotVersion = 3,
    )

    @Test
    fun `loan round trip keeps rows, flags and paid amounts`() {
        val loan = loan()
        val (entity, rows) = loan.toEntities()
        val back = entity.toModel(rows, snapshotVersion = 3)
        assertEquals(loan, back)
    }

    @Test
    fun `loan rows restore in position order`() {
        val loan = loan()
        val (entity, rows) = loan.toEntities()
        val back = entity.toModel(rows.reversed(), snapshotVersion = 3)
        assertEquals(listOf("row-1", "row-2"), back.rows.map { it.id })
    }

    @Test
    fun `a non-EGP loan row fails loudly`() {
        val (entity, rows) = loan().toEntities()
        assertFailsWith<IllegalArgumentException> {
            entity.copy(currency = "USD").toModel(rows, snapshotVersion = 0)
        }
    }

    @Test
    fun `instalment plan round trip keeps fee recognition state`() {
        val plan = com.instinctappsv8.koshari.plans.InstalmentPlan(
            id = "plan-1",
            paylaterAccountId = "acc-valu",
            financeChargeCategoryId = "cat-finance",
            price = egp("6000.00"),
            fee = egp("600.00"),
            rows = listOf(
                com.instinctappsv8.koshari.plans.InstalmentRow(
                    id = "irow-1", dueDate = LocalDate.of(2026, 2, 1),
                    principalDue = egp("1000.00"), feeDue = egp("100.00"),
                    feeRecognised = true, paidFee = egp("100.00"), paidPrincipal = egp("1000.00"),
                ),
                com.instinctappsv8.koshari.plans.InstalmentRow(
                    id = "irow-2", dueDate = LocalDate.of(2026, 3, 1),
                    principalDue = egp("1000.00"), feeDue = egp("100.00"),
                    feeRecognised = false, paidFee = egp("0.00"), paidPrincipal = egp("0.00"),
                ),
            ),
            snapshotVersion = 5,
        )
        val (entity, rows) = plan.toEntities()
        val back = entity.toModel(rows, snapshotVersion = 5)
        assertEquals(plan, back)
    }
    @Test
    fun `a non-EGP instalment plan row fails loudly`() {
        val plan = com.instinctappsv8.koshari.plans.InstalmentPlan(
            id = "plan-2",
            paylaterAccountId = "acc-valu",
            financeChargeCategoryId = "cat-finance",
            price = egp("600.00"),
            fee = egp("60.00"),
            rows = listOf(
                com.instinctappsv8.koshari.plans.InstalmentRow(
                    id = "irow-1", dueDate = LocalDate.of(2026, 2, 1),
                    principalDue = egp("600.00"), feeDue = egp("60.00"),
                    paidFee = egp("0.00"), paidPrincipal = egp("0.00"),
                ),
            ),
            snapshotVersion = 0,
        )
        val (entity, rows) = plan.toEntities()
        assertFailsWith<IllegalArgumentException> {
            entity.copy(currency = "USD").toModel(rows, snapshotVersion = 0)
        }
    }

    @Test
    fun `toEntities refuses to persist a non-EGP loan amount as EGP`() {
        assertFailsWith<IllegalArgumentException> {
            loan().copy(interestTotal = Money(60_000, Currency.JPY)).toEntities()
        }
    }

    @Test
    fun `toEntities refuses to persist a non-EGP instalment amount as EGP`() {
        val plan = com.instinctappsv8.koshari.plans.InstalmentPlan(
            id = "plan-3",
            paylaterAccountId = "acc-valu",
            financeChargeCategoryId = "cat-finance",
            price = egp("600.00"),
            fee = Money(6_000, Currency.JPY),
            rows = listOf(
                com.instinctappsv8.koshari.plans.InstalmentRow(
                    id = "irow-1", dueDate = LocalDate.of(2026, 2, 1),
                    principalDue = egp("600.00"), feeDue = egp("60.00"),
                    paidFee = egp("0.00"), paidPrincipal = egp("0.00"),
                ),
            ),
            snapshotVersion = 0,
        )
        assertFailsWith<IllegalArgumentException> { plan.toEntities() }
    }
}
