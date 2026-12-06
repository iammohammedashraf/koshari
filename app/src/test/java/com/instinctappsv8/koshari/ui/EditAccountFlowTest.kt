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
