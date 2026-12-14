package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-131, finding 4905796894: the interrupted-restore recovery runs before the ledger is read.
 *
 * WorkManager can start the scheduled backup in a cold process where MainActivity never ran, so the
 * recovery MainActivity performs before opening the database has to happen here too. Exporting a
 * ledger that a killed restore left mid-transition exports the wrong data, and the order is the whole
 * claim: the recovery is worth nothing if it runs after the container was built.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ScheduledBackupTest {

    @Test
    fun `the recovery runs before the container is built`() {
        val order = mutableListOf<String>()
        val backup = ScheduledBackup(
            context = ApplicationProvider.getApplicationContext<Context>(),
            recover = { order += "recover"; true },
        )

        // Room refuses a transaction on the main thread, and the worker never runs there, so the test
        // does what the worker does: the work happens on a thread of its own.
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            worker.submit {
                backup.withContainer("0.1.0-phase1") { container ->
                    order += "read"
                    assertTrue("the container must be a real backup, not an empty string", container.isNotEmpty())
                }
            }.get()
        } finally {
            worker.shutdown()
        }

        assertEquals(listOf("recover", "read"), order)
    }

    @Test
    fun `a restore in progress refuses the backup instead of reading a ledger mid-swap`() {
        val read = mutableListOf<String>()
        val backup = ScheduledBackup(
            context = ApplicationProvider.getApplicationContext<Context>(),
            // The transition lock is held by a restore in this process, which is what recovery
            // reports as false rather than recovering over it.
            recover = { false },
        )

        val thrown = org.junit.Assert.assertThrows(TransitionInProgressException::class.java) {
            backup.withContainer("0.1.0-phase1") { container -> read += container }
        }

        assertTrue(thrown.message.orEmpty().contains("restore or an undo is in progress"))
        assertTrue("nothing may be read while a restore owns the files", read.isEmpty())
    }

    @Test
    fun `an unreadable journal refuses the backup instead of reading a ledger it cannot vouch for`() {
        val read = mutableListOf<String>()
        val backup = ScheduledBackup(
            context = ApplicationProvider.getApplicationContext<Context>(),
            recover = { throw KoshariBackup.BackupException("the record of the restore could not be read") },
        )

        org.junit.Assert.assertThrows(KoshariBackup.BackupException::class.java) {
            backup.withContainer("0.1.0-phase1") { container -> read += container }
        }

        assertTrue("nothing may be read when the journal cannot be read", read.isEmpty())
    }
}
