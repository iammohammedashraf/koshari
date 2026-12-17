package com.instinctappsv8.koshari.backup

import com.instinctappsv8.koshari.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * F-131: the rules a scheduled backup follows, without a device, a scheduler or a folder.
 *
 * Each case is a state the job can be in when it wakes: the switch off, on with no folder, a folder
 * that takes the file, a folder that does not, and a container that refuses. The last two are the
 * ones worth having tests for, because they are the ones that write nothing and must still say so
 * rather than looking like a backup that happened.
 */
class AutoBackupTest {

    private val day = LocalDate.of(2026, 12, 13)

    private fun settings(
        enabled: Boolean = true,
        folder: String? = "content://tree/chosen",
    ) = AppSettings(autoBackupEnabled = enabled, autoBackupFolderUri = folder)

    private class RecordingTarget : AutoBackupTarget {
        val writes = mutableListOf<Pair<String, String>>()
        var failure: Exception? = null

        override fun write(fileName: String, bytes: ByteArray) {
            failure?.let { throw it }
            writes += fileName to bytes.toString(Charsets.UTF_8)
        }
    }

    private fun runner(
        target: RecordingTarget = RecordingTarget(),
        container: () -> String = { "{\"container\":true}" },
        now: () -> LocalDateTime = { LocalDateTime.of(2026, 12, 13, 3, 15, 12) },
    ) = AutoBackupRunner(
        targets = { target },
        buildContainer = container,
        now = now,
        nowUtcMs = { 1_766_000_000_000 },
    ) to target

    @Test
    fun `the switch off writes nothing`() {
        val (runner, target) = runner()
        val outcome = runner.run(settings(enabled = false))
        assertEquals(AutoBackupOutcome.Skipped(AutoBackupOutcome.Skip.DISABLED), outcome)
        assertTrue(target.writes.isEmpty())
    }

    @Test
    fun `on with no folder writes nothing, because there is nowhere to write`() {
        val (runner, target) = runner()
        val outcome = runner.run(settings(folder = null))
        assertEquals(AutoBackupOutcome.Skipped(AutoBackupOutcome.Skip.NO_FOLDER), outcome)
        assertTrue(target.writes.isEmpty())
    }

    @Test
    fun `a backup is written under a name carrying the date and the time, with the container as its bytes`() {
        val (runner, target) = runner()
        val outcome = runner.run(settings())
        assertEquals(
            AutoBackupOutcome.Wrote("koshari-backup-2026-12-13-031512.json", 1_766_000_000_000),
            outcome,
        )
        assertEquals(
            listOf("koshari-backup-2026-12-13-031512.json" to "{\"container\":true}"),
            target.writes,
        )
    }

    @Test
    fun `a second run writes a second file under its own name, never the same one`() {
        var clock = LocalDateTime.of(2026, 12, 13, 3, 15, 12)
        val (runner, target) = runner(now = { clock })
        runner.run(settings())
        clock = LocalDateTime.of(2026, 12, 14, 3, 15, 12)
        runner.run(settings())

        assertEquals(
            listOf("koshari-backup-2026-12-13-031512.json", "koshari-backup-2026-12-14-031512.json"),
            target.writes.map { it.first },
        )
    }

    @Test
    fun `the name of a run is unique to the second, and reads in order`() {
        assertEquals(
            "koshari-backup-2026-12-13-000005.json",
            autoBackupFileName(LocalDateTime.of(2026, 12, 13, 0, 0, 5)),
        )
        assertEquals(
            "koshari-backup-2026-12-13-231500.json",
            autoBackupFileName(LocalDateTime.of(2026, 12, 13, 23, 15, 0)),
        )
    }

    @Test
    fun `a container that refuses is reported and nothing is written`() {
        val (runner, target) = runner(container = { throw IllegalStateException("cannot be restored") })
        val outcome = runner.run(settings())
        assertEquals(AutoBackupOutcome.Failed(AutoBackupOutcome.Failure.BUILD_REFUSED), outcome)
        assertTrue(target.writes.isEmpty())
    }

    @Test
    fun `a folder that will not take the file is reported, not swallowed`() {
        val target = RecordingTarget().apply { failure = java.io.IOException("permission revoked") }
        val (runner, _) = runner(target = target)
        val outcome = runner.run(settings())
        assertEquals(AutoBackupOutcome.Failed(AutoBackupOutcome.Failure.WRITE_FAILED), outcome)
    }

    @Test
    fun `the next run is strictly after now, so a run at its own hour is tomorrow's`() {
        assertEquals(
            LocalDateTime.of(2026, 12, 13, 3, 0),
            nextAutoBackupAt(LocalDateTime.of(2026, 12, 13, 2, 59), 3, 0),
        )
        assertEquals(
            LocalDateTime.of(2026, 12, 14, 3, 0),
            nextAutoBackupAt(LocalDateTime.of(2026, 12, 13, 3, 0), 3, 0),
        )
    }

    @Test
    fun `the age of the last good backup is null before the first one and a duration after it`() {
        assertNull(autoBackupAge(1_766_000_000_000, null))
        assertEquals(
            Duration.ofHours(30),
            autoBackupAge(1_766_000_000_000, 1_766_000_000_000 - Duration.ofHours(30).toMillis()),
        )
    }

    @Test
    fun `a clock that went backwards reads as zero age rather than a negative one`() {
        assertEquals(Duration.ZERO, autoBackupAge(1_000, 2_000))
    }
}
