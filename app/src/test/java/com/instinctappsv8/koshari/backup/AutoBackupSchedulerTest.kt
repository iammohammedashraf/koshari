package com.instinctappsv8.koshari.backup

import com.instinctappsv8.koshari.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

/**
 * F-131: what the scheduler asks the queue to do.
 *
 * A queued request that would only skip is a wake-up the phone did not need, so "off" and "on with no
 * folder" both cancel. The delay is the time to the next slot, never zero: a request with no delay
 * fires while the user is still on the screen that turned it on.
 */
class AutoBackupSchedulerTest {

    private class RecordingQueue : AutoBackupWorkQueue {
        val delays = mutableListOf<Long>()
        var cancels = 0

        override fun enqueue(delayMinutes: Long) {
            delays += delayMinutes
        }

        override fun cancel() {
            cancels += 1
        }
    }

    private fun scheduler(queue: RecordingQueue, now: LocalDateTime) =
        AutoBackupScheduler(queue, now = { now })

    @Test
    fun `off cancels and queues nothing`() {
        val queue = RecordingQueue()
        scheduler(queue, LocalDateTime.of(2026, 12, 13, 12, 0))
            .apply(AppSettings(autoBackupEnabled = false, autoBackupFolderUri = "content://tree/chosen"))
        assertEquals(1, queue.cancels)
        assertEquals(emptyList<Long>(), queue.delays)
    }

    @Test
    fun `on with no folder cancels, because there is nowhere to write`() {
        val queue = RecordingQueue()
        scheduler(queue, LocalDateTime.of(2026, 12, 13, 12, 0))
            .apply(AppSettings(autoBackupEnabled = true, autoBackupFolderUri = null))
        assertEquals(1, queue.cancels)
        assertEquals(emptyList<Long>(), queue.delays)
    }

    @Test
    fun `on with a folder queues the time to the next slot`() {
        val queue = RecordingQueue()
        scheduler(queue, LocalDateTime.of(2026, 12, 13, 1, 0))
            .apply(AppSettings(autoBackupEnabled = true, autoBackupFolderUri = "content://tree/chosen"))
        assertEquals(listOf(120L), queue.delays)
        assertNull(queue.delays.firstOrNull { it < 1 })
    }

    @Test
    fun `a slot that has just passed queues tomorrow rather than zero minutes`() {
        val queue = RecordingQueue()
        scheduler(queue, LocalDateTime.of(2026, 12, 13, 3, 0))
            .apply(AppSettings(autoBackupEnabled = true, autoBackupFolderUri = "content://tree/chosen"))
        assertEquals(listOf(24L * 60), queue.delays)
    }
    /**
     * 4905796859: the delay is rounded up. Truncating 1,439.5 minutes to 1,439 fires the run at
     * 02:59:30 for a 03:00 slot, and the worker then re-arms for the same slot a minute later.
     */
    @Test
    fun `half a minute before the slot queues the whole slot, not a minute short of it`() {
        val queue = RecordingQueue()
        scheduler(queue, LocalDateTime.of(2026, 12, 13, 3, 0, 30))
            .apply(AppSettings(autoBackupEnabled = true, autoBackupFolderUri = "content://tree/chosen"))
        assertEquals(listOf(24L * 60), queue.delays)
    }

}
