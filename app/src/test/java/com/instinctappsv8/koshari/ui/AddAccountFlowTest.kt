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
    ) = AddAccountFlow.submit(
        repo = s, name = name, kind = kind, openingBalanceText = opening,
        creditLimitText = limit, statementDayText = statementDay, dueDayText = dueDay,
        today = today, createdAt = t,
    )

    @Test
    fun an_opening_balance_is_posted_against_one_opening_category() {
        val s = store()
        val outcome = submit(s, opening = "10,000.00")
        assertTrue(outcome is AddAccountOutcome.Created)
        val created = (outcome as AddAccountOutcome.Created).account
        assertEquals("CIB", created.name)
        assertEquals(AccountKind.BANK, created.kind)

        val ledger = s.load()
        assertEquals(egp("10000"), ledger.balanceOf(created.id))
        assertEquals(1, ledger.categories.values.count { it.kind == CategoryKind.OPENING_BALANCE })

        // A second account reuses the same opening category rather than creating another.
        submit(s, name = "Cash", kind = AccountKind.CASH, opening = "500")
        val after = s.load()
        assertEquals(1, after.categories.values.count { it.kind == CategoryKind.OPENING_BALANCE })
        val cash = after.accounts.values.first { it.name == "Cash" }
        assertEquals(egp("500"), after.balanceOf(cash.id))
    }

    @Test
    fun a_blank_opening_balance_means_zero_and_posts_nothing() {
        val s = store()
        val outcome = submit(s)
        assertTrue(outcome is AddAccountOutcome.Created)
        val id = (outcome as AddAccountOutcome.Created).account.id
        assertEquals(egp("0"), s.load().balanceOf(id))
        assertEquals(0, s.load().events.size)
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

        assertTrue(s.load().accounts.isEmpty())
        assertTrue(s.load().categories.isEmpty())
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
        val opening = s.load().categories.values.single { it.kind == CategoryKind.OPENING_BALANCE }
        assertEquals("رصيد افتتاحي", opening.name)

        // A second account reuses that category rather than adding another one.
        val second = AddAccountFlow.submit(
            repo = s, name = "Cash", kind = AccountKind.CASH, openingBalanceText = "50",
            creditLimitText = "", statementDayText = "", dueDayText = "",
            today = today, createdAt = t, openingCategoryName = "Opening balance",
        )
        assertTrue(second is AddAccountOutcome.Created)
        assertEquals(1, s.load().categories.values.count { it.kind == CategoryKind.OPENING_BALANCE })
        assertEquals("رصيد افتتاحي", s.load().categories.values.single { it.kind == CategoryKind.OPENING_BALANCE }.name)
    }
}
