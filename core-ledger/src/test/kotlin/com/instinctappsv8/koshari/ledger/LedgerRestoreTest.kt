package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Ledger.restore round trips: the data layer must hand back the exact ledger. */
class LedgerRestoreTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val accounts = listOf(cash, bank).associateBy { it.id }
    private val categories = listOf(opening, food).associateBy { it.id }
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun populated(): Ledger {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        ledger.postTransfer(cash.id, bank.id, egp("400.00"), LocalDate.of(2026, 1, 2), tick(1))
        val meal = ledger.postExpense(cash.id, food.id, egp("50.00"), LocalDate.of(2026, 1, 3), tick(2))
        ledger.reverse(meal.id, LocalDate.of(2026, 1, 4), tick(3))
        val fee = ledger.postExpense(cash.id, food.id, egp("20.00"), LocalDate.of(2026, 1, 5), tick(4))
        ledger.protectFromReversal(fee.id)
        ledger.nextSnapshotVersion("plan-1")
        ledger.nextSnapshotVersion("plan-1")
        return ledger
    }

    private fun Ledger.restored(): Ledger = Ledger.restore(
        accounts, categories, events,
        persistedReversedEventIds, persistedProtectedEventIds, persistedSnapshotVersions,
    )

    @Test
    fun `restore reproduces balances, guards and snapshot versions exactly`() {
        val original = populated()
        val restored = original.restored()
        assertEquals(original.balanceOf(cash.id), restored.balanceOf(cash.id))
        assertEquals(original.balanceOf(bank.id), restored.balanceOf(bank.id))
        assertEquals(original.netWorth(), restored.netWorth())
        assertEquals(original.events, restored.events)
        assertEquals(original.integrityCheck(), restored.integrityCheck())
        assertEquals(original.persistedReversedEventIds, restored.persistedReversedEventIds)
        assertEquals(original.persistedProtectedEventIds, restored.persistedProtectedEventIds)
        assertEquals(original.persistedSnapshotVersions, restored.persistedSnapshotVersions)
        // Guards survive the restart: the reversed expense cannot reverse again,
        // the protected fee cannot reverse at all, and the snapshot version is current.
        val reversedMeal = original.persistedReversedEventIds.single()
        assertFailsWith<IllegalArgumentException> {
            restored.reverse(reversedMeal, LocalDate.of(2026, 1, 6), tick(5))
        }
        val protectedFee = original.persistedProtectedEventIds.single()
        assertFailsWith<IllegalArgumentException> {
            restored.reverse(protectedFee, LocalDate.of(2026, 1, 6), tick(5))
        }
        restored.requireCurrentSnapshot("plan-1", 2)
        assertFailsWith<IllegalArgumentException> { restored.requireCurrentSnapshot("plan-1", 1) }
        // And the restored ledger keeps posting: balances move on from the restored state.
        restored.postExpense(cash.id, food.id, egp("10.00"), LocalDate.of(2026, 1, 6), tick(5))
        assertEquals(original.balanceOf(cash.id) - egp("10.00"), restored.balanceOf(cash.id))
    }

    @Test
    fun `restore rejects a reversal whose target is not marked reversed`() {
        val original = populated()
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, original.events,
                emptySet(), original.persistedProtectedEventIds, original.persistedSnapshotVersions)
        }
    }

    @Test
    fun `restore rejects a leg against an unknown account`() {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("100.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        val ghost = ledger.events.single().let { event ->
            event.copy(legs = event.legs + LedgerLeg(id = newId(), accountId = "acc-ghost", amount = egp("1.00")))
        }
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, listOf(ghost), emptySet(), emptySet(), emptyMap())
        }
    }

    @Test
    fun `restored event legs are immutable like posted ones`() {
        val restored = populated().restored()
        @Suppress("UNCHECKED_CAST")
        val mutableLegs = restored.events.first().legs as MutableList<LedgerLeg>
        assertFailsWith<UnsupportedOperationException> { mutableLegs.clear() }
    }

    @Test
    fun `restore rejects an event whose legs do not sum to zero`() {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("100.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        // Drop the category leg: the remaining account leg cannot balance.
        val lopsided = ledger.events.single().let { it.copy(legs = it.legs.take(1)) }
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, listOf(lopsided), emptySet(), emptySet(), emptyMap())
        }
    }

    @Test
    fun `restore rejects a non-EGP leg`() {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("100.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        val tampered = ledger.events.single().let { event ->
            event.copy(legs = event.legs.map { leg ->
                leg.copy(amount = Money(10000L, Currency.JPY))
            })
        }
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, listOf(tampered), emptySet(), emptySet(), emptyMap())
        }
    }

    @Test
    fun `restore rejects an event with no legs`() {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("100.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        val empty = ledger.events.single().copy(legs = emptyList())
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, listOf(empty), emptySet(), emptySet(), emptyMap())
        }
    }

    @Test
    fun `restore rejects reversed flags with no matching reversal event`() {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("100.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        val meal = ledger.postExpense(cash.id, food.id, egp("50.00"), LocalDate.of(2026, 1, 2), tick(1))
        // The flag says reversed, but the trail holds no REVERSAL event.
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, ledger.events, setOf(meal.id), emptySet(), emptyMap())
        }
    }

    @Test
    fun `restore rejects a reversal link on a non-reversal event`() {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("100.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        val meal = ledger.postExpense(cash.id, food.id, egp("50.00"), LocalDate.of(2026, 1, 2), tick(1))
        val tampered = meal.copy(reversesEventId = meal.id)
        val events = ledger.events.map { if (it.id == meal.id) tampered else it }
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, events, setOf(meal.id), emptySet(), emptyMap())
        }
    }

    @Test
    fun `restore aggregates an event's account deltas before applying them`() {
        // A +1/-1 pair on one account nets to zero: it must restore even when
        // the balance sits at Long.MAX_VALUE, exactly as recordAll posts it.
        val big = Money(Long.MAX_VALUE, Currency.EGP)
        val openingEvent = LedgerEvent(
            id = "ev-big",
            effectiveDate = LocalDate.of(2026, 1, 1),
            createdAt = t0,
            kind = EventKind.OPENING_BALANCE,
            groupId = "g-big",
            legs = listOf(
                LedgerLeg(id = "l-big-1", accountId = cash.id, amount = big),
                LedgerLeg(id = "l-big-2", categoryId = opening.id, amount = -big),
            ),
        )
        val wash = LedgerEvent(
            id = "ev-wash",
            effectiveDate = LocalDate.of(2026, 1, 2),
            createdAt = tick(1),
            kind = EventKind.ADJUSTMENT,
            groupId = "g-wash",
            legs = listOf(
                LedgerLeg(id = "l-wash-1", accountId = cash.id, amount = Money(1, Currency.EGP)),
                LedgerLeg(id = "l-wash-2", accountId = cash.id, amount = Money(-1, Currency.EGP)),
            ),
        )
        val restored = Ledger.restore(
            accounts, categories, listOf(openingEvent, wash), emptySet(), emptySet(), emptyMap(),
        )
        assertEquals(big, restored.balanceOf(cash.id))
    }

    @Test
    fun `restore rejects a reversal that targets an event not in the trail`() {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("100.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        val ghostReversal = LedgerEvent(
            id = "ev-rev-ghost",
            effectiveDate = LocalDate.of(2026, 1, 2),
            createdAt = tick(1),
            kind = EventKind.REVERSAL,
            groupId = "g-ghost",
            reversesEventId = "ev-ghost",
            legs = listOf(
                LedgerLeg(id = "l-g-1", accountId = cash.id, amount = egp("1.00")),
                LedgerLeg(id = "l-g-2", categoryId = opening.id, amount = egp("-1.00")),
            ),
        )
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(
                accounts, categories, ledger.events + ghostReversal,
                setOf("ev-ghost"), emptySet(), emptyMap(),
            )
        }
    }

    @Test
    fun `restore rejects reversed or protected ids with no matching event`() {
        val ledger = Ledger(accounts, categories)
        ledger.postOpeningBalance(cash.id, egp("100.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, ledger.events, setOf("no-such"), emptySet(), emptyMap())
        }
        assertFailsWith<IllegalArgumentException> {
            Ledger.restore(accounts, categories, ledger.events, emptySet(), setOf("no-such"), emptyMap())
        }
    }
}
