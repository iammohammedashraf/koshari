package com.instinctappsv8.koshari.reminders

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.instinctappsv8.koshari.notifications.KoshariNotifications
import com.instinctappsv8.koshari.settings.PrefsSettingsStore

/**
 * F-128: the daily reminder firing.
 *
 * The setting is read again here rather than carried in the work request: the reminder can be turned
 * off, or its time changed, while this request is already queued, and a queued reminder that fires
 * after the user switched it off is exactly the behaviour that makes people disable an app's
 * notifications for good.
 *
 * The next day's reminder is armed from here, which is what keeps the chain going without a periodic
 * window that drifts.
 */
class DailyReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val settings = PrefsSettingsStore(applicationContext).settings.value
        if (settings.reminderEnabled) {
            KoshariNotifications.postDailyReminder(applicationContext)
            DailyReminderScheduler(WorkManagerReminderQueue(applicationContext)).apply(settings)
        }
        return Result.success()
    }
}
