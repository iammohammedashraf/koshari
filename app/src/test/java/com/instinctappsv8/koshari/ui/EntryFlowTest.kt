package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.spendingReport
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-020's validation and posting, the part a screen cannot get wrong because it does not decide it.
 *
 * What is asserted here is what the user would otherwise find out by losing an entry: an amount that
 * is not a number, an amount of zero, an archived account, a category of the wrong kind, and a note
 * too long to be a note. The happy paths check that an expense and an income land as themselves.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class EntryFlowTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 5)
    private val at: Instant = Instant.parse("2026-12-05T18:00:00Z")

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private class Fixture(val store: LedgerStore, val cashId: String, val salaryId: String, val foodId: String)

    private fun fixture(): Fixture {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("s", "Salary", CategoryKind.INCOME),
            ),
        )
        val cash = AddAccount(store)("Cash", AccountKind.CASH, egp("1000.00"), "o", LocalDate.of(2026, 6, 1), at)
        return Fixture(store, cash.id, "s", "f")
    }

    private fun form(
        fx: Fixture,
        kind: EntryKind = EntryKind.EXPENSE,
        amount: String = "120.00",
        accountId: String? = null,
        categoryId: String? = null,
        note: String = "",
    ) = EntryForm(
        kind = kind,
        amountText = amount,
        accountId = accountId ?: fx.cashId,
        categoryId = categoryId ?: if (kind == EntryKind.EXPENSE) fx.foodId else fx.salaryId,
        date = today,
        note = note,
    )

    @Test fun `an expense posts as an expense on the day the user chose`() {
        val fx = fixture()
        val outcome = EntryFlow.submit(fx.store, form(fx, amount = "120.00", note = "  lunch  "), at)
        assertTrue(outcome is EntryOutcome.Posted)
        val event = (outcome as EntryOutcome.Posted).event
        assertEquals(EventKind.EXPENSE, event.kind)
        assertEquals(today, event.effectiveDate)
        assertEquals("lunch", event.note)
        val report = fx.store.load().spendingReport(ReportPeriod.ofMonth(java.time.YearMonth.of(2026, 12)))
        assertEquals(egp("120.00"), report.spending)
        assertEquals(egp("0.00"), report.income)
    }

    @Test fun `an income posts as income and is not spending`() {
        val fx = fixture()
        val outcome = EntryFlow.submit(fx.store, form(fx, kind = EntryKind.INCOME, amount = "5000.00"), at)
        assertTrue(outcome is EntryOutcome.Posted)
        val report = fx.store.load().spendingReport(ReportPeriod.ofMonth(java.time.YearMonth.of(2026, 12)))
        assertEquals(egp("5000.00"), report.income)
        assertEquals(egp("0.00"), report.spending)
    }

    @Test fun `an amount that is not a number is refused rather than read as something else`() {
        val fx = fixture()
        val ledger = fx.store.load()
        for (text in listOf("", "  ", "abc", "1,2,3", "12.3.4", "12,00")) {
            assertEquals("for '$text'", listOf(EntryError.AMOUNT_INVALID), EntryFlow.validate(form(fx, amount = text), ledger))
        }
    }

    @Test fun `zero and negative amounts are refused because an amount is a magnitude`() {
        val fx = fixture()
        val ledger = fx.store.load()
        for (text in listOf("0", "0.00", "-50.00")) {
            assertEquals("for '$text'", listOf(EntryError.AMOUNT_NOT_POSITIVE), EntryFlow.validate(form(fx, amount = text), ledger))
        }
    }

    @Test fun `Arabic digits and grouped amounts are the same number as the ones typed in English`() {
        val fx = fixture()
        val ledger = fx.store.load()
        assertEquals(emptyList<EntryError>(), EntryFlow.validate(form(fx, amount = "١٢٠٠"), ledger))
        assertEquals(egp("1200.00"), EntryFlow.parseAmount("١٢٠٠"))
        assertEquals(egp("1200.50"), EntryFlow.parseAmount("1,200.50"))
    }

    @Test fun `an archived account is refused with its own reason, not a generic one`() {
        val fx = fixture()
        fx.store.setAccountArchived(fx.cashId, true)
        val ledger = fx.store.load()
        assertEquals(listOf(EntryError.ACCOUNT_ARCHIVED), EntryFlow.validate(form(fx), ledger))
        assertTrue(EntryFlow.selectableAccounts(ledger).none { it.id == fx.cashId })
    }

    @Test fun `a missing account and a missing category are separate reasons`() {
        val fx = fixture()
        val ledger = fx.store.load()
        assertEquals(
            listOf(EntryError.ACCOUNT_MISSING),
            EntryFlow.validate(form(fx).copy(accountId = null), ledger),
        )
        assertEquals(
            listOf(EntryError.CATEGORY_MISSING),
            EntryFlow.validate(form(fx).copy(categoryId = null), ledger),
        )
    }

    @Test fun `a category of the wrong kind is refused, so income cannot hide in an expense`() {
        val fx = fixture()
        val ledger = fx.store.load()
        assertEquals(
            listOf(EntryError.CATEGORY_WRONG_KIND),
            EntryFlow.validate(form(fx, categoryId = fx.salaryId), ledger),
        )
        assertEquals(
            listOf(EntryError.CATEGORY_WRONG_KIND),
            EntryFlow.validate(form(fx, kind = EntryKind.INCOME, categoryId = fx.foodId), ledger),
        )
    }

    @Test fun `every reason is reported at once and in a fixed order`() {
        val fx = fixture()
        val ledger = fx.store.load()
        val broken = EntryForm(
            kind = EntryKind.EXPENSE,
            amountText = "abc",
            accountId = null,
            categoryId = null,
            date = today,
            note = "x".repeat(EntryFlow.NOTE_MAX_LENGTH + 1),
        )
        assertEquals(
            listOf(
                EntryError.AMOUNT_INVALID,
                EntryError.ACCOUNT_MISSING,
                EntryError.CATEGORY_MISSING,
                EntryError.NOTE_TOO_LONG,
            ),
            EntryFlow.validate(broken, ledger),
        )
    }

    @Test fun `a note at the limit is allowed and one character more is not`() {
        val fx = fixture()
        val ledger = fx.store.load()
        val atLimit = "x".repeat(EntryFlow.NOTE_MAX_LENGTH)
        assertEquals(emptyList<EntryError>(), EntryFlow.validate(form(fx, note = atLimit), ledger))
        assertEquals(
            listOf(EntryError.NOTE_TOO_LONG),
            EntryFlow.validate(form(fx, note = atLimit + "x"), ledger),
        )
    }

    @Test fun `the category list offers only the kind the entry needs`() {
        val fx = fixture()
        val ledger = fx.store.load()
        assertEquals(listOf("Food"), EntryFlow.selectableCategories(ledger, EntryKind.EXPENSE).map { it.name })
        assertEquals(listOf("Salary"), EntryFlow.selectableCategories(ledger, EntryKind.INCOME).map { it.name })
    }

    @Test fun `a refused entry writes nothing`() {
        val fx = fixture()
        val before = fx.store.load().events.size
        val outcome = EntryFlow.submit(fx.store, form(fx, amount = "0"), at)
        assertTrue(outcome is EntryOutcome.Refused)
        assertEquals(before, fx.store.load().events.size)
    }
}
