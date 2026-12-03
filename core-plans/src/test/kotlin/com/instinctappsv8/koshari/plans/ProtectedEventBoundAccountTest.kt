@file:OptIn(com.instinctappsv8.koshari.ledger.LedgerInternalApi::class)

package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Data-layer acceptance test T4 (Director-approved plan, Step 0). Active, not
 * ignored: it passes on main today and pins the invariant that makes the
 * allowBoundPosting call inside reverseProtectedEvent safe. A confirmation
 * event can never sit on a bound (Gam3ya/debt) account, so its protected
 * reversal can never post onto one either.
 *
 * CRITERION: confirmExpectedIncome into a bound account is refused before any
 * event exists, and a bound account's balance is untouched by the attempt.
 */
class ProtectedEventBoundAccountTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val t0 = Instant.parse("2027-03-21T08:00:00Z")
    private val day = LocalDate.parse("2027-03-20")

    @Test fun confirm_into_a_bound_account_is_refused_and_leaves_no_event() {
        val bank = Account("bank", "Bank", AccountKind.BANK)
        val claim = Account("claim", "Gam3ya claim", AccountKind.SAVINGS)
        val owed = Account("owed", "Gam3ya owed", AccountKind.PAYLATER)
        val sal = Category("sal", "Salary", CategoryKind.INCOME)
        val ledger = Ledger(listOf(bank, claim, owed).associateBy { it.id }, listOf(sal).associateBy { it.id })
        ledger.startGam3ya("claim", "owed", members = 4, monthly = egp("500"), turnMonth = 2)
        assertTrue(ledger.isAccountBound("claim"))

        val row = ledger.registerExpectedIncome(ExpectedIncome("inc-1", day, egp("1000"), "Salary"))
        val eventsBefore = ledger.events.size
        val balanceBefore = ledger.balanceOf("claim")

        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(row, "claim", "sal", egp("1000"), day, t0)
        }
        assertEquals(eventsBefore, ledger.events.size, "a refused confirmation must not leave an event behind")
        assertEquals(balanceBefore, ledger.balanceOf("claim"))
        assertTrue(ledger.persistedProtectedEventOwners.isEmpty(), "no owner binding may exist for a refused confirmation")
    }
}
