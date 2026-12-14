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
/**
 * The files, as the backup needs them: recovery first, then the export, with no restore able to start
 * in between.
 *
 * Two methods because the two answers are different. [recover] says whether the files are safe to
 * open at all, and [hold] runs the export under the same lock, so a restore that starts while the
 * backup is running waits rather than swapping the file being read.
 */
interface FilesGate {
    fun recover(): Boolean
    fun <T> hold(body: () -> T): T
}

/** The real files: [BackupService] owns the transition lock. */
class ServiceFilesGate(private val service: BackupService) : FilesGate {
    override fun recover(): Boolean = service.recoverInterruptedRestore()
    override fun <T> hold(body: () -> T): T = service.withFilesHeld(body)
}

class ScheduledBackup(
    private val context: Context,
    /**
     * The recovery MainActivity runs before it opens the database, and the lock the export runs under,
     * injected so both are testable without a restore in flight.
     *
     * A scheduled backup that opens the ledger before an interrupted restore is finished exports the
     * wrong data, and WorkManager can start this worker in a cold process where MainActivity never ran.
     */
    private val gate: FilesGate = ServiceFilesGate(BackupService(context)),
    /**
     * The export itself, injected so a test can observe what is true while it runs rather than after
     * it has returned. The claim is that the files are held for the length of the read, and only an
     * observation from inside the read can test that.
     */
    private val export: (KoshariDatabase, String) -> String = { db, appVersion ->
        KoshariBackup.export(
            db = db,
            appVersion = appVersion,
            createdAtUtcMs = System.currentTimeMillis(),
            passphrase = null,
            groups = KoshariBackup.Group.ALL,
        )
    },
) {

    fun <T> withContainer(appVersion: String, body: (String) -> T): T {
        // False means a restore or an undo holds the files right now. Exporting then would read a
        // ledger that is mid-swap, so nothing is opened and the caller is told why.
        if (!gate.recover()) throw TransitionInProgressException()
        return gate.hold {
            val db = openKoshariDatabase(context)
            try {
                body(export(db, appVersion))
            } finally {
                db.close()
            }
        }
    }
}
