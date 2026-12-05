package com.instinctappsv8.koshari.notifications

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * F-128: the channel exists, the reminder lands in it, and a second reminder replaces the first.
 *
 * The last one is the case that matters to a user: two identical reminders stacked in the shade is
 * how a daily reminder becomes something to switch off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class KoshariNotificationsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun manager() = ctx.getSystemService(NotificationManager::class.java)

    @Test
    fun the_daily_channel_is_created_with_the_apps_own_name_for_it() {
        KoshariNotifications.createChannels(ctx)
        val channel = manager().getNotificationChannel(KoshariNotifications.CHANNEL_DAILY_REMINDER)
        assertNotNull("the daily reminder channel must exist", channel)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertEquals(ctx.getString(R.string.notification_channel_daily_reminder), channel.name.toString())
    }

    @Test
    fun creating_the_channels_twice_is_harmless() {
        KoshariNotifications.createChannels(ctx)
        KoshariNotifications.createChannels(ctx)
        assertNotNull(manager().getNotificationChannel(KoshariNotifications.CHANNEL_DAILY_REMINDER))
    }

    @Test
    fun the_reminder_is_posted_into_its_channel() {
        KoshariNotifications.createChannels(ctx)
        assertTrue(KoshariNotifications.postDailyReminder(ctx))
        val shadow = shadowOf(manager())
        assertEquals(1, shadow.size())
        assertEquals(
            KoshariNotifications.CHANNEL_DAILY_REMINDER,
            shadow.getNotification(KoshariNotifications.DAILY_REMINDER_ID).channelId,
        )
    }

    @Test
    fun a_second_reminder_replaces_the_first_instead_of_stacking() {
        KoshariNotifications.createChannels(ctx)
        KoshariNotifications.postDailyReminder(ctx)
        KoshariNotifications.postDailyReminder(ctx)
        assertEquals(1, shadowOf(manager()).size())
    }

    @Test
    fun the_reminder_opens_the_app_when_it_is_tapped() {
        KoshariNotifications.createChannels(ctx)
        KoshariNotifications.postDailyReminder(ctx)
        val posted = shadowOf(manager()).getNotification(KoshariNotifications.DAILY_REMINDER_ID)
        assertNotNull("a reminder the user cannot act on is a dead end", posted.contentIntent)
    }
}
