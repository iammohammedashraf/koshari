package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.SeedDefaultAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-019 (Director, Entry 006): a fresh install gets one cash account and nothing else.
 *
 * The tests pin the three things the ruling turns on: exactly one account is created, it is a cash
 * account with no balance and no cycle, and the seed never adds a second account or a bank-specific
 * one, not on a later launch and not over an existing setup.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SeedDefaultAccountTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun store(): LedgerStore = LedgerStore(
        Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build(),
    )

    @Test
    fun a_fresh_install_gets_exactly_one_cash_account_and_nothing_else() {
        val s = store()
        assertTrue(s.readStored().accounts.isEmpty())

        val created = SeedDefaultAccount(s)("Cash")
        val accounts = s.readStored().accounts.values
        assertEquals(1, accounts.size)
        val cash = accounts.single()
        assertEquals(created!!.id, cash.id)
        assertEquals("Cash", cash.name)
        assertEquals(AccountKind.CASH, cash.kind)
        assertNull(cash.statementDay)
        assertNull(cash.dueDay)
        assertEquals(egp("0"), s.readStored().balanceOf(cash.id))
        // Nothing else is created: no categories, no postings.
        assertTrue(s.readStored().categories.isEmpty())
        assertTrue(s.readStored().events.isEmpty())
    }

    @Test
    fun the_seed_is_idempotent_and_never_adds_a_second_account() {
        val s = store()
        SeedDefaultAccount(s)("Cash")
        assertNull(SeedDefaultAccount(s)("Cash"))
        assertEquals(1, s.readStored().accounts.size)
    }

    @Test
    fun a_ledger_with_any_account_is_not_seeded() {
        val s = store()
        // A zero-balance account needs no category, which is how a user's first account can exist
        // before any category does.
        AddAccount(s)("My wallet", AccountKind.WALLET, egp("0"), "", LocalDate.of(2027, 1, 1), Instant.parse("2027-01-01T08:00:00Z"))
        assertNull(SeedDefaultAccount(s)("Cash"))
        val names = s.readStored().accounts.values.map { it.name }
        assertEquals(listOf("My wallet"), names)
    }
}
