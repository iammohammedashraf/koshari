package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executors

/**
 * F-131, finding 4905796894: the interrupted-restore recovery runs before the ledger is read, and the
 * files stay held while it is read.
 *
 * WorkManager can start the scheduled backup in a cold process where MainActivity never ran, so the
 * recovery MainActivity performs before opening the database has to happen here too. Exporting a
 * ledger that a killed restore left mid-transition exports the wrong data.
 *
 * The order is asserted through what the container contains, not through when a marker was set: a
 * marker after the export returns still passes if the export ran before recovery, which is the case
 * this test exists to catch. The recovery here writes a category into the live ledger, so the
 * container can only contain it if the recovery ran first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ScheduledBackupTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    /** Records what was asked of it, and lets a case seed the ledger the way recovery would. */
    private class RecordingGate(
        private val safe: Boolean = true,
        private val onRecover: () -> Unit = {},
    ) : FilesGate {
        val calls = mutableListOf<String>()
        override fun recover(): Boolean {
            calls += "recover"
            onRecover()
            return safe
        }

        override fun <T> hold(body: () -> T): T {
            calls += "hold"
            return body()
        }
    }

    /** A category named so the container either carries it or does not. */
    private fun seedMarker() {
        val db = openKoshariDatabase(ctx)
        try {
            LedgerStore(db).saveCategories(
                listOf(Category("cat-marker", "recovered-marker", CategoryKind.EXPENSE)),
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun `the recovery runs before the ledger is read, and the container holds what it wrote`() {
        val gate = RecordingGate(onRecover = { seedMarker() })
        val backup = ScheduledBackup(ctx, gate)
        var container = ""

        // Room refuses a transaction on the main thread, and the worker never runs there, so the test
        // does what the worker does: the work happens on a thread of its own.
        val worker = Executors.newSingleThreadExecutor()
        try {
            worker.submit {
                backup.withContainer("0.1.0-phase1") { built -> container = built }
            }.get()
        } finally {
            worker.shutdown()
        }

        assertEquals(listOf("recover", "hold"), gate.calls)
        assertTrue("the container must be a real backup", container.isNotEmpty())
        assertTrue(
            "the container must hold what the recovery wrote, which is only possible if it ran first",
            container.contains("recovered-marker"),
        )
    }

    @Test
    fun `a restore in progress refuses the backup instead of reading a ledger mid-swap`() {
        var read = false
        val backup = ScheduledBackup(ctx, RecordingGate(safe = false))

        val thrown = org.junit.Assert.assertThrows(TransitionInProgressException::class.java) {
            backup.withContainer("0.1.0-phase1") { read = true }
        }

        assertTrue(thrown.message.orEmpty().contains("restore or an undo is in progress"))
        assertFalse("nothing may be read while a restore owns the files", read)
    }

    @Test
    fun `an unreadable journal refuses the backup instead of reading a ledger it cannot vouch for`() {
        var read = false
        val gate = object : FilesGate {
            override fun recover(): Boolean = throw KoshariBackup.BackupException("the record could not be read")
            override fun <T> hold(body: () -> T): T = body()
        }

        org.junit.Assert.assertThrows(KoshariBackup.BackupException::class.java) {
            ScheduledBackup(ctx, gate).withContainer("0.1.0-phase1") { read = true }
        }

        assertFalse("nothing may be read when the journal cannot be read", read)
    }

    /**
     * The gap a check-then-release leaves: a restore could start after recovery and while the export
     * is reading. The observation is taken inside the export, not after it returns, because a lock
     * released for the length of the read and taken again before the callback would pass any test
     * that looked afterwards. The check is made from another thread, because the lock is reentrant
     * and the exporting thread would simply take it again.
     */
    @Test
    fun `the export runs while the files are held, so a restore cannot start during it`() {
        val service = BackupService(ctx)
        var recoverableDuringExport: Boolean? = null
        var exported = ""
        val other = Executors.newSingleThreadExecutor()
        val worker = Executors.newSingleThreadExecutor()
        try {
            worker.submit {
                ScheduledBackup(
                    context = ctx,
                    gate = ServiceFilesGate(service),
                    export = { _, _ ->
                        recoverableDuringExport =
                            other.submit<Boolean> { service.recoverInterruptedRestore() }.get()
                        """{"marker":"exported"}"""
                    },
                ).withContainer("0.1.0-phase1") { container -> exported = container }
            }.get()
        } finally {
            other.shutdown()
            worker.shutdown()
        }

        assertEquals("the container is what the export produced", """{"marker":"exported"}""", exported)
        assertFalse(
            "another thread must not be able to recover while the export is reading",
            recoverableDuringExport!!,
        )
    }
}
