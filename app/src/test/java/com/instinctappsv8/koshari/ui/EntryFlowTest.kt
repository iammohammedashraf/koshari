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
import com.instinctappsv8.koshari.ledger.SplitPart
import com.instinctappsv8.koshari.ledger.postSplitExpense
import com.instinctappsv8.koshari.ledger.ReportPeriod
import com.instinctappsv8.koshari.ledger.categoryTotalsWithRollup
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
        val report = fx.store.readStored().spendingReport(ReportPeriod.ofMonth(java.time.YearMonth.of(2026, 12)))
        assertEquals(egp("120.00"), report.spending)
        assertEquals(egp("0.00"), report.income)
    }

    @Test fun `an income posts as income and is not spending`() {
        val fx = fixture()
        val outcome = EntryFlow.submit(fx.store, form(fx, kind = EntryKind.INCOME, amount = "5000.00"), at)
        assertTrue(outcome is EntryOutcome.Posted)
        val report = fx.store.readStored().spendingReport(ReportPeriod.ofMonth(java.time.YearMonth.of(2026, 12)))
        assertEquals(egp("5000.00"), report.income)
        assertEquals(egp("0.00"), report.spending)
    }

    @Test fun `an amount that is not a number is refused rather than read as something else`() {
        val fx = fixture()
        val ledger = fx.store.readStored()
        for (text in listOf("", "  ", "abc", "1,2,3", "12.3.4", "12,00")) {
            assertEquals("for '$text'", listOf(EntryError.AMOUNT_INVALID), EntryFlow.validate(form(fx, amount = text), ledger))
        }
    }

    @Test fun `zero and negative amounts are refused because an amount is a magnitude`() {
        val fx = fixture()
        val ledger = fx.store.readStored()
        for (text in listOf("0", "0.00", "-50.00")) {
            assertEquals("for '$text'", listOf(EntryError.AMOUNT_NOT_POSITIVE), EntryFlow.validate(form(fx, amount = text), ledger))
        }
    }

    @Test fun `Arabic digits and grouped amounts are the same number as the ones typed in English`() {
        val fx = fixture()
        val ledger = fx.store.readStored()
        assertEquals(emptyList<EntryError>(), EntryFlow.validate(form(fx, amount = "١٢٠٠"), ledger))
        assertEquals(egp("1200.00"), EntryFlow.parseAmount("١٢٠٠"))
        assertEquals(egp("1200.50"), EntryFlow.parseAmount("1,200.50"))
    }

    @Test fun `an archived account is refused with its own reason, not a generic one`() {
        val fx = fixture()
        fx.store.setAccountArchived(fx.cashId, true)
        val ledger = fx.store.readStored()
        assertEquals(listOf(EntryError.ACCOUNT_ARCHIVED), EntryFlow.validate(form(fx), ledger))
        assertTrue(EntryFlow.selectableAccounts(ledger).none { it.id == fx.cashId })
    }

    @Test fun `a missing account and a missing category are separate reasons`() {
        val fx = fixture()
        val ledger = fx.store.readStored()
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
        val ledger = fx.store.readStored()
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
        val ledger = fx.store.readStored()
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
        val ledger = fx.store.readStored()
        val atLimit = "x".repeat(EntryFlow.NOTE_MAX_LENGTH)
        assertEquals(emptyList<EntryError>(), EntryFlow.validate(form(fx, note = atLimit), ledger))
        assertEquals(
            listOf(EntryError.NOTE_TOO_LONG),
            EntryFlow.validate(form(fx, note = atLimit + "x"), ledger),
        )
    }

    @Test fun `the category list offers only the kind the entry needs`() {
        val fx = fixture()
        val ledger = fx.store.readStored()
        assertEquals(listOf("Food"), EntryFlow.selectableCategories(ledger, EntryKind.EXPENSE).map { it.name })
        assertEquals(listOf("Salary"), EntryFlow.selectableCategories(ledger, EntryKind.INCOME).map { it.name })
    }

    @Test fun `the picker keeps each leaf under its parent when sibling orders overlap`() {
        val fx = fixture()
        // Food (top order 1) keeps its leaves; Travel (top order 0) sits before it. The leaves carry
        // orders that are lower than their parent's, which is what a flat sort tripped over
        // (issue 304, finding 4915993925).
        fx.store.saveCategories(
            listOf(
                // Food keeps order 1 so Travel (order 0) reads before it, which is what makes the
                // flat sort's mistake visible: Food's leaf carries order 0 and jumped ahead.
                Category("f", "Food", CategoryKind.EXPENSE, sortOrder = 1),
                Category("travel", "Travel", CategoryKind.EXPENSE, sortOrder = 0),
                Category("flights", "Flights", CategoryKind.EXPENSE, parentId = "travel", sortOrder = 0),
                Category("dining", "Dining", CategoryKind.EXPENSE, parentId = "f", sortOrder = 0),
            ),
        )

        val offered = EntryFlow.selectableCategories(fx.store.readStored(), EntryKind.EXPENSE).map { it.id }
        // Both parents are containers, so neither is offered; their leaves keep their parents'
        // places, which is the order the user sees in the category screen.
        assertEquals(listOf("flights", "dining"), offered)
    }

    @Test fun `a refused entry writes nothing`() {
        val fx = fixture()
        val before = fx.store.readStored().events.size
        val outcome = EntryFlow.submit(fx.store, form(fx, amount = "0"), at)
        assertTrue(outcome is EntryOutcome.Refused)
        assertEquals(before, fx.store.readStored().events.size)
    }

    // ---------------------------------------------------------------------------------------
    // D-030: a category can be created from the entry form, and only that.
    // ---------------------------------------------------------------------------------------

    /** A ledger with an account and no categories at all, which is what a fresh install has. */
    private fun emptyStore(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        AddAccount(store)("Cash", AccountKind.CASH, egp("0.00"), "o", LocalDate.of(2026, 6, 1), at)
        return store
    }

    @Test fun `a category created for an expense counts as spending`() {
        val fx = fixture()
        val created = requireNotNull(EntryFlow.createCategory(fx.store, "  Coffee  ", EntryKind.EXPENSE))
        assertEquals(CategoryKind.EXPENSE, created.kind)
        assertEquals("Coffee", created.name)
        assertTrue(created.countsAsSpending)
    }

    @Test fun `a category created for income does not count as spending`() {
        val fx = fixture()
        val created = requireNotNull(EntryFlow.createCategory(fx.store, "Refund", EntryKind.INCOME))
        assertEquals(CategoryKind.INCOME, created.kind)
        // AddCategory defaults countsAsSpending to true; the entry form must pass it, not inherit it.
        assertEquals(false, created.countsAsSpending)
    }

    @Test fun `a blank category name creates nothing`() {
        val fx = fixture()
        val before = fx.store.readStored().categories.size
        assertEquals(null, EntryFlow.createCategory(fx.store, "   ", EntryKind.EXPENSE))
        assertEquals(before, fx.store.readStored().categories.size)
    }

    @Test fun `on a fresh install the form has no category, and the one it creates posts the entry`() {
        val store = emptyStore()
        val ledger = store.readStored()
        assertEquals(emptyList<Category>(), EntryFlow.selectableCategories(ledger, EntryKind.EXPENSE))
        val draft = EntryForm(
            kind = EntryKind.EXPENSE,
            amountText = "35.00",
            accountId = EntryFlow.defaultAccount(ledger, null),
            categoryId = null,
            date = today,
        )
        assertEquals(listOf(EntryError.CATEGORY_MISSING), EntryFlow.validate(draft, ledger))

        val created = requireNotNull(EntryFlow.createCategory(store, "Food", EntryKind.EXPENSE))
        val after = store.readStored()
        assertEquals(emptyList<EntryError>(), EntryFlow.validate(draft.copy(categoryId = created.id), after))
        val outcome = EntryFlow.submit(store, draft.copy(categoryId = created.id), at)
        assertTrue(outcome is EntryOutcome.Posted)
        assertEquals(
            created.id,
            (outcome as EntryOutcome.Posted).event.legs.mapNotNull { it.categoryId }.single(),
        )
        assertEquals(
            egp("35.00"),
            store.readStored().spendingReport(ReportPeriod.ofMonth(java.time.YearMonth.of(2026, 12))).spending,
        )
    }

    @Test fun `creating a category posts nothing and leaves every balance alone`() {
        val fx = fixture()
        val before = fx.store.readStored()
        EntryFlow.createCategory(fx.store, "Coffee", EntryKind.EXPENSE)
        val after = fx.store.readStored()
        assertEquals(before.events.size, after.events.size)
        assertEquals(
            before.accounts.keys.map { before.balanceOf(it) },
            after.accounts.keys.map { after.balanceOf(it) },
        )
    }

    @Test fun `the form starts on the account the last entry used`() {
        val fx = fixture()
        val bank = AddAccount(fx.store)("Bank", AccountKind.BANK, egp("0.00"), "o", LocalDate.of(2026, 6, 1), at)
        val ledger = fx.store.readStored()
        assertEquals(bank.id, EntryFlow.defaultAccount(ledger, bank.id))
        // No last-used account yet, or one that no longer exists: the first live account, in the
        // order the account list shows them.
        assertEquals(bank.id, EntryFlow.defaultAccount(ledger, null))
        assertEquals(bank.id, EntryFlow.defaultAccount(ledger, "gone"))
    }

    @Test fun `a last used account that was archived since falls back to one that can post`() {
        val fx = fixture()
        val bank = AddAccount(fx.store)("Bank", AccountKind.BANK, egp("0.00"), "o", LocalDate.of(2026, 6, 1), at)
        fx.store.setAccountArchived(bank.id, true)
        val ledger = fx.store.readStored()
        assertEquals(fx.cashId, EntryFlow.defaultAccount(ledger, bank.id))
        assertTrue(EntryFlow.selectableAccounts(ledger).none { it.id == bank.id })
    }

    @Test fun `an entry may be dated in the future`() {
        val fx = fixture()
        val later = today.plusDays(9)
        val outcome = EntryFlow.submit(fx.store, form(fx).copy(date = later), at)
        assertTrue(outcome is EntryOutcome.Posted)
        assertEquals(later, (outcome as EntryOutcome.Posted).event.effectiveDate)
    }

    @Test fun `an entry to a category created from the form keeps the ledger invariants`() {
        val fx = fixture()
        val created = requireNotNull(EntryFlow.createCategory(fx.store, "Coffee", EntryKind.EXPENSE))
        val before = fx.store.readStored()
        val outcome = EntryFlow.submit(fx.store, form(fx, amount = "40.00").copy(categoryId = created.id), at)
        assertTrue(outcome is EntryOutcome.Posted)
        val after = fx.store.readStored()
        // One event, one expense leg against the new category, and the account down by exactly the amount.
        assertEquals(before.events.size + 1, after.events.size)
        assertEquals(before.balanceOf(fx.cashId) - egp("40.00"), after.balanceOf(fx.cashId))
        assertEquals(
            created.id,
            after.events.last().legs.mapNotNull { it.categoryId }.single(),
        )
    }

    @Test
    fun `F-028 a repeated draft is flagged, and the ledger would still accept it`() {
        val fx = fixture()
        val first = EntryFlow.submit(fx.store, form(fx, amount = "45.00"), at)
        assertTrue(first is EntryOutcome.Posted)

        val ledger = fx.store.readStored()
        val flagged = EntryFlow.possibleDuplicates(ledger, form(fx, amount = "45.00"))
        assertEquals(1, flagged.size)
        assertEquals("45.00", EntryFlow.duplicateAmount(flagged.single(), fx.cashId).format())

        // A warning is not a rule: the same draft posts a second time, which is what the second tap
        // on "Save anyway" does.
        assertTrue(EntryFlow.submit(fx.store, form(fx, amount = "45.00"), at) is EntryOutcome.Posted)
    }

    @Test
    fun `F-028 the warning shows the share that matched, not the whole split`() {
        val fx = fixture()
        val bank = AddAccount(fx.store)("Bank", AccountKind.BANK, egp("500.00"), "o", LocalDate.of(2026, 6, 1), at)
        val ledger = fx.store.readStored()
        val from = ledger.events.size - 1
        // One 200.00 expense paid 120.00 from cash and 80.00 from the bank, all of it against Food.
        // A 120.00 draft on cash matches the cash share and nothing else, so 120.00 is the figure
        // the warning has to show; the category legs total 200.00 (issue 204).
        ledger.postSplitExpense(
            accountParts = listOf(SplitPart(fx.cashId, egp("120.00")), SplitPart(bank.id, egp("80.00"))),
            categoryParts = listOf(SplitPart(fx.foodId, egp("200.00"))),
            date = today,
            createdAt = at,
        )
        fx.store.savePosting(ledger, from)

        val flagged = EntryFlow.possibleDuplicates(fx.store.readStored(), form(fx, amount = "120.00"))
        assertEquals(1, flagged.size)
        assertEquals(
            "the warning must show the cash share that matched, not the 200.00 the categories total",
            "120.00",
            EntryFlow.duplicateAmount(flagged.single(), fx.cashId).format(),
        )
    }

    @Test
    fun `F-028 nothing is flagged for an unfinished draft, another amount, or the other kind`() {
        val fx = fixture()
        assertTrue(EntryFlow.submit(fx.store, form(fx, amount = "45.00"), at) is EntryOutcome.Posted)
        val ledger = fx.store.readStored()

        assertTrue(EntryFlow.possibleDuplicates(ledger, form(fx, amount = "")).isEmpty())
        assertTrue(EntryFlow.possibleDuplicates(ledger, form(fx, amount = "45.01")).isEmpty())
        assertTrue(EntryFlow.possibleDuplicates(ledger, form(fx, kind = EntryKind.INCOME, amount = "45.00")).isEmpty())
        assertTrue(EntryFlow.possibleDuplicates(ledger, form(fx, accountId = "missing", amount = "45.00")).isEmpty())
    }

    @Test fun `a category with children is a container and refuses an entry, a leaf accepts one`() {
        val fx = fixture()
        // F-040 (Owner, 16:50): the rule is on having children, not on depth.
        fx.store.saveCategories(listOf(Category("cafe", "Cafe", CategoryKind.EXPENSE, parentId = "f")))

        val intoContainer = EntryFlow.validate(form(fx, categoryId = "f"), fx.store.readStored())
        assertTrue(
            "a container must refuse the entry",
            intoContainer.contains(EntryError.CATEGORY_IS_CONTAINER),
        )
        // The container is not offered as a choice either, so the refusal is not the only guard.
        val offered = EntryFlow.selectableCategories(fx.store.readStored(), EntryKind.EXPENSE).map { it.id }
        assertTrue("a container must not be offered", "f" !in offered)
        assertTrue("its leaf child is offered", "cafe" in offered)

        val intoLeaf = EntryFlow.validate(form(fx, categoryId = "cafe"), fx.store.readStored())
        assertTrue("a leaf accepts the entry", intoLeaf.isEmpty())

        // And it posts: the rule is a gate on the form, not a hole in the ledger.
        val outcome = EntryFlow.submit(fx.store, form(fx, categoryId = "cafe", amount = "30.00"), at)
        assertTrue(outcome is EntryOutcome.Posted)
        val totals = fx.store.readStored().categoryTotalsWithRollup(ReportPeriod.ofMonth(java.time.YearMonth.of(2026, 12)))
        assertEquals("the folder's figure is what sits under it", egp("30.00"), totals["f"])
        assertEquals(egp("30.00"), totals["cafe"])
    }
}
