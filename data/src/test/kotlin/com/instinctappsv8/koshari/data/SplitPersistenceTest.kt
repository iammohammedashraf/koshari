package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddSplitExpense
import com.instinctappsv8.koshari.domain.ReverseTransaction
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.SplitPart
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Milestone 2.1: a multi-leg split event persists, reloads, reverses and survives backup/restore. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SplitPersistenceTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    @Test fun split_persists_reverses_and_round_trips_through_backup() {
        val db = newDb()
        val store = LedgerStore(db)
        val cash = Account("cash", "Cash", AccountKind.CASH)
        val bank = Account("bank", "Bank", AccountKind.BANK)
        val opening = Category("o", "Opening", CategoryKind.OPENING_BALANCE)
        val food = Category("f", "Food", CategoryKind.EXPENSE)
        val home = Category("h", "Home", CategoryKind.EXPENSE)
        store.saveAccounts(listOf(cash, bank)); store.saveCategories(listOf(opening, food, home))
        val l = Ledger(listOf(cash, bank).associateBy { it.id }, listOf(opening, food, home).associateBy { it.id })
        val t = Instant.parse("2026-12-01T10:00:00Z"); val d = LocalDate.of(2026, 12, 2)
        val o1 = l.postOpeningBalance("cash", egp("1000.00"), "o", d, t)
        val o2 = l.postOpeningBalance("bank", egp("5000.00"), "o", d, t.plusSeconds(1))
        store.saveAccounts(listOf(cash, bank), mapOf("cash" to o1.id, "bank" to o2.id))
        store.savePosting(l, -1)

        val e = AddSplitExpense(store)(
            listOf(SplitPart("cash", egp("200.00")), SplitPart("bank", egp("300.00"))),
            listOf(SplitPart("f", egp("333.34")), SplitPart("h", egp("166.66"))), d, t.plusSeconds(5),
        )
        val loaded = store.readStored()
        assertEquals(egp("800.00"), loaded.balanceOf("cash"))
        assertEquals(egp("4700.00"), loaded.balanceOf("bank"))
        assertEquals(4, loaded.events.last().legs.size)
        assertTrue(loaded.integrityCheck().isEmpty())

        val backup = KoshariBackup.export(db, "0.1.0", 1L)
        val target = newDb()
        KoshariBackup.restore(backup, null, target)
        assertEquals(loaded.events.last().legs.map { it.amount }, LedgerStore(target).readStored().events.last().legs.map { it.amount })

        ReverseTransaction(store)(e.id, d, t.plusSeconds(9))
        assertEquals(egp("1000.00"), store.readStored().balanceOf("cash"))
        assertEquals(egp("5000.00"), store.readStored().balanceOf("bank"))
        db.close(); target.close()
    }
}
