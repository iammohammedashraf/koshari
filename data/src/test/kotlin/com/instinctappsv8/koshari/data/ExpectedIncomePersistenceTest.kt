package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.ConfirmExpectedIncome
import com.instinctappsv8.koshari.domain.DeleteTransaction
import com.instinctappsv8.koshari.domain.RegisterExpectedIncome
import com.instinctappsv8.koshari.domain.UnconfirmExpectedIncome
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerInternalApi
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.ExpectedIncome
import com.instinctappsv8.koshari.plans.confirmExpectedIncome
import com.instinctappsv8.koshari.plans.unconfirmExpectedIncome
import com.instinctappsv8.koshari.plans.registerExpectedIncome
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * PR 1b: expected income, protected-event ownership and snapshot versions
 * survive close and reopen of a FILE-backed database (T1), future-dated
 * confirmation is rejected with an injected clock and zero events (T2), and
 * every load-time ownership invariant fails closed.
 */
@OptIn(LedgerInternalApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ExpectedIncomePersistenceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "ei-persistence-test.db"
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val salary = Category("cat-sal", "Salary", CategoryKind.INCOME)
    private val t0: Instant = Instant.parse("2026-03-10T10:00:00Z")
    private val clock: Clock = Clock.fixed(t0, ZoneOffset.UTC)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)
    private var db: KoshariDatabase? = null

    private fun open(): Pair<KoshariDatabase, LedgerStore> {
        val d = Room.databaseBuilder(ctx, KoshariDatabase::class.java, dbName).allowMainThreadQueries().build()
        db = d
        return d to LedgerStore(d)
    }

    @Before fun clean() { ctx.deleteDatabase(dbName) }
    @After fun tearDown() { db?.close(); ctx.deleteDatabase(dbName) }

    private fun seed(store: LedgerStore) {
        val ledger = Ledger(listOf(cash).associateBy { it.id }, listOf(opening, salary).associateBy { it.id })
        val ev = ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0.minusSeconds(86400))
        store.saveAccounts(listOf(cash), mapOf(cash.id to ev.id))
        store.saveCategories(listOf(opening, salary))
        store.savePosting(ledger, -1)
    }

    private fun row(id: String = "ei-1") = ExpectedIncome(id, LocalDate.of(2026, 3, 1), egp("500.00"), "Salary")

    private fun confirm(store: LedgerStore, id: String = "ei-1", date: LocalDate = LocalDate.of(2026, 3, 9), amount: String = "500.00") =
        ConfirmExpectedIncome(store, clock)(id, cash.id, salary.id, egp(amount), date)

    @Test fun t1_unconfirm_works_after_close_and_reopen() {
        var (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        d.close()

        // Reopen 1: the registered row and its version survive; confirm.
        open().let { d = it.first; store = it.second }
        assertEquals(1, store.loadExpectedIncomes().size)
        confirm(store)
        assertEquals(egp("1500.00"), store.readStored().balanceOf(cash.id))
        d.close()

        // Reopen 2: owner binding and confirmed row survive; unconfirm works.
        open().let { d = it.first; store = it.second }
        val loaded = store.readStored()
        assertEquals(egp("1500.00"), loaded.balanceOf(cash.id))
        assertTrue(store.loadExpectedIncomes().single().isReceived)
        UnconfirmExpectedIncome(store, clock)("ei-1")
        assertEquals(egp("1000.00"), store.readStored().balanceOf(cash.id))
        assertFalse(store.loadExpectedIncomes().single().isReceived)
        d.close()

        // Reopen 3: unconfirmed state is durable and the row can be confirmed again, once.
        open().let { d = it.first; store = it.second }
        confirm(store)
        assertEquals(egp("1500.00"), store.readStored().balanceOf(cash.id))
        assertFailsWith<IllegalArgumentException> { confirm(store) }
        assertEquals(egp("1500.00"), store.readStored().balanceOf(cash.id))
    }

    /**
     * T3 (acceptance, activated by PR 36 when trash-restore for events landed): a
     * confirmation event is protected, so delete-to-trash refuses it and the income
     * can never be restored a second time; net income is counted exactly once.
     */
    @Test fun t3_restoring_a_confirmation_event_from_trash_is_refused_and_income_counts_once() {
        val (_, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        confirm(store)
        val counted = store.readStored()
        assertEquals(egp("1500.00"), counted.balanceOf(cash.id))
        val income = counted.events.single { it.kind == EventKind.INCOME }
        val before = counted.events.size
        assertFailsWith<IllegalArgumentException> {
            DeleteTransaction(store)(income.id, LocalDate.of(2026, 3, 10), t0)
        }
        val after = store.readStored()
        assertEquals(before, after.events.size)
        assertEquals(emptyList(), store.loadTrash())
        assertEquals(egp("1500.00"), after.balanceOf(cash.id))
        assertEquals(1, after.events.count { it.kind == EventKind.INCOME })
    }

    @Test fun t2_future_dated_confirmation_is_rejected_with_zero_events() {
        val (_, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        val before = store.readStored().events.size
        assertFailsWith<IllegalArgumentException> { confirm(store, date = LocalDate.of(2026, 3, 11)) }
        assertEquals(before, store.readStored().events.size)
        assertFalse(store.loadExpectedIncomes().single().isReceived)
        // Today (Cairo) is allowed.
        confirm(store, date = LocalDate.of(2026, 3, 10))
        assertEquals(before + 1, store.readStored().events.size)
    }

    @Test fun double_unconfirm_is_refused_and_posts_nothing() {
        val (_, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        confirm(store)
        UnconfirmExpectedIncome(store, clock)("ei-1")
        val n = store.readStored().events.size
        assertFailsWith<IllegalArgumentException> { UnconfirmExpectedIncome(store, clock)("ei-1") }
        assertEquals(n, store.readStored().events.size)
    }

    @Test fun registering_twice_or_unknown_confirm_is_refused() {
        val (_, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        assertFailsWith<IllegalArgumentException> { RegisterExpectedIncome(store)(row()) }
        assertFailsWith<IllegalArgumentException> { confirm(store, id = "nope") }
        assertEquals(1, store.loadExpectedIncomes().size)
    }

    @Test fun forged_row_snapshot_is_refused_after_reload() {
        val (_, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        val ledger = store.readStored()
        val forged = store.loadExpectedIncomes().single().copy(amount = egp("9999.00"))
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(forged, cash.id, salary.id, egp("9999.00"), LocalDate.of(2026, 3, 9), t0)
        }
        assertEquals(1, store.readStored().events.size)
    }

    @Test fun stale_row_copy_is_refused_after_a_confirm_unconfirm_cycle_and_reload() {
        val (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        val stale = store.loadExpectedIncomes().single() // version issued at registration
        confirm(store)
        UnconfirmExpectedIncome(store, clock)("ei-1")
        d.close()
        val (_, store2) = open()
        val ledger = store2.readStored()
        // Same visible fields as the stale copy, but the ledger has issued newer versions.
        assertFailsWith<IllegalArgumentException> {
            ledger.confirmExpectedIncome(stale, cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 9), t0)
        }
        assertEquals(3, store2.readStored().events.size)
    }

    @Test fun failed_atomic_save_leaves_no_partial_writes() {
        val (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        val ledger = store.readStored()
        val r = store.loadExpectedIncomes().single()
        val (_, updated) = ledger.confirmExpectedIncome(r, cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 9), t0)
        // Wrong watermark: whole transaction rolls back (events, row, owner).
        assertFailsWith<IllegalArgumentException> { store.savePostingWithExpectedIncome(ledger, 5, updated) }
        assertEquals(1, d.eventDao().count())
        assertEquals(0, d.expectedIncomeDao().allOwners().size)
        assertFalse(store.loadExpectedIncomes().single().isReceived)
        // Mid-transaction failure: a trigger aborts the owner insert AFTER events, legs,
        // flags, versions and the row upsert already ran in this transaction.
        val versionsBefore = d.versionDao().all()
        d.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER boom BEFORE INSERT ON protected_event_owner BEGIN SELECT RAISE(ABORT, 'boom'); END",
        )
        assertFailsWith<android.database.sqlite.SQLiteException> { store.savePostingWithExpectedIncome(ledger, 0, updated) }
        d.openHelper.writableDatabase.execSQL("DROP TRIGGER boom")
        assertEquals(1, d.eventDao().count())
        assertEquals(0, d.eventDao().allLegs().count { it.eventId == updated.receivedEventId })
        assertEquals(0, d.expectedIncomeDao().allOwners().size)
        assertNull(d.expectedIncomeDao().allRows().single().receivedEventId)
        assertEquals(versionsBefore, d.versionDao().all())
        assertEquals(egp("1000.00"), store.readStored().balanceOf(cash.id))
    }

    @Test fun entity_version_is_persisted_by_confirm_and_unconfirm() {
        val (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        val v1 = d.versionDao().all().single { it.entityId == "ei-1" }.version
        confirm(store)
        val v2 = d.versionDao().all().single { it.entityId == "ei-1" }.version
        UnconfirmExpectedIncome(store, clock)("ei-1")
        val v3 = d.versionDao().all().single { it.entityId == "ei-1" }.version
        assertTrue(v1 < v2 && v2 < v3)
        assertEquals(v3, store.loadExpectedIncomes().single().snapshotVersion)
    }

    @Test fun confirming_an_unregistered_row_through_the_store_is_refused() {
        val (d, store) = open()
        seed(store)
        val ledger = store.readStored()
        val reg = ledger.registerExpectedIncome(row())
        val (_, updated) = ledger.confirmExpectedIncome(reg, cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 9), t0)
        assertFailsWith<IllegalArgumentException> { store.savePostingWithExpectedIncome(ledger, 0, updated) }
        assertEquals(1, d.eventDao().count())
    }

    @Test fun loan_or_plan_save_with_an_expected_income_id_is_refused() {
        val (_, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        val loan = com.instinctappsv8.koshari.plans.Loan(
            id = "ei-1", loanAccountId = cash.id, interestCategoryId = salary.id,
            principal = egp("100.00"), interestTotal = egp("0.00"), rows = emptyList(),
        )
        assertFailsWith<IllegalArgumentException> { store.saveLoan(loan) }
    }

    @Test fun summer_time_uses_cairo_utc_plus_3() {
        val (_, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        // 21:30Z on Jul 10 is Jul 11 in Cairo (UTC+3 in summer); Jul 12 is still the future.
        val late = Clock.fixed(Instant.parse("2026-07-10T21:30:00Z"), ZoneOffset.UTC)
        val before = store.readStored().events.size
        assertFailsWith<IllegalArgumentException> {
            ConfirmExpectedIncome(store, late)("ei-1", cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 7, 12))
        }
        assertEquals(before, store.readStored().events.size)
        ConfirmExpectedIncome(store, late)("ei-1", cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 7, 11))
        assertEquals(before + 1, store.readStored().events.size)
    }

    // ---- integrity: every violation fails the load closed ----

    private fun confirmedStore(): Pair<KoshariDatabase, LedgerStore> {
        val (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        confirm(store)
        return d to store
    }

    private fun ownerEventId(d: KoshariDatabase) = d.expectedIncomeDao().allOwners().single().eventId

    @Test fun i3_protected_income_without_owner_fails_load() {
        val (d, store) = confirmedStore()
        d.openHelper.writableDatabase.execSQL("DELETE FROM protected_event_owner")
        val e = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(e.message!!.contains("no owner"))
    }

    @Test fun i4_converse_unreversed_confirmation_not_active_receipt_fails_load() {
        val (d, store) = confirmedStore()
        d.openHelper.writableDatabase.execSQL("UPDATE expected_income SET received_event_id = NULL")
        val e = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(e.message!!.contains("active receipt"))
    }

    @Test fun non_positive_stored_version_fails_load() {
        val (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        d.versionDao().upsertAll(listOf(EntityVersionEntity("ei-1", 0)))
        assertFailsWith<LedgerIntegrityException> { store.readStored() }
    }

    @Test fun registering_over_an_existing_row_never_overwrites() {
        val (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        val ledger = store.readStored()
        assertFailsWith<IllegalArgumentException> {
            store.saveExpectedIncome(ledger, row().copy(amount = egp("1.00"), snapshotVersion = 1))
        }
        assertEquals(egp("500.00"), store.loadExpectedIncomes().single().amount)
    }

    @Test fun cairo_midnight_uses_cairo_date_not_clock_zone() {
        val (_, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        // 22:30Z on Mar 10 is already Mar 11 in Cairo (UTC+2).
        val late = Clock.fixed(Instant.parse("2026-03-10T22:30:00Z"), ZoneOffset.UTC)
        ConfirmExpectedIncome(store, late)("ei-1", cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 11))
        assertEquals(egp("1500.00"), store.readStored().balanceOf(cash.id))
    }

    @Test fun i4_confirmed_row_pointing_nowhere_fails_load() {
        val (d, store) = confirmedStore()
        d.openHelper.writableDatabase.execSQL("UPDATE expected_income SET received_event_id = 'ghost'")
        assertFailsWith<LedgerIntegrityException> { store.readStored() }
    }

    @Test fun i2_owner_naming_unknown_entity_fails_load() {
        val (d, store) = confirmedStore()
        d.openHelper.writableDatabase.execSQL("UPDATE protected_event_owner SET entity_id = 'ghost'")
        assertFailsWith<LedgerIntegrityException> { store.readStored() }
    }

    @Test fun i6_id_shared_with_a_loan_or_plan_fails_load() {
        val (d, store) = confirmedStore()
        assertNotNull(ownerEventId(d))
        // Pure-function check: namespace clash between expected income and a loan id.
        val rows = d.expectedIncomeDao().allRows()
        assertFailsWith<LedgerIntegrityException> {
            verifyExpectedIncomeIntegrity(
                d.eventDao().allEvents(), rows, d.expectedIncomeDao().allOwners(),
                loanIds = setOf("ei-1"), instalmentPlanIds = emptySet(),
            )
        }
    }

    @Test fun i1_owner_of_unprotected_event_fails_verification() {
        val (d, _) = confirmedStore()
        val events = d.eventDao().allEvents().map { if (it.id == ownerEventId(d)) it.copy(nonReversible = false) else it }
        assertFailsWith<LedgerIntegrityException> {
            verifyExpectedIncomeIntegrity(events, d.expectedIncomeDao().allRows(), d.expectedIncomeDao().allOwners(), emptySet(), emptySet())
        }
    }

    @Test fun owner_on_a_non_income_event_fails_load() {
        val (d, store) = confirmedStore()
        d.openHelper.writableDatabase.execSQL("UPDATE ledger_event SET kind = 'EXPENSE' WHERE id = '${ownerEventId(d)}'")
        assertFailsWith<LedgerIntegrityException> { store.readStored() }
    }

    @Test fun owned_event_that_is_not_protected_fails_load() {
        val (d, store) = confirmedStore()
        d.openHelper.writableDatabase.execSQL("UPDATE ledger_event SET non_reversible = 0 WHERE id = '${ownerEventId(d)}'")
        assertFailsWith<LedgerIntegrityException> { store.readStored() }
    }

    @Test fun row_naming_an_already_reversed_confirmation_fails_load() {
        val (d, store) = confirmedStore()
        val eventId = ownerEventId(d)
        UnconfirmExpectedIncome(store, clock)("ei-1")
        d.openHelper.writableDatabase.execSQL("UPDATE expected_income SET received_event_id = '$eventId'")
        assertFailsWith<LedgerIntegrityException> { store.readStored() }
    }

    @Test fun protected_reversal_of_unowned_income_fails_load() {
        val (d, store) = confirmedStore()
        UnconfirmExpectedIncome(store, clock)("ei-1")
        // Isolate the reversal branch: no owner and the income event not protected,
        // so only the protected reversal of unowned income is left to trip.
        d.openHelper.writableDatabase.execSQL("DELETE FROM protected_event_owner")
        d.openHelper.writableDatabase.execSQL("UPDATE ledger_event SET non_reversible = 0 WHERE kind = 'INCOME'")
        val e = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(e.message!!.contains("does not reverse an owned confirmation"), e.message)
    }

    @Test fun plain_save_posting_of_a_confirmed_ledger_is_rolled_back() {
        val (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        val ledger = store.readStored()
        val r = store.loadExpectedIncomes().single()
        ledger.confirmExpectedIncome(r, cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 9), t0)
        assertFailsWith<LedgerIntegrityException> { store.savePosting(ledger, 0) }
        assertEquals(1, d.eventDao().count())
        assertEquals(egp("1000.00"), store.readStored().balanceOf(cash.id))
    }

    @Test fun plain_save_posting_after_a_core_unconfirm_is_rolled_back() {
        val (d, store) = confirmedStore()
        val ledger = store.readStored()
        val r = store.loadExpectedIncomes().single()
        ledger.unconfirmExpectedIncome(r, LocalDate.of(2026, 3, 10), t0)
        assertFailsWith<LedgerIntegrityException> { store.savePosting(ledger, 1) }
        assertEquals(2, d.eventDao().count())
        assertEquals(egp("1500.00"), store.readStored().balanceOf(cash.id))
    }

    @Test fun reversed_flag_without_a_reversal_event_fails_load() {
        val (d, store) = confirmedStore()
        d.openHelper.writableDatabase.execSQL("UPDATE ledger_event SET reversed = 1 WHERE id = '${ownerEventId(d)}'")
        d.openHelper.writableDatabase.execSQL("UPDATE expected_income SET received_event_id = NULL")
        val e = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(e.message!!.contains("disagrees"), e.message)
    }

    @Test fun reversal_event_without_the_reversed_flag_fails_load() {
        val (d, store) = confirmedStore()
        UnconfirmExpectedIncome(store, clock)("ei-1")
        d.openHelper.writableDatabase.execSQL("UPDATE ledger_event SET reversed = 0 WHERE id = '${ownerEventId(d)}'")
        val e = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(e.message!!.contains("disagrees"), e.message)
    }

    @Test fun corrupt_stored_row_surfaces_as_integrity_exception_not_a_parse_error() {
        val (d, store) = open()
        seed(store)
        RegisterExpectedIncome(store)(row())
        d.openHelper.writableDatabase.execSQL("UPDATE expected_income SET expected_date = 'not-a-date'")
        assertFailsWith<LedgerIntegrityException> { store.loadExpectedIncomes() }
        assertFailsWith<LedgerIntegrityException> { store.readStored() }
    }

    @Test fun forged_row_content_is_never_stored_under_an_issued_version() {
        val (d, store) = open()
        seed(store)
        val ledger = store.readStored()
        val reg = ledger.registerExpectedIncome(row())
        assertFailsWith<IllegalArgumentException> { store.saveExpectedIncome(ledger, reg.copy(amount = egp("9999.00"))) }
        assertEquals(0, d.expectedIncomeDao().allRows().size)
        store.saveExpectedIncome(ledger, reg)
        val l2 = store.readStored()
        val r2 = store.loadExpectedIncomes().single()
        val (_, upd) = l2.confirmExpectedIncome(r2, cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 9), t0)
        assertFailsWith<IllegalArgumentException> {
            store.savePostingWithExpectedIncome(l2, 0, upd.copy(label = "forged"))
        }
        assertEquals(1, d.eventDao().count())
    }

    @Test fun unprotected_reversal_of_an_owned_confirmation_fails_load() {
        val (d, store) = confirmedStore()
        UnconfirmExpectedIncome(store, clock)("ei-1")
        d.openHelper.writableDatabase.execSQL("UPDATE ledger_event SET non_reversible = 0 WHERE kind = 'REVERSAL'")
        assertFailsWith<LedgerIntegrityException> { store.readStored() }
    }

    @Test fun clean_database_passes_integrity_and_loads() {
        val (_, store) = confirmedStore()
        assertEquals(2, store.readStored().events.size)
    }
}
