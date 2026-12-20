package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.DraftAlreadySavedException
import com.instinctappsv8.koshari.domain.SetAccountExcluded
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.newId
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
        val eventRowsBefore = store.readStored().events.toList()
        val balanceBefore = store.readStored().balanceOf(bank.id)
        val netWorthBefore = store.readStored().netWorth()
        val spendingBefore = store.readStored().spendingByCategory()["f"]
        assertFalse(store.readStored().accounts.getValue(bank.id).excluded)

        SetAccountExcluded(store)(bank.id, true)

        assertTrue(store.readStored().accounts.getValue(bank.id).excluded)
        assertEquals(egp("0"), store.readStored().netWorth())
        assertEquals(netWorthBefore, egp("750"))
        // Nothing else moved: the events, the account's own balance and its spending are all there.
        assertEquals(eventsBefore, db.eventDao().count())
        assertEquals(eventRowsBefore, store.readStored().events.toList(), "the exclusion moved no event")
        assertEquals(balanceBefore, store.readStored().balanceOf(bank.id))
        assertEquals(spendingBefore, store.readStored().spendingByCategory()["f"])
        val row = db.accountDao().all().first { it.id == bank.id }
        assertEquals("CIB", row.name)
        assertEquals("BANK", row.kind)

        // It survives a backup round trip.
        val target = newDb()
        KoshariBackup.restore(KoshariBackup.export(db, "0.1.0", 1L), null, target)
        assertTrue(LedgerStore(target).readStored().accounts.getValue(bank.id).excluded)

        // And it goes back.
        SetAccountExcluded(store)(bank.id, false)
        assertFalse(store.readStored().accounts.getValue(bank.id).excluded)
        assertEquals(netWorthBefore, store.readStored().netWorth())
        assertFailsWith<IllegalArgumentException> { SetAccountExcluded(store)("missing", true) }
    }

    /**
     * F-006 (D-047): a zero-balance creation retry must not put back the flags the form carried.
     *
     * The id is the row's primary key, so a recreated form's second tap carries the same id. A
     * whole-row save wrote `excluded = false` over the flag the user set in between; the store now
     * answers that it ignored the insert, and the stored row is left exactly as it was. This test
     * fails on the `saveAccounts` call and passes on `insertAccountIfAbsent`.
     */
    @Test
    fun a_zero_balance_retry_keeps_the_exclusion_the_user_set() {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val day = LocalDate.of(2026, 12, 1)
        val id = newId()
        AddAccount(store)("Savings", AccountKind.SAVINGS, egp("0"), "", day, t, accountId = id)
        SetAccountExcluded(store)(id, true)
        val saved = store.readStored().accounts.getValue(id)

        // The recreated form submits the same draft again.
        val again = AddAccount(store)("Savings", AccountKind.SAVINGS, egp("0"), "", day, t, accountId = id)

        assertEquals(id, again.id)
        assertTrue(store.readStored().accounts.getValue(id).excluded, "a retry cleared the exclusion")
        assertEquals(saved, store.readStored().accounts.getValue(id), "the stored row moved")
        assertEquals(1, db.accountDao().all().count { it.id == id })
    }

    /**
     * The same retry after the user edited the restored draft. Nothing can write the edit: the row,
     * its balance and its flags belong to the first tap. It is refused rather than reported as
     * saved, so the screen says the account already exists instead of closing on values the ledger
     * does not hold.
     */
    @Test
    fun a_zero_balance_retry_with_an_edit_is_refused() {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val day = LocalDate.of(2026, 12, 1)
        val id = newId()
        AddAccount(store)("Savings", AccountKind.SAVINGS, egp("0"), "", day, t, accountId = id)
        SetAccountExcluded(store)(id, true)

        assertFailsWith<DraftAlreadySavedException> {
            AddAccount(store)("Savings pot", AccountKind.SAVINGS, egp("0"), "", day, t, accountId = id)
        }

        assertEquals("Savings", store.readStored().accounts.getValue(id).name, "the first write stands")
        assertTrue(store.readStored().accounts.getValue(id).excluded)
    }

    /**
     * A retry that changes the opening balance. The first submission posted 100; the retry says
     * zero and every account field matches, so comparing fields alone would report success on a
     * balance the ledger does not hold. The opening posting is compared too, and the retry is
     * refused with the posting left in place.
     */
    @Test
    fun a_retry_that_changes_the_opening_balance_is_refused() {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val day = LocalDate.of(2026, 12, 1)
        val id = newId()
        AddAccount(store)("Savings", AccountKind.SAVINGS, egp("100"), "o", day, t, accountId = id)

        assertFailsWith<DraftAlreadySavedException> {
            AddAccount(store)("Savings", AccountKind.SAVINGS, egp("0"), "", day, t, accountId = id)
        }

        assertEquals(egp("100"), store.readStored().balanceOf(id), "the opening posting must stand")
        assertEquals(1, db.eventDao().count())
    }
}
