package com.instinctappsv8.koshari

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.instinctappsv8.koshari.data.BackupService
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * F7: the recovery of an interrupted restore or undo, on a device rather than on the JVM.
 *
 * F7 kept backup and restore acceptance partial because the recovery paths were proven by the unit
 * and Robolectric suites only. Those run against a fake filesystem on the test JVM; this runs the
 * same entry point, [BackupService.recoverInterruptedRestore], against the real one, on the device
 * the app ships to, with the files written the way an interrupted transition leaves them.
 *
 * Two states, chosen because each one is a window where a ledger can be lost rather than merely
 * wrong:
 *
 * 1. A replayed undo whose putback cannot complete. The live ledger's log and shared-memory file
 *    have already been moved aside and the kept ledger has not taken the live path yet. If those
 *    parked files are retired before the putback lands, the live ledger is left at the live path
 *    without the transactions its log held, and nothing puts them back. So the assertion is on the
 *    parked files, not only on the end state: they have to be at the live path again.
 * 2. A replace record with no staged file. The record cannot tell "the rename ran" from "the staged
 *    file was lost", and the kept ledger is the only copy of the postings in that case. Whatever
 *    recovery decides, it must not delete it.
 *
 * The files are seeded by hand rather than by driving a restore, because a real interruption cannot
 * be produced from a test without a fault seam in production code. That is the one thing this test
 * does not do, and it is why the seeded states are written out in full here.
 */
@RunWith(AndroidJUnit4::class)
class RecoveryTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val liveFile get() = context.getDatabasePath(BackupService.DB_NAME)
    private val keptFile get() = context.getDatabasePath("restore-previous.db")
    private val stagedFile get() = context.getDatabasePath("restore-temp.db")
    private val journalFile get() = File(context.filesDir, "restore-journal")
    private val liveLog get() = File(liveFile.path + "-wal")
    private val liveSharedMemory get() = File(liveFile.path + "-shm")

    @Before
    fun clearBefore() = clearFiles()

    @After
    fun clearAfter() = clearFiles()

    private fun clearFiles() {
        listOf(
            liveFile,
            keptFile,
            stagedFile,
            journalFile,
            liveLog,
            liveSharedMemory,
            File(liveFile.path + "-wal.moving"),
            File(liveFile.path + "-shm.moving"),
        ).forEach { it.deleteRecursively() }
    }

    /**
     * Writes a database this app would accept as a ledger, carrying [marker] so the file it came
     * from can be told apart from the other one afterwards.
     */
    private fun writeLedger(file: File, marker: String) {
        file.parentFile?.mkdirs()
        file.deleteRecursively()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE marker (value TEXT NOT NULL)")
            db.execSQL("INSERT INTO marker (value) VALUES (?)", arrayOf(marker))
        }
    }

    private fun readMarker(file: File): String? =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT value FROM marker", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }

    private fun writeRecord(phase: String) = journalFile.writeText("phase=$phase\n")

    private fun recover() = BackupService(context).recoverInterruptedRestore()

    @Test
    fun aReplayedUndoPutsTheParkedLogBackWhenTheKeptLedgerCannotTakeTheLivePath() {
        // The kept ledger is intact and the record says the undo is part way through.
        writeLedger(keptFile, "kept")
        // The live path cannot take the rename: a directory that is not empty sits on it, which is
        // what a putback that cannot land looks like from recovery's side.
        liveFile.deleteRecursively()
        liveFile.mkdirs()
        File(liveFile, "occupied").writeText("not a ledger")
        // The live ledger's log, still at the live path, holding the transactions the live file
        // would be missing if this log were retired before the putback landed.
        liveLog.writeText("the live ledger's log")
        writeRecord("undoing")

        val failed = runCatching { recover() }.isFailure

        assertTrue("recovery must not report success when the putback cannot land", failed)
        assertTrue("the live ledger's log must be back at the live path", liveLog.exists())
        assertEquals(
            "the live ledger's log must come back with its contents",
            "the live ledger's log",
            liveLog.readText(),
        )
        assertTrue("the kept ledger must still be on the device", keptFile.exists())
        assertEquals("the kept ledger must be untouched", "kept", readMarker(keptFile))
        assertEquals(
            "the record must still say the undo is unfinished",
            "phase=undoing",
            journalFile.readText().trim(),
        )
    }

    @Test
    fun aReplaceRecordWithNoStagedFileNeverDeletesTheKeptLedger() {
        writeLedger(liveFile, "live")
        writeLedger(keptFile, "kept")
        // No staged file: the record cannot tell a completed rename from a lost staged file.
        writeRecord("replacing")

        runCatching { recover() }

        assertTrue(
            "the kept ledger is the only copy of the postings here, so it must survive",
            keptFile.exists(),
        )
        assertEquals("the kept ledger must be untouched", "kept", readMarker(keptFile))
    }
}
