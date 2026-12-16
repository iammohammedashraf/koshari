package com.instinctappsv8.koshari.backup

import com.instinctappsv8.koshari.data.TransitionInProgressException
import com.instinctappsv8.koshari.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-131: one firing of the worker, driven without a Worker, a Context or a folder.
 *
 * The case worth having is the container refusing to open: that throw happens before the runner is
 * reached, so the runner's own catch cannot see it. If nothing catches it here the failure escapes,
 * is never recorded, and the chain is never re-armed, which means one bad run stops scheduled
 * backups for good. The first test below fails without that guard.
 */
class AutoBackupRunTest {

    private companion object {
        const val CHOSEN_FOLDER = "content://tree/chosen"
    }

    private class FakeLedger(var settings: AppSettings) : AutoBackupLedger {
        val successes = mutableListOf<Long>()
        val failures = mutableListOf<String>()
        override fun settings(): AppSettings = settings
        override fun recordSuccess(atUtcMs: Long) { successes += atUtcMs }
        override fun recordFailure(reason: String) { failures += reason }
    }

    private fun enabled() = AppSettings(autoBackupEnabled = true, autoBackupFolderUri = CHOSEN_FOLDER)

    @Test
    fun `a container that refuses is recorded and the next run is still queued`() {
        val ledger = FakeLedger(enabled())
        val rescheduled = mutableListOf<AppSettings>()

        AutoBackupRun(
            ledger = ledger,
            backup = { throw IllegalStateException("the container refused to open") },
            reschedule = { rescheduled += it },
        ).execute()

        assertEquals(listOf(AutoBackupOutcome.Failure.BUILD_REFUSED.name), ledger.failures)
        assertEquals(1, rescheduled.size)
    }

    @Test
    fun `a written backup is recorded with its time and the next run is queued`() {
        val ledger = FakeLedger(enabled())
        val rescheduled = mutableListOf<AppSettings>()

        AutoBackupRun(
            ledger = ledger,
            backup = { AutoBackupOutcome.Wrote("koshari-backup-2026-12-14.json", 1_766_000_000_000) },
            reschedule = { rescheduled += it },
        ).execute()

        assertEquals(listOf(1_766_000_000_000), ledger.successes)
        assertTrue(ledger.failures.isEmpty())
        assertEquals(1, rescheduled.size)
    }

    @Test
    fun `a folder that refuses the write is recorded and the next run is queued`() {
        val ledger = FakeLedger(enabled())
        val rescheduled = mutableListOf<AppSettings>()

        AutoBackupRun(
            ledger = ledger,
            backup = { AutoBackupOutcome.Failed(AutoBackupOutcome.Failure.WRITE_FAILED) },
            reschedule = { rescheduled += it },
        ).execute()

        assertEquals(listOf(AutoBackupOutcome.Failure.WRITE_FAILED.name), ledger.failures)
        assertEquals(1, rescheduled.size)
    }

    @Test
    fun `a restore in progress records nothing and still queues the next run`() {
        val ledger = FakeLedger(enabled())
        val rescheduled = mutableListOf<AppSettings>()

        AutoBackupRun(
            ledger = ledger,
            backup = { throw TransitionInProgressException() },
            reschedule = { rescheduled += it },
        ).execute()

        assertTrue("a restore is not a failure to show", ledger.failures.isEmpty())
        assertTrue("a restore wrote nothing, so nothing was recorded", ledger.successes.isEmpty())
        assertEquals("the chain must survive a restore", 1, rescheduled.size)
    }

    @Test
    fun `the switch off records nothing and runs nothing`() {
        // The folder is chosen and only the switch differs from the enabled cases above (issue 300).
        // With the folder unset as well, both halves of the guard were false, so deleting the
        // switch half of it left this test green and the switch unpinned.
        val ledger = FakeLedger(AppSettings(autoBackupEnabled = false, autoBackupFolderUri = CHOSEN_FOLDER))
        val rescheduled = mutableListOf<AppSettings>()
        var backups = 0

        AutoBackupRun(
            ledger = ledger,
            backup = { backups++; AutoBackupOutcome.Skipped(AutoBackupOutcome.Skip.DISABLED) },
            reschedule = { rescheduled += it },
        ).execute()

        assertEquals("a switch that is off must not run a backup", 0, backups)
        assertTrue(ledger.successes.isEmpty())
        assertTrue(ledger.failures.isEmpty())
        assertEquals(1, rescheduled.size)
    }

    @Test
    fun `a missing folder records nothing and runs nothing`() {
        // The other half of the same guard, isolated the same way: the switch is on and only the
        // folder is missing, so deleting the folder half fails here.
        val ledger = FakeLedger(AppSettings(autoBackupEnabled = true, autoBackupFolderUri = null))
        val rescheduled = mutableListOf<AppSettings>()
        var backups = 0

        AutoBackupRun(
            ledger = ledger,
            backup = { backups++; AutoBackupOutcome.Skipped(AutoBackupOutcome.Skip.NO_FOLDER) },
            reschedule = { rescheduled += it },
        ).execute()

        assertEquals("a folder that was never chosen must not run a backup", 0, backups)
        assertTrue(ledger.successes.isEmpty())
        assertTrue(ledger.failures.isEmpty())
        assertEquals(1, rescheduled.size)
    }
}
