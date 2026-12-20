package com.instinctappsv8.koshari.backup

import com.instinctappsv8.koshari.settings.AppSettings
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-131: the three states that a naive screen would draw the same way - never ran, failed, and the
 * folder's permission gone - have to be told apart, and a good backup's age has to survive a later
 * failure so the person can see what they are actually relying on.
 */
class AutoBackupStatusTest {
    private val now = 1_000_000_000L
    private val day = 86_400_000L

    private fun settings(
        enabled: Boolean = true,
        folder: String? = "content://tree/folder",
        lastSuccess: Long? = null,
        lastFailure: String? = null,
    ) = AppSettings(
        autoBackupEnabled = enabled,
        autoBackupFolderUri = folder,
        autoBackupLastSuccessUtcMs = lastSuccess,
        autoBackupLastFailure = lastFailure,
    )

    @Test
    fun `off and no-folder are their own states, not a silent success`() {
        assertEquals(AutoBackupStatus.Off, autoBackupStatus(settings(enabled = false), folderHeld = true, nowUtcMs = now))
        assertEquals(AutoBackupStatus.NoFolder, autoBackupStatus(settings(folder = null), folderHeld = true, nowUtcMs = now))
    }

    @Test
    fun `never ran is not the same as failed`() {
        assertEquals(AutoBackupStatus.NeverRan, autoBackupStatus(settings(), folderHeld = true, nowUtcMs = now))
        assertEquals(
            AutoBackupStatus.Failed("WRITE_FAILED", null),
            autoBackupStatus(settings(lastFailure = "WRITE_FAILED"), folderHeld = true, nowUtcMs = now),
        )
    }

    @Test
    fun `a revoked folder is reported as such, with the last good backup still named`() {
        val status = autoBackupStatus(settings(lastSuccess = now - day), folderHeld = false, nowUtcMs = now)
        assertEquals(AutoBackupStatus.FolderGone(now - day), status)
        // The folder being gone is the cause, so it outranks a recorded failure: fixing the write
        // would not help while the grant is missing.
        assertEquals(
            AutoBackupStatus.FolderGone(null),
            autoBackupStatus(settings(lastFailure = "WRITE_FAILED"), folderHeld = false, nowUtcMs = now),
        )
    }

    @Test
    fun `a good backup reports its age`() {
        val status = autoBackupStatus(settings(lastSuccess = now - 2 * day), folderHeld = true, nowUtcMs = now)
        assertEquals(AutoBackupStatus.Wrote(Duration.ofDays(2), now - 2 * day), status)
    }

    @Test
    fun `a failure recorded after a success does not hide the age`() {
        // The worker clears the failure when a run succeeds; if both are present the success is the
        // later fact, and the screen must still show how old the good backup is.
        val status = autoBackupStatus(settings(lastSuccess = now - day, lastFailure = "WRITE_FAILED"), folderHeld = true, nowUtcMs = now)
        assertTrue(status is AutoBackupStatus.Wrote)
        assertEquals(Duration.ofDays(1), (status as AutoBackupStatus.Wrote).age)
    }
}
