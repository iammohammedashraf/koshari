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
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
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
 * F-001 account list as the screen reads it: assets and liabilities kept apart, a card shown as
 * what is owed, a card in credit shown as a credit, and archived accounts out of the list unless
 * the user asks for them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AccountsViewBuilderTest {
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

        val view = AccountsViewBuilder.build(s.readStored(), today = AS_OF)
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

        val row = AccountsViewBuilder.build(s.readStored(), today = AS_OF).liabilities.single()
        assertTrue(row.inCredit)
        assertEquals(egp("500"), row.amount)
    }

    /**
     * D-080: a payment dated later is in the ledger but not in today's figure.
     *
     * Before this the row read the cached all-event balance, so recording a payment for next month
     * paid the card off on the list a month early, and the row disagreed with the available-credit
     * figure on the card's own page, which already read as of today.
     */
    @Test
    fun a_payment_dated_later_does_not_move_the_card_row_until_its_date() {
        val s = store()
        val bank = AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(s)(
            "Visa", AccountKind.CARD, egp("3000"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )
        SettleCard(s)(card.id, bank.id, egp("1000"), LocalDate.of(2027, 3, 1), t.plusSeconds(5))

        val ledger = s.readStored()
        // The ledger itself is untouched by D-080: the cache counts every posted event, and the
        // integrity check compares that same figure against its own rebuild.
        assertEquals(egp("-2000"), ledger.balanceOf(card.id))
        assertTrue("the cache and its rebuild still agree", ledger.integrityCheck().isEmpty())

        val today = AccountsViewBuilder.build(ledger, today = LocalDate.of(2027, 2, 1))
        assertEquals("the row shows what is owed today, not what will be owed", egp("3000"), today.liabilities.single().amount)
        // The other side of the same payment: the bank it comes out of. Without this the asset read
        // could go back to the all-event balance and every assertion here would still pass.
        assertEquals("the money is still in the bank today", egp("10000"), today.assets.single { it.id == bank.id }.amount)

        val onItsDate = AccountsViewBuilder.build(ledger, today = LocalDate.of(2027, 3, 1))
        assertEquals("from its effective date the payment counts", egp("2000"), onItsDate.liabilities.single().amount)
        assertEquals("and it has left the bank", egp("9000"), onItsDate.assets.single { it.id == bank.id }.amount)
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

        val ledger = s.readStored()
        assertEquals(egp("-3000"), ledger.balanceOf(card.id))
        val row = AccountsViewBuilder.build(ledger, today = AS_OF).liabilities.single()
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

        val hidden = AccountsViewBuilder.build(s.readStored(), today = AS_OF)
        assertEquals(listOf("CIB"), hidden.assets.map { it.name })
        assertFalse(hidden.assets.any { it.archived })

        val shown = AccountsViewBuilder.build(s.readStored(), includeArchived = true, today = AS_OF)
        assertEquals(listOf("CIB", "Old wallet"), shown.assets.map { it.name })
        assertTrue(shown.assets.first { it.name == "Old wallet" }.archived)
    }

    @Test
    fun an_empty_ledger_is_an_empty_list_not_an_error() {
        val s = store()
        val view = AccountsViewBuilder.build(s.readStored(), today = AS_OF)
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
    fun an_excluded_account_stays_in_the_list_with_its_balance_and_is_marked() {
        val s = store()
        val bank = AddAccount(s)("CIB", AccountKind.BANK, egp("1000"), "o", LocalDate.of(2026, 12, 1), t).id
        SetAccountExcluded(s)(bank, true)

        val view = AccountsViewBuilder.build(s.readStored(), today = AS_OF)
        val row = view.assets.single { it.id == bank }

        assertTrue(row.excluded)
        assertFalse(row.archived)
        assertEquals("the row still shows the account's own balance", egp("1000"), row.amount)
        assertFalse(AccountsViewBuilder.build(s.readStored(), today = AS_OF).assets.isEmpty())
    }

    /**
     * D-082: a liability whose owed amount cannot be represented keeps its row, with no number, and
     * the other rows are untouched. The signed minimum is the case the ruling names: the balance is
     * representable, and negating it to show what is owed is not.
     */
    @Test
    fun a_liability_at_the_signed_minimum_keeps_its_row_without_a_number() {
        val opening = Category("o-min", "Opening", CategoryKind.OPENING_BALANCE)
        val food = Category("f-min", "Food", CategoryKind.EXPENSE)
        val cash = Account("acc-cash-min", "Cash", AccountKind.CASH)
        val card = Account(
            "acc-card-min", "Visa", AccountKind.CARD,
            creditLimit = egp("10000"), statementDay = 25, dueDay = 10,
        )
        val l = Ledger(
            listOf(cash, card).associateBy { it.id },
            listOf(opening, food).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("500.00"), opening.id, LocalDate.of(2026, 12, 1), t)
        l.postExpense(card.id, food.id, Money.ofMinor(Long.MAX_VALUE, Currency.EGP), LocalDate.of(2026, 12, 5), t)
        l.postExpense(card.id, food.id, Money.ofMinor(1, Currency.EGP), LocalDate.of(2026, 12, 6), t)
        assertEquals(
            "the balance itself is representable; what cannot be shown is the owed amount",
            Money.ofMinor(Long.MIN_VALUE, Currency.EGP),
            l.balanceAsOf(card.id, AS_OF),
        )

        val view = AccountsViewBuilder.build(l, today = AS_OF)

        val row = view.liabilities.single()
        assertEquals("the row is still listed", "Visa", row.name)
        assertNull("no figure is shown rather than a substitute", row.amount)
        assertFalse("a row with no figure carries no owed-or-credit label", row.inCredit)
        assertEquals("the other rows keep their figures", egp("500.00"), view.assets.single().amount)
    }

}
