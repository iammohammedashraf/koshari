package com.instinctappsv8.koshari.ledger

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * F-002 (D-046): a debit card is a view of one bank account. These are the rules the model enforces
 * before any screen or store is involved: only a bank account carries one, and what it carries is a
 * name and four digits at most. A card is not an Account, so it cannot add a balance to a total.
 */
class DebitCardTest {

    @Test
    fun `a bank account carries its card`() {
        val account = Account("acc-bank", "Bank", AccountKind.BANK, debitCard = DebitCard("Salary card", "4242"))

        assertEquals("Salary card", account.debitCard?.label)
        assertEquals("4242", account.debitCard?.last4)
    }

    @Test
    fun `an absent label and an absent last four are allowed`() {
        assertNull(DebitCard().label)
        assertNull(DebitCard().last4)
        assertNull(DebitCard(last4 = "0001").label)
    }

    @Test
    fun `a blank label is refused`() {
        assertFailsWith<IllegalArgumentException> { DebitCard(label = "   ") }
    }

    @Test
    fun `the last four are four digits or nothing`() {
        assertFailsWith<IllegalArgumentException> { DebitCard(last4 = "123") }
        assertFailsWith<IllegalArgumentException> { DebitCard(last4 = "12345") }
        assertFailsWith<IllegalArgumentException> { DebitCard(last4 = "12a4") }
    }

    @Test
    fun `only a bank account may carry a card`() {
        AccountKind.entries.filter { it != AccountKind.BANK }.forEach { kind ->
            assertFailsWith<IllegalArgumentException>("$kind must not carry a debit card") {
                Account("acc-$kind", "X", kind, debitCard = DebitCard())
            }
        }
    }
}
