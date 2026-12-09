package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        val before = s.load().accounts.getValue(id)

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.rename(s, id, "  Visa Platinum  "))

        val after = s.load().accounts.getValue(id)
        assertEquals("Visa Platinum", after.name)
        assertEquals(before.copy(name = "Visa Platinum"), after)
    }

    @Test
    fun a_blank_name_is_refused_and_the_old_one_stays() {
        val s = store()
        val id = seeded(s)

        assertEquals(listOf(EditAccountError.NAME_BLANK), EditAccountFlow.rename(s, id, "   "))
        assertEquals("Visa", s.load().accounts.getValue(id).name)

        val long = "x".repeat(EditAccountFlow.NAME_MAX_LENGTH + 1)
        assertEquals(listOf(EditAccountError.NAME_TOO_LONG), EditAccountFlow.rename(s, id, long))
        assertEquals("Visa", s.load().accounts.getValue(id).name)
    }

    @Test
    fun renaming_to_the_same_name_is_a_no_op_not_an_error() {
        val s = store()
        val id = seeded(s)
        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.rename(s, id, "Visa"))
        assertEquals("Visa", s.load().accounts.getValue(id).name)
    }

    @Test
    fun archive_leaves_the_list_the_user_works_in_and_restore_brings_it_back() {
        val s = store()
        val id = seeded(s)
        val cash = AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t).id

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setArchived(s, id, true))
        assertTrue(s.load().accounts.getValue(id).archived)

        // Gone from the working list, still there when archived accounts are asked for, and its
        // balance and history are untouched: archive hides an account, it does not close it.
        val shown = AccountsViewBuilder.build(s.load())
        assertFalse(shown.assets.any { it.id == id } || shown.liabilities.any { it.id == id })
        val withArchived = AccountsViewBuilder.build(s.load(), includeArchived = true)
        assertTrue(withArchived.liabilities.any { it.id == id })
        assertEquals(egp("500"), s.load().balanceOf(cash))
        assertEquals("Visa", s.load().accounts.getValue(id).name)

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setArchived(s, id, false))
        assertFalse(s.load().accounts.getValue(id).archived)
        assertTrue(AccountsViewBuilder.build(s.load()).liabilities.any { it.id == id })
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
        val eventsBefore = s.load().events.size
        val balanceBefore = s.load().balanceOf(bank)

        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setDebitCard(s, bank, "Salary card", "4242"))
        assertEquals("Salary card", s.load().accounts.getValue(bank).debitCard?.label)
        assertEquals("4242", s.load().accounts.getValue(bank).debitCard?.last4)
        assertEquals(balanceBefore, s.load().balanceOf(bank))
        assertEquals(eventsBefore, s.load().events.size)

        EditAccountFlow.removeDebitCard(s, bank)
        assertNull(s.load().accounts.getValue(bank).debitCard)
        assertEquals(balanceBefore, s.load().balanceOf(bank))
        assertEquals(eventsBefore, s.load().events.size)
        assertEquals("CIB", s.load().accounts.getValue(bank).name)
    }

    @Test
    fun a_card_label_is_optional_and_the_last_four_are_four_digits_or_none() {
        val s = store()
        val bank = AddAccount(s)("CIB", AccountKind.BANK, egp("0"), "o", LocalDate.of(2026, 12, 1), t).id

        // Both fields empty is a card with neither, which is a card all the same.
        assertEquals(emptyList<EditAccountError>(), EditAccountFlow.setDebitCard(s, bank, "   ", ""))
        assertNull(s.load().accounts.getValue(bank).debitCard?.label)
        assertNull(s.load().accounts.getValue(bank).debitCard?.last4)
        assertTrue(s.load().accounts.getValue(bank).debitCard != null)

        // A refused save writes nothing, so the card above is still the one stored. The card itself
        // is asserted, not only its fields: two absent fields would read the same whether the save
        // was refused or had quietly deleted the card.
        val cardBeforeRefusals = s.load().accounts.getValue(bank).debitCard
        assertEquals(
            listOf(EditAccountError.CARD_LAST4_INVALID),
            EditAccountFlow.setDebitCard(s, bank, "Card", "12"),
        )
        assertTrue(s.load().accounts.getValue(bank).debitCard != null, "the refused save left the card in place")
        assertEquals(cardBeforeRefusals, s.load().accounts.getValue(bank).debitCard)
        assertEquals(
            listOf(EditAccountError.CARD_LABEL_TOO_LONG),
            EditAccountFlow.setDebitCard(s, bank, "x".repeat(EditAccountFlow.CARD_LABEL_MAX_LENGTH + 1), ""),
        )
        assertTrue(s.load().accounts.getValue(bank).debitCard != null, "the refused save left the card in place")
        assertEquals(cardBeforeRefusals, s.load().accounts.getValue(bank).debitCard)
        assertNull(s.load().accounts.getValue(bank).debitCard?.last4)
        assertNull(s.load().accounts.getValue(bank).debitCard?.label)
    }
}
