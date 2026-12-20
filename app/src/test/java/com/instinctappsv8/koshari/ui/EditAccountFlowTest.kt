package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-001's edit half as the screen drives it: rename, archive, restore.
 *
 * Rename changes the name and nothing else, which is why it goes through a column update rather
 * than a re-save: an account's kind, cycle days and limit are not touched by what it is called.
 * Archive takes the account out of the list the user works in without deleting anything, and
 * restore puts it back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class EditAccountFlowTest {
    // D-080: the fixtures post in December 2026 and January 2027, so a fixed later date keeps
    // every existing assertion about the all-event balance true while the read is as-of.
    private val AS_OF = LocalDate.parse("2027-02-01")


    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    private fun store(): LedgerStore {

        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        return s
    }

    /** A card, so a rename that clobbered the other columns would be visible. */
    private fun seeded(s: LedgerStore): String = AddAccount(s)(
        "Visa",
        AccountKind.CARD,
        egp("0"),
        "o",
        LocalDate.of(2026, 12, 1),
        t,
        creditLimit = egp("20000"),
        statementDay = 15,
        dueDay = 5,
    ).id

    @Test
    fun a_rename_trims_and_changes_only_the_name() {
        val s = store()
        val id = seeded(s)
        val before = s.readStored().accounts.getValue(id)

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.rename(s, id, "  Visa Platinum  "))

        val after = s.readStored().accounts.getValue(id)
        assertEquals("Visa Platinum", after.name)
        assertEquals(before.copy(name = "Visa Platinum"), after)
    }

    @Test
    fun a_blank_name_is_refused_and_the_old_one_stays() {
        val s = store()
        val id = seeded(s)

        assertEquals(listOf(EditAccountError.NAME_BLANK), EditAccountFlow.rename(s, id, "   "))
        assertEquals("Visa", s.readStored().accounts.getValue(id).name)

        val long = "x".repeat(EditAccountFlow.NAME_MAX_LENGTH + 1)
        assertEquals(listOf(EditAccountError.NAME_TOO_LONG), EditAccountFlow.rename(s, id, long))
        assertEquals("Visa", s.readStored().accounts.getValue(id).name)
    }

    @Test
    fun renaming_to_the_same_name_is_a_no_op_not_an_error() {
        val s = store()
        val id = seeded(s)
        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.rename(s, id, "Visa"))
        assertEquals("Visa", s.readStored().accounts.getValue(id).name)
    }

    @Test
    fun archive_leaves_the_list_the_user_works_in_and_restore_brings_it_back() {
        val s = store()
        val id = seeded(s)
        val cash = AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t).id

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setArchived(s, id, true))
        assertTrue(s.readStored().accounts.getValue(id).archived)

        // Gone from the working list, still there when archived accounts are asked for, and its
        // balance and history are untouched: archive hides an account, it does not close it.
        val shown = AccountsViewBuilder.build(s.readStored(), today = AS_OF)
        assertFalse(shown.assets.any { it.id == id } || shown.liabilities.any { it.id == id })
        val withArchived = AccountsViewBuilder.build(s.readStored(), includeArchived = true, today = AS_OF)
        assertTrue(withArchived.liabilities.any { it.id == id })
        assertEquals(egp("500"), s.readStored().balanceOf(cash))
        assertEquals("Visa", s.readStored().accounts.getValue(id).name)

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setArchived(s, id, false))
        assertFalse(s.readStored().accounts.getValue(id).archived)
        assertTrue(AccountsViewBuilder.build(s.readStored(), today = AS_OF).liabilities.any { it.id == id })
    }
}

