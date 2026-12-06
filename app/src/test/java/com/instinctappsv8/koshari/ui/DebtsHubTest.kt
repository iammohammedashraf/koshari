package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.DebtSummary
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.DebtStatus
import com.instinctappsv8.koshari.plans.Person
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-063: what each hub filter shows, whose name goes on a row, and what the rows add up to. */
class DebtsHubTest {

    private fun egp(amount: String) = Money.ofMajor(amount, Currency.EGP)

    private fun summary(
        id: String,
        direction: DebtDirection,
        counterparty: String,
        outstanding: String,
        personId: String? = null,
        overdue: Boolean = false,
    ) = DebtSummary(
        debt = Debt(
            id = id,
            direction = direction,
            counterparty = counterparty,
            trackingAccountId = "acc-$id",
            principal = egp("100"),
            date = LocalDate.of(2026, 12, 1),
            personId = personId,
            dueDate = LocalDate.of(2026, 12, 10),
        ),
        outstanding = egp(outstanding),
        closed = egp(outstanding).isZero(),
        status = if (egp(outstanding).isZero()) DebtStatus.CLOSED else DebtStatus.OPEN,
        overdue = overdue,
    )

    private val sara = Person(id = "per-sara", name = "Sara", folder = "Family")
    private val people = listOf(sara)
    private val lent = summary("d1", DebtDirection.LENT, "Sara", "40", personId = "per-sara", overdue = true)
    private val borrowed = summary("d2", DebtDirection.BORROWED, "Omar", "25")

    @Test
    fun `each filter shows its own direction and loans are never mixed in`() {
        val all = listOf(lent, borrowed)
        assertEquals(all, DebtsHub.debts(DebtFilter.ALL, all))
        assertEquals(listOf(lent), DebtsHub.debts(DebtFilter.OWED_TO_ME, all))
        assertEquals(listOf(borrowed), DebtsHub.debts(DebtFilter.I_OWE, all))
        // A loan is its own model, so it can never appear as a debt row and be counted twice.
        assertTrue(DebtsHub.debts(DebtFilter.LOANS, all).isEmpty())
    }

    @Test
    fun `a row names the person it is with, and falls back to the counterparty`() {
        val rows = DebtsHub.rows(DebtFilter.ALL, listOf(lent, borrowed), people)
        assertEquals("Sara", rows[0].personName)
        // A debt written before people existed has no person id, and is not shown as a blank row.
        assertEquals("Omar", rows[1].personName)
    }

    @Test
    fun `the filter total is what is still owed, and the overdue flag is counted`() {
        val rows = DebtsHub.rows(DebtFilter.ALL, listOf(lent, borrowed), people)
        assertEquals(listOf(egp("65")), DebtsHub.outstanding(rows))
        assertEquals(1, DebtsHub.overdueCount(rows))
        assertEquals(listOf(egp("40")), DebtsHub.outstanding(DebtsHub.rows(DebtFilter.OWED_TO_ME, listOf(lent, borrowed), people)))
    }
}
