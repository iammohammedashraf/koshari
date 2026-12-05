package com.instinctappsv8.koshari.reminders

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.nextReminderAt
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * F-128: keeps the scheduled daily reminder matching the user's setting.
 *
 * The decision is separated from the mechanism on purpose. [ReminderWorkQueue] is the three calls
 * this app makes to a scheduler; the rules that decide *whether* and *when* live in
 * [DailyReminderScheduler], which is what the tests exercise. A test that has to stand up WorkManager
 * to prove "off means cancel" is a test that will be deleted the first time WorkManager changes.
 *
 * A one-shot request per reminder, re-armed from the worker after it fires, rather than a periodic
 * request: a periodic request cannot be aimed at a chosen time of day, and its drift is the kind of
 * thing a user notices as "it used to arrive at eight".
 */
interface ReminderWorkQueue {
    /** Schedules the reminder to fire after [delayMinutes]. Replaces any reminder already queued. */
    fun enqueue(delayMinutes: Long)

    /** Removes any queued reminder. */
    fun cancel()
}

class DailyReminderScheduler(
    private val queue: ReminderWorkQueue,
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
) {
    fun apply(settings: AppSettings) {
        if (!settings.reminderEnabled) {
            queue.cancel()
            return
        }
        val current = now()
        val next = nextReminderAt(current, settings.reminderHour, settings.reminderMinute)
        val minutes = Duration.between(current, next).toMinutes().coerceAtLeast(1)
        queue.enqueue(minutes)
    }
}

/** The WorkManager-backed queue. Thin by design; the rules are above it. */
class WorkManagerReminderQueue(private val context: Context) : ReminderWorkQueue {

    override fun enqueue(delayMinutes: Long) {
        val request = OneTimeWorkRequestBuilder<DailyReminderWorker>()
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }

    companion object {
        const val NAME = "daily_reminder"
    }
}
