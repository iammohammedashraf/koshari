package com.instinctappsv8.koshari.backup

import com.instinctappsv8.koshari.settings.AppSettings
import java.time.Duration

/**
 * F-131: what the screen says about the scheduled backup, decided in one place so it can be tested
 * without a device and so the screen cannot invent a state of its own.
 *
 * The age of the last good backup is the point of the screen, and it is only honest if the states it
 * does not cover are named rather than drawn as a green tick. Three of them look alike from a naive
 * reading and mean very different things to the person:
 *
 * - [NeverRan] the switch has been on and there has never been a backup. Nothing is broken yet, and
 *   nothing has been protected either.
 * - [Failed] an attempt ran and produced nothing, and the reason is recorded. The last good backup,
 *   if there is one, is still what the person is relying on - and its age is what matters.
 * - [FolderGone] there is a folder recorded and the app no longer holds permission to write in it.
 *   This is the state that fails silently on a real device: the grant is dropped by the system or the
 *   user removes the folder, the switch still reads on, and every later run writes nothing. It is
 *   reported before [Failed] because the cause is the grant, not the write.
 */
sealed interface AutoBackupStatus {
    /** The switch is off, so nothing is scheduled and nothing is claimed. */
    data object Off : AutoBackupStatus

    /** The switch is on with no folder chosen: there is nowhere to write. */
    data object NoFolder : AutoBackupStatus

    /** On, with a folder, and no attempt has ever produced a backup or a recorded failure. */
    data object NeverRan : AutoBackupStatus

    /** The recorded folder is no longer writable by the app. [lastSuccessUtcMs] is the last good one. */
    data class FolderGone(val lastSuccessUtcMs: Long?) : AutoBackupStatus

    /** The last attempt failed and nothing has succeeded since. [lastSuccessUtcMs] may be null. */
    data class Failed(val reason: String, val lastSuccessUtcMs: Long?) : AutoBackupStatus

    /** A backup was written. [age] is how long ago, which is the figure the screen exists to show. */
    data class Wrote(val age: Duration, val lastSuccessUtcMs: Long) : AutoBackupStatus
}

/**
 * The status, from the settings as they stand and whether the folder's grant is still held.
 *
 * [folderHeld] is asked of the system rather than stored: a persisted permission can be revoked while
 * the app is not running, so a flag written when the folder was picked would go stale exactly when it
 * matters. A test passes it directly.
 */
fun autoBackupStatus(
    settings: AppSettings,
    folderHeld: Boolean,
    nowUtcMs: Long,
): AutoBackupStatus {
    if (!settings.autoBackupEnabled) return AutoBackupStatus.Off
    if (settings.autoBackupFolderUri == null) return AutoBackupStatus.NoFolder
    val lastSuccess = settings.autoBackupLastSuccessUtcMs
    if (!folderHeld) return AutoBackupStatus.FolderGone(lastSuccess)
    // A recorded failure outranks a success only when nothing has succeeded since it; the settings
    // hold one failure and one success, so a success recorded after a failure clears it. That is the
    // worker's contract: recordAutoBackupSuccess clears the failure.
    if (lastSuccess == null) {
        val failure = settings.autoBackupLastFailure
        return if (failure == null) AutoBackupStatus.NeverRan else AutoBackupStatus.Failed(failure, null)
    }
    val age = autoBackupAge(nowUtcMs, lastSuccess) ?: Duration.ZERO
    return AutoBackupStatus.Wrote(age, lastSuccess)
}
