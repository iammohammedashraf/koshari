package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.SetDebitCard
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-002 (D-046): the card is stored on its bank account and unlinking it moves no money.
 *
 * The claim the ruling makes is that a card is a view of one account with one balance and one
 * ledger, so the test is what does NOT change when a card is linked or removed: the account count,
 * the events, the balance, and every other column of the account row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DebitCardPersistenceTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    @Test
    fun card_persists_round_trips_through_backup_and_unlinking_moves_no_money() {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        AddExpense(store)(bank.id, "f", egp("250"), LocalDate.of(2026, 12, 5), t)
        // The rows themselves, not their number: a write that reposted the same events with new
        // ids, or rewrote a leg, would keep the count and change the ledger.
        val eventsBefore = db.eventDao().allEvents()
        val legsBefore = db.eventDao().allLegs()
        val balanceBefore = store.readStored().balanceOf(bank.id)
        val accountsBefore = db.accountDao().all().size
        val rowBefore = db.accountDao().all().first { it.id == bank.id }

        SetDebitCard(store)(bank.id, DebitCard("Salary card", "4242"))

        val stored = store.readStored().accounts.getValue(bank.id)
        assertEquals("Salary card", stored.debitCard?.label)
        assertEquals("4242", stored.debitCard?.last4)
        // The card is not an account and posts nothing: no second account, no new event, no balance.
        assertEquals(accountsBefore, db.accountDao().all().size)
        assertEquals(eventsBefore, db.eventDao().allEvents(), "linking the card posts nothing and edits no event")
        assertEquals(legsBefore, db.eventDao().allLegs(), "linking the card edits no leg")
        assertEquals(balanceBefore, store.readStored().balanceOf(bank.id))
        // And the rest of the account row is exactly what it was, the opening-event link included:
        // the whole row is compared with only the two card columns taken out, so a setter that
        // re-saved the account and dropped a column fails here.
        val row = db.accountDao().all().first { it.id == bank.id }
        assertEquals("CIB", row.name)
        assertEquals("BANK", row.kind)
        assertEquals(Currency.EGP.code, row.currency)
        assertNotNull(row.openingEventId, "the fixture links an opening event")
        assertEquals(
            rowBefore.copy(debitCardLabel = row.debitCardLabel, debitCardLast4 = row.debitCardLast4),
            row,
            "linking the card changes nothing but the two card columns",
        )

        // The card survives a backup round trip.
        val target = newDb()
        KoshariBackup.restore(KoshariBackup.export(db, "0.1.0", 1L), null, target)
        // The whole card, not just the last four: a backup that kept the digits and lost the name
        // would pass a last4 check.
        assertEquals(
            DebitCard("Salary card", "4242"),
            LedgerStore(target).readStored().accounts.getValue(bank.id).debitCard,
            "the backup round trip keeps the whole card",
        )

        // Unlinking removes the card and the link only.
        SetDebitCard(store)(bank.id, null)
        assertNull(store.readStored().accounts.getValue(bank.id).debitCard)
        assertTrue(bank.id in store.readStored().accounts)
        assertEquals(balanceBefore, store.readStored().balanceOf(bank.id))
        assertEquals(eventsBefore, db.eventDao().allEvents(), "unlinking the card posts nothing and edits no event")
        assertEquals(legsBefore, db.eventDao().allLegs(), "unlinking the card edits no leg")
        assertEquals("CIB", store.readStored().accounts.getValue(bank.id).name)
        assertEquals(
            rowBefore,
            db.accountDao().all().first { it.id == bank.id },
            "unlinking leaves the account row exactly as it was before the card",
        )

        // A bank account only, and an account that is not in the ledger is refused.
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("0"), "o", LocalDate.of(2026, 12, 1), t)
        assertFailsWith<IllegalArgumentException> { SetDebitCard(store)(cash.id, DebitCard()) }
        assertFailsWith<IllegalArgumentException> { SetDebitCard(store)("missing", DebitCard()) }
        assertNull(store.readStored().accounts.getValue(cash.id).debitCard)
    }

    /**
     * A card the user never named is still a card. It has to be stored as one, because the two card
     * columns are also how an account with no card is marked: the unnamed card stores an empty label
     * and the app's default label is what the screen shows for it, and unlinking clears both columns
     * so the account reads as having no card rather than an unnamed one.
     */
    @Test
    fun a_card_with_no_name_stores_as_a_card_with_the_default_label() {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("1000"), "o", LocalDate.of(2026, 12, 1), t)

        SetDebitCard(store)(bank.id, DebitCard())

        val row = db.accountDao().all().first { it.id == bank.id }
        assertEquals("", row.debitCardLabel)
        assertNull(row.debitCardLast4)
        val stored = store.readStored().accounts.getValue(bank.id)
        assertTrue(stored.debitCard != null, "an unnamed card is a card")
        assertNull(stored.debitCard?.label, "the label stays absent so the default follows the language")
        assertNull(stored.debitCard?.last4)

        // Unlinking writes null in both columns: no card, rather than a card with nothing on it.
        SetDebitCard(store)(bank.id, null)
        val cleared = db.accountDao().all().first { it.id == bank.id }
        assertNull(cleared.debitCardLabel)
        assertNull(cleared.debitCardLast4)
        assertNull(store.readStored().accounts.getValue(bank.id).debitCard)
    }

    /**
     * The write enforces the bank-only rule itself, not only the use case that reads the row first.
     * A row that is not a bank account matches nothing, so a card cannot land on it even if the kind
     * changes between the read and the update, and the store fails loudly instead of leaving a row
     * the model refuses to load.
     */
    @Test
    fun the_card_write_refuses_a_row_that_is_not_a_bank_account() {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("0"), "o", LocalDate.of(2026, 12, 1), t)

        // Straight at the DAO, past the use case's own check, which is the case the finding names.
        assertEquals(0, db.accountDao().setDebitCard(cash.id, "Salary card", "4242"))
        assertNull(db.accountDao().all().first { it.id == cash.id }.debitCardLabel)

        // A bank account still takes the card.
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("0"), "o", LocalDate.of(2026, 12, 1), t)
        assertEquals(1, db.accountDao().setDebitCard(bank.id, "Salary card", "4242"))
        assertEquals("4242", store.readStored().accounts.getValue(bank.id).debitCard?.last4)
    }
}
