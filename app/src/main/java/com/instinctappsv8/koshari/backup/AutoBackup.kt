package com.instinctappsv8.koshari.backup

import com.instinctappsv8.koshari.settings.AppSettings
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.LocalDateTime

/**
 * F-131: the rules that decide whether a scheduled backup happens, and what it writes.
 *
 * The rules are pure and the write is an interface, because the interesting failures are not
 * Android's: a folder the user removed, a passphrase-free container, a write that throws. Those are
 * decided here and tested without a device, which is the same split [com.instinctappsv8.koshari.reminders.DailyReminderScheduler]
 * uses for the daily reminder.
 *
 * The file is written in clear. A scheduled backup runs with nobody there to type a passphrase, and a
 * backup that can only be read with a key held on the phone that was lost is not a backup. The
 * container's encrypted shape stays available from the manual export, where the user chooses it and
 * holds the passphrase; the screen says which is which rather than letting the two blur.
 *
 * Nothing here deletes anything. The user chose the folder, and a scheduled job that removes files it
 * did not create is a job that can destroy the copy someone was keeping.
 */
sealed interface AutoBackupOutcome {
    /** The backup was written. [atUtcMs] is when it was written, for the age the screen shows. */
    data class Wrote(val fileName: String, val atUtcMs: Long) : AutoBackupOutcome

    /** Nothing was written, and nothing is wrong: the user has not asked for it, or has no folder. */
    data class Skipped(val reason: Skip) : AutoBackupOutcome

    /** Nothing was written, and the user should be told why. */
    data class Failed(val reason: Failure) : AutoBackupOutcome

    enum class Skip {
        /** The switch is off. */
        DISABLED,

        /** The switch is on but no folder has been chosen, so there is nowhere to write. */
        NO_FOLDER,
    }

    enum class Failure {
        /** The container refused: a ledger state the backup cannot carry. */
        BUILD_REFUSED,

        /** The folder could not be written: removed, permission revoked, full or unreadable. */
        WRITE_FAILED,
    }
}

/** Where a backup goes. One call per run, and it either writes the whole file or throws. */
interface AutoBackupTarget {
    fun write(fileName: String, bytes: ByteArray)
}

/** The target for a stored folder, resolved when the run happens rather than when it is scheduled. */
fun interface AutoBackupTargetFactory {
    fun forFolder(uri: String): AutoBackupTarget
}

/**
 * One scheduled backup attempt.
 *
 * [buildContainer] is the F-130 container as text, so the runner never sees a database and the test
 * never needs one. It may throw: the container refuses a selective shape the ledger cannot survive,
 * and a scheduled backup is a complete one, so a throw here is a ledger state worth reporting rather
 * than writing around.
 */
class AutoBackupRunner(
    private val targets: AutoBackupTargetFactory,
    private val buildContainer: () -> String,
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
    private val nowUtcMs: () -> Long = { System.currentTimeMillis() },
) {
    fun run(settings: AppSettings): AutoBackupOutcome {
        if (!settings.autoBackupEnabled) return AutoBackupOutcome.Skipped(AutoBackupOutcome.Skip.DISABLED)
        val folder = settings.autoBackupFolderUri
            ?: return AutoBackupOutcome.Skipped(AutoBackupOutcome.Skip.NO_FOLDER)

        // Built before the destination is touched: a container that refuses must not leave a
        // half-written file in a folder the user chose, which is the rule F-130's export already
        // follows.
        val text = try {
            buildContainer()
        } catch (e: Exception) {
            return AutoBackupOutcome.Failed(AutoBackupOutcome.Failure.BUILD_REFUSED)
        }
        val fileName = autoBackupFileName(now())
        return try {
            targets.forFolder(folder).write(fileName, text.toByteArray(StandardCharsets.UTF_8))
            AutoBackupOutcome.Wrote(fileName, nowUtcMs())
        } catch (e: Exception) {
            AutoBackupOutcome.Failed(AutoBackupOutcome.Failure.WRITE_FAILED)
        }
    }
}

/**
 * The name a scheduled backup is written under: one file per run, named by the date and the time.
 *
 * Every run writes a new file and nothing is ever overwritten, so a backup that goes wrong cannot
 * destroy the one before it, and a folder of them is a history rather than a single copy that is
 * replaced in place. The date and time are in the name so a folder of them reads in order without
 * opening any of them, and the fixed-width ISO date followed by the fixed-width time is the sort
 * order a file browser shows. How many are kept is a separate question, not this one.
 */
fun autoBackupFileName(now: LocalDateTime): String =
    "koshari-backup-%s-%s%s%s.json".format(now.toLocalDate(), two(now.hour), two(now.minute), two(now.second))

/** Two digits, without a locale that could choose another set of them. */
private fun two(value: Int): String = if (value < 10) "0$value" else "$value"

/**
 * When the next scheduled backup is due, strictly after [now].
 *
 * The same rule the daily reminder uses, and strict for the same reason: a run computed at 03:00:00
 * for 03:00 must be tomorrow's, not one that fires immediately and again a minute later.
 */
fun nextAutoBackupAt(now: LocalDateTime, hour: Int, minute: Int): LocalDateTime {
    val today = now.toLocalDate().atTime(hour, minute)
    return if (today.isAfter(now)) today else today.plusDays(1)
}

/**
 * How old the last good scheduled backup is, or null when there has never been one.
 *
 * The threat model requires the age to be shown, because a backup nobody checks is a backup nobody
 * knows is broken: this is the number that makes a silent failure visible.
 */
fun autoBackupAge(nowUtcMs: Long, lastSuccessUtcMs: Long?): Duration? =
    lastSuccessUtcMs?.let { Duration.ofMillis((nowUtcMs - it).coerceAtLeast(0)) }
