package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-130: the app's file side of restore, which is where a ledger could be lost.
 *
 * Every case runs against the real database files: the promise under test is that a restore that
 * fails leaves the live database exactly as it was, that the database it replaces is kept, and that
 * undo puts it back rather than restoring a second time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BackupServiceTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val service = BackupService(ctx)
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun live(): KoshariDatabase = openKoshariDatabase(ctx)

    /**
     * The database a backup is taken from. It is its own file: a backup taken from the live file and
     * then restored over that same file would prove nothing, because the "replaced" ledger and the
     * "restored" one would be the same ledger.
     */
    private fun source(): KoshariDatabase = openKoshariDatabase(ctx, "source.db")

    /**
     * Every case starts from an empty device: Robolectric keeps one app directory per class, so a
     * database left by the previous case would otherwise be the starting ledger here.
     */
    @org.junit.Before
    fun cleanDevice() {
        val dir = ctx.getDatabasePath("koshari.db").parentFile
        for (name in listOf(
            "koshari.db", "koshari.db-wal", "koshari.db-shm",
            "restore-temp.db", "restore-temp.db-wal", "restore-temp.db-shm",
            "restore-previous.db", "restore-previous.db-wal", "restore-previous.db-shm",
            "source.db", "source.db-wal", "source.db-shm",
        )) {
            java.io.File(dir, name).delete()
        }
        java.io.File(ctx.filesDir, "restore-snapshot").deleteRecursively()
        java.io.File(ctx.filesDir, "restore-journal").delete()
        java.io.File(ctx.filesDir, "restore-kept-proof").delete()
        service.swapFault = null
        service.journalFault = null
        service.keptLogLookup = null
        service.presenceLookup = null
    }

    /** A stop that stands in for the process being killed: nothing in the service catches it. */
    private class SimulatedStop : Exception("the process stopped here")

    /**
     * The service does blocking database and file work, and the app calls it from a background
     * coroutine; Room refuses that work on the test's main thread, so each case runs there too.
     */
    private fun <T> io(block: () -> T): T {
        var outcome: Result<T>? = null
        val worker = Thread { outcome = runCatching(block) }
        worker.start()
        worker.join()
        return outcome!!.getOrThrow()
    }

    /** An opening balance of 1000 and one expense of 25, so a restored ledger is visibly different. */
    private fun seed(db: KoshariDatabase, amount: String = "1000.00") {
        val cash = Account("acc-cash", "Cash", AccountKind.CASH)
        val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
        val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
        val store = LedgerStore(db)
        store.saveAccounts(listOf(cash))
        store.saveCategories(listOf(opening, food))
        val ledger = Ledger(
            accounts = mapOf(cash.id to cash),
            categories = mapOf(opening.id to opening, food.id to food),
        )
        val event = ledger.postOpeningBalance(cash.id, egp(amount), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveAccounts(listOf(cash), mapOf(cash.id to event.id))
        ledger.postExpense(cash.id, food.id, egp("25.00"), LocalDate.of(2026, 1, 2), t0.plusSeconds(60), "koshari")
        // The watermark is whatever the database holds: saveAccounts may or may not have persisted the
        // opening event as an event row, and the posting has to start after what is actually there.
        store.savePosting(ledger, fromSeqExclusive = db.eventDao().maxSeq())
    }

    /** One more expense on the seeded cash account: committed, and still only in the log. */
    private fun seedExpense(db: KoshariDatabase, amount: String) {
        val store = LedgerStore(db)
        val ledger = store.readStored()
        ledger.postExpense(
            "acc-cash", "cat-food", egp(amount), LocalDate.of(2026, 1, 3), t0.plusSeconds(120), "extra",
        )
        store.savePosting(ledger, fromSeqExclusive = db.eventDao().maxSeq())
    }

    private fun backupOf(db: KoshariDatabase, groups: Set<KoshariBackup.Group> = KoshariBackup.Group.ALL): ByteArray {
        val out = ByteArrayOutputStream()
        service.exportTo(db, out, appVersion = "0.1.0-phase1", groups = groups)
        return out.toByteArray()
    }

    private fun balanceOfLive(): Money {
        val db = live()
        val balance = LedgerStore(db).readStored().balanceOf("acc-cash")
        db.close()
        return balance
    }

    @Test
    fun `a restore replaces the ledger, keeps the old one, and undo puts it back`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        assertEquals(egp("975.00"), LedgerStore(db).readStored().balanceOf("acc-cash"))
        assertFalse(service.canUndo())

        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo(), "the replaced database is kept until the user decides")
        assertEquals(egp("475.00"), balanceOfLive())

        service.undoLastRestore(live())
        assertEquals(egp("975.00"), balanceOfLive())
        assertFalse(service.canUndo(), "undo forgets the snapshot it used")
    }

    @Test
    fun `an undo is refused when the kept ledger cannot be migrated, and nothing is consumed`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo())
        assertEquals(egp("475.00"), balanceOfLive())

        // The kept ledger says it is a schema-12 file while it already carries the two columns the
        // 12 to 13 step adds, so that step fails on a duplicate column. A read-only open and a
        // quick_check both pass on it, because SQLite runs no migration: this is the copy that used
        // to be consumed by an undo, leaving the user on a ledger the app then could not open.
        val kept = java.io.File(dbDir(), "restore-previous.db")
        android.database.sqlite.SQLiteDatabase.openDatabase(
            kept.path,
            null,
            android.database.sqlite.SQLiteDatabase.OPEN_READWRITE,
        ).use { raw -> raw.execSQL("PRAGMA user_version = 12") }
        val keptBytes = kept.readBytes()

        val refusal = assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(live()) }
        assertTrue(
            refusal.message.orEmpty().contains("cannot be opened"),
            "the undo says why it refused, got: ${refusal.message}",
        )

        // Nothing was consumed: the ledger the user is on is untouched, the kept copy is still there
        // byte for byte, and the undo is still offered.
        assertEquals(egp("475.00"), balanceOfLive())
        assertTrue(service.canUndo(), "the record still says a restore is waiting for a decision")
        assertTrue(kept.isFile, "the kept ledger is still on the device")
        assertTrue(
            kept.readBytes().contentEquals(keptBytes),
            "the refused undo changed nothing in the kept copy",
        )
    }

    /**
     * Issue 118, item 23: the document used to be read into memory with no ceiling, so a wrong pick
     * was an OutOfMemoryError rather than a message. The refusal names the limit, and nothing on the
     * device changes.
     */
    @Test
    fun `a file larger than a backup can be is refused without being read into memory`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val before = LedgerStore(db).readStored().balanceOf("acc-cash")
        // A stream that reports a container start and then keeps going past the ceiling. It counts
        // what was actually pulled, so the case can also say the read stopped at the limit.
        var served = 0L
        // Finite, so a reader with no ceiling finishes and fails on the content instead of hanging:
        // what this case is about is the refusal's message and where the read stopped.
        val limit = 33L * 1024 * 1024
        val oversized = object : java.io.InputStream() {
            private var n = 0L
            override fun read(): Int {
                if (n >= limit) return -1
                n++
                served++
                return if (n == 1L) '{'.code else 'x'.code
            }
        }
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, oversized, null)
        }
        assertTrue(
            failure.message!!.contains("32 MB"),
            failure.message!!,
        )
        assertTrue(
            served <= 33L * 1024 * 1024,
            "the read must stop near the ceiling rather than run away: served $served",
        )
        assertFalse(service.canUndo())
        assertEquals(before, LedgerStore(db).readStored().balanceOf("acc-cash"))
        db.close()
    }

    @Test
    fun `a file that does not start like a container is refused before it is read`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream("not a backup at all".toByteArray()), null)
        }
        assertTrue(
            failure.message!!.contains("does not start like a Koshari backup"),
            failure.message!!,
        )
        assertFalse(service.canUndo())
        db.close()
    }

    @Test
    fun `a file that cannot be restored leaves the live ledger untouched and keeps no snapshot`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val before = LedgerStore(db).readStored().balanceOf("acc-cash")

        val failure = assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream("{ not a backup }".toByteArray()), null)
        }
        assertTrue(failure.message!!.contains("not a Koshari backup"), failure.message!!)
        assertFalse(service.canUndo())
        assertEquals(before, LedgerStore(db).readStored().balanceOf("acc-cash"))
        db.close()
    }

    @Test
    fun `a wrong passphrase leaves the live ledger untouched`() = io {
        val src = source()
        seed(src)
        val out = ByteArrayOutputStream()
        service.exportTo(src, out, appVersion = "0.1.0-phase1", passphrase = "right".toCharArray())
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        val before = LedgerStore(db).readStored().balanceOf("acc-cash")
        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(out.toByteArray()), "wrong".toCharArray())
        }
        assertFalse(service.canUndo())
        assertEquals(before, LedgerStore(db).readStored().balanceOf("acc-cash"))
        db.close()
    }

    @Test
    fun `undo without a restore to undo says so instead of touching the database`() = io {
        val db = live()
        seed(db)
        val before = LedgerStore(db).readStored().balanceOf("acc-cash")
        val failure = assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(db) }
        assertTrue(failure.message!!.contains("no restore to undo"), failure.message!!)
        assertEquals(before, LedgerStore(db).readStored().balanceOf("acc-cash"))
        db.close()
    }

    @Test
    fun `confirming a restore drops the kept database, so undo is no longer offered`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo())
        service.confirmRestore()
        assertFalse(service.canUndo())
        assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(live()) }
        assertEquals(egp("475.00"), balanceOfLive())
    }

    @Test
    fun `a second restore is refused while the first one is waiting to be kept or undone`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val first = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(first), null)
        assertTrue(service.takeDatabaseClosed())

        // The ledger the second restore would be taken from is the one the first one installed.
        val live1 = live()
        val second = backupOf(live1)
        val refusal = assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(live1, ByteArrayInputStream(second), null)
        }
        assertTrue(
            refusal.message!!.contains("waiting for you to keep or undo"),
            refusal.message!!,
        )
        assertFalse(service.takeDatabaseClosed(), "a refused restore never touches the live database")
        assertEquals(egp("475.00"), LedgerStore(live1).readStored().balanceOf("acc-cash"))

        // The kept ledger is still the one the first restore replaced, so undo still reaches it.
        service.undoLastRestore(live1)
        assertEquals(egp("975.00"), balanceOfLive())
        assertFalse(service.canUndo())
    }

    @Test
    fun `a rejected file never closes the live database, so the app keeps using it`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream("{ not a backup }".toByteArray()), null)
        }
        assertFalse(service.takeDatabaseClosed())
        assertEquals(egp("975.00"), LedgerStore(db).readStored().balanceOf("acc-cash"))
        db.close()
    }

    @Test
    fun `a backup saved with a passphrase restores with it`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val out = ByteArrayOutputStream()
        service.exportTo(src, out, appVersion = "0.1.0-phase1", passphrase = "right horse".toCharArray())
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(out.toByteArray()), "right horse".toCharArray())
        assertTrue(service.takeDatabaseClosed())
        assertEquals(egp("475.00"), balanceOfLive())
        assertTrue(service.canUndo())
        service.confirmRestore()
    }

    @Test
    fun `a selective export writes the groups the user chose`() = io {
        val db = live()
        seed(db)
        val text = String(backupOf(db, setOf(KoshariBackup.Group.DEBTS)), Charsets.UTF_8)
        val groups = Json.parseToJsonElement(text).jsonObject.getValue("groups").jsonArray
            .map { it.jsonPrimitive.content }
        assertEquals(listOf("debts"), groups)
        db.close()
    }

    @Test
    fun `an interrupted restore leaves the ledger it replaced in place`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.swapFault = { step -> if (step == BackupService.STEP_BEFORE_REPLACE) throw SimulatedStop() }
        assertFailsWith<SimulatedStop> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        assertTrue(service.takeDatabaseClosed(), "the handle was closed before the swap ran")
        service.swapFault = null

        // Nothing has opened the database since the stop: this is the next start of the app.
        service.recoverInterruptedRestore()

        assertFalse(service.canUndo(), "an interrupted restore is not a restore waiting for a decision")
        assertEquals(egp("975.00"), balanceOfLive())

        // The gate that proves recovery settled the transition rather than leaving it untouched:
        // a later restore is not blocked by the record of the interrupted one.
        service.restoreFrom(live(), ByteArrayInputStream(backup), null)
        assertEquals(egp("475.00"), balanceOfLive())
    }

    /**
     * Issue 118, item 22: a stop between keeping the copy and recording the replacement must not
     * offer an undo. The record is written only after the copy is complete and synced, which is what
     * keeps a partial copy out of `canUndo`: a file is not a decision, and the moment the copy is
     * freshest is the moment to say so.
     */
    @Test
    fun `a stop after the kept copy but before the record offers no undo`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.swapFault = { step -> if (step == BackupService.STEP_AFTER_KEEP_COPY) throw SimulatedStop() }
        assertFailsWith<SimulatedStop> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        service.swapFault = null

        // The two preconditions the claim depends on, asserted rather than assumed: the copy is
        // there, and no record of a replacement exists yet. Without them the case would pass if the
        // copy were skipped, or if REPLACING were recorded before it (canUndo refuses that phase
        // too), and it would be asserting a nearby property rather than the ordering it names.
        val kept = java.io.File(ctx.getDatabasePath("koshari.db").parentFile, "restore-previous.db")
        assertTrue(kept.exists(), "the kept copy must exist at this step")
        val journal = java.io.File(ctx.filesDir, "restore-journal")
        assertTrue(
            !journal.exists() || journal.readText().isBlank(),
            "no record of a replacement may exist before the copy is complete",
        )
        assertFalse(service.canUndo(), "a kept copy with no record of a replacement is not a decision")
        service.recoverInterruptedRestore()
        assertFalse(service.canUndo(), "recovery must not turn the copy into a decision")
        assertEquals(egp("975.00"), balanceOfLive())
    }

    @Test
    fun `a restore interrupted after the file was replaced is finished, and undo still reaches the old ledger`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.swapFault = { step -> if (step == BackupService.STEP_AFTER_REPLACE) throw SimulatedStop() }
        assertFailsWith<SimulatedStop> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        service.swapFault = null

        service.recoverInterruptedRestore()

        assertTrue(service.canUndo(), "the replacement happened, so the ledger it replaced is kept")
        assertEquals(egp("475.00"), balanceOfLive())
        service.undoLastRestore(live())
        assertEquals(egp("975.00"), balanceOfLive())
        assertFalse(service.canUndo())
    }

    @Test
    fun `a kept copy with no record of a replacement is not offered as an undo`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val dir = ctx.getDatabasePath("koshari.db").parentFile
        // A copy left behind by a failed restore or an interrupted undo is a file, not a decision.
        java.io.File(dir, "koshari.db").copyTo(java.io.File(dir, "restore-previous.db"), overwrite = true)
        db.close()

        assertFalse(service.canUndo(), "a file on its own is not a decision waiting to be made")
        service.recoverInterruptedRestore()
        assertFalse(java.io.File(dir, "restore-previous.db").exists())
    }

    @Test
    fun `the ledger kept for undo includes a write that committed just before the restore`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        seedExpense(db, "10.00")
        assertEquals(egp("965.00"), LedgerStore(db).readStored().balanceOf("acc-cash"))

        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        service.undoLastRestore(live())

        assertEquals(egp("965.00"), balanceOfLive(), "the kept ledger is the one that was on disk")
    }

    /** The record this version writes, for a case that has to start from a state on disk. */
    private fun record(phase: RestorePhase) =
        RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).write(phase)

    private fun dbDir() = ctx.getDatabasePath("koshari.db").parentFile

    /** The answer the app gets from the filesystem, for a seam that answers one path itself. */
    private fun presence(file: java.io.File): Boolean? {
        val path = file.toPath()
        return when {
            java.nio.file.Files.exists(path) -> true
            java.nio.file.Files.notExists(path) -> false
            else -> null
        }
    }

    @Test
    fun `a record that cannot be read stops a restore and deletes nothing`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val backup = backupOf(db)
        // The kept ledger is on the device and the record beside it cannot be understood.
        java.io.File(dbDir(), "koshari.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        java.io.File(ctx.filesDir, "restore-journal").writeText("phase=banana\n", Charsets.UTF_8)

        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        db.close()

        // Recovery does not guess at a phase, and it does not let the app start either: the live file
        // may be missing what its log held, so nothing is opened on a guess.
        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }
        assertTrue(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "a record that cannot be read must not delete the ledger it may be keeping",
        )
        assertFalse(service.canUndo())
        assertEquals(egp("975.00"), balanceOfLive())
    }

    @Test
    fun `a restore is refused while an unfinished transition still owns the files`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        // A record left by a restore that stopped before its rename, with the staged file still there.
        java.io.File(dbDir(), "restore-temp.db").writeText("staged", Charsets.UTF_8)
        record(RestorePhase.REPLACING)

        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        db.close()

        // Recovery is what finishes it, and it leaves the ledger the app had.
        service.recoverInterruptedRestore()
        assertFalse(java.io.File(dbDir(), "restore-temp.db").exists())
        assertEquals(egp("975.00"), balanceOfLive())
    }

    @Test
    fun `a restore whose record cannot be written after the swap still offers the ledger it replaced`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.journalFault = { phase ->
            if (phase == RestorePhase.REPLACED) {
                throw KoshariBackup.BackupException("the record could not be written")
            }
        }
        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        assertTrue(service.takeDatabaseClosed())
        service.journalFault = null

        // The record still says the swap is in progress, so a second restore must not run over the
        // copy the first one holds before the user has decided about it.
        val second = live()
        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(second, ByteArrayInputStream(backup), null)
        }
        second.close()

        service.recoverInterruptedRestore()
        assertTrue(service.canUndo(), "the ledger the restore replaced is still offered")
        assertEquals(egp("475.00"), balanceOfLive())
        service.undoLastRestore(live())
        assertEquals(egp("975.00"), balanceOfLive())
    }

    @Test
    fun `an undo whose record is installed but not durable keeps the restore it would undo`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo(), "the restore is waiting for a decision")

        // The record's rename lands and its directory flush does not, which is the failure that used
        // to end the decision even though no file had moved. It is one flush, so the compensating
        // write of the earlier phase goes through.
        var fired = false
        service.journalSyncFault = {
            if (!fired) {
                fired = true
                throw KoshariBackup.BackupException("the directory could not be flushed")
            }
        }
        assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(live()) }
        service.journalSyncFault = null

        assertTrue(service.canUndo(), "the undo never started, so the restore it would undo is still offered")
        service.undoLastRestore(live())
        assertEquals(egp("975.00"), balanceOfLive())
    }

    @Test
    fun `an undo whose record cannot be written keeps the restore it would undo`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo(), "the restore is waiting for a decision")

        // The fault fires before the record's rename, so the record on disk still says REPLACED:
        // the failure must leave that decision alone, not end it.
        service.journalFault = { phase ->
            if (phase == RestorePhase.UNDOING) {
                throw KoshariBackup.BackupException("the record could not be written")
            }
        }
        assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(live()) }
        service.journalFault = null

        assertTrue(service.canUndo(), "the undo never started, so the restore is still offered")
        service.undoLastRestore(live())
        assertEquals(egp("975.00"), balanceOfLive())
    }

    @Test
    fun `an undo interrupted before it moved the kept ledger is finished on the next start`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo())
        // The undo is recorded and the process stops before the kept ledger is moved back.
        record(RestorePhase.UNDOING)

        service.recoverInterruptedRestore()

        assertFalse(service.canUndo())
        assertEquals(egp("975.00"), balanceOfLive(), "the undo is finished, not abandoned")

        // The gate that proves recovery cleared the record rather than leaving UNDOING behind: a
        // restore is refused while an unfinished transition owns the files, so this one has to go
        // through.
        val next = source()
        seed(next, amount = "500.00")
        val nextBackup = backupOf(next)
        next.close()
        service.restoreFrom(live(), ByteArrayInputStream(nextBackup), null)
        assertEquals(egp("475.00"), balanceOfLive())
    }

    @Test
    fun `an undo interrupted after the kept ledger was moved back is not repeated`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo())
        // The rename ran and the process stopped before the record was cleared: the kept ledger is
        // the live one now and there is no kept copy left.
        java.io.File(dbDir(), "koshari.db-wal").delete()
        java.io.File(dbDir(), "koshari.db-shm").delete()
        java.io.File(dbDir(), "koshari.db").delete()
        assertTrue(
            java.io.File(dbDir(), "restore-previous.db").renameTo(java.io.File(dbDir(), "koshari.db")),
            "the undo's rename happened before the process stopped",
        )
        record(RestorePhase.UNDOING)

        service.recoverInterruptedRestore()

        assertFalse(service.canUndo())
        assertEquals(egp("975.00"), balanceOfLive(), "the ledger the undo put back is the live one")
        assertFalse(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "recovery did not repeat the undo it found finished",
        )
        assertFalse(
            java.io.File(ctx.filesDir, "restore-journal").exists(),
            "recovery cleared the record instead of leaving a finished undo recorded",
        )
    }

    @Test
    fun `a pending undo from the first backup implementation is offered after the upgrade`() = io {
        // The first implementation kept the ledger it replaced as a dump in restore-snapshot.
        val src = source()
        seed(src, amount = "1000.00")
        val dump = String(backupOf(src), Charsets.UTF_8)
        src.close()
        val snapshot = java.io.File(ctx.filesDir, "restore-snapshot")
        snapshot.mkdirs()
        java.io.File(snapshot, "previous.json").writeText(dump, Charsets.UTF_8)

        val db = live()
        seed(db, amount = "500.00")
        db.close()

        service.recoverInterruptedRestore()

        assertTrue(service.canUndo(), "the ledger the old version kept is still offered")
        assertEquals(egp("475.00"), balanceOfLive(), "the live ledger is the one the old version restored")
        service.undoLastRestore(live())
        assertEquals(egp("975.00"), balanceOfLive())
        assertFalse(snapshot.exists(), "the dump is gone once it is a decision this version can act on")
    }

    @Test
    fun `the ledger kept for undo includes a write that commits while the restore is staged`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        val staged = java.util.concurrent.CountDownLatch(1)
        val go = java.util.concurrent.CountDownLatch(1)
        service.swapFault = { step ->
            if (step == BackupService.STEP_BEFORE_CLOSE) {
                staged.countDown()
                go.await(10, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        var outcome: Result<Unit>? = null
        val worker = Thread {
            outcome = runCatching { service.restoreFrom(db, ByteArrayInputStream(backup), null) }
        }
        worker.start()
        assertTrue(
            staged.await(10, java.util.concurrent.TimeUnit.SECONDS),
            "the restore reached the point where the staged file is complete",
        )
        // The write lands while the restore is between staging the new ledger and closing the live
        // handle: it is committed, and it is not in the backup being restored.
        seedExpense(db, "10.00")
        assertEquals(egp("965.00"), LedgerStore(db).readStored().balanceOf("acc-cash"))
        go.countDown()
        worker.join(10_000)
        service.swapFault = null
        assertTrue(outcome?.isSuccess == true, "the restore finished: ${outcome?.exceptionOrNull()}")

        service.undoLastRestore(live())
        assertEquals(
            egp("965.00"),
            balanceOfLive(),
            "the kept ledger holds the write that committed while the restore was staged",
        )
    }

    @Test
    fun `a database whose log still holds transactions is folded into one file before it is moved`() = io {
        val open = openKoshariDatabase(ctx, "source.db")
        seed(open)
        // The files are copied while the database is open, so the newest transactions are in its log
        // and the database file on its own is not the whole ledger.
        java.io.File(dbDir(), "source.db").copyTo(java.io.File(dbDir(), "restore-temp.db"), overwrite = true)
        val sourceWal = java.io.File(dbDir(), "source.db-wal")
        if (sourceWal.exists()) {
            sourceWal.copyTo(java.io.File(dbDir(), "restore-temp.db-wal"), overwrite = true)
        }
        open.close()

        // Without a log carrying transactions there is nothing to fold, and a seal that did nothing
        // at all would pass this case. The copy has to be in the state the seal exists for.
        val wal = java.io.File(dbDir(), "restore-temp.db-wal")
        assertTrue(
            wal.exists() && wal.length() > 0L,
            "the staged copy carries a log with transactions in it, so sealing has work to do",
        )

        service.seal("restore-temp.db")

        assertFalse(wal.exists() && wal.length() > 0L, "the log is folded into the file")
        wal.delete()
        java.io.File(dbDir(), "restore-temp.db-shm").delete()
        val check = openKoshariDatabase(ctx, "restore-temp.db")
        assertEquals(egp("975.00"), LedgerStore(check).readStored().balanceOf("acc-cash"))
        check.close()
    }

    @Test
    fun `a restore does not install a ledger beside a log it cannot remove`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        db.close()

        // A side file that cannot be removed, as a directory that is not empty: a ledger installed
        // beside it would be read with another file's transactions replayed into it, so the install
        // must not happen. It is the shared-memory file rather than the log because the kept copy
        // does not carry a `-shm`, so the copy and the seal before the swap still succeed and this
        // test reaches the removal guard instead of failing earlier for an unrelated reason.
        val shm = java.io.File(dbDir(), "koshari.db-shm")
        shm.mkdirs()
        java.io.File(shm, "occupied").writeText("x", Charsets.UTF_8)
        try {
            assertFailsWith<KoshariBackup.BackupException> {
                service.restoreFrom(db, ByteArrayInputStream(backup), null)
            }
        } finally {
            java.io.File(shm, "occupied").delete()
            shm.delete()
        }

        assertEquals(egp("975.00"), balanceOfLive(), "the live ledger was never replaced")
        service.recoverInterruptedRestore()
        assertEquals(egp("975.00"), balanceOfLive())
        assertFalse(service.canUndo(), "nothing was replaced, so there is nothing to undo")
    }

    @Test
    fun `an undo that stops before its rename leaves the live ledger and its log as they were`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        val restored = live()
        // A write that is committed on the restored ledger and still only in its log.
        seedExpense(restored, "10.00")
        // A second connection is what keeps the log live across the close the undo performs: on its
        // own, closing the last connection folds the log into the file and there is nothing to lose.
        val other = android.database.sqlite.SQLiteDatabase.openDatabase(
            java.io.File(dbDir(), "koshari.db").path,
            null,
            android.database.sqlite.SQLiteDatabase.OPEN_READWRITE,
        )
        assertTrue(
            java.io.File(dbDir(), "koshari.db-wal").length() > 0L,
            "the write is in the log, not in the database file",
        )

        // The undo is stopped at its rename, after the log has been moved aside, which is the point
        // this case has to reach: stopped any earlier, the rollback would have nothing to put back.
        service.swapFault = { step ->
            if (step == BackupService.STEP_UNDO_BEFORE_REPLACE) {
                assertTrue(
                    java.io.File(dbDir(), "koshari.db-wal.moving").exists(),
                    "the undo moved the log aside before its rename",
                )
                throw SimulatedStop()
            }
        }

        assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(restored) }
        service.swapFault = null

        // The undo was rolled back, so the restore it would have undone is still the user's to
        // decide: a record left at UNDOING would finish the undo at the next start instead.
        assertTrue(service.canUndo(), "the restore the undo would have undone is still offered")

        // The log is checked before any handle is closed: closing the last connection folds the log
        // into the file and deletes it, which is the state this case has to see first.
        assertTrue(
            java.io.File(dbDir(), "koshari.db-wal").exists(),
            "the log is back where the database looks for it",
        )
        assertFalse(
            java.io.File(dbDir(), "koshari.db-wal.moving").exists(),
            "nothing is left where the undo moved the log",
        )
        other.close()
        assertEquals(
            egp("465.00"),
            balanceOfLive(),
            "the write that was only in the log survived the failed undo",
        )
    }

    @Test
    fun `a restore does not run over a pending undo from the first implementation`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val backup = backupOf(db)
        // The dump the first implementation kept, with nothing here that can read it: it is the only
        // copy of the ledger that version replaced, so a restore must not run over it.
        val dir = java.io.File(ctx.filesDir, "restore-snapshot")
        dir.mkdirs()
        java.io.File(dir, "previous.json").writeText("not a backup this version can read", Charsets.UTF_8)

        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        db.close()

        assertTrue(
            java.io.File(dir, "previous.json").exists(),
            "the only copy of the replaced ledger is still on the device",
        )
        assertEquals(egp("975.00"), balanceOfLive(), "the live ledger is untouched")
    }

    @Test
    fun `a legacy dump is put back as the live ledger when the live one is missing`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()
        val dir = java.io.File(ctx.filesDir, "restore-snapshot")
        dir.mkdirs()
        java.io.File(dir, "previous.json").writeText(String(backup, Charsets.UTF_8), Charsets.UTF_8)

        // Nothing is live, and the dump is the only ledger there is.
        service.recoverInterruptedRestore()

        assertEquals(egp("475.00"), balanceOfLive(), "the dump is the ledger the app starts on")
        assertFalse(dir.exists(), "the dump is gone once it is the live ledger")
    }

    @Test
    fun `a rescue interrupted after its rename is completed, not offered as an undo`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        // As a stop between the rescue's rename and its cleanup leaves the device: the rescued
        // ledger live, the dump it came from, and the record that says the rescue was in progress.
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        val dir = java.io.File(ctx.filesDir, "restore-snapshot")
        dir.mkdirs()
        java.io.File(dir, "previous.json").writeText(String(backup, Charsets.UTF_8), Charsets.UTF_8)
        record(RestorePhase.RESCUING)

        service.recoverInterruptedRestore()

        assertFalse(service.canUndo(), "the dump held the live ledger itself, so there is nothing to undo")
        assertEquals(egp("475.00"), balanceOfLive())
        assertFalse(dir.exists(), "the spent dump is gone")

        // The gate that proves the record was cleared rather than left behind: a restore is refused
        // while an unfinished transition owns the files, so this one has to go through.
        val next = source()
        seed(next, amount = "500.00")
        val nextBackup = backupOf(next)
        next.close()
        service.restoreFrom(live(), ByteArrayInputStream(nextBackup), null)
        assertEquals(egp("475.00"), balanceOfLive())
    }

    @Test
    fun `a restore is refused when the ledger it replaces could not be kept`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        // The kept copy is gone between being made and the swap that depends on it. Without a copy
        // there is nothing to undo to, so the ledger must not be replaced at all.
        service.swapFault = { step ->
            if (step == BackupService.STEP_AFTER_KEEP_COPY) {
                java.io.File(dbDir(), "restore-previous.db").delete()
            }
        }
        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        service.swapFault = null

        assertEquals(egp("975.00"), balanceOfLive(), "the live ledger was not replaced")
        assertFalse(service.canUndo(), "nothing was replaced, so there is nothing to undo")
    }

    @Test
    fun `a keep does not delete the kept ledger when the live path is not a database`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        // The live path is a directory, which `exists()` reports as present.
        val livePath = java.io.File(dbDir(), "koshari.db")
        livePath.delete()
        livePath.mkdirs()
        record(RestorePhase.KEEPING)
        try {
            assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }

            assertTrue(
                java.io.File(dbDir(), "restore-previous.db").exists(),
                "the only real ledger is still there",
            )
        } finally {
            livePath.delete()
        }
    }

    @Test
    fun `a rescue is not installed beside the log of the file that is gone`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()
        val dir = java.io.File(ctx.filesDir, "restore-snapshot")
        dir.mkdirs()
        java.io.File(dir, "previous.json").writeText(String(backup, Charsets.UTF_8), Charsets.UTF_8)
        record(RestorePhase.RESCUING)
        dbDir().mkdirs()

        // A log left behind by the live file that is gone. Installed beside the rescued ledger it
        // would be replayed into it, so the rescue removes it first.
        val staleWal = java.io.File(dbDir(), "koshari.db-wal")
        staleWal.writeBytes(ByteArray(4096) { 7 })

        // Stopped at the instant the rescued ledger is in place: the log has to be gone already,
        // because a stop here is followed by a start that retires the dump without looking again.
        service.swapFault = { step ->
            if (step == BackupService.STEP_AFTER_RESCUE_REPLACE) {
                assertFalse(staleWal.exists(), "the stale log is gone before the rescued ledger is installed")
                throw SimulatedStop()
            }
        }
        assertFailsWith<SimulatedStop> { service.recoverInterruptedRestore() }
        service.swapFault = null

        // The stop left the record and the dump in place, and the next start finishes the rescue.
        service.recoverInterruptedRestore()

        assertFalse(staleWal.exists(), "the stale log is gone before the rescued ledger is installed")
        assertEquals(egp("475.00"), balanceOfLive(), "the rescued ledger is the one the app starts on")
    }

    @Test
    fun `a converted legacy undo is finished at the next start instead of being offered twice`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        val dumpText = String(backupOf(src), Charsets.UTF_8)
        src.close()

        // The live ledger is the one the old version restored, the kept copy has already been
        // imported from the dump, and the record says the conversion ran before the dump went.
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        val dir = java.io.File(ctx.filesDir, "restore-snapshot")
        dir.mkdirs()
        java.io.File(dir, "previous.json").writeText(dumpText, Charsets.UTF_8)
        record(RestorePhase.MIGRATED)

        service.recoverInterruptedRestore()

        assertTrue(service.canUndo(), "the converted copy is the undo the old version kept")
        assertFalse(dir.exists(), "the dump is retired before the decision is offered")
        service.undoLastRestore(live())
        assertEquals(egp("975.00"), balanceOfLive())
    }

    @Test
    fun `a rescue interrupted before its rename runs again on the next start`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        // As a stop before the rescue's rename leaves the device: the dump, the record, no live
        // ledger.
        val dir = java.io.File(ctx.filesDir, "restore-snapshot")
        dir.mkdirs()
        java.io.File(dir, "previous.json").writeText(String(backup, Charsets.UTF_8), Charsets.UTF_8)
        record(RestorePhase.RESCUING)

        service.recoverInterruptedRestore()

        assertEquals(egp("475.00"), balanceOfLive(), "the rescue ran again and put the dump back as the live ledger")
        assertFalse(dir.exists(), "the dump is gone once it is the live ledger")
        assertFalse(service.canUndo(), "a rescue is not a restore waiting for a decision")

        // The gate that proves the retry cleared RESCUING: a restore is refused while an unfinished
        // transition owns the files.
        val next = source()
        seed(next, amount = "500.00")
        val nextBackup = backupOf(next)
        next.close()
        service.restoreFrom(live(), ByteArrayInputStream(nextBackup), null)
        assertEquals(egp("475.00"), balanceOfLive())
    }

    @Test
    fun `a replacement waiting for a decision is not offered when the live ledger is missing`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        db.close()
        java.io.File(dbDir(), "koshari.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        java.io.File(dbDir(), "koshari.db").delete()
        record(RestorePhase.REPLACED)

        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }

        assertTrue(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "the kept ledger is still the only copy, so it is still there",
        )
        assertFalse(java.io.File(dbDir(), "koshari.db").exists(), "no empty ledger was made to open")
    }

    @Test
    fun `keeping a restore never deletes the kept ledger before the live one is there`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        db.close()
        java.io.File(dbDir(), "koshari.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        java.io.File(dbDir(), "koshari.db").delete()
        record(RestorePhase.KEEPING)

        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }

        assertTrue(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "the kept ledger is the only copy, so it is not deleted",
        )
    }

    @Test
    fun `keeping a restore with no live ledger deletes nothing`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val backup = backupOf(db)
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        // The kept copy is the only ledger left, and a keep is asked for directly.
        java.io.File(dbDir(), "koshari.db").delete()

        assertFailsWith<KoshariBackup.BackupException> { service.confirmRestore() }

        assertTrue(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "the kept ledger is still the only copy, so it is not deleted",
        )
    }

    @Test
    fun `a rollback that finished before its record was cleared does not block the next restore`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        // A restore that rolled back and stopped before clearing its record: the staged file and the
        // kept copy are both gone, and the live ledger is whatever was already there.
        record(RestorePhase.REPLACING)
        java.io.File(dbDir(), "restore-temp.db").delete()
        java.io.File(dbDir(), "restore-previous.db").delete()

        service.recoverInterruptedRestore()

        assertFalse(service.canUndo(), "there is no decision to offer")
        assertEquals(egp("475.00"), balanceOfLive(), "the live ledger is the one it already was")
        // A restore is accepted straight away rather than refused by a record for a finished rollback.
        service.restoreFrom(live(), ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo(), "the second restore ran and kept the ledger it replaced")
    }

    @Test
    fun `a swap that lost its staged file is put back, not read as a completed restore`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        db.close()
        // The shape a failed swap leaves (issue 118, item 127): the staged file removed before the
        // rename, the record saying the swap was coming, the kept copy holding the postings, and
        // the mark saying the swap was never confirmed finished. Read from the staged file alone,
        // this is indistinguishable from a rename that ran, and keeping the restore then deletes
        // the only complete copy.
        java.io.File(dbDir(), "koshari.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        java.io.File(ctx.filesDir, "restore-swap-mark").writeText("the swap was about to run\n", Charsets.UTF_8)
        record(RestorePhase.REPLACING)
        assertFalse(java.io.File(dbDir(), "restore-temp.db").exists())

        service.recoverInterruptedRestore()

        assertFalse(service.canUndo(), "the restore never completed, so there is no replacement to decide about")
        assertFalse(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "the kept ledger went back into place instead of being offered as a decision",
        )
        assertFalse(
            java.io.File(ctx.filesDir, "restore-swap-mark").exists(),
            "the mark goes with the record it belongs to",
        )
        assertEquals(egp("975.00"), balanceOfLive(), "the ledger the app had is the one that is live")
    }

    @Test
    fun `without the mark a record with no staged file is still a completed restore`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        db.close()
        // The control for the case above: the same files and the same record, with no mark. This is
        // a rename that ran, and it still offers the ledger it replaced.
        java.io.File(dbDir(), "koshari.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        record(RestorePhase.REPLACING)

        service.recoverInterruptedRestore()

        assertTrue(service.canUndo(), "a rename that ran leaves a decision to make")
        assertEquals(egp("975.00"), balanceOfLive())
    }

    @Test
    fun `a completed restore leaves no mark behind`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)

        assertFalse(
            java.io.File(ctx.filesDir, "restore-swap-mark").exists(),
            "a finished swap clears the mark it wrote",
        )
        assertTrue(service.canUndo(), "the ledger it replaced is still the user's to keep or undo")
    }

    @Test
    fun `a legacy dump that cannot be restored stops the start when it is the only ledger`() = io {
        val dir = java.io.File(ctx.filesDir, "restore-snapshot")
        dir.mkdirs()
        java.io.File(dir, "previous.json").writeText("not a backup this version can read", Charsets.UTF_8)

        // Nothing is live, so the dump is the only ledger there is.
        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }

        assertTrue(
            java.io.File(dir, "previous.json").exists(),
            "the only copy of the ledger is still on the device",
        )
        assertFalse(
            java.io.File(dbDir(), "koshari.db").exists(),
            "no empty ledger was created to open",
        )
    }

    @Test
    fun `a record carrying two phases is refused rather than guessed at`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val backup = backupOf(db)
        java.io.File(ctx.filesDir, "restore-journal").writeText(
            "phase=keeping\nphase=replaced\n", Charsets.UTF_8,
        )

        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        db.close()

        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }
        assertEquals(egp("975.00"), balanceOfLive(), "the live ledger is untouched")
    }

    @Test
    fun `a restore says the live file changed, so a handle opened before it is not reused`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        val before = BackupService.transitions
        val seen = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val listener: (Long) -> Unit = { count -> seen.add(count) }
        BackupService.addTransitionListener(listener)
        try {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        } finally {
            BackupService.removeTransitionListener(listener)
        }

        assertTrue(
            BackupService.transitions > before,
            "the shell reopens the database on this count, which is what an activity recreated " +
                "mid-restore relies on",
        )
        // A counter that never reaches a listener is a shell that keeps drawing through the handle
        // the restore just replaced, so the callback is the thing under test here.
        assertTrue(
            seen.isNotEmpty() && seen.last() == BackupService.transitions,
            "the registered listener was told the new count",
        )
    }

    @Test
    fun `a legacy conversion that cannot be retried keeps the record and the kept ledger`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        // The live path holds something this app cannot open, so the conversion is retried from the
        // dump, and the dump is there but cannot be read.
        java.io.File(dbDir(), "koshari.db").writeBytes(ByteArray(2048) { 3 })
        val dir = java.io.File(ctx.filesDir, "restore-snapshot")
        dir.mkdirs()
        java.io.File(dir, "previous.json").mkdirs()
        record(RestorePhase.MIGRATED)
        val journal = RestoreJournal(java.io.File(ctx.filesDir, "restore-journal"))

        // Twice: the first attempt must leave the record and the kept ledger where a second start
        // can convert the dump again, instead of clearing the record and letting it be deleted.
        for (attempt in 1..2) {
            assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }
            assertTrue(
                java.io.File(dbDir(), "restore-previous.db").exists(),
                "attempt $attempt must not delete the ledger the retry could not rebuild",
            )
            assertEquals(
                RestorePhase.MIGRATED,
                journal.read(),
                "attempt $attempt leaves the record that keeps the kept ledger",
            )
        }
    }

    @Test
    fun `a rescue that cannot continue keeps the ledger it had already staged`() = io {
        val src = source()
        seed(src, amount = "500.00")
        src.close()
        // A rescue stopped after it wrote and flushed restore-temp.db, with neither the live file nor
        // the dump left: the staged ledger is the only copy there is.
        dbDir().mkdirs()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-temp.db"), overwrite = true,
        )
        record(RestorePhase.RESCUING)

        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }

        assertTrue(
            java.io.File(dbDir(), "restore-temp.db").exists(),
            "recovery must not delete the only ledger it has left",
        )
    }

    @Test
    fun `a restore that cannot check the live log does not replace the ledger`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        // The log's lookup cannot answer. An absent log and an unanswerable one are not the same
        // thing: the kept copy would be made without what the log holds, and the swap removes it.
        service.keptLogLookup = { null }
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        service.keptLogLookup = null

        assertTrue(failure.message!!.contains("write-ahead log"), failure.message!!)
        assertFalse(service.canUndo(), "the swap never started, so there is nothing to decide about")
        assertEquals(egp("975.00"), balanceOfLive(), "the live ledger was not replaced")
        assertTrue(service.takeDatabaseClosed(), "the caller is told the handle it holds is dead")
    }

    @Test
    fun `a failed swap keeps the record when the kept ledger cannot be found`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        // The swap finds no staged file, so it fails after the kept copy was made, and the rollback's
        // lookup of the kept copy cannot answer: an unanswerable answer is not a missing copy, and
        // clearing the record over it would let the next start delete the only ledger there is.
        service.swapFault = { step ->
            if (step == BackupService.STEP_BEFORE_CLOSE) {
                java.io.File(dbDir(), "restore-temp.db").delete()
            }
        }
        service.presenceLookup = { file ->
            if (file.name == "restore-previous.db") null else presence(file)
        }
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(backup), null)
        }
        service.swapFault = null
        service.presenceLookup = null

        assertTrue(failure.message!!.contains("still kept"), failure.message!!)
        assertTrue(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "the kept ledger is still there for the next start",
        )
        assertEquals(
            RestorePhase.REPLACING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays, so the next start puts the kept ledger back",
        )
        assertEquals(egp("975.00"), balanceOfLive(), "the live ledger was not replaced")
    }

    @Test
    fun `an undo replay that cannot rename puts the live log back`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        // A log beside the live ledger and a record that says an undo had started, which is what
        // recovery replays.
        val log = java.io.File(dbDir(), "koshari.db-wal")
        val parked = java.io.File(dbDir(), "koshari.db-wal.moving")
        log.writeBytes(ByteArray(4096) { 7 })
        val logBytes = log.readBytes()
        record(RestorePhase.UNDOING)

        // The rename is refused, without touching what it renames: the live log is parked for it and
        // has to come back, or the live ledger is left without what it held.
        service.swapFault = { step ->
            if (step == BackupService.STEP_UNDO_REPLAY_BEFORE_REPLACE) {
                assertFalse(log.exists(), "the live log is moved aside before the rename runs")
                assertTrue(parked.exists(), "the live log is parked for the rename")
                throw SimulatedStop()
            }
        }
        assertFailsWith<SimulatedStop> { service.recoverInterruptedRestore() }
        service.swapFault = null

        assertTrue(log.exists(), "the live log is back beside the ledger it belongs to")
        assertTrue(logBytes.contentEquals(log.readBytes()), "the live log is back with what it held")
        assertFalse(parked.exists(), "nothing is left moved aside")
        assertEquals(
            RestorePhase.UNDOING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays, so the next start finishes the undo",
        )

        // The refusal consumed nothing: the next start finishes the undo the user asked for.
        service.recoverInterruptedRestore()
        assertEquals(egp("975.00"), balanceOfLive(), "the kept ledger is the one the app starts on")
        assertFalse(service.canUndo(), "the undo is finished, not a decision to offer")
    }

    /**
     * A probe copy a killed process left is removed on the next start.
     *
     * The probe deletes its own copy when it returns, so only a kill inside it leaves one. It is a
     * named copy of the previous financial ledger in the app's private database directory, and no
     * other cleanup looked for it: it is not the live ledger, not the kept copy and not a staging
     * file.
     */
    @Test
    fun `a probe copy left by a killed process is removed at the next start`() = io {
        val leftover = java.io.File(dbDir(), "restore-check-123456789.db")
        leftover.writeBytes(ByteArray(64))
        assertTrue(leftover.exists(), "the fixture wrote the leftover")

        service.recoverInterruptedRestore()

        assertFalse(leftover.exists(), "the probe copy is not a ledger the app keeps")
    }

    /**
     * The deletion the Keep action promises covers those copies too: they hold the same ledger the
     * kept copy does, so a guarantee that left them behind would be describing a file still there.
     */
    @Test
    fun `keeping the restored ledger deletes a probe copy as well`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        record(RestorePhase.REPLACED)
        val leftover = java.io.File(dbDir(), "restore-check-987654321.db")
        leftover.writeBytes(ByteArray(64))

        service.confirmRestore()

        assertFalse(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "the kept ledger is gone",
        )
        assertFalse(leftover.exists(), "and so is the copy the probe made of it")
    }

    /**
     * A copy that cannot be deleted is not a deletion to report.
     *
     * The Keep action tells the user the previous ledger is gone, and a copy the probe made of that
     * ledger is that ledger. A sweep that stops on one of them leaves the record in place, so the
     * screen does not report a deletion that did not happen and the next start finishes it once the
     * copy can be removed.
     */
    @Test
    fun `a probe copy that cannot be deleted keeps the record and the next start finishes it`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        record(RestorePhase.REPLACED)
        // A directory with something in it: delete() refuses it, which is what a copy the device will
        // not let go of looks like from here.
        val stubborn = java.io.File(dbDir(), "restore-check-24681012.db")
        stubborn.mkdirs()
        java.io.File(stubborn, "pages").writeBytes(ByteArray(64))

        assertFailsWith<KoshariBackup.BackupException> { service.confirmRestore() }

        assertEquals(
            RestorePhase.KEEPING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays, so the next start finishes the deletion",
        )
        assertTrue(stubborn.exists(), "the copy the sweep could not delete is still there")

        // The start refuses while the copy is still there. Without this, deleting the KEEPING branch's
        // check would leave this case passing while a start cleared the record over a copy that is
        // still on the device.
        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }
        assertEquals(
            RestorePhase.KEEPING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays while the copy is still on the device",
        )

        // The copy can be removed now, and the next start completes what the Keep could not.
        java.io.File(stubborn, "pages").delete()
        stubborn.delete()
        service.recoverInterruptedRestore()

        assertFalse(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "the kept ledger is gone",
        )
        assertNull(
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record is cleared once every copy of that ledger is gone",
        )
    }

    /**
     * The proof is what spares the copy: a start that has it never runs the probe, so a device that
     * cannot make the copy still finishes the undo.
     *
     * This is the property the reuse claims. Asserting only that the proof file is cleaned up holds
     * whether or not the probe ran.
     */
    @Test
    fun `a matching proof finishes the undo without the probe copy`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        val kept = java.io.File(dbDir(), "restore-previous.db")
        java.io.File(dbDir(), "source.db").copyTo(kept, overwrite = true)
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        record(RestorePhase.UNDOING)
        java.io.File(ctx.filesDir, "restore-kept-proof").writeText("${KoshariDatabase.DB_VERSION}:${fingerprintOf(kept)}")
        // The full scratch copy of the kept ledger is the cost the proof exists to avoid, and here it
        // cannot be made at all.
        service.swapFault = { step ->
            if (step == BackupService.STEP_PROBE_BEFORE_COPY) throw java.io.IOException("no room")
        }

        service.recoverInterruptedRestore()

        assertEquals(egp("975.00"), balanceOfLive(), "the kept ledger was put back")
        assertFalse(service.canUndo(), "the undo is finished, not a decision to offer")
        assertFalse(
            java.io.File(ctx.filesDir, "restore-kept-proof").exists(),
            "the proof goes with the ledger it was about",
        )
    }

    /**
     * The same fault without a matching proof refuses the undo: the probe is the check, and a check
     * that cannot run is not a pass.
     */
    @Test
    fun `without a matching proof the same fault refuses the undo and keeps the record`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        val kept = java.io.File(dbDir(), "restore-previous.db")
        java.io.File(dbDir(), "source.db").copyTo(kept, overwrite = true)
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        record(RestorePhase.UNDOING)
        // A proof about some other file is not a proof about this one.
        java.io.File(ctx.filesDir, "restore-kept-proof").writeText("0".repeat(64))
        service.swapFault = { step ->
            if (step == BackupService.STEP_PROBE_BEFORE_COPY) throw java.io.IOException("no room")
        }

        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }

        assertTrue(kept.exists(), "the kept ledger was not consumed")
        assertEquals(
            RestorePhase.UNDOING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays, so the next start can finish the undo",
        )
    }

    @Test
    fun `an interrupted undo from a prior schema cannot reuse its proof`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        val kept = java.io.File(dbDir(), "restore-previous.db")
        java.io.File(dbDir(), "source.db").copyTo(kept, overwrite = true)
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        record(RestorePhase.UNDOING)
        val proof = java.io.File(ctx.filesDir, "restore-kept-proof")
        val fingerprint = fingerprintOf(kept)
        service.swapFault = { step ->
            if (step == BackupService.STEP_PROBE_BEFORE_COPY) throw java.io.IOException("cannot migrate scratch copy")
        }
        for (older in listOf(fingerprint, "${KoshariDatabase.DB_VERSION - 1}:$fingerprint")) {
            proof.writeText(older)
            assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }
            assertTrue(kept.exists(), "the kept ledger was not consumed")
            assertEquals(egp("475.00"), balanceOfLive(), "the live ledger was not replaced")
            assertEquals(RestorePhase.UNDOING, RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read())
        }
        service.swapFault = null
        service.recoverInterruptedRestore()
        assertEquals(egp("975.00"), balanceOfLive(), "only a successful new probe allows the exchange")
    }

    /** The SHA-256 the service records for a kept ledger, so a test can stand in for a kill. */
    private fun fingerprintOf(file: java.io.File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * A start that finishes an undo reuses the proof the undo recorded instead of copying the kept
     * ledger again.
     *
     * The proof is what the undo wrote before it recorded UNDOING: the kept ledger passed the checks
     * and these are its bytes. Re-proving that costs a full scratch copy on every start, which is a
     * start that can fail for want of room while both ledgers are readable.
     */
    @Test
    fun `a restart that finishes an undo reuses the recorded proof`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        val kept = java.io.File(dbDir(), "restore-previous.db")
        java.io.File(dbDir(), "source.db").copyTo(kept, overwrite = true)
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        record(RestorePhase.UNDOING)
        // The proof the undo wrote, about exactly these bytes.
        java.io.File(ctx.filesDir, "restore-kept-proof").writeText("${KoshariDatabase.DB_VERSION}:${fingerprintOf(kept)}")

        service.recoverInterruptedRestore()

        // The kept ledger is the one the app starts on, the decision is gone, and the proof with it.
        assertEquals(egp("975.00"), balanceOfLive(), "the kept ledger was put back")
        assertFalse(service.canUndo(), "the undo is finished, not a decision to offer")
        assertFalse(
            java.io.File(ctx.filesDir, "restore-kept-proof").exists(),
            "the proof goes with the ledger it was about",
        )
    }

    /**
     * A proof about a different file is not a check. When the kept ledger is not the file that
     * passed, the restart runs the full check and refuses rather than installing it.
     */
    @Test
    fun `a proof about another file does not stand in for the check`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        val kept = java.io.File(dbDir(), "restore-previous.db")
        java.io.File(dbDir(), "source.db").copyTo(kept, overwrite = true)
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        record(RestorePhase.UNDOING)
        java.io.File(ctx.filesDir, "restore-kept-proof").writeText("${KoshariDatabase.DB_VERSION}:${fingerprintOf(kept)}")
        // The kept file is damaged after the proof was written: it no longer carries the header a
        // ledger starts with, so it is not the file the proof describes and not one to put back.
        kept.writeBytes(ByteArray(4096) { 9 })

        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }

        assertTrue(kept.exists(), "the damaged kept ledger was not consumed")
        assertEquals(
            RestorePhase.UNDOING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays, so the next start can finish the undo",
        )
    }

    @Test
    fun `an undo replay that cannot check the live log moves nothing`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        val log = java.io.File(dbDir(), "koshari.db-wal")
        log.writeBytes(ByteArray(4096) { 7 })
        record(RestorePhase.UNDOING)

        // The log's lookup cannot answer, and that is not a missing log: the rename must not run,
        // because it would install the kept ledger over a live file still holding what the log has.
        service.presenceLookup = { file ->
            if (file.name == "koshari.db-wal") null else presence(file)
        }
        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }
        service.presenceLookup = null

        assertTrue(log.exists(), "the live log was not moved on a lookup that could not answer")
        assertFalse(
            java.io.File(dbDir(), "koshari.db-wal.moving").exists(),
            "nothing was moved aside",
        )
        assertTrue(
            java.io.File(dbDir(), "restore-previous.db").exists(),
            "the kept ledger was not consumed",
        )
        assertEquals(
            RestorePhase.UNDOING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays, so the next start finishes the undo",
        )
    }

    @Test
    fun `recovery does nothing while a restore in this process owns the files`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        val staged = java.util.concurrent.CountDownLatch(1)
        val go = java.util.concurrent.CountDownLatch(1)
        service.swapFault = { step ->
            if (step == BackupService.STEP_BEFORE_CLOSE) {
                staged.countDown()
                go.await(10, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        var outcome: Result<Unit>? = null
        val worker = Thread {
            outcome = runCatching { service.restoreFrom(db, ByteArrayInputStream(backup), null) }
        }
        worker.start()
        assertTrue(
            staged.await(10, java.util.concurrent.TimeUnit.SECONDS),
            "the restore reached the point where the staged file is complete",
        )

        // What the activity being created again during the restore does: recovery runs on another
        // thread. The restore still owns the staged file, so recovery must not consume it.
        service.recoverInterruptedRestore()
        assertTrue(
            java.io.File(dbDir(), "restore-temp.db").exists(),
            "recovery left the staged file of a restore that is still running alone",
        )

        go.countDown()
        worker.join(10_000)
        service.swapFault = null
        assertTrue(outcome?.isSuccess == true, "the restore finished: ${outcome?.exceptionOrNull()}")
        assertTrue(service.canUndo(), "the ledger the restore replaced is offered")
    }

    /**
     * Issue 126: the kept ledger is what the undo puts back, so it has to be readable, not just
     * shaped like a database. The header and the length are the first page and the file's size, and
     * a copy damaged after it was kept has both; the old check passed it, the rename replaced a
     * readable live ledger with it, and the undo consumed the good one before Room found out.
     */
    @Test
    fun `an undo refuses a kept ledger whose body was damaged after it was kept`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo(), "the restore is waiting for a decision")

        val kept = java.io.File(dbDir(), "restore-previous.db")
        val bytes = kept.readBytes()
        assertTrue(bytes.size > 8192, "the kept copy is more than one page")
        // The header and enough length to pass the old check survive; everything the pages need
        // after them does not.
        kept.writeBytes(bytes.copyOfRange(0, 512))

        val e = assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(live()) }
        assertTrue(e.message!!.contains("cannot be opened"), e.message!!)

        assertTrue(service.canUndo(), "nothing moved, so the restore is still a decision to offer")
        assertEquals(egp("475.00"), balanceOfLive(), "the live ledger is untouched")
    }

    /**
     * Issue 128: the undo retires the side files it parked only after the rename is on the device.
     * When that flush fails the record has to stay, or the next start reads a finished undo over a
     * ledger whose parked log was never retired.
     */
    @Test
    fun `an undo whose directory flush fails after the rename keeps the record for the next start`() = io {
        val src = source()
        seed(src, amount = "500.00")
        val backup = backupOf(src)
        src.close()

        val db = live()
        seed(db, amount = "1000.00")
        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo(), "the restore is waiting for a decision")

        var renamed = false
        var fired = false
        service.swapFault = { step -> if (step == BackupService.STEP_UNDO_BEFORE_REPLACE) renamed = true }
        service.directorySyncFault = {
            if (renamed && !fired) {
                fired = true
                throw KoshariBackup.BackupException("the directory could not be flushed")
            }
        }
        assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(live()) }
        service.directorySyncFault = null
        service.swapFault = null

        assertEquals(
            RestorePhase.UNDOING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays, so the next start finishes the undo",
        )

        service.recoverInterruptedRestore()
        assertEquals(
            egp("975.00"), balanceOfLive(),
            "the ledger the undo put back is the one the app starts on",
        )
        assertFalse(service.canUndo(), "the undo is finished, not a decision to offer")
        assertFalse(java.io.File(dbDir(), "koshari.db-wal.moving").exists(), "nothing is left moved aside")
        assertFalse(java.io.File(dbDir(), "koshari.db-shm.moving").exists(), "nothing is left moved aside")
        kotlin.test.assertNull(
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record is cleared once the undo is finished",
        )
    }

    /**
     * Issue 128, the replay: recovery finishes an undo whose rename had not run, and its flush can
     * fail the same way. The parked log is the live ledger's, so it is retired only after the
     * rename is on the device, and a failed flush leaves both the log and the record for next time.
     */
    @Test
    fun `an undo replay whose directory flush fails keeps the parked log and the record`() = io {
        val src = source()
        seed(src, amount = "1000.00")
        src.close()
        java.io.File(dbDir(), "source.db").copyTo(
            java.io.File(dbDir(), "restore-previous.db"), overwrite = true,
        )
        val db = live()
        seed(db, amount = "500.00")
        db.close()
        val log = java.io.File(dbDir(), "koshari.db-wal")
        val parked = java.io.File(dbDir(), "koshari.db-wal.moving")
        log.writeBytes(ByteArray(4096) { 7 })
        record(RestorePhase.UNDOING)

        var fired = false
        service.directorySyncFault = {
            if (!fired) {
                fired = true
                throw KoshariBackup.BackupException("the directory could not be flushed")
            }
        }
        assertFailsWith<KoshariBackup.BackupException> { service.recoverInterruptedRestore() }
        service.directorySyncFault = null

        assertTrue(parked.exists(), "the log the rename parked is still there")
        assertEquals(
            RestorePhase.UNDOING,
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the record stays, so the next start retires the parked log",
        )

        service.recoverInterruptedRestore()
        assertEquals(egp("975.00"), balanceOfLive(), "the kept ledger is the one the app starts on")
        assertFalse(parked.exists(), "the parked log is retired once the rename is on the device")
        kotlin.test.assertNull(
            RestoreJournal(java.io.File(ctx.filesDir, "restore-journal")).read(),
            "the undo is finished",
        )
    }
}
