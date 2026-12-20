package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.ledger.AccountKind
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
 * Thousands separators are checked, not stripped (Director Entry 015).
 *
 * "1,2,3" is not 123. The parser used to remove every separator and save whatever digits it was
 * left with, so a mistyped amount became a different amount with no warning. The whole input is
 * now validated against the accepted syntax before any separator is removed, and a malformed one
 * takes the existing typed refusal: AMOUNT_INVALID for the opening balance, LIMIT_INVALID for the
 * credit limit. Both digit sets stay valid input and both are stored canonically (Entry 013).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class AmountGroupingTest {

    private fun store(): LedgerStore = LedgerStore(
        Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java)
            .allowMainThreadQueries().build(),
    )

    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun submit(
        store: LedgerStore,
        name: String = "CIB",
        kind: AccountKind = AccountKind.BANK,
        opening: String = "",
        limit: String = "",
    ) = AddAccountFlow.submit(
        repo = store,
        name = name,
        kind = kind,
        openingBalanceText = opening,
        creditLimitText = limit,
        statementDayText = "",
        dueDayText = "",
        today = LocalDate.of(2026, 12, 1),
        createdAt = Instant.parse("2027-01-01T08:00:00Z"),
    )

    /** The malformed shapes Entry 015 names, plus the ambiguous ones a keyboard can produce. */
    private val malformed = listOf(
        "1,2,3", "12,34", "1,,2", "1,23,456", ",1000", "1000,", "1 2 3", "1,000,00",
        "10 000,00", "1,000 00", "1.000.00", "1000.", ".50", "1,000.0,0",
        "1,000 000", "1 000,000", "1,000,000 000", "1  000", "1,000,,000",
    )

    private val wellFormed = listOf(
        "10000", "10,000", "10,000.00", "10 000.00", "10\u00A0000.00",
        "1,250.50", "0", "999", "1,000", "12,500.75", "1 250.50",
        "1,000,000", "1 000 000", "1,000,000.00", "1\u00A0000\u00A0000",
    )

    @Test
    fun malformed_grouping_is_not_a_number() {
        malformed.forEach { assertNull("expected a refusal for \"$it\"", AddAccountFlow.parseAmount(it)) }
    }

    @Test
    fun every_form_we_accepted_before_still_parses_to_the_same_amount() {
        wellFormed.forEach { assertTrue("expected \"$it\" to parse", AddAccountFlow.parseAmount(it) != null) }
        assertEquals(egp("10000"), AddAccountFlow.parseAmount("10,000.00"))
        assertEquals(egp("10000"), AddAccountFlow.parseAmount("10 000.00"))
        assertEquals(egp("10000"), AddAccountFlow.parseAmount("10\u00A0000.00"))
        assertEquals(egp("10000"), AddAccountFlow.parseAmount("10000"))
        assertEquals(egp("1250.50"), AddAccountFlow.parseAmount("1,250.50"))
        assertEquals(egp("1000"), AddAccountFlow.parseAmount("1,000"))
        assertEquals(egp("12500.75"), AddAccountFlow.parseAmount("12,500.75"))
        assertEquals(egp("1000000"), AddAccountFlow.parseAmount("1,000,000"))
        assertEquals(egp("1000000"), AddAccountFlow.parseAmount("1 000 000"))
        assertEquals(egp("1000000"), AddAccountFlow.parseAmount("1\u00A0000\u00A0000"))
        assertEquals(egp("1000000"), AddAccountFlow.parseAmount("1,000,000.00"))
    }

    @Test
    fun a_mistyped_opening_balance_is_AMOUNT_INVALID_and_writes_nothing() {
        val s = store()
        val outcome = submit(s, opening = "1,2,3")
        assertTrue("expected a refusal, got $outcome", outcome is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.AMOUNT_INVALID, (outcome as AddAccountOutcome.Refused).error)
        val after = s.readStored()
        assertTrue("no account may be created", after.accounts.isEmpty())
        assertTrue("no opening-balance category may be created", after.categories.isEmpty())
        assertTrue("no event may be posted", after.events.isEmpty())
    }

    @Test
    fun a_mistyped_credit_limit_is_LIMIT_INVALID_and_writes_nothing() {
        val s = store()
        val outcome = submit(s, name = "Visa", kind = AccountKind.CARD, limit = "1,2,3")
        assertTrue("expected a refusal, got $outcome", outcome is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.LIMIT_INVALID, (outcome as AddAccountOutcome.Refused).error)
        val after = s.readStored()
        assertTrue("no card may be created", after.accounts.isEmpty())
        assertTrue("no category may be created", after.categories.isEmpty())
        assertTrue("no event may be posted", after.events.isEmpty())
    }

    /**
     * The opening balance is read before the limit, so this checks the ordering: a valid opening
     * balance that would have created its category must still write nothing when the limit fails.
     */
    @Test
    fun a_refused_credit_limit_writes_nothing_even_with_a_valid_opening_balance() {
        val s = store()
        val outcome = submit(s, name = "Visa", kind = AccountKind.CARD, opening = "10,000.00", limit = "12,34")
        assertTrue("expected a refusal, got $outcome", outcome is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.LIMIT_INVALID, (outcome as AddAccountOutcome.Refused).error)
        val after = s.readStored()
        assertTrue(after.accounts.isEmpty())
        assertTrue(after.categories.isEmpty())
        assertTrue(after.events.isEmpty())
    }

    @Test
    fun a_well_grouped_opening_balance_still_creates_the_account() {
        val s = store()
        val outcome = submit(s, opening = "10,000.00")
        assertTrue("expected creation, got $outcome", outcome is AddAccountOutcome.Created)
        val id = (outcome as AddAccountOutcome.Created).account.id
        assertEquals(egp("10000"), s.readStored().balanceOf(id))
    }

    @Test
    fun a_well_grouped_credit_limit_still_creates_the_card() {
        val s = store()
        val outcome = submit(s, name = "Visa", kind = AccountKind.CARD, limit = "20,000")
        assertTrue("expected creation, got $outcome", outcome is AddAccountOutcome.Created)
        assertEquals(egp("20000"), (outcome as AddAccountOutcome.Created).account.creditLimit)
    }

    @Test
    fun all_ten_arabic_indic_digits_map_to_western() {
        assertEquals("0123456789", toWesternDigits("\u0660\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668\u0669"))
        assertEquals("0123456789", toWesternDigits("\u06F0\u06F1\u06F2\u06F3\u06F4\u06F5\u06F6\u06F7\u06F8\u06F9"))
    }

    @Test
    fun a_grouped_fractional_amount_parses_the_same_in_both_digit_sets() {
        val western = AddAccountFlow.parseAmount("12,500.75")
        val arabic = AddAccountFlow.parseAmount("\u0661\u0662\u066C\u0665\u0660\u0660\u066B\u0667\u0665")
        assertEquals(egp("12500.75"), western)
        assertEquals(western, arabic)
        assertEquals(egp("12500.75"), AddAccountFlow.parseAmount("\u0661\u0662 \u0665\u0660\u0660.\u0667\u0665"))
        assertEquals(egp("12500.75"), AddAccountFlow.parseAmount("\u06F1\u06F2,\u06F5\u06F0\u06F0.\u06F7\u06F5"))
    }

    @Test
    fun a_mistyped_grouping_in_arabic_digits_is_refused_the_same_way() {
        val s = store()
        val outcome = submit(s, opening = "\u0661\u066C\u0662\u066C\u0663")
        assertTrue("expected a refusal, got $outcome", outcome is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.AMOUNT_INVALID, (outcome as AddAccountOutcome.Refused).error)
        val after = s.readStored()
        assertTrue(after.accounts.isEmpty())
        assertTrue(after.categories.isEmpty())
        assertTrue(after.events.isEmpty())
    }

    @Test
    fun an_arabic_digit_amount_is_stored_canonically() {
        val s = store()
        val outcome = submit(s, opening = "\u0661\u0662\u066C\u0665\u0660\u0660\u066B\u0667\u0665")
        assertTrue("expected creation, got $outcome", outcome is AddAccountOutcome.Created)
        val id = (outcome as AddAccountOutcome.Created).account.id
        val stored = s.readStored().balanceOf(id)
        assertEquals(egp("12500.75"), stored)
        assertEquals("12,500.75", stored.format())
    }
}
