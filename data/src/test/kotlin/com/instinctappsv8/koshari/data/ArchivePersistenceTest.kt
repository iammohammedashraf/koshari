package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.ArchiveAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Milestone 2.1b: account archive persists, keeps the opening link, survives backup, refuses new postings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ArchivePersistenceTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    @Test fun archive_flag_persists_touches_nothing_else_and_round_trips_through_backup() {
        val db = newDb(); val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE), Category("f", "Food", CategoryKind.EXPENSE)))
        val d = LocalDate.of(2026, 12, 2); val t = Instant.parse("2026-12-02T08:00:00Z")
        val acc = AddAccount(store)("Wallet", AccountKind.CASH, egp("500.00"), "o", d, t)
        val openingBefore = db.accountDao().all().single().openingEventId
        assertNotNull(openingBefore)

        ArchiveAccount(store)(acc.id)
        val row = db.accountDao().all().single()
        assertTrue(row.archived)
        assertEquals(openingBefore, row.openingEventId)
        assertTrue(store.readStored().accounts.getValue(acc.id).archived)
        assertEquals(egp("500.00"), store.readStored().balanceOf(acc.id))
        assertFailsWith<IllegalArgumentException> { AddExpense(store)(acc.id, "f", egp("1.00"), d, t.plusSeconds(1)) }
        assertEquals(1, db.eventDao().count())

        val target = newDb()
        KoshariBackup.restore(KoshariBackup.export(db, "0.1.0", 1L), null, target)
        val restored = target.accountDao().all().single()
        assertTrue(restored.archived)
        assertEquals(openingBefore, restored.openingEventId)

        ArchiveAccount(store)(acc.id, archived = false)
        assertTrue(!db.accountDao().all().single().archived)
        assertFailsWith<IllegalArgumentException> { ArchiveAccount(store)("missing") }
        db.close(); target.close()
    }
}
