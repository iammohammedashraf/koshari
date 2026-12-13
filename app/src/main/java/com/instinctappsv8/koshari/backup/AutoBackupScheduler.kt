package com.instinctappsv8.koshari.backup

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.instinctappsv8.koshari.settings.AppSettings
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * F-131: keeps one scheduled backup queued, matching the user's settings.
 *
 * A one-shot request re-armed by the worker, not a periodic one, for the same reason the daily
 * reminder uses that shape: a periodic request cannot be aimed at a chosen time of day and its drift
 * is the kind of thing a user notices as "it used to run at night". It also gives the worker a place
 * to re-read the settings, so a folder the user removed is noticed before the next write.
 */
interface AutoBackupWorkQueue {
    /** Schedules the backup to run after [delayMinutes]. Replaces any backup already queued. */
    fun enqueue(delayMinutes: Long)

    /** Removes any queued backup. */
    fun cancel()
}

class AutoBackupScheduler(
    private val queue: AutoBackupWorkQueue,
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
) {
    fun apply(settings: AppSettings) {
        // Off, or on with nowhere to write: either way there is nothing to queue, and leaving a
        // request queued that would only skip is a wake-up the phone did not need.
        if (!settings.autoBackupEnabled || settings.autoBackupFolderUri == null) {
            queue.cancel()
            return
        }
        val current = now()
        val next = nextAutoBackupAt(current, settings.autoBackupHour, settings.autoBackupMinute)
        // Rounded up, never truncated: 1,439.5 minutes remaining truncated to 1,439 fires the run at
        // 02:59:30 for a 03:00 slot, and the worker then re-arms for the same slot a minute later.
        val remaining = Duration.between(current, next).toMillis()
        val minutes = ((remaining + 59_999L) / 60_000L).coerceAtLeast(1)
        queue.enqueue(minutes)
    }
}

/** The WorkManager-backed queue. Thin by design; the rules are above it. */
class WorkManagerAutoBackupQueue(private val context: Context) : AutoBackupWorkQueue {

    override fun enqueue(delayMinutes: Long) {
        val request = OneTimeWorkRequestBuilder<AutoBackupWorker>()
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }

    companion object {
        const val NAME = "scheduled_auto_backup"
    }
}