/**
 * F-002 (D-046): the card half of the edit screen. A card is linked to a bank account and removed
 * again without the account, its balance or its events changing, and the two card fields are
 * validated before anything is written.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class EditAccountDebitCardFlowTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private val t = Instant.parse("2027-01-01T08:00:00Z")

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        return s
    }

    @Test
    fun a_card_is_saved_on_a_bank_account_and_removed_without_touching_it() {
        val s = store()
        val bank = AddAccount(s)("CIB", AccountKind.BANK, egp("1000"), "o", LocalDate.of(2026, 12, 1), t).id
        val eventsBefore = s.readStored().events.size
        val balanceBefore = s.readStored().balanceOf(bank)

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setDebitCard(s, bank, "Salary card", "4242"))
        assertEquals("Salary card", s.readStored().accounts.getValue(bank).debitCard?.label)
        assertEquals("4242", s.readStored().accounts.getValue(bank).debitCard?.last4)
        assertEquals(balanceBefore, s.readStored().balanceOf(bank))
        assertEquals(eventsBefore, s.readStored().events.size)

        EditAccountFlow.removeDebitCard(s, bank)
        assertNull(s.readStored().accounts.getValue(bank).debitCard)
        assertEquals(balanceBefore, s.readStored().balanceOf(bank))
        assertEquals(eventsBefore, s.readStored().events.size)
        assertEquals("CIB", s.readStored().accounts.getValue(bank).name)
    }

    @Test
    fun a_card_label_is_optional_and_the_last_four_are_four_digits_or_none() {
        val s = store()
        val bank = AddAccount(s)("CIB", AccountKind.BANK, egp("0"), "o", LocalDate.of(2026, 12, 1), t).id

        // Both fields empty is a card with neither, which is a card all the same.
        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setDebitCard(s, bank, "   ", ""))
        assertNull(s.readStored().accounts.getValue(bank).debitCard?.label)
        assertNull(s.readStored().accounts.getValue(bank).debitCard?.last4)
        assertTrue(s.readStored().accounts.getValue(bank).debitCard != null)

        // A refused save writes nothing, so the card above is still the one stored. The card itself
        // is asserted, not only its fields: two absent fields would read the same whether the save
        // was refused or had quietly deleted the card.
        val cardBeforeRefusals = s.readStored().accounts.getValue(bank).debitCard
        assertEquals(
            listOf(EditAccountError.CARD_LAST4_INVALID),
            EditAccountFlow.setDebitCard(s, bank, "Card", "12"),
        )
        assertTrue("the refused save left the card in place", s.readStored().accounts.getValue(bank).debitCard != null)
        assertEquals(cardBeforeRefusals, s.readStored().accounts.getValue(bank).debitCard)
        assertEquals(
            listOf(EditAccountError.CARD_LABEL_TOO_LONG),
            EditAccountFlow.setDebitCard(s, bank, "x".repeat(EditAccountFlow.CARD_LABEL_MAX_LENGTH + 1), ""),
        )
        assertTrue("the refused save left the card in place", s.readStored().accounts.getValue(bank).debitCard != null)
        assertEquals(cardBeforeRefusals, s.readStored().accounts.getValue(bank).debitCard)
        assertNull(s.readStored().accounts.getValue(bank).debitCard?.last4)
        assertNull(s.readStored().accounts.getValue(bank).debitCard?.label)
    }
}

/**
 * F-006 (D-047): the exclusion half of the edit screen.
 *
 * The flag moves one account's balance out of the totals and changes nothing else, which is why the
 * test asserts the account with only its flag flipped and the event count unchanged. Until this
 * control existed the engine honoured a flag no screen could set, so the test drives the flag the
 * way the screen does rather than through the repository directly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class EditAccountExclusionFlowTest {
    // D-080: the fixtures post in December 2026 and January 2027, so a fixed later date keeps
    // every existing assertion about the all-event balance true while the read is as-of.
    private val AS_OF = LocalDate.parse("2027-02-01")


    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        return s
    }

    @Test
    fun the_flag_takes_the_balance_out_of_the_totals_and_changes_nothing_else() {
        val s = store()
        val cash = AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t).id
        AddAccount(s)("Bank", AccountKind.BANK, egp("1500"), "o", LocalDate.of(2026, 12, 1), t)

        val before = s.readStored()
        assertEquals(egp("2000"), before.netWorth())
        assertEquals(egp("2000"), before.liquidCash())

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setExcluded(s, cash, true))

        val after = s.readStored()
        // One column moved: the account is otherwise the same account, and no event was posted,
        // reversed or rewritten to make the balance stop counting.
        assertEquals(before.accounts.getValue(cash).copy(excluded = true), after.accounts.getValue(cash))
        assertEquals(before.events.map { it.id }, after.events.map { it.id })
        assertEquals(egp("1500"), after.netWorth())
        assertEquals(egp("1500"), after.liquidCash())
        // The account row is the one place today that says the balance is out of the totals.
        assertTrue(AccountsViewBuilder.build(after, today = AS_OF).assets.first { it.id == cash }.excluded)

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setExcluded(s, cash, false))
        assertEquals(egp("2000"), s.readStored().netWorth())
        assertFalse(AccountsViewBuilder.build(s.readStored(), today = AS_OF).assets.first { it.id == cash }.excluded)
    }
}

/**
 * F-006 (D-047): the failure paths behind the exclusion control.
 *
 * A write and a read fail differently. The screen cannot tell them apart from the catch, so it asks
 * the store what is actually there and reports what it finds: a committed write is never reported
 * as "nothing was changed", and an unreadable store is not reported as a failure to save either.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class EditAccountExclusionFailureTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        return s
    }

    /** The store, with a write or a read made to fail the way a device can make it fail. */
    private class FlakyRepo(private val inner: LedgerStore) : LedgerRepository by inner {
        var failWrite = false
        var failNextRead = false

        override fun readStored(): Ledger {
            if (failNextRead) {
                failNextRead = false
                throw IllegalStateException("the store could not be read")
            }
            return inner.readStored()
        }

        override fun setAccountExcluded(accountId: String, excluded: Boolean) {
            if (failWrite) throw IllegalStateException("the store refused the write")
            inner.setAccountExcluded(accountId, excluded)
        }
    }

    @Test
    fun a_write_that_throws_leaves_the_flag_alone_and_the_screen_says_nothing_changed() {
        val s = store()
        val id = AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t).id
        val repo = FlakyRepo(s)
        repo.failWrite = true

        assertThrows(IllegalStateException::class.java) { EditAccountFlow.setExcluded(repo, id, true) }

        // The write did not land, the re-read can still see the truth, so the honest report is that
        // the flag did not change rather than that it is unknown.
        val stored = repo.readStored().accounts.getValue(id).excluded
        assertFalse(stored)
        assertEquals(EditAccountWriteReport.NOT_SAVED, EditAccountFlow.reportAfterFailedWrite(stored, true))
    }

    @Test
    fun a_write_that_commits_is_not_reported_as_nothing_changed_when_the_read_after_it_fails() {
        val s = store()
        val id = AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t).id
        val repo = FlakyRepo(s)

        // The write commits; the read the screen does next is the one that fails.
        EditAccountFlow.setExcluded(repo, id, true)
        repo.failNextRead = true
        assertThrows(IllegalStateException::class.java) { repo.readStored() }

        val stored = repo.readStored().accounts.getValue(id).excluded
        assertTrue(stored)
        // The flag is set and the store is readable again: the screen reports nothing, because
        // telling the user nothing changed would be false about a write that committed.
        assertEquals(EditAccountWriteReport.SAVED, EditAccountFlow.reportAfterFailedWrite(stored, true))
    }

    @Test
    fun a_write_whose_outcome_cannot_be_read_back_is_reported_as_unconfirmed_not_as_unchanged() {
        assertEquals(
            EditAccountWriteReport.UNCONFIRMED,
            EditAccountFlow.reportAfterFailedWrite(null, true),
        )
    }
}
