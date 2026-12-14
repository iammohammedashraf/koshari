package com.instinctappsv8.koshari.data

import android.content.Context

/** Thrown when a restore or an undo owns the files, so no backup was taken and none should be. */
class TransitionInProgressException :
    IllegalStateException("a restore or an undo is in progress, so no backup was taken")

/**
 * F-131: one complete backup container, built from a database this class opens and closes.
 *
 * It lives here rather than in the app module because the app module deliberately has no Room on its
 * classpath: a caller there can hold a [KoshariDatabase] but cannot close one, so a worker that opened
 * its own would leak a connection per run. The work is a callback rather than a returned string so the
 * database is closed after the caller has done something with the text, whatever that is.
 *
 * The container is complete ([KoshariBackup.Group.ALL]) and in clear: a scheduled backup runs with
 * nobody there to type a passphrase, and a backup that can only be read with a key held on the phone
 * that was lost is not a backup.
 */
class ScheduledBackup(
    private val context: Context,
    /**
     * The recovery MainActivity runs before it opens the database, injected so the order is testable.
     *
     * A scheduled backup that opens the ledger before an interrupted restore is finished exports the
     * wrong data, and WorkManager can start this worker in a cold process where MainActivity never ran.
     *
     * It answers whether the files are safe to open now: false while a restore or an undo holds them.
     */
    private val recover: () -> Boolean = { BackupService(context).recoverInterruptedRestore() },
) {

    fun <T> withContainer(appVersion: String, body: (String) -> T): T {
        // False means a restore or an undo holds the files right now. Exporting then would read a
        // ledger that is mid-swap, so nothing is opened and the caller is told why.
        if (!recover()) throw TransitionInProgressException()
        val db = openKoshariDatabase(context)
        return try {
            body(
                KoshariBackup.export(
                    db = db,
                    appVersion = appVersion,
                    createdAtUtcMs = System.currentTimeMillis(),
                    passphrase = null,
                    groups = KoshariBackup.Group.ALL,
                ),
            )
        } finally {
            db.close()
        }
    }
}
