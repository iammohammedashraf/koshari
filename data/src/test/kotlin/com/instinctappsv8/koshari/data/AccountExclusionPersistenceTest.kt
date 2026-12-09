package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.SetAccountExcluded
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-006 (D-047): the flag persists, survives a backup, and changes no money.
 *
 * What the flag does to the totals is proved in `core-ledger`'s AccountExclusionTest. This is the
 * other half: that it is stored on the account row, that it comes back after a round trip, and that
 * turning it on leaves the events, the balance and the other columns exactly as they were.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AccountExclusionPersistenceTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    @Test
    fun the_flag_persists_round_trips_through_backup_and_moves_no_money() {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("1000"), "o", LocalDate.of(2026, 12, 1), t)
        AddExpense(store)(bank.id, "f", egp("250"), LocalDate.of(2026, 12, 5), t)
        val eventsBefore = db.eventDao().count()
        // The rows themselves, not only how many there are: the ruling's claim is that the flag
        // moves no event, and a count cannot tell that from an event whose date or amount changed.
        val eventRowsBefore = store.load().events.toList()
        val balanceBefore = store.load().balanceOf(bank.id)
        val netWorthBefore = store.load().netWorth()
        val spendingBefore = store.load().spendingByCategory()["f"]
        assertFalse(store.load().accounts.getValue(bank.id).excluded)

        SetAccountExcluded(store)(bank.id, true)

        assertTrue(store.load().accounts.getValue(bank.id).excluded)
        assertEquals(egp("0"), store.load().netWorth())
        assertEquals(netWorthBefore, egp("750"))
        // Nothing else moved: the events, the account's own balance and its spending are all there.
        assertEquals(eventsBefore, db.eventDao().count())
        assertEquals(eventRowsBefore, store.load().events.toList(), "the exclusion moved no event")
        assertEquals(balanceBefore, store.load().balanceOf(bank.id))
        assertEquals(spendingBefore, store.load().spendingByCategory()["f"])
        val row = db.accountDao().all().first { it.id == bank.id }
        assertEquals("CIB", row.name)
        assertEquals("BANK", row.kind)

        // It survives a backup round trip.
        val target = newDb()
        KoshariBackup.restore(KoshariBackup.export(db, "0.1.0", 1L), null, target)
        assertTrue(LedgerStore(target).load().accounts.getValue(bank.id).excluded)

        // And it goes back.
        SetAccountExcluded(store)(bank.id, false)
        assertFalse(store.load().accounts.getValue(bank.id).excluded)
        assertEquals(netWorthBefore, store.load().netWorth())
        assertFailsWith<IllegalArgumentException> { SetAccountExcluded(store)("missing", true) }
    }
}
