package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddCardPurchase
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.ArchiveAccount
import com.instinctappsv8.koshari.domain.SetAccountExcluded
import com.instinctappsv8.koshari.domain.SettleCard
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
 * F-001 account list as the screen reads it: assets and liabilities kept apart, a card shown as
 * what is owed, a card in credit shown as a credit, and archived accounts out of the list unless
 * the user asks for them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AccountsViewBuilderTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        return s
    }

    @Test
    fun assets_and_liabilities_are_listed_apart_with_their_own_meaning() {
        val s = store()
        AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        AddAccount(s)("Cash", AccountKind.CASH, egp("500"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(s)(
            "Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )
        AddCardPurchase(s)(card.id, "f", egp("3312.75"), LocalDate.of(2027, 1, 10), t)

        val view = AccountsViewBuilder.build(s.load())
        assertEquals(listOf("Cash", "CIB"), view.assets.map { it.name })
        assertEquals(listOf("Visa"), view.liabilities.map { it.name })
        assertEquals(egp("10000"), view.assets.first { it.name == "CIB" }.amount)
        assertEquals(egp("3312.75"), view.liabilities.single().amount)
        assertFalse(view.liabilities.single().inCredit)
        assertFalse(view.isEmpty)
    }

    @Test
    fun a_card_in_credit_is_shown_as_a_credit_not_as_negative_money_owed() {
        val s = store()
        val bank = AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(s)(
            "Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )
        AddExpense(s)(card.id, "f", egp("1000"), LocalDate.of(2027, 1, 10), t)
        // Pay more than is owed: the card holds a credit.
        SettleCard(s)(card.id, bank.id, egp("1500"), LocalDate.of(2027, 1, 20), t.plusSeconds(5))

        val row = AccountsViewBuilder.build(s.load()).liabilities.single()
        assertTrue(row.inCredit)
        assertEquals(egp("500"), row.amount)
    }

    @Test
    fun a_card_opening_balance_is_what_is_owed_and_lands_negative() {
        val s = store()
        AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        // The field asks for the balance; on a card that means what is owed, 3,000.00.
        val card = AddAccount(s)(
            "Visa", AccountKind.CARD, egp("3000"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )

        val ledger = s.load()
        assertEquals(egp("-3000"), ledger.balanceOf(card.id))
        val row = AccountsViewBuilder.build(ledger).liabilities.single()
        assertFalse("a card that owes money is not in credit", row.inCredit)
        assertEquals(egp("3000"), row.amount)
        // 10,000.00 of cash less the 3,000.00 owed, not plus it.
        assertEquals(egp("7000"), ledger.netWorth())
    }

    @Test
    fun archived_accounts_are_hidden_until_asked_for_and_tagged_when_shown() {
        val s = store()
        AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val old = AddAccount(s)("Old wallet", AccountKind.WALLET, egp("0"), "o", LocalDate.of(2026, 12, 1), t)
        ArchiveAccount(s)(old.id)

        val hidden = AccountsViewBuilder.build(s.load())
        assertEquals(listOf("CIB"), hidden.assets.map { it.name })
        assertFalse(hidden.assets.any { it.archived })

        val shown = AccountsViewBuilder.build(s.load(), includeArchived = true)
        assertEquals(listOf("CIB", "Old wallet"), shown.assets.map { it.name })
        assertTrue(shown.assets.first { it.name == "Old wallet" }.archived)
    }

    @Test
    fun an_empty_ledger_is_an_empty_list_not_an_error() {
        val s = store()
        val view = AccountsViewBuilder.build(s.load())
        assertTrue(view.isEmpty)
        assertEquals(emptyList<AccountRow>(), view.assets)
        assertEquals(emptyList<AccountRow>(), view.liabilities)
    }
}

/**
 * F-006 (D-047): an excluded account stays in the list, keeps its balance and says on its own row
 * that the balance is not in the totals.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AccountsViewExcludedRowTest {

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
    fun an_excluded_account_stays_in_the_list_with_its_balance_and_is_marked() {
        val s = store()
        val bank = AddAccount(s)("CIB", AccountKind.BANK, egp("1000"), "o", LocalDate.of(2026, 12, 1), t).id
        SetAccountExcluded(s)(bank, true)

        val view = AccountsViewBuilder.build(s.load())
        val row = view.assets.single { it.id == bank }

        assertTrue(row.excluded)
        assertFalse(row.archived)
        assertEquals("the row still shows the account's own balance", egp("1000"), row.amount)
        assertFalse(AccountsViewBuilder.build(s.load()).assets.isEmpty())
    }
}
