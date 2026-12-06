package com.instinctappsv8.koshari.data

import java.io.File
import java.io.FileOutputStream

/**
 * F-130: the durable record of a restore or an undo that is part way through.
 *
 * The live database is replaced with one `rename`, so the live path is never half-written. What a
 * rename cannot cover is the moment before it: the old write-ahead log is removed first, and a
 * process that dies in that instant would leave the live file without the transactions the log held.
 * This record is what makes that recoverable. It is written to the device before the file work
 * starts, and [BackupService.recoverInterruptedRestore] reads it on the next start, before anything
 * opens the database, and finishes or undoes the transition it names.
 *
 * The record is one small text file, replaced atomically: written to a sibling, flushed, then
 * renamed over the record. A half-written record is therefore never read.
 */
internal class RestoreJournal(
    private val file: File,
    /** Runs after the record's rename and before its directory is flushed; a test's fault point. */
    private val beforeSync: () -> Unit = {},
) {

    /**
     * The phase this instance last wrote, so a clear that cannot be confirmed durable can put the
     * record back instead of leaving this process believing a transition ended.
     */
    private var lastPhase: RestorePhase? = null

    /**
     * The phase recorded on disk, or null when no transition is part way through.
     *
     * A record that exists but cannot be read or understood is a failure, not a phase to guess at.
     * Guessing is what would delete a ledger: every phase except [RestorePhase.REPLACED] ends a
     * transition, and the kept ledger is what one of them drops. So an unreadable record raises
     * [KoshariBackup.BackupException] and every caller treats the state as untrusted: a restore is
     * refused, and recovery changes nothing on disk and stops the start rather than opening a file
     * it cannot vouch for. A missing record is a different thing entirely, and stays null.
     */
    fun read(): RestorePhase? {
        val path = file.toPath()
        // Only a confirmed absence is "no record": a lookup whose outcome cannot be determined
        // must not reach recovery's null branch, which deletes the kept ledger.
        if (java.nio.file.Files.notExists(path)) return null
        if (!java.nio.file.Files.exists(path)) {
            throw KoshariBackup.BackupException(
                "the record of the restore in progress could not be looked up, so nothing was changed",
            )
        }
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            throw KoshariBackup.BackupException(
                "the record of the restore in progress cannot be read, so nothing was changed", e,
            )
        }
        // Exactly one record, and nothing else. A file carrying two phases is not a state to pick
        // from: whichever one is read, the other says a transition the app has not finished, and
        // some of those transitions delete a ledger.
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.size != 1 || !lines[0].startsWith(KEY_PREFIX)) {
            throw KoshariBackup.BackupException(
                "the record of the restore in progress cannot be understood, so nothing was changed",
            )
        }
        val phase = lines[0].removePrefix(KEY_PREFIX).trim()
        return RestorePhase.ofKey(phase) ?: throw KoshariBackup.BackupException(
            "the record of the restore in progress cannot be understood, so nothing was changed",
        )
    }

    /**
     * Records [phase] on the device, before the file work it describes.
     *
     * If this cannot be written the transition must not start: a swap that is not recorded is a swap
     * nothing can recover, so the failure is thrown to the caller as a backup failure.
     */
    fun write(phase: RestorePhase) {
        lastPhase = phase
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        try {
            FileOutputStream(temp).use { out ->
                out.write((KEY_PREFIX + phase.key + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (!temp.renameTo(file)) {
                throw KoshariBackup.BackupException(
                    "the restore record could not be written, so the ledger's state is settled at the next start",
                )
            }
        } catch (e: KoshariBackup.BackupException) {
            temp.delete()
            throw e
        } catch (e: Exception) {
            temp.delete()
            throw KoshariBackup.BackupException(
                "the restore record could not be written, so the ledger's state is settled at the next start", e,
            )
        }
        // The rename that put the record in place is only in the page cache until the directory is
        // flushed, and the caller deletes the live write-ahead log on the strength of this record.
        // A record that is not on the device is not a record: the transition must not start.
        beforeSync()
        try {
            syncDirectory(file.parentFile)
        } catch (e: Exception) {
            // The record may already be installed and its directory entry not, so the message says
            // what is true either way: the record is not durable, and the ledger's state is settled
            // by recovery rather than by this call.
            throw KoshariBackup.BackupException(
                "the restore record could not be made durable, so the ledger's state is settled at the next start",
                e,
            )
        }
    }

    /**
     * Forgets the transition: what is on disk is a ledger and nothing else.
     *
     * A record that is already absent is a success. A record that is still there after the delete is
     * not: it says a transition is unfinished, and the next restore is refused because of it, so the
     * caller is told rather than shown a screen with no undo and no way forward. The next start
     * retries the same delete.
     */
    fun clear() {
        try {
            java.nio.file.Files.deleteIfExists(file.toPath())
        } catch (e: Exception) {
            throw KoshariBackup.BackupException(
                "the record of the restore could not be cleared; it is cleared on the next start", e,
            )
        }
        // A deletion whose outcome cannot be determined is not a cleared record. `exists()` answers
        // false for a failed lookup as well as for a missing file, and reporting success on that
        // answer is how an `UNDOING` record outlives the undo it described and refuses the next
        // restore.
        if (!java.nio.file.Files.notExists(file.toPath())) {
            throw KoshariBackup.BackupException(
                "the record of the restore could not be confirmed cleared; it is cleared on the next start",
            )
        }
        // The removal has to be on the device, not only in the page cache. A clear that reports
        // success and then reverts leaves a record a later restore reads as an unfinished
        // transition, and recovery acts on it: an `UNDOING` that never went away replaces the live
        // ledger with a kept copy that a newer restore has since overwritten.
        try {
            syncDirectory(file.parentFile)
        } catch (e: Exception) {
            // The removal is not on the device. The record is put back, so what this process sees
            // matches what a start after a power loss would see: without it, a restore can begin
            // here, and a record that reappears later would be read against a kept file that belongs
            // to the newer restore.
            runCatching { lastPhase?.let { write(it) } }
            throw KoshariBackup.BackupException(
                "the record of the restore could not be cleared on the device; it is cleared on the next start",
                e,
            )
        }
    }

    /**
     * Flushes a directory entry, so a rename or a delete inside it is on the device and not only in
     * the page cache. It throws: a caller that has to know the entry is durable, such as the undo
     * that clears this record afterwards, must not be told it went through when it did not.
     *
     * A record that is being written is the other way round: the swap it describes starts on the
     * strength of it, so [write] fails when the entry is not durable.
     */
    internal fun syncDirectory(dir: File?) {
        if (dir == null) return
        java.nio.channels.FileChannel
            .open(dir.toPath(), java.nio.file.StandardOpenOption.READ)
            .use { it.force(true) }
    }

    private companion object {
        const val KEY_PREFIX = "phase="
    }
}

/** The transitions a restore can be part way through, as recorded in [RestoreJournal]. */
internal enum class RestorePhase(val key: String) {
    /** The kept ledger exists and the swap is about to run. */
    REPLACING("replacing"),

    /** The swap ran; the kept ledger waits for the user to keep the restored data or undo it. */
    REPLACED("replaced"),

    /** The kept ledger is being put back. */
    UNDOING("undoing"),

    /** The kept ledger is being deleted because the user kept the restored data. */
    KEEPING("keeping"),

    /** A legacy dump has been converted into the kept copy; the dump and the decision are next. */
    MIGRATED("migrated"),

    /** A lost live ledger is being rescued from the dump the first backup implementation left. */
    RESCUING("rescuing"),
    ;

    companion object {
        fun ofKey(key: String): RestorePhase? = entries.firstOrNull { it.key == key }
    }
}
