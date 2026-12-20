package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.TrashEntry
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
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
 * Step 2.2c (P-18, F-026): a delete posts the reversal events and records the
 * trash entry in ONE transaction; the entry and its event links survive close
 * and reopen; purge removes only the entry and never touches the append-only
 * trail; a rejected watermark persists neither side; every tampered row fails
 * the load closed with an id-only message; backup carries the trash.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class TrashPersistenceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "trash-persistence-test.db"
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "CIB", AccountKind.BANK)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val fees = Category("cat-fees", "Bank fees", CategoryKind.EXPENSE)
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
        val ledger = Ledger(
            accounts = listOf(cash, bank).associateBy { it.id },
            categories = listOf(opening, fees).associateBy { it.id },
        )
        val ev = ledger.postOpeningBalance(cash.id, egp("20000.00"), opening.id, LocalDate.of(2026, 1, 1), t0.minusSeconds(86400))
        store.saveAccounts(listOf(cash, bank), mapOf(cash.id to ev.id))
        store.saveCategories(listOf(opening, fees))
        store.savePosting(ledger, -1)
        return ledger
    }

    /** P-03/P-18 acceptance shape: a 5,000.00 transfer with a 5.00 fee, then deleted to trash. */
    private fun deleteTransferWithFee(store: LedgerStore, ledger: Ledger): TrashEntry {
        val posted = ledger.postTransfer(
            cash.id, bank.id, egp("5000.00"), d1, t0,
            fee = egp("5.00"), feeAccountId = cash.id, feeCategoryId = fees.id,
        )
        val from = ledger.events.size - 1 - posted.size
        store.savePosting(ledger, from)
        val originals = ledger.events.filter { it.groupId == posted.first().groupId && it.kind != EventKind.REVERSAL }
        val deleteFrom = ledger.events.size - 1
        ledger.reverseGroup(originals.first().groupId, d1.plusDays(1), t0.plusSeconds(60), "deleted")
        val entry = TrashEntry(
            id = "trash-1",
            deletedAt = t0.plusSeconds(60),
            reason = "deleted",
            events = originals,
        )
        store.savePostingWithTrashEntry(ledger, deleteFrom, entry)
        return entry
    }

    @Test fun delete_with_fee_round_trips_reopen_and_purge_leaves_the_trail() {
        var (d, store) = open()
        val ledger = seed(store)
        val entry = deleteTransferWithFee(store, ledger)
        val eventCount = ledger.events.size
        // P-03: the reversal brings every balance back to the start.
        assertEquals(egp("20000.00"), ledger.balanceOf(cash.id))
        assertEquals(egp("0.00"), ledger.balanceOf(bank.id))
        d.close()

        open().let { d = it.first; store = it.second }
        val loaded = store.readStored()
        val restored = store.loadTrash().single()
        assertEquals(entry, restored)
        // The premise changed on 18 December 2026: the Owner's ruling makes a transfer and its fee one
        // transaction, so the trashed entry holds one event, not the two a version-1 ledger wrote.
        assertEquals(listOf(EventKind.TRANSFER), restored.events.map { it.kind })
        assertEquals(eventCount, loaded.events.size)
        assertEquals(egp("20000.00"), loaded.balanceOf(cash.id))
        assertEquals(emptyList(), loaded.integrityCheck())

        // Purge removes ONLY the entry; the trail (originals + reversals) is untouched.
        store.deleteTrashEntry(entry.id)
        d.close()
        open().let { d = it.first; store = it.second }
        assertEquals(emptyList(), store.loadTrash())
        val afterPurge = store.readStored()
        assertEquals(eventCount, afterPurge.events.size)
        assertEquals(egp("20000.00"), afterPurge.balanceOf(cash.id))
        assertEquals(emptyList(), afterPurge.integrityCheck())
    }

    @Test fun rejected_watermark_persists_neither_the_entry_nor_the_reversals() {
        val (d, store) = open()
        val ledger = seed(store)
        val posted = ledger.postTransfer(
            cash.id, bank.id, egp("5000.00"), d1, t0,
            fee = egp("5.00"), feeAccountId = cash.id, feeCategoryId = fees.id,
        )
        store.savePosting(ledger, 0)
        val originals = ledger.events.filter { it.groupId == posted.first().groupId && it.kind != EventKind.REVERSAL }
        ledger.reverseGroup(originals.first().groupId, d1.plusDays(1), t0.plusSeconds(60), "deleted")
        val entry = TrashEntry("trash-1", t0.plusSeconds(60), "deleted", originals)
        val maxSeq = d.eventDao().maxSeq()
        // A stale watermark must roll back BOTH the reversal tail and the trash entry.
        assertFailsWith<IllegalArgumentException> {
            store.savePostingWithTrashEntry(ledger, maxSeq - 1, entry)
        }
        assertEquals(0, d.trashDao().count())
        assertEquals(maxSeq, d.eventDao().maxSeq())
        // Nothing was persisted, so a fresh load shows the transfer still active.
        val reloaded = LedgerStore(d).readStored()
        assertEquals(egp("14995.00"), reloaded.balanceOf(cash.id))
    }

    @Test fun rejected_watermark_on_removal_keeps_the_entry_and_posts_nothing() {
        val (d, store) = open()
        val ledger = seed(store)
        val entry = deleteTransferWithFee(store, ledger)
        val maxSeq = d.eventDao().maxSeq()
        assertFailsWith<IllegalArgumentException> {
            store.savePostingWithTrashRemoval(ledger, maxSeq - 1, entry.id)
        }
        assertEquals(1, d.trashDao().count())
        assertEquals(maxSeq, d.eventDao().maxSeq())
    }

    @Test fun restore_tail_and_removal_commit_together() {
        var (d, store) = open()
        var ledger = seed(store)
        val entry = deleteTransferWithFee(store, ledger)
        d.close()
        open().let { d = it.first; store = it.second }
        ledger = store.readStored()
        val from = ledger.events.size - 1
        // Re-post copies of the trashed events (new ids, one new group), as the
        // domain restore does; the tail and the removal commit atomically.
        val groupId = "grp-restored"
        val copies = entry.events.map { e ->
            e.copy(
                id = "restored-" + e.id,
                groupId = groupId,
                createdAt = t0.plusSeconds(120),
                legs = e.legs.map { it.copy(id = "restored-" + it.id) },
            )
        }
        ledger.postAll(copies)
        store.savePostingWithTrashRemoval(ledger, from, entry.id)
        d.close()
        open().let { d = it.first; store = it.second }
        assertEquals(emptyList(), store.loadTrash())
        val loaded = store.readStored()
        assertEquals(egp("14995.00"), loaded.balanceOf(cash.id))
        assertEquals(egp("5000.00"), loaded.balanceOf(bank.id))
        assertEquals(emptyList(), loaded.integrityCheck())
    }

    private val ID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    private fun sql(db: KoshariDatabase, statement: String) {
        db.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys=OFF")
        db.openHelper.writableDatabase.execSQL(statement)
        db.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys=ON")
    }

    private fun tamperedLoadFails(statement: String, expect: String) {
        val (d, store) = open()
        val ledger = seed(store)
        deleteTransferWithFee(store, ledger)
        sql(d, statement)
        val ex = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(ex.message!!.contains(expect), ex.message)
        // Diagnostics carry ids only: no reason text, amounts or dates. Ids are hex
        // UUIDs, so "5000" or "2026" can appear inside one by chance; strip them first
        // so this check cannot fail at random.
        val withoutIds = ex.message!!.replace(ID_PATTERN, "<id>")
        assertFalse(withoutIds.contains("deleted"))
        assertFalse(withoutIds.contains("5000"))
        assertFalse(withoutIds.contains("2026"))
    }

    @Test fun link_to_missing_event_fails_load_closed() =
        tamperedLoadFails("UPDATE trash_entry_event SET event_id = 'ev-nope' WHERE position = 0", "trash")

    @Test fun link_to_missing_entry_fails_load_closed() =
        tamperedLoadFails("UPDATE trash_entry_event SET trash_id = 'trash-nope'", "trash")

    @Test fun unreversed_trashed_event_fails_load_closed() =
        tamperedLoadFails(
            "UPDATE ledger_event SET reversed = 0 WHERE id IN (SELECT event_id FROM trash_entry_event)",
            "trash",
        )

    @Test fun trashed_event_with_no_reversal_row_at_all_fails_load_closed() {
        val (d, store) = open()
        val ledger = seed(store)
        deleteTransferWithFee(store, ledger)
        // Both halves of the reversal are gone: no reversal rows and no reversed flag.
        // The trash entry is then the only thing saying the event was deleted, so a
        // flag-only check (reversed == (reversals == 1)) would wave this through.
        sql(d, "DELETE FROM ledger_leg WHERE event_id IN (SELECT id FROM ledger_event WHERE kind = 'REVERSAL')")
        sql(d, "DELETE FROM ledger_event WHERE kind = 'REVERSAL'")
        sql(d, "UPDATE ledger_event SET reversed = 0 WHERE id IN (SELECT event_id FROM trash_entry_event)")
        val ex = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(ex.message!!.contains("not reversed exactly once"), ex.message)
    }

    @Test fun trash_entry_with_no_event_links_fails_load_closed() {
        val (d, store) = open()
        val ledger = seed(store)
        deleteTransferWithFee(store, ledger)
        // An entry with no links is corruption: loadTrash could never rebuild it and a
        // restore of it would re-post nothing.
        sql(d, "DELETE FROM trash_entry_event")
        val ex = assertFailsWith<LedgerIntegrityException> { store.readStored() }
        assertTrue(ex.message!!.contains("has no event links"), ex.message)
    }

    @Test fun restore_of_an_already_purged_entry_is_refused_and_posts_nothing() {
        val (d, store) = open()
        val ledger = seed(store)
        val entry = deleteTransferWithFee(store, ledger)
        store.deleteTrashEntry(entry.id)
        val maxSeq = d.eventDao().maxSeq()
        // A restore screen opened before the purge still holds the entry id. Purge
        // appends no ledger event, so the watermark alone would let this through.
        val reloaded = store.readStored()
        reloaded.postAll(
            entry.events.map { e ->
                e.copy(
                    id = "restored-" + e.id,
                    groupId = "grp-restored",
                    createdAt = t0.plusSeconds(120),
                    legs = e.legs.map { it.copy(id = "restored-" + it.id) },
                )
            },
        )
        assertFailsWith<IllegalArgumentException> { store.savePostingWithTrashRemoval(reloaded, maxSeq, entry.id) }
        assertEquals(maxSeq, d.eventDao().maxSeq())
        assertEquals(0, d.trashDao().count())
        assertEquals(egp("20000.00"), store.readStored().balanceOf(cash.id))
    }

    @Test fun backup_round_trips_trash_and_restores_into_empty_database() {
        val (d, store) = open()
        val ledger = seed(store)
        val entry = deleteTransferWithFee(store, ledger)
        val text = KoshariBackup.export(d, "test", 1L)
        d.close()
        ctx.deleteDatabase(dbName)
        val (d2, store2) = open()
        KoshariBackup.restore(text, null, d2)
        assertEquals(entry, store2.loadTrash().single())
        assertEquals(egp("20000.00"), store2.readStored().balanceOf(cash.id))
    }

    @Test fun backup_claiming_schema_4_with_trash_data_is_rejected() {
        val (d, store) = open()
        val ledger = seed(store)
        deleteTransferWithFee(store, ledger)
        val text = KoshariBackup.export(d, "test", 1L)
        val older = text.replace("\"dbVersion\":${KoshariDatabase.DB_VERSION}", "\"dbVersion\":4")
        d.close()
        ctx.deleteDatabase(dbName)
        val (d2, _) = open()
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(older, null, d2) }
        assertEquals(0, d2.trashDao().count())
        assertEquals(0, d2.accountDao().count())
    }

    @Test fun restore_into_non_empty_target_with_trash_is_refused() {
        val (d, store) = open()
        val ledger = seed(store)
        deleteTransferWithFee(store, ledger)
        val text = KoshariBackup.export(d, "test", 1L)
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(text, null, d) }
    }
}
