package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerInternalApi
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.SettlementKind
import com.instinctappsv8.koshari.plans.borrow
import com.instinctappsv8.koshari.plans.correctSettlement
import com.instinctappsv8.koshari.plans.lend
import com.instinctappsv8.koshari.plans.previewCorrection
import com.instinctappsv8.koshari.plans.settleDebt
import com.instinctappsv8.koshari.plans.writeOffDebt
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Step 2.2a: debts, settlements, write-offs and corrections survive close and reopen of a
 * FILE-backed database, keep every ledger rule afterwards, and every tampered row fails the
 * load closed with an id-only message. Backup carries them and rejects inconsistent files.
 */
@OptIn(LedgerInternalApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DebtPersistenceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "debt-persistence-test.db"
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val recv = Account("acc-recv", "Owed by Sara", AccountKind.WALLET)
    private val liab = Account("acc-liab", "Owed to Omar", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val writeOff = Category("cat-wo", "Bad debt", CategoryKind.EXPENSE)
    private val t0: Instant = Instant.parse("2026-03-10T10:00:00Z")
    private val d1 = LocalDate.of(2026, 3, 1)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)
    private var db: KoshariDatabase? = null

    private fun open(): Pair<KoshariDatabase, LedgerStore> {
        val d = Room.databaseBuilder(ctx, KoshariDatabase::class.java, dbName).allowMainThreadQueries().build()
        db = d
        return d to LedgerStore(d)
    }

    @Before fun clean() { ctx.deleteDatabase(dbName) }
    @After fun tearDown() { db?.close(); ctx.deleteDatabase(dbName) }

    private fun seed(store: LedgerStore): Ledger {
        val ledger = Ledger(listOf(cash, recv, liab).associateBy { it.id }, listOf(opening, writeOff).associateBy { it.id })
        val ev = ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0.minusSeconds(86400))
        store.saveAccounts(listOf(cash, recv, liab), mapOf(cash.id to ev.id))
        store.saveCategories(listOf(opening, writeOff))
        store.savePosting(ledger, -1)
        return ledger
    }

    private fun lendAndSave(store: LedgerStore, ledger: Ledger, amount: String = "300.00"): Debt {
        val from = ledger.events.size - 1
        val debt = ledger.lend("Sara", recv.id, cash.id, egp(amount), d1, t0)
        store.savePostingWithDebt(ledger, from, debt)
        return debt
    }

    private fun settleAndSave(store: LedgerStore, ledger: Ledger, debt: Debt, amount: String, day: Int = 5): Debt {
        val from = ledger.events.size - 1
        val next = ledger.settleDebt(debt, egp(amount), cash.id, LocalDate.of(2026, 3, day), t0.plusSeconds(day.toLong()))
        store.savePostingWithDebt(ledger, from, next)
        return next
    }

    @Test fun lend_settle_write_off_and_correct_survive_reopen_and_continue() {
        var (d, store) = open()
        var ledger = seed(store)
        var debt = lendAndSave(store, ledger)
        debt = settleAndSave(store, ledger, debt, "100.00")
        d.close()

        open().let { d = it.first; store = it.second }
        ledger = store.readStored()
        debt = store.loadDebts().single()
        assertEquals(egp("200.00"), debt.outstanding)
        assertEquals(egp("200.00"), ledger.balanceOf(recv.id))
        // Settle again after reopen: the child-event rules and snapshot version were restored.
        debt = settleAndSave(store, ledger, debt, "50.00", day = 6)
        // Write off the rest after another reopen.
        d.close()
        open().let { d = it.first; store = it.second }
        ledger = store.readStored()
        debt = store.loadDebts().single()
        var from = ledger.events.size - 1
        debt = ledger.writeOffDebt(debt, egp("150.00"), writeOff.id, LocalDate.of(2026, 3, 7), t0.plusSeconds(7))
        store.savePostingWithDebt(ledger, from, debt)
        assertEquals(egp("0.00"), store.loadDebts().single().outstanding)
        d.close()

        // Correct a settlement after reopen, then reopen once more.
        open().let { d = it.first; store = it.second }
        ledger = store.readStored()
        debt = store.loadDebts().single()
        val settlement = debt.settlements.first { it.kind == SettlementKind.PAYMENT }
        from = ledger.events.size - 1
        val preview = ledger.previewCorrection(debt, settlement.id, LocalDate.of(2026, 3, 8), "wrong amount")
        debt = ledger.correctSettlement(debt, preview, t0.plusSeconds(8))
        store.savePostingWithDebt(ledger, from, debt)
        d.close()

        open().let { d = it.first; store = it.second }
        val finalLedger = store.readStored()
        val finalDebt = store.loadDebts().single()
        assertEquals(1, finalDebt.corrections.size)
        assertEquals(emptyList(), finalLedger.integrityCheck())
        // The corrected settlement cannot be corrected twice.
        assertFailsWith<IllegalArgumentException> {
            finalLedger.previewCorrection(finalDebt, settlement.id, LocalDate.of(2026, 3, 9), "again")
        }
    }

    @Test fun stale_debt_copy_is_rejected_after_reload() {
        var (d, store) = open()
        var ledger = seed(store)
        val debt = lendAndSave(store, ledger)
        val settled = settleAndSave(store, ledger, debt, "100.00")
        d.close()
        open().let { d = it.first; store = it.second }
        ledger = store.readStored()
        val from = ledger.events.size - 1
        // The pre-settlement copy no longer matches the ledger's version.
        assertFailsWith<IllegalArgumentException> {
            ledger.settleDebt(debt, egp("10.00"), cash.id, LocalDate.of(2026, 3, 6), t0)
        }
        assertEquals(from, ledger.events.size - 1)
        assertEquals(1, settled.settlements.size)
    }

    @Test fun borrowed_debt_round_trips() {
        var (d, store) = open()
        val ledger = seed(store)
        val from = ledger.events.size - 1
        val debt = ledger.borrow("Omar", liab.id, cash.id, egp("400.00"), d1, t0)
        store.savePostingWithDebt(ledger, from, debt)
        d.close()
        open().let { d = it.first; store = it.second }
        store.readStored()
        val loaded = store.loadDebts().single()
        assertEquals(debt.copy(snapshotVersion = loaded.snapshotVersion), loaded)
        assertEquals(egp("400.00"), loaded.outstanding)
    }

    private fun sql(db: KoshariDatabase, statement: String) = db.openHelper.writableDatabase.execSQL(statement)

    private val ID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    private fun tamperedLoadFails(statement: String, expect: String) {
        var (d, store) = open()
        val ledger = seed(store)
        var debt = lendAndSave(store, ledger)
        debt = settleAndSave(store, ledger, debt, "100.00")
        sql(d, statement)
        val ex = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(ex.message!!.contains(expect), ex.message)
        // Diagnostics carry ids only: no counterparty, amount or date. Ids are hex
        // UUIDs, so "300" or "2026" can appear inside one by chance; strip them first
        // or this check fails at random on CI (it did, on bound_position_outside_trail).
        val withoutIds = ex.message!!.replace(ID_PATTERN, "<id>")
        assertFalse(withoutIds.contains("Sara"))
        assertFalse(withoutIds.contains("300"))
        assertFalse(withoutIds.contains("2026"))
    }

    /**
     * The load-closed guard above asserts that diagnostics carry no amount or date.
     * Ids are hex UUIDs, so a digit run like "300" or "2026" can sit inside one by
     * chance; this pins the stripping so the guard cannot go flaky again.
     */
    @Test fun the_id_strip_keeps_the_guard_from_matching_digits_inside_ids() {
        val message = "integrity: debt 0f300a2b-2026-4c1d-9e5f-0123456789ab does not match the ledger"
        val stripped = message.replace(ID_PATTERN, "<id>")
        assertTrue(stripped.contains("<id>"))
        assertFalse(stripped.contains("300"))
        assertFalse(stripped.contains("2026"))
        // A real amount or date in the same message is still caught.
        assertTrue("integrity: debt 300.00".replace(ID_PATTERN, "<id>").contains("300"))
    }

    @Test fun tampered_principal_fails_load_closed() =
        tamperedLoadFails("UPDATE debt SET principal_minor = 99999", "debt")

    @Test fun tampered_direction_fails_load_closed() =
        tamperedLoadFails("UPDATE debt SET direction = 'BORROWED'", "debt")

    @Test fun tampered_counterparty_fails_load_closed() =
        tamperedLoadFails("UPDATE debt SET counterparty = 'Someone else'", "debt")

    @Test fun missing_tracking_account_fails_load_closed() =
        tamperedLoadFails("UPDATE debt SET tracking_account_id = 'acc-nope'", "debt")

    @Test fun tampered_settlement_amount_fails_load_closed() =
        tamperedLoadFails("UPDATE debt_settlement SET amount_minor = 1", "debt")

    @Test fun settlement_pointing_at_another_event_fails_load_closed() =
        tamperedLoadFails("UPDATE debt_settlement SET event_id = (SELECT id FROM ledger_event WHERE kind = 'OPENING_BALANCE')", "debt")

    @Test fun bound_position_outside_trail_fails_load_closed() =
        tamperedLoadFails("UPDATE debt SET bound_at_seq = 9999", "debt")

    @Test fun bound_position_after_its_events_fails_load_closed() =
        tamperedLoadFails("UPDATE debt SET bound_at_seq = (SELECT count(*) FROM ledger_event)", "debt")

    @Test fun debt_without_snapshot_version_fails_load_closed() =
        tamperedLoadFails("DELETE FROM entity_version WHERE entity_id IN (SELECT id FROM debt)", "debt")

    @Test fun id_shared_with_another_record_kind_fails_load_closed() =
        tamperedLoadFails(
            "INSERT INTO expected_income VALUES ((SELECT id FROM debt), '2026-03-01', 100, 'EGP', 'x', 0, 100, NULL)",
            "more than one record kind",
        )

    @Test fun tampered_debt_date_fails_load_closed() =
        tamperedLoadFails("UPDATE debt SET date = '2026-02-20'", "debt")

    @Test fun deleted_settlement_row_fails_load_closed() =
        tamperedLoadFails("DELETE FROM debt_settlement", "debt")

    @Test fun backup_round_trips_debts_and_restores_into_empty_database() {
        val (d, store) = open()
        val ledger = seed(store)
        var debt = lendAndSave(store, ledger)
        debt = settleAndSave(store, ledger, debt, "100.00")
        val text = KoshariBackup.export(d, "test", 1L)
        d.close()
        ctx.deleteDatabase(dbName)
        val (d2, store2) = open()
        KoshariBackup.restore(text, null, d2)
        val restored = store2.readStored()
        assertEquals(egp("200.00"), restored.balanceOf(recv.id))
        assertEquals(egp("200.00"), store2.loadDebts().single().outstanding)
    }

    @Test fun backup_with_tampered_debt_is_rejected_and_rolls_back() {
        val (d, store) = open()
        val ledger = seed(store)
        lendAndSave(store, ledger)
        val text = KoshariBackup.export(d, "test", 1L)
        d.close()
        ctx.deleteDatabase(dbName)
        val bad = text.replace("\"principalMinor\":30000", "\"principalMinor\":31000")
        // The container hash catches an edited payload; rebuild with a valid hash is not possible
        // from here, so a hash failure is the expected closed outcome.
        val (d2, _) = open()
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(bad, null, d2) }
        assertEquals(0, d2.debtDao().allDebts().size)
        assertEquals(0, d2.accountDao().count())
    }

    @Test fun restore_into_non_empty_target_with_debt_is_refused() {
        val (d, store) = open()
        val ledger = seed(store)
        lendAndSave(store, ledger)
        val text = KoshariBackup.export(d, "test", 1L)
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(text, null, d) }
    }
}
