package com.instinctappsv8.koshari.reminders

import com.instinctappsv8.koshari.settings.AppSettings
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * F-128: what the scheduler asks for, given a setting and a clock.
 *
 * The queue is a fake, because the thing worth testing is the decision - off means cancel, on means
 * "in this many minutes" - and not WorkManager's own bookkeeping. The delay is asserted in minutes
 * rather than as an instant, so the test says what the user would experience: a reminder at 20:00
 * set at 19:00 is an hour away.
 */
class DailyReminderSchedulerTest {

    private class FakeQueue : ReminderWorkQueue {
        var cancels = 0
        val delays = mutableListOf<Long>()
        override fun enqueue(delayMinutes: Long) {
            delays += delayMinutes
        }

        override fun cancel() {
            cancels++
        }
    }

    private val at = LocalDateTime.of(2026, 12, 5, 19, 0)

    private fun scheduler(queue: FakeQueue) = DailyReminderScheduler(queue) { at }

    @Test
    fun a_reminder_that_is_off_is_cancelled_and_nothing_is_scheduled() {
        val queue = FakeQueue()
        scheduler(queue).apply(AppSettings(reminderEnabled = false))
        assertEquals(1, queue.cancels)
        assertEquals(emptyList<Long>(), queue.delays)
    }

    @Test
    fun a_reminder_that_is_on_is_scheduled_for_the_minutes_until_its_time() {
        val queue = FakeQueue()
        scheduler(queue).apply(AppSettings(reminderEnabled = true, reminderHour = 20, reminderMinute = 0))
        assertEquals(listOf(60L), queue.delays)
        assertEquals(0, queue.cancels)
    }

    @Test
    fun a_time_already_past_today_is_scheduled_for_tomorrow() {
        val queue = FakeQueue()
        DailyReminderScheduler(queue) { LocalDateTime.of(2026, 12, 5, 21, 30) }
            .apply(AppSettings(reminderEnabled = true, reminderHour = 20, reminderMinute = 0))
        assertEquals(listOf(22L * 60 + 30), queue.delays)
    }

    @Test
    fun a_reminder_due_this_minute_waits_a_whole_day_instead_of_firing_twice() {
        val queue = FakeQueue()
        DailyReminderScheduler(queue) { LocalDateTime.of(2026, 12, 5, 20, 0) }
            .apply(AppSettings(reminderEnabled = true, reminderHour = 20, reminderMinute = 0))
        assertEquals(listOf(24L * 60), queue.delays)
    }

    @Test
    fun changing_the_time_moves_the_next_reminder_rather_than_adding_a_second_one() {
        val queue = FakeQueue()
        val scheduler = scheduler(queue)
        scheduler.apply(AppSettings(reminderEnabled = true, reminderHour = 20, reminderMinute = 0))
        scheduler.apply(AppSettings(reminderEnabled = true, reminderHour = 21, reminderMinute = 15))
        // Two calls, two delays: the queue replaces rather than appends, which is why the second is
        // the one that matters. A scheduler that appended would remind the user twice a day.
        assertEquals(listOf(60L, 135L), queue.delays)
        assertEquals(0, queue.cancels)
    }
}
