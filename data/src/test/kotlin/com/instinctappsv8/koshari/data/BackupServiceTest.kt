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
            "source.db", "source.db-wal", "source.db-shm",
        )) {
            java.io.File(dir, name).delete()
        }
        java.io.File(ctx.filesDir, "restore-snapshot").deleteRecursively()
    }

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

    private fun backupOf(db: KoshariDatabase, groups: Set<KoshariBackup.Group> = KoshariBackup.Group.ALL): ByteArray {
        val out = ByteArrayOutputStream()
        service.exportTo(db, out, appVersion = "0.1.0-phase1", groups = groups)
        return out.toByteArray()
    }

    private fun balanceOfLive(): Money {
        val db = live()
        val balance = LedgerStore(db).load().balanceOf("acc-cash")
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
        assertEquals(egp("975.00"), LedgerStore(db).load().balanceOf("acc-cash"))
        assertFalse(service.canUndo())

        service.restoreFrom(db, ByteArrayInputStream(backup), null)
        assertTrue(service.canUndo(), "the replaced database is kept until the user decides")
        assertEquals(egp("475.00"), balanceOfLive())

        service.undoLastRestore(live())
        assertEquals(egp("975.00"), balanceOfLive())
        assertFalse(service.canUndo(), "undo forgets the snapshot it used")
    }

    @Test
    fun `a file that cannot be restored leaves the live ledger untouched and keeps no snapshot`() = io {
        val db = live()
        seed(db, amount = "1000.00")
        val before = LedgerStore(db).load().balanceOf("acc-cash")

        val failure = assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream("{ not a backup }".toByteArray()), null)
        }
        assertTrue(failure.message!!.contains("not a Koshari backup"), failure.message!!)
        assertFalse(service.canUndo())
        assertEquals(before, LedgerStore(db).load().balanceOf("acc-cash"))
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
        val before = LedgerStore(db).load().balanceOf("acc-cash")
        assertFailsWith<KoshariBackup.BackupException> {
            service.restoreFrom(db, ByteArrayInputStream(out.toByteArray()), "wrong".toCharArray())
        }
        assertFalse(service.canUndo())
        assertEquals(before, LedgerStore(db).load().balanceOf("acc-cash"))
        db.close()
    }

    @Test
    fun `undo without a restore to undo says so instead of touching the database`() = io {
        val db = live()
        seed(db)
        val before = LedgerStore(db).load().balanceOf("acc-cash")
        val failure = assertFailsWith<KoshariBackup.BackupException> { service.undoLastRestore(db) }
        assertTrue(failure.message!!.contains("no restore to undo"), failure.message!!)
        assertEquals(before, LedgerStore(db).load().balanceOf("acc-cash"))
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
        assertEquals(egp("475.00"), LedgerStore(live1).load().balanceOf("acc-cash"))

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
        assertEquals(egp("975.00"), LedgerStore(db).load().balanceOf("acc-cash"))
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
}
