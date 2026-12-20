package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-001 create an account as the screen drives it: the opening balance is a real event (P-02) that
 * posts against an opening-balance category, a card carries its cycle days and limit, and a refusal
 * creates nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AddAccountFlowTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")
    private val today = LocalDate.of(2027, 1, 1)

    private fun store(): LedgerStore = LedgerStore(
        Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build(),
    )

    private fun submit(
        s: LedgerStore,
        name: String = "CIB",
        kind: AccountKind = AccountKind.BANK,
        opening: String = "",
        limit: String = "",
        statementDay: String = "",
        dueDay: String = "",
        phone: String = "",
    ) = AddAccountFlow.submit(
        repo = s, name = name, kind = kind, openingBalanceText = opening,
        creditLimitText = limit, statementDayText = statementDay, dueDayText = dueDay,
        today = today, createdAt = t, phoneNumberText = phone,
    )

    @Test
    fun an_opening_balance_is_posted_against_one_opening_category() {
        val s = store()
        val outcome = submit(s, opening = "10,000.00")
        assertTrue(outcome is AddAccountOutcome.Created)
        val created = (outcome as AddAccountOutcome.Created).account
        assertEquals("CIB", created.name)
        assertEquals(AccountKind.BANK, created.kind)

        val ledger = s.readStored()
        assertEquals(egp("10000"), ledger.balanceOf(created.id))
        assertEquals(1, ledger.categories.values.count { it.kind == CategoryKind.OPENING_BALANCE })

        // A second account reuses the same opening category rather than creating another.
        submit(s, name = "Cash", kind = AccountKind.CASH, opening = "500")
        val after = s.readStored()
        assertEquals(1, after.categories.values.count { it.kind == CategoryKind.OPENING_BALANCE })
        val cash = after.accounts.values.first { it.name == "Cash" }
        assertEquals(egp("500"), after.balanceOf(cash.id))
    }

    /** F-005: a mobile wallet keeps the number the user typed, exactly as typed. */
    @Test
    fun a_wallet_keeps_its_phone_number() {
        val s = store()
        val outcome = submit(s, name = "Vodafone Cash", kind = AccountKind.WALLET, phone = " 0100 123 4567 ")
        assertTrue(outcome is AddAccountOutcome.Created)
        val id = (outcome as AddAccountOutcome.Created).account.id
        // Trimmed, not reformatted: a plain text field does not impose a shape on the number.
        assertEquals("0100 123 4567", s.readStored().accounts.getValue(id).phoneNumber)
    }

    /** A blank phone number is absent, and the number never becomes a posting. */
    @Test
    fun a_wallet_with_no_phone_number_stores_none() {
        val s = store()
        val outcome = submit(s, name = "Vodafone Cash", kind = AccountKind.WALLET, phone = "   ")
        val created = (outcome as AddAccountOutcome.Created).account
        assertNull(s.readStored().accounts.getValue(created.id).phoneNumber)
        assertTrue("a phone number posts nothing", s.readStored().events.isEmpty())
    }

    /**
     * The number belongs to a mobile wallet, so another kind does not carry one even when the caller
     * hands one over. The screen does not offer the field for those kinds; this is the logic half.
     */
    @Test
    fun a_bank_does_not_carry_a_phone_number() {
        val s = store()
        val outcome = submit(s, name = "CIB", kind = AccountKind.BANK, phone = "01001234567")
        val created = (outcome as AddAccountOutcome.Created).account
        assertNull(s.readStored().accounts.getValue(created.id).phoneNumber)
    }

    @Test
    fun a_blank_opening_balance_means_zero_and_posts_nothing() {
        val s = store()
        val outcome = submit(s)
        assertTrue(outcome is AddAccountOutcome.Created)
        val id = (outcome as AddAccountOutcome.Created).account.id
        assertEquals(egp("0"), s.readStored().balanceOf(id))
        assertEquals(0, s.readStored().events.size)
    }

    @Test
    fun a_card_needs_both_cycle_days_and_keeps_them() {
        val s = store()
        val halfCycle = submit(s, name = "Visa", kind = AccountKind.CARD, statementDay = "15")
        assertTrue(halfCycle is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.DAYS_INVALID, (halfCycle as AddAccountOutcome.Refused).error)

        val outOfRange = submit(s, name = "Visa", kind = AccountKind.CARD, statementDay = "32", dueDay = "5")
        assertTrue(outOfRange is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.DAYS_INVALID, (outOfRange as AddAccountOutcome.Refused).error)

        val good = submit(s, name = "Visa", kind = AccountKind.CARD, limit = "20000", statementDay = "15", dueDay = "5")
        assertTrue(good is AddAccountOutcome.Created)
        val card = (good as AddAccountOutcome.Created).account
        assertEquals(15, card.statementDay)
        assertEquals(5, card.dueDay)
        assertEquals(egp("20000"), card.creditLimit)
    }

    @Test
    fun a_blank_name_or_a_non_numeric_amount_creates_nothing() {
        val s = store()
        val noName = submit(s, name = "   ")
        assertTrue(noName is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.NAME_BLANK, (noName as AddAccountOutcome.Refused).error)
        val badAmount = submit(s, opening = "ten thousand")
        assertTrue(badAmount is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.AMOUNT_INVALID, (badAmount as AddAccountOutcome.Refused).error)
        val badLimit = submit(s, name = "Visa", kind = AccountKind.CARD, limit = "lots")
        assertTrue(badLimit is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.LIMIT_INVALID, (badLimit as AddAccountOutcome.Refused).error)

        assertTrue(s.readStored().accounts.isEmpty())
        assertTrue(s.readStored().categories.isEmpty())
    }

    @Test
    fun a_bank_account_has_no_cycle_days() {
        val s = store()
        val outcome = submit(s, name = "CIB", statementDay = "15", dueDay = "5")
        assertTrue(outcome is AddAccountOutcome.Created)
        val account = (outcome as AddAccountOutcome.Created).account
        assertNull(account.statementDay)
        assertNull(account.dueDay)
    }

    @Test
    fun the_opening_category_is_named_in_the_users_language_and_reused() {
        val s = store()
        val first = AddAccountFlow.submit(
            repo = s, name = "CIB", kind = AccountKind.BANK, openingBalanceText = "500",
            creditLimitText = "", statementDayText = "", dueDayText = "",
            today = today, createdAt = t, openingCategoryName = "رصيد افتتاحي",
        )
        assertTrue(first is AddAccountOutcome.Created)
        val opening = s.readStored().categories.values.single { it.kind == CategoryKind.OPENING_BALANCE }
        assertEquals("رصيد افتتاحي", opening.name)

        // A second account reuses that category rather than adding another one.
        val second = AddAccountFlow.submit(
            repo = s, name = "Cash", kind = AccountKind.CASH, openingBalanceText = "50",
            creditLimitText = "", statementDayText = "", dueDayText = "",
            today = today, createdAt = t, openingCategoryName = "Opening balance",
        )
        assertTrue(second is AddAccountOutcome.Created)
        assertEquals(1, s.readStored().categories.values.count { it.kind == CategoryKind.OPENING_BALANCE })
        assertEquals("رصيد افتتاحي", s.readStored().categories.values.single { it.kind == CategoryKind.OPENING_BALANCE }.name)
    }

    @Test
    fun a_zero_opening_balance_creates_no_category_and_no_event() {
        val s = store()
        val outcome = submit(s, name = "Cash", kind = AccountKind.CASH)
        assertTrue(outcome is AddAccountOutcome.Created)
        val ledger = s.readStored()
        assertEquals(1, ledger.accounts.size)
        assertTrue(ledger.categories.isEmpty())
        assertEquals(0, ledger.events.size)
    }

    @Test
    fun a_refused_submission_leaves_the_ledger_exactly_as_it_was() {
        val s = store()
        val before = s.readStored()
        val badDays = submit(s, name = "Visa", kind = AccountKind.CARD, statementDay = "15")
        assertTrue(badDays is AddAccountOutcome.Refused)
        val badLimit = submit(s, name = "Visa", kind = AccountKind.CARD, limit = "lots")
        assertTrue(badLimit is AddAccountOutcome.Refused)
        val after = s.readStored()
        assertEquals(before.accounts, after.accounts)
        assertEquals(before.categories, after.categories)
        assertEquals(before.events.size, after.events.size)
        assertTrue(after.accounts.isEmpty())
        assertTrue(after.categories.isEmpty())
    }

    @Test
    fun a_space_grouped_amount_is_accepted() {
        val s = store()
        val plain = submit(s, name = "CIB", opening = "10 000")
        assertTrue(plain is AddAccountOutcome.Created)
        val id = (plain as AddAccountOutcome.Created).account.id
        assertEquals(egp("10000"), s.readStored().balanceOf(id))

        val nbsp = submit(s, name = "Wallet", kind = AccountKind.WALLET, opening = "2\u00A0500")
        assertTrue(nbsp is AddAccountOutcome.Created)
        val walletId = (nbsp as AddAccountOutcome.Created).account.id
        assertEquals(egp("2500"), s.readStored().balanceOf(walletId))
    }

    @Test
    fun a_pay_later_account_keeps_its_cycle_days_and_takes_no_limit() {
        val s = store()
        val outcome = submit(
            s, name = "Valu", kind = AccountKind.PAYLATER,
            limit = "5000", statementDay = "20", dueDay = "10",
        )
        assertTrue(outcome is AddAccountOutcome.Created)
        val account = (outcome as AddAccountOutcome.Created).account
        assertEquals(20, account.statementDay)
        assertEquals(10, account.dueDay)
        assertNull(account.creditLimit)
    }

    @Test
    fun a_blank_name_is_refused_before_the_amount_is_read() {
        val s = store()
        val outcome = submit(s, name = "   ", opening = "not a number")
        assertTrue(outcome is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.NAME_BLANK, (outcome as AddAccountOutcome.Refused).error)
        assertTrue(s.readStored().accounts.isEmpty())
    }
}
