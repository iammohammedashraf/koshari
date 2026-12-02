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

    @Test
    fun `account without a limit round trips as null`() {
        val account = Account("acc-2", "Cash", AccountKind.CASH)
        val entity = account.toEntity()
        assertNull(entity.creditLimitMinor)
        assertNull(entity.openingEventId)
        assertEquals(account, entity.toModel())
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
