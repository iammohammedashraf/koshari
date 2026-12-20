package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddIncome
import com.instinctappsv8.koshari.domain.ReconcileAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-009 reconcile as the screen drives it, against P-19: the app holds 10,230.00, the bank says
 * 10,200.00, so exactly one adjustment of -30.00 is posted with the reason given, and the balance
 * afterwards is the figure the user counted.
 *
 * The other half of P-19 is the case people forget: when the figures already agree, nothing is
 * posted at all. A zero adjustment would be a transaction that did nothing, and the trail would
 * carry an event the user never made.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ReconcileFlowTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")
    private val day = LocalDate.of(2027, 1, 5)

    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val s = LedgerStore(db)
        s.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("adj", "Adjustment", CategoryKind.ADJUSTMENT),
                Category("f", "Food", CategoryKind.EXPENSE),
                Category("i", "Salary", CategoryKind.INCOME),
            ),
        )
        return s
    }

    private fun form(accountId: String?, real: String = "10,200.00", category: String? = "adj", reason: String = "Bank statement") =
        ReconcileForm(
            accountId = accountId,
            realBalanceText = real,
            reasonCategoryId = category,
            date = day,
            reason = reason,
        )

    @Test
    fun a_thirty_pound_difference_is_one_adjustment_and_the_counted_figure_sticks() {
        val s = store()
        val cib = AddAccount(s)("CIB", AccountKind.BANK, egp("10230"), "o", LocalDate.of(2026, 12, 1), t).id
        assertEquals(egp("10230"), s.readStored().balanceOf(cib))

        val outcome = ReconcileFlow.submit(s, form(cib), t)
        assertTrue(outcome is ReconcileOutcome.Adjusted)

        val ledger = s.readStored()
        assertEquals(egp("10200"), ledger.balanceOf(cib))

        // Exactly one adjustment, of -30.00, filed under the category and carrying the reason.
        val adjustments = ledger.events.filter { it.kind == EventKind.ADJUSTMENT }
        assertEquals(1, adjustments.size)
        val adjustment = adjustments.single()
        assertEquals("adj", adjustment.legs.first { it.categoryId != null }.categoryId)
        assertEquals(egp("-30"), adjustment.legs.first { it.accountId != null }.amount)
        assertEquals("Bank statement", adjustment.note)
        assertEquals(day, adjustment.effectiveDate)
    }

    @Test
    fun figures_that_already_agree_post_nothing() {
        val s = store()
        val cib = AddAccount(s)("CIB", AccountKind.BANK, egp("10230"), "o", LocalDate.of(2026, 12, 1), t).id
        val before = s.readStored().events.size

        val outcome = ReconcileFlow.submit(s, form(cib, real = "10,230.00"), t)
        assertTrue(outcome is ReconcileOutcome.Confirmed)

        val ledger = s.readStored()
        assertEquals(before, ledger.events.size)
        assertEquals(egp("10230"), ledger.balanceOf(cib))
        assertEquals(0, ledger.events.count { it.kind == EventKind.ADJUSTMENT })
    }

    @Test
    fun a_reason_is_required_because_an_unexplained_balance_change_is_what_the_trail_exists_to_stop() {
        val s = store()
        val cib = AddAccount(s)("CIB", AccountKind.BANK, egp("10230"), "o", LocalDate.of(2026, 12, 1), t).id
        val before = s.readStored().events.size

        val outcome = ReconcileFlow.submit(s, form(cib, reason = "   "), t)
        assertTrue(outcome is ReconcileOutcome.Refused)
        assertEquals(listOf(ReconcileError.REASON_BLANK), (outcome as ReconcileOutcome.Refused).errors)
        assertEquals(before, s.readStored().events.size)
    }

    @Test
    fun an_income_category_is_not_offered_and_is_refused_if_forced() {
        val s = store()
        val cib = AddAccount(s)("CIB", AccountKind.BANK, egp("10230"), "o", LocalDate.of(2026, 12, 1), t).id
        // Adjustment first, then expenses: an adjustment is what a difference usually is.
        assertEquals(listOf("adj", "f"), ReconcileFlow.reasonCategories(s.readStored()).map { it.id })

        val outcome = ReconcileFlow.submit(s, form(cib, category = "i"), t)
        assertTrue(outcome is ReconcileOutcome.Refused)
        assertEquals(listOf(ReconcileError.CATEGORY_MISSING), (outcome as ReconcileOutcome.Refused).errors)
    }

    @Test
    fun an_overdrawn_account_is_a_real_figure_not_an_error() {
        val s = store()
        val cib = AddAccount(s)("CIB", AccountKind.BANK, egp("10230"), "o", LocalDate.of(2026, 12, 1), t).id

        val outcome = ReconcileFlow.submit(s, form(cib, real = "-150.00"), t)
        assertTrue(outcome is ReconcileOutcome.Adjusted)
        assertEquals(egp("-150"), s.readStored().balanceOf(cib))
    }

    @Test
    fun a_missing_account_or_unreadable_figure_says_which_field_is_wrong() {
        val s = store()
        val ledger = s.readStored()
        assertEquals(
            listOf(ReconcileError.ACCOUNT_MISSING),
            ReconcileFlow.validate(form(null), ledger),
        )
        // An account that is not there is reported as well: the figure cannot be checked against
        // a balance the ledger does not hold.
        assertEquals(
            listOf(ReconcileError.ACCOUNT_MISSING, ReconcileError.BALANCE_INVALID),
            ReconcileFlow.validate(form("nope", real = "not a number"), ledger),
        )
    }

    /**
     * D-080 under D-039, as the Owner approved it on 12 December 2026: the reconciliation reads the
     * balance as of its own date and the adjustment is computed against that same figure.
     *
     * A payment dated after the reconciliation is in the ledger but has not happened on the day
     * being counted, so it must not change what the user is shown or what gets posted. Before this,
     * both came from the all-event cache and the screen's figure moved with a payment that had not
     * been made.
     */
    @Test
    fun the_adjustment_is_computed_against_the_balance_as_of_the_reconciliation_date() {
        val s = store()
        val cash = AddAccount(s)("Cash", AccountKind.CASH, egp("1000"), "o", LocalDate.of(2026, 12, 1), t)
        // A 300.00 expense dated after the day being counted.
        AddExpense(s)(cash.id, "f", egp("300"), LocalDate.of(2027, 1, 20), t.plusSeconds(1))

        // The drawer holds 1,000.00 on the day being counted, so nothing should be posted.
        val none = ReconcileAccount(s)(cash.id, egp("1000"), "adj", day, t.plusSeconds(2), "counted the drawer")
        assertNull("the figure counted matches the as-of balance, so there is nothing to adjust", none)

        // And counting 900.00 posts -100.00, not the -400.00 the all-event cache would give.
        val posted = ReconcileAccount(s)(cash.id, egp("900"), "adj", day, t.plusSeconds(3), "counted the drawer")
        assertNotNull(posted)
        assertEquals(LocalDate.of(2027, 1, 5), posted!!.effectiveDate)
        val ledger = s.readStored()
        assertEquals(egp("600"), ledger.balanceOf(cash.id))
        assertEquals(egp("900"), ledger.balanceAsOf(cash.id, day))
        assertTrue("the cache and its rebuild still agree", ledger.integrityCheck().isEmpty())
    }

    /**
     * D-081 case (d): an adjustment whose as-of figure is representable, but whose posting would
     * push the all-event cached projection past the money type's limit, is refused as a whole. The
     * checked arithmetic is not bypassed and nothing is written.
     */
    @Test
    fun an_all_event_posting_overflow_is_refused_and_changes_nothing() {
        val s = store()
        val cash = AddAccount(s)("Cash", AccountKind.CASH, Money.ofMinor(0, Currency.EGP), "o", LocalDate.of(2027, 1, 1), t)
        // The cache is one piastre short of the limit; the as-of figure on 1 January is zero.
        AddIncome(s)(cash.id, "i", Money.ofMinor(Long.MAX_VALUE - 1, Currency.EGP), LocalDate.of(2027, 1, 10), t.plusSeconds(1))

        val before = s.readStored()
        val thrown = runCatching {
            ReconcileAccount(s)(cash.id, Money.ofMinor(2, Currency.EGP), "adj", LocalDate.of(2027, 1, 1), t.plusSeconds(2), "counted the drawer")
        }

        assertTrue(
            "the posting must be refused rather than wrapped around the limit",
            thrown.exceptionOrNull() is ArithmeticException,
        )
        val after = s.readStored()
        assertEquals("no event is written", before.events.size, after.events.size)
        assertEquals(
            "the balance is the one it held before the attempt",
            before.balanceOf(cash.id),
            after.balanceOf(cash.id),
        )
        assertTrue("the ledger still reconciles with its rebuild", after.integrityCheck().isEmpty())
    }
}
