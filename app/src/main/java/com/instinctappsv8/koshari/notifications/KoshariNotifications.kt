package com.instinctappsv8.koshari.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.instinctappsv8.koshari.MainActivity
import com.instinctappsv8.koshari.R

/**
 * F-128: the app's notification channels and the one notification it posts today.
 *
 * Two rules decide the shape of this file. A channel is created once and is the user's to control
 * afterwards, so every notification the app ever posts names one of these ids rather than a
 * one-off; and nothing is posted unless the app is actually allowed to post, because on API 33+ a
 * notification without the permission is silently dropped and a reminder that never arrives is
 * worse than one that says why it cannot.
 *
 * The small icon is a framework drawable because this app ships no launcher icon of its own yet; a
 * notification needs one and inventing artwork is not this feature.
 */
object KoshariNotifications {

    /** The daily "record today" reminder (F-128). */
    const val CHANNEL_DAILY_REMINDER = "daily_reminder"

    /** Stable per-notification id, so a second reminder replaces the first rather than stacking. */
    const val DAILY_REMINDER_ID = 1001

    /**
     * Creates the channels. Called on every start rather than once: creating a channel that exists
     * is a no-op, and a channel deleted by the user comes back with the app's own name for it.
     */
    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_DAILY_REMINDER,
            context.getString(R.string.notification_channel_daily_reminder),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notification_channel_daily_reminder_help)
        }
        manager.createNotificationChannel(channel)
    }

    /** Whether the app may post right now. Below API 33 there is no runtime permission to hold. */
    fun canPost(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    /**
     * Posts the daily reminder, or does nothing when the permission is not held.
     *
     * Returns whether a notification was posted, so a caller (and a test) can tell the two cases
     * apart instead of assuming the work happened.
     */
    fun postDailyReminder(context: Context): Boolean {
        if (!canPost(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val notification = Notification.Builder(context, CHANNEL_DAILY_REMINDER)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(context.getString(R.string.notification_daily_reminder_title))
            .setContentText(context.getString(R.string.notification_daily_reminder_text))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
        manager.notify(DAILY_REMINDER_ID, notification)
        return true
    }

    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
