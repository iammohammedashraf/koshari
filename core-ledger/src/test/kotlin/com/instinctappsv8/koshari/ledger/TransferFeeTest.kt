package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * D-100: the fee is read off the transfer's own event. These are the two readings the screens depend
 * on, checked on events built by hand so a shape the posting path never writes is covered too.
 */
class TransferFeeTest {

    private val t = Instant.parse("2026-12-18T18:00:00Z")
    private val day = LocalDate.of(2026, 12, 18)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun event(kind: EventKind, vararg legs: LedgerLeg) = LedgerEvent(
        id = "e1",
        effectiveDate = day,
        createdAt = t,
        kind = kind,
        groupId = "g1",
        legs = legs.toList(),
    )

    private fun account(id: String, amount: Money) = LedgerLeg(id = id, accountId = "a-$id", amount = amount)
    private fun category(id: String, amount: Money) = LedgerLeg(id = id, categoryId = "c-$id", amount = amount)

    @Test
    fun `a transfer with a fee reads the fee and the account leg that paid it`() {
        val e = event(
            EventKind.TRANSFER,
            account("1", egp("-100")),
            account("2", egp("100")),
            account("3", egp("-2.50")),
            category("4", egp("2.50")),
        )
        assertEquals(CarriedFee(egp("2.50"), "c-4"), e.fee)
        assertEquals("a-3", e.feeAccountLeg?.accountId)
    }

    @Test
    fun `a fee equal to the transfer still reads its own account leg`() {
        // The pathological case: both amounts are the same, so the fee's leg is the last match.
        val e = event(
            EventKind.TRANSFER,
            account("1", egp("-50")),
            account("2", egp("50")),
            account("3", egp("-50")),
            category("4", egp("50")),
        )
        assertEquals("a-3", e.feeAccountLeg?.accountId)
    }

    @Test
    fun `a zero categorized leg is not a fee`() {
        val e = event(
            EventKind.TRANSFER,
            account("1", egp("-100")),
            account("2", egp("100")),
            account("3", egp("0")),
            category("4", egp("0")),
        )
        assertNull(e.fee)
        assertNull(e.feeAccountLeg)
    }

    @Test
    fun `an expense's own category is not a fee`() {
        val e = event(
            EventKind.EXPENSE,
            category("1", egp("12")),
            account("2", egp("-12")),
        )
        assertNull(e.fee)
    }
}
