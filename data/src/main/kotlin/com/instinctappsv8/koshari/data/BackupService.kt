package com.instinctappsv8.koshari.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * F-130: the app's side of backup and restore, which is where the files are.
 *
 * The container format and every rule about what a file may contain live in [KoshariBackup]; this
 * class only moves bytes: it writes a backup to a document the user picked, restores one into a
 * staging database first, and only then puts that database in place of the live one.
 *
 * Four promises it keeps, because a restore is the one action in the app that can lose a ledger:
 *
 * 1. A restore that fails before the swap leaves the live database exactly as it was. Every check
 *    runs against a staging database, and the live files are not touched until the file has been
 *    accepted. A failure after the swap is a different state, and the callers must not read it as an
 *    unchanged ledger: the restored ledger is already live and the kept copy is on the device, so the
 *    failure is resolved through [recoverInterruptedRestore] before anything reopens the ledger or
 *    starts another restore.
 * 2. The database that was replaced is kept until the user either confirms or undoes it, and it is
 *    kept as the closed files themselves rather than as a dump taken through a query, so a write
 *    that lands while the restore runs cannot be missing from it.
 * 3. The live database is never left missing or half-written. Each transition is one `rename`, and
 *    the record of it ([RestoreJournal]) is written first, so an interrupted restore or undo is
 *    finished on the next start by [recoverInterruptedRestore] before anything opens the database.
 * 4. A kept ledger is offered as an undo only while the record says a replacement is waiting for a
 *    decision, so a file left behind by a failed restore or an interrupted undo cannot be offered as
 *    something to put back over newer transactions.
 * 5. A record that cannot be read is not guessed at. Every phase except the one that waits for a
 *    decision ends a transition, and ending one can delete a ledger, so an unreadable record stops a
 *    restore and leaves the files exactly as they are.
 *
 * The caller's handle is closed by [restoreFrom] and [undoLastRestore] before the files are swapped,
 * so the caller reopens the database afterwards. That is true on the failure path as well, which is
 * what [takeDatabaseClosed] is for: it says whether this call closed the handle, whether or not the
 * swap then went through. A caller that is about to reopen runs [recoverInterruptedRestore] first,
 * because a failed swap can leave the transition unfinished, and opening a ledger the next start
 * would replace loses whatever is written into it.
 *
 * One transition runs at a time for the whole process: restore, undo, confirm and recovery share a
 * lock, and recovery returns without touching anything when another of them holds it.
 */
class BackupService(private val context: Context) {

    companion object {
        /** The first bytes of every SQLite database; see [isUsableLedger]. */
        private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        /** The Room database file, and the two files WAL mode may leave beside it. */
        const val DB_NAME = "koshari.db"
        private const val PREVIOUS_DB = "restore-previous.db"

        /** The name every migration-probe copy starts with, so a leftover can be told from a ledger. */
        private const val PROBE_SCRATCH_PREFIX = "restore-check-"
        private const val TEMP_DB = "restore-temp.db"
        private const val JOURNAL_FILE = "restore-journal"

        /**
         * The mark that says the swap was about to run, so a record that says `REPLACING` and no
         * staged file is not read as a completed rename (issue 118, item 127).
         */
        private const val SWAP_MARK_FILE = "restore-swap-mark"
        /** The ceiling a file may reach and still be read as a backup: see [readBackupText]. */
        internal const val MAX_BACKUP_BYTES = KoshariBackup.MAX_BACKUP_BYTES
        internal const val MAX_BACKUP_MB = KoshariBackup.MAX_BACKUP_MB

        /**
         * The fingerprint of the kept ledger that passed the undo's own checks.
         *
         * The undo proves the kept copy opens and migrates before it records that it started, and
         * that proof costs a full scratch copy of the file. A process killed after the record leaves
         * the next start to prove it again, which is the same copy on every start: a device without
         * the room for it could never finish the undo or open the app, with both ledgers readable on
         * the device and a rename that needs no room at all. The fingerprint is what lets the restart
         * reuse the proof instead: same bytes and same target schema as the completed check.
         */
        private const val KEPT_PROOF_FILE = "restore-kept-proof"
        /** The snapshot directory of the first F-130 implementation; read once and removed. */
        private const val LEGACY_SNAPSHOT_DIR = "restore-snapshot"

        /** The points an interruption test stops at: around the rename, and before the close. */
        internal const val STEP_BEFORE_CLOSE = "before-close"
        internal const val STEP_BEFORE_REPLACE = "before-replace"
        internal const val STEP_AFTER_REPLACE = "after-replace"

        /** After the kept copy is made and before the swap it makes possible. */
        internal const val STEP_AFTER_KEEP_COPY = "after-keep-copy"

        /** After a legacy rescue installs the rescued ledger and before it retires the dump. */
        internal const val STEP_AFTER_RESCUE_REPLACE = "after-rescue-replace"

        /** An undo has moved the live side files aside and has not renamed the kept ledger yet. */
        internal const val STEP_UNDO_BEFORE_REPLACE = "undo-before-replace"

        /** Recovery has moved the live side files aside and has not renamed the kept ledger yet. */
        internal const val STEP_UNDO_REPLAY_BEFORE_REPLACE = "undo-replay-before-replace"

        /**
         * The probe is about to copy the kept ledger for its migration check.
         *
         * Not a point a process can die at: it is the cost the recorded proof exists to avoid, so a
         * test makes the copy fail here and shows that a matching proof never needs it.
         */
        internal const val STEP_PROBE_BEFORE_COPY = "probe-before-copy"

        /**
         * One transition at a time, for the whole process.
         *
         * A restore, an undo, a confirmation and the recovery that finishes one of them all move the
         * same files, and two of them at once is how a ledger is deleted while another call still
         * needs it. The lock is held from the first staged write to the completed rename, which is
         * what lets recovery tell "nothing is happening" from "a restore in this process owns these
         * files".
         */
        private val transitionLock = java.util.concurrent.locks.ReentrantLock()

        private val transitionCount = java.util.concurrent.atomic.AtomicLong(0)
        private val transitionListeners = java.util.concurrent.CopyOnWriteArrayList<(Long) -> Unit>()

        /**
         * How many times the live database file has been replaced in this process.
         *
         * A restore or an undo can finish while the composition that started it is gone, which is
         * what an activity recreated during a restore looks like. The shell watches this count
         * instead of relying on a callback from the screen, so a handle opened before a swap is
         * never left pointing at the file that was replaced.
         */
        val transitions: Long get() = transitionCount.get()

        /**
         * Closes a handle the app opened before a transition.
         *
         * Room's own `close()` is not on the app module's compile classpath, so a caller that has to
         * drop a stale handle asks for it here rather than taking a dependency on the runtime.
         */
        fun closeQuietly(db: KoshariDatabase) {
            runCatching { db.close() }
        }

        /** Called with the new count after every transition that changed the live file. */
        fun addTransitionListener(listener: (Long) -> Unit) {
            transitionListeners.add(listener)
        }

        fun removeTransitionListener(listener: (Long) -> Unit) {
            transitionListeners.remove(listener)
        }
    }

    /**
     * A seam for the interruption tests: called with a step name at the points a process can die
     * during a restore, so a test can stop there without a real kill. Production never sets it.
     */
    internal var swapFault: ((String) -> Unit)? = null

    /**
     * A seam for the kept copy: the answer for the live log's lookup, so a test can put the
     * filesystem in a state where it cannot answer it. Null asks the filesystem, which is what the
     * app does.
     */
    internal var keptLogLookup: ((File) -> Boolean?)? = null

    /**
     * A seam for the three-answer presence check: the answer for a path, so a test can put the
     * filesystem in a state where it cannot answer one. Null asks the filesystem, which is what the
     * app does.
     */
    internal var presenceLookup: ((File) -> Boolean?)? = null

    /**
     * A seam for the record: called before each phase is written, so a test can make one write fail
     * and prove what the app does when the record and the files disagree. Production never sets it.
     */
    internal var journalFault: ((RestorePhase) -> Unit)? = null

    /** Fires after the record's rename and before its directory is flushed, as a failed flush would. */
    internal var journalSyncFault: (() -> Unit)? = null

    /**
     * Fires before each flush of the database directory, so a test can make one fail.
     *
     * [journalSyncFault] covers the record's own directory only: it runs inside [RestoreJournal],
     * and the flushes that follow a rename of the ledger files never went through it. Those are the
     * flushes that decide whether a rename is on the device before the files it parked are retired,
     * so a test could not reach them at all. Production never sets this.
     */
    internal var directorySyncFault: (() -> Unit)? = null

    private val keptProof = File(context.filesDir, KEPT_PROOF_FILE)

    private val journal = RestoreJournal(File(context.filesDir, JOURNAL_FILE)) {
        journalSyncFault?.invoke()
    }

    /** Written before the swap and cleared after it, so recovery can tell renamed from lost. */
    private val swapMark = File(context.filesDir, SWAP_MARK_FILE)

    private val dbFile: File get() = context.getDatabasePath(DB_NAME)
    private val previousFile: File get() = context.getDatabasePath(PREVIOUS_DB)
    private val tempFile: File get() = context.getDatabasePath(TEMP_DB)

    private var databaseClosed = false

    /**
     * True once, if the last [restoreFrom] or [undoLastRestore] closed the live database.
     *
     * The caller's handle is dead from that moment whether the swap succeeded or failed, so this is
     * read on both paths and the database is reopened. Taking it clears it.
     */
    fun takeDatabaseClosed(): Boolean {
        val closed = databaseClosed
        databaseClosed = false
        return closed
    }

    /**
     * True when a replacement is waiting for the user to keep it or undo it.
     *
     * A record that cannot be read answers false here and is not hidden: [restoreFrom] and
     * [recoverInterruptedRestore] both refuse to act on it, so nothing is deleted while this says
     * there is nothing to decide.
     */
    fun canUndo(): Boolean =
        runCatching { journal.read() }.getOrNull() == RestorePhase.REPLACED && previousFile.exists()

    /** One transition at a time in this process; see [transitionLock]. */
    private inline fun <T> oneTransitionAtATime(block: () -> T): T {
        transitionLock.lock()
        try {
            return block()
        } finally {
            transitionLock.unlock()
        }
    }

    /** Says the live database file may have changed, so every open handle is stale. */
    private fun noteTransition() {
        val count = transitionCount.incrementAndGet()
        for (listener in transitionListeners) {
            // A listener that throws must not turn a completed transition into a failed one.
            runCatching { listener(count) }
        }
    }

    /** Writes a phase, with the test seam in front of it. */
    private fun record(phase: RestorePhase) {
        journalFault?.invoke(phase)
        journal.write(phase)
    }

    /**
     * Flushes [dir] so a rename in it is on the device, in one place so a test can fail it.
     *
     * Every flush of the database directory goes through here. One place is what makes the failure
     * a property of the flush rather than of the caller, which is what the undo tests need.
     */
    private fun syncDirectory(dir: File?) {
        directorySyncFault?.invoke()
        journal.syncDirectory(dir)
    }

    /**
     * Says on the device that the swap is about to run, before anything moves.
     *
     * Without this mark, a record that says `REPLACING` and a staged file that is no longer there
     * can only be read as a rename that completed. It is also the shape a failed swap leaves: the
     * staged file removed, the rename refused, and the putback not completed, which leaves the
     * original ledger live without the log it had when it was closed while the kept copy holds the
     * postings. Recovery read that as a finished restore and wrote `REPLACED`, so keeping the
     * restore deleted the only complete copy of those postings (issue 118, item 127).
     *
     * The mark is on the device before the swap starts, so a mark that is there when the next start
     * runs means the swap was not confirmed finished, whatever the staged file says.
     */
    private fun markSwapStarted() {
        swapMark.writeText("the swap was about to run\n", Charsets.UTF_8)
        syncFile(swapMark)
        syncDirectory(swapMark.parentFile)
    }

    /** Drops the mark: the swap is finished or was put back, and the record says which. */
    private fun clearSwapMark() {
        if (!swapMark.exists()) return
        swapMark.delete()
        syncDirectory(swapMark.parentFile)
    }

    /** Whether the swap was in flight when the process stopped, or null when that cannot be told. */
    private fun swapMarkStands(): Boolean? = existsOrNull(swapMark)

    /**
     * Writes a backup of [db] to [uri].
     *
     * [groups] is the user's selection; [KoshariBackup.Group.ALL] writes a complete backup. Both
     * shapes use the current format and require a reader that supports it.
     *
     * The container is built before the destination is opened: building it is where a selection the
     * ledger cannot survive is refused, and a refusal must not leave the file the user chose already
     * truncated.
     */
    fun export(
        db: KoshariDatabase,
        uri: Uri,
        appVersion: String,
        passphrase: CharArray? = null,
        groups: Set<KoshariBackup.Group> = KoshariBackup.Group.ALL,
    ) {
        val text = KoshariBackup.export(
            db = db,
            appVersion = appVersion,
            createdAtUtcMs = System.currentTimeMillis(),
            passphrase = passphrase,
            groups = groups,
        )
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw KoshariBackup.BackupException("the chosen file could not be opened for writing")
        stream.use {
            it.write(text.toByteArray(Charsets.UTF_8))
            it.flush()
        }
    }

    /** The same export, to any stream: the document picker's is not the only one a caller may have. */
    fun exportTo(
        db: KoshariDatabase,
        out: OutputStream,
        appVersion: String,
        passphrase: CharArray? = null,
        groups: Set<KoshariBackup.Group> = KoshariBackup.Group.ALL,
    ) {
        val text = KoshariBackup.export(
            db = db,
            appVersion = appVersion,
            createdAtUtcMs = System.currentTimeMillis(),
            passphrase = passphrase,
            groups = groups,
        )
        out.write(text.toByteArray(Charsets.UTF_8))
        out.flush()
    }

    /**
     * Restores the backup at [uri] over the live database.
     *
     * [db] must be the live database: it is closed here, and the caller reopens it afterwards.
     */
    fun restore(db: KoshariDatabase, uri: Uri, passphrase: CharArray?) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw KoshariBackup.BackupException("the chosen file could not be read")
        input.use { restoreFrom(db, it, passphrase) }
    }

    /**
     * The same restore, from any stream.
     *
     * A file that is unreadable, newer than the app, the wrong passphrase, tampered with, or
     * inconsistent is rejected while the live database is still untouched: it is restored into a
     * staging database and checked there.
     */
    fun restoreFrom(db: KoshariDatabase, input: InputStream, passphrase: CharArray?) =
        oneTransitionAtATime {
            // One kept ledger at a time. A second restore would delete the copy the first one keeps
            // before the user has decided about it, and the ledger that copy holds would be gone. A
            // record that is not a decision but an unfinished transition blocks a restore too: the files
            // it owns are not files a new restore may touch. A record that cannot be read is not a state
            // to guess at, so reading it here refuses instead of deleting anything.
            // A pending undo from the first implementation is converted here, and a restore is
            // refused while one is still waiting: the previous version refused one too, and the
            // conversion below is the only thing that can turn that dump into a decision this
            // version offers.
            migrateLegacySnapshot()
            if (legacySnapshotPending()) {
                throw KoshariBackup.BackupException(
                    "an undo from an earlier version is still on the device and could not be read; " +
                        "it is kept, and nothing else is replaced until it can be recovered",
                )
            }
            when (journal.read()) {
                null -> Unit
                RestorePhase.REPLACED -> throw KoshariBackup.BackupException(
                    "there is a restore waiting for you to keep or undo it: decide on that one first",
                )
                else -> throw KoshariBackup.BackupException(
                    "an earlier restore has not finished; it is finished or undone before anything else is replaced",
                )
            }
            val text = readBackupText(input)

            // 1. Validate into the staging database. Nothing live has been touched yet, so every
            //    rejection below this point still leaves the app on the ledger it had.
            deleteDatabaseFiles(tempFile)
            val staged = openKoshariDatabase(context, TEMP_DB)
            try {
                KoshariBackup.restore(text, passphrase, staged)
            } catch (e: Exception) {
                deleteDatabaseFiles(tempFile)
                throw e
            } finally {
                staged.close()
            }
            // The staging database becomes one complete file before anything replaces the live one, so
            // the swap can be a single rename rather than a copy that can be cut in half. Its contents
            // are flushed as well: a rename moves a name, and a record that outlived bytes still in
            // the page cache would describe a ledger that is not there after a power loss.
            seal(TEMP_DB)
            syncFile(tempFile)

            // The staged database is complete and the ledger it will replace is still open. This is the
            // instant a write can still land, and it is where an interruption test commits one.
            swapFault?.invoke(STEP_BEFORE_CLOSE)

            // 2. Keep what is live now. It is copied from the closed files rather than read through a
            //    query, so a write that commits while the restore runs cannot be missing from the copy:
            //    the handle is closed first, and nothing can commit after that.
            db.close()
            databaseClosed = true
            deleteDatabaseFiles(previousFile)
            copyDatabaseFiles(dbFile, previousFile)
            swapFault?.invoke(STEP_AFTER_KEEP_COPY)
            // A restore that produced no kept copy is not a restore: the swap would replace the
            // ledger with nothing to go back to, and the screen would offer an undo that is not
            // there. The live ledger is untouched, so the handle the shell holds is reopened.
            if (!previousFile.exists()) {
                noteTransition()
                throw KoshariBackup.BackupException(
                    "the ledger this one replaces could not be kept, so the ledger was not replaced",
                )
            }
            seal(PREVIOUS_DB)
            // The kept copy has to be on the device before the record says the swap is coming: a
            // record that outlived a copy still in the page cache would offer an undo of a ledger
            // that is not there after a power loss.
            syncFile(previousFile)
            syncDirectory(previousFile.parentFile)

            // 3. Record the transition, then swap. A process that dies from here on is finished or
            //    undone by recoverInterruptedRestore() on the next start.
            record(RestorePhase.REPLACING)
            // The mark goes on the device before anything moves. If it cannot be written the swap
            // does not start: the record says REPLACING and the staged file is still there, which
            // is a state recovery finishes by putting the kept ledger back.
            runCatching { markSwapStarted() }.onFailure { e ->
                throw KoshariBackup.BackupException(
                    "the restore could not be recorded as started, so the ledger was not replaced",
                    e,
                )
            }
            swapFault?.invoke(STEP_BEFORE_REPLACE)
            try {
                // The old write-ahead log belongs to the file being replaced. The kept copy already holds
                // everything it had, so removing it first is what lets the swap be one rename.
                removeLiveSideFiles()
                replace(tempFile, dbFile)
                // The rename is done, so the staged file's absence now means a completed swap. The
                // mark goes before anything else can stop: a mark that outlived the rename would
                // leave a finished restore looking like one that never ran.
                clearSwapMark()
            } catch (e: Exception) {
                // The kept ledger goes back, so a failed swap still leaves the ledger the app had. If
                // even that fails the record stays, and the next start puts it back before anything
                // opens the database.
                val putBack = runCatching {
                    // The kept ledger is the only copy of what the restore replaced, so a lookup that
                    // cannot be answered is not a missing copy. Reading it as one would leave the
                    // record cleared over a kept ledger the live file may be missing postings from,
                    // and the next start would delete it as a leftover: the record stays, and the
                    // next start puts the kept ledger back.
                    when (existsOrNull(previousFile)) {
                        true -> {
                            removeLiveSideFiles()
                            replace(previousFile, dbFile)
                        }
                        false -> Unit
                        null -> throw KoshariBackup.BackupException(
                            "whether the ledger the restore replaced is still there could not be " +
                                "determined, so it is put back at the next start",
                        )
                    }
                    // The record may only go once the live ledger is there: a cleared record over a
                    // missing file is an app that opens an empty ledger and writes over what is left.
                    requireLiveLedger()
                    syncDirectory(dbFile.parentFile)
                    deleteDatabaseFiles(tempFile)
                    clearSwapMark()
                    noteTransition()
                    journal.clear()
                }.isSuccess
                throw KoshariBackup.BackupException(
                    if (putBack) {
                        "the ledger could not be put in place; the one it replaced was put back"
                    } else {
                        "the ledger could not be put in place, and the one it replaced is still kept: " +
                            "it is put back the next time the app starts"
                    },
                    e,
                )
            }
            swapFault?.invoke(STEP_AFTER_REPLACE)
            // The rename has to be on the device before the record says the swap is done: a record that
            // outlived the rename it describes is a kept ledger the app no longer offers.
            syncDirectory(dbFile.parentFile)
            record(RestorePhase.REPLACED)
            deleteDatabaseFiles(tempFile)
            noteTransition()
    }

    /**
     * Puts the database that [restoreFrom] replaced back in place, and forgets the kept copy.
     *
     * [db] must be the live database: it is closed here, and the caller reopens it afterwards.
     */
    fun undoLastRestore(db: KoshariDatabase) =
        oneTransitionAtATime {
            if (!canUndo()) throw KoshariBackup.BackupException("there is no restore to undo")
            // The kept copy is what the undo puts back, so it has to be a database before anything
            // moves. A truncated or corrupt copy would replace a readable ledger with an unreadable
            // one, and the live ledger is still open here, so refusing costs nothing.
            if (!canReadKeptLedger()) {
                throw KoshariBackup.BackupException(
                    "the ledger the undo would put back cannot be opened, so nothing was changed",
                )
            }
            // The proof is recorded while the file it is about is the one that just passed, so a
            // restart after a kill can reuse it instead of copying the whole ledger again.
            recordKeptProof()
            // The record has to be on the device before anything moves, and if it cannot be, the
            // undo does not start. What the failure means depends on where the write stopped: a
            // write that failed before its rename left the earlier record intact, and that record
            // is the restore still waiting for a decision. Clearing it would have the next start
            // delete the kept ledger, so only a record that says this undo started is rolled back.
            try {
                record(RestorePhase.UNDOING)
            } catch (e: KoshariBackup.BackupException) {
                if (runCatching { journal.read() }.getOrNull() == RestorePhase.UNDOING) {
                    // The record was installed and its durability is unknown. No file has moved yet,
                    // so the decision it describes is put back: an undo that did not start must not
                    // take the restore away with it.
                    val restored = runCatching { record(RestorePhase.REPLACED) }.isSuccess
                    if (restored) {
                        throw KoshariBackup.BackupException(
                            "the undo could not be started, and the restore it would undo is still offered",
                            e,
                        )
                    }
                    val cleared = runCatching { journal.clear() }.isSuccess
                    throw KoshariBackup.BackupException(
                        if (cleared) {
                            "the undo could not be started, and nothing was changed"
                        } else {
                            "the undo could not be started, and it is finished the next time the app starts"
                        },
                        e,
                    )
                }
                throw KoshariBackup.BackupException(
                    "the undo could not be started, and the restore it would undo is still offered",
                    e,
                )
            }
            db.close()
            databaseClosed = true
            // The live log and its shared-memory file belong to the ledger being discarded, but they
            // are moved aside rather than deleted: a connection this call does not own may still
            // have committed transactions in that log, and a rename that then failed would leave the
            // live file without them. They go back if the rename does not happen.
            var movedLog: File? = null
            var movedShared: File? = null
            var renamed = false
            try {
                movedLog = moveAside(File(dbFile.path + "-wal"))
                movedShared = moveAside(File(dbFile.path + "-shm"))
                swapFault?.invoke(STEP_UNDO_BEFORE_REPLACE)
                replace(previousFile, dbFile)
                renamed = true
                // The rename has to be on the device before the record is cleared. A clear that outlived
                // the rename it describes would leave the kept ledger on the device with nothing saying
                // it is there, which is the one way an undo is lost without the user choosing it.
                syncDirectory(dbFile.parentFile)
            } catch (e: Exception) {
                if (!renamed) {
                    // The kept ledger never moved, so the live ledger and its log go back as they were.
                    val logBack = movedLog?.let { it.renameTo(File(dbFile.path + "-wal")) } ?: true
                    val sharedBack = movedShared?.let { it.renameTo(File(dbFile.path + "-shm")) } ?: true
                    if (!logBack || !sharedBack) {
                        // A log that cannot go back would leave the live ledger without the writes it
                        // holds. The record stays, and the next start finishes the undo instead.
                        throw KoshariBackup.BackupException(
                            "the undo could not be stopped cleanly; it is finished the next time the app starts",
                            e,
                        )
                    }
                    // The log is back where the live ledger expects it, but that move has to be on
                    // the device before the record says the undo was rolled back: a record that
                    // outlived the move back would leave recovery reading a ledger whose log is
                    // still beside it. If it is not durable the record stays UNDOING and the next
                    // start finishes the undo the user asked for.
                    if (runCatching { syncDirectory(dbFile.parentFile) }.isFailure) {
                        throw KoshariBackup.BackupException(
                            "the undo could not be stopped cleanly; it is finished the next time the app starts",
                            e,
                        )
                    }
                    record(RestorePhase.REPLACED)
                    throw KoshariBackup.BackupException(
                        "the kept ledger could not be put back; it is still kept", e,
                    )
                }
                // The rename happened and only the flush failed. The log belongs to the ledger that
                // was just discarded, but it is not deleted here: the rename may not be on the device,
                // and a deletion that outlived it would leave the returning ledger without the
                // transactions its log held. The record stays, and the next start retires the parked
                // files once it has the rename confirmed.
                throw KoshariBackup.BackupException(
                    "the kept ledger was put back, but the device may not have recorded it yet; " +
                        "it is finished the next time the app starts",
                    e,
                )
            }
            movedLog?.delete()
            movedShared?.delete()
            deleteDatabaseFiles(tempFile)
            clearKeptProof()
            noteTransition()
            journal.clear()
    }

    /** Drops the kept ledger without putting it back: the user accepted what was restored. */
    fun confirmRestore() =
        oneTransitionAtATime {
            if (!canUndo()) throw KoshariBackup.BackupException("there is no restore waiting to be kept")
            // The kept copy is the only other ledger there is. A keep called directly, with the live
            // file missing, would delete the last one; recovery refuses that, and so does this.
            requireLiveLedger()
            record(RestorePhase.KEEPING)
            deleteDatabaseFiles(previousFile)
            deleteDatabaseFiles(tempFile)
            // The deletion the user is promised covers the copies the probe made as well: they hold
            // the same ledger the kept copy does, so a guarantee that left them behind would be
            // describing a file that is still on the device.
            val scratchCleared = deleteProbeScratch()
            clearKeptProof()
            // The record stays if the file is still there, so the next start tries again instead of the
            // screen reporting a deletion that did not happen.
            if (previousFile.exists()) {
                throw KoshariBackup.BackupException(
                    "the kept ledger could not be deleted; it is still on the device",
                )
            }
            // The same answer for the copies the probe made of it: a copy that is still on the device
            // is the previous ledger still on the device, so the record stays and the next start
            // finishes the deletion rather than the screen reporting one that did not cover them.
            if (!scratchCleared) {
                throw KoshariBackup.BackupException(
                    "a copy of the kept ledger could not be deleted; it is still on the device",
                )
            }
            journal.clear()
    }

    /**
     * Finishes or undoes a restore or undo that a killed process left part way through.
     *
     * This runs before the application opens the database, and it is the reason the live file is
     * never left missing or partial: whatever the process was doing, this decides from the record
     * and the files which ledger is the live one, and leaves exactly one of them in place.
     *
     * Two states it refuses to guess at. A record that cannot be read is not a phase: nothing on
     * disk is changed and the call fails, because the live file may be missing the transactions its
     * log held when the process stopped, and opening it would write over what is left. A restore or
     * an undo in this process still owns the files, which is what an activity recreation during a
     * restore looks like from here, so recovery does nothing and lets that call finish. Neither
     * deletes on a guess.
     */
    fun recoverInterruptedRestore(): Boolean {
        // A restore, an undo or a confirmation in this process owns the files from its first staged
        // write to its completed rename. If one is in flight, there is nothing here to recover, and
        // the caller must not read the files either: false says so.
        if (!transitionLock.tryLock()) return false
        try {
            recoverUnderLock()
        } finally {
            transitionLock.unlock()
        }
        return true
    }

    /**
     * Runs [body] with the files held: recovery first, then the body, all of it under the transition
     * lock.
     *
     * Checking for a transition and then letting go is not enough. A restore or an undo could start
     * between the check and the export, or during it, and a container read from a file being swapped
     * is a backup of nothing. Holding the lock across the export is what makes "not during a
     * restore" true rather than likely.
     */
    fun <T> withFilesHeld(body: () -> T): T {
        if (!transitionLock.tryLock()) throw TransitionInProgressException()
        try {
            recoverUnderLock()
            return body()
        } finally {
            transitionLock.unlock()
        }
    }

    /** The recovery work itself, which only ever runs with [transitionLock] held. */
    private fun recoverUnderLock() {
            // A probe copy a killed process left is a copy of the previous ledger with no record
            // pointing at it, so it goes on every start, whatever the record says.
            deleteProbeScratch()
            migrateLegacySnapshot()
            // A record that cannot be read is not a phase, and it is not a reason to carry on: the
            // live file may be missing the transactions its log held when the process stopped, and
            // opening it would write over what is left. Nothing on disk is changed, and the app
            // does not start on a ledger this cannot vouch for.
            val phase = journal.read()
            when (phase) {
                null -> {
                    // Nothing is part way through, so every staging file is a leftover: none of them
                    // is the live ledger, and the live file was never moved. A first run has no
                    // database yet, which is why this branch does not require one.
                    deleteDatabaseFiles(tempFile)
                    deleteDatabaseFiles(previousFile)
                    // A proof with no record behind it is about a file that is gone.
                    clearKeptProof()
                }

                RestorePhase.REPLACING -> {
                    // The mark is read first. It says the swap was about to run and was not
                    // confirmed finished, so a staged file that is no longer there is not a
                    // completed rename: the staged file can also be gone because it was removed
                    // before a swap that then failed, and a putback that did not complete leaves
                    // the original ledger live without the log it had while the kept copy holds
                    // the postings. Reading that as a finished restore wrote REPLACED, so keeping
                    // the restore deleted the only complete copy (issue 118, item 127). With the
                    // mark there, the kept ledger goes back, which is the ledger the app had before
                    // the restore and the only choice that keeps every posting.
                    when (swapMarkStands()) {
                        null -> throw KoshariBackup.BackupException(
                            "whether the restore had started replacing the ledger could not be determined, so nothing was changed",
                        )

                        true -> {
                            when (existsOrNull(previousFile)) {
                                true -> {
                                    if (!isUsableLedger(previousFile)) {
                                        throw KoshariBackup.BackupException(
                                            "the ledger the restore replaced cannot be opened, so nothing was changed",
                                        )
                                    }
                                    removeLiveSideFiles()
                                    replace(previousFile, dbFile)
                                }
                                // The kept copy is gone, so there is nothing left to go back to:
                                // the putback is the only path that removes it under a REPLACING
                                // record, and it leaves the live file complete. Nothing is deleted
                                // here, and the record is cleared so the next start can open.
                                false -> Unit
                                null -> throw KoshariBackup.BackupException(
                                    "whether the ledger the restore replaced is still there could not be determined, so nothing was changed",
                                )
                            }
                            requireLiveLedger()
                            syncDirectory(dbFile.parentFile)
                            deleteDatabaseFiles(tempFile)
                            clearSwapMark()
                            journal.clear()
                            noteTransition()
                        }

                        // No mark: the swap either never started or is finished, and the staged
                        // file is what tells those apart, so only a confirmed answer is usable.
                        // A lookup that fails is not a missing file, and reading it as one would
                        // take the branch that opens a live file still missing the transactions
                        // its log held.
                        false -> when (existsOrNull(tempFile)) {
                            true -> {
                                // The rename never ran, so the ledger the app had is the one to keep. A
                                // missing kept copy here means an earlier run of this recovery already
                                // put it back, and an unknown answer is not a missing copy: the kept
                                // file can hold the only copy of postings the live log held.
                                when (existsOrNull(previousFile)) {
                                    true -> {
                                        // The ledger goes back only if it can be opened: putting an
                                        // unreadable file in the live path loses the one that is there.
                                        if (!isUsableLedger(previousFile)) {
                                            throw KoshariBackup.BackupException(
                                                "the ledger the restore replaced cannot be opened, so nothing was changed",
                                            )
                                        }
                                        removeLiveSideFiles()
                                        replace(previousFile, dbFile)
                                    }
                                    false -> Unit
                                    null -> throw KoshariBackup.BackupException(
                                        "whether the ledger the restore replaced is still there could not be determined, so nothing was changed",
                                    )
                                }
                                requireLiveLedger()
                                // The rename has to be on the device before the record goes, or a power
                                // loss can keep the clear and lose the rename it described.
                                syncDirectory(dbFile.parentFile)
                                deleteDatabaseFiles(tempFile)
                                journal.clear()
                                noteTransition()
                            }

                            false -> when (existsOrNull(previousFile)) {
                                true -> {
                                    // The rename ran: the restored ledger is live and the kept copy
                                    // awaits a decision, which is exactly a completed restore.
                                    requireLiveLedger()
                                    // The rename lives in the database directory: it has to be on the
                                    // device before the record says REPLACED, or a power loss can keep
                                    // the record and revert the rename it describes.
                                    syncDirectory(dbFile.parentFile)
                                    journal.write(RestorePhase.REPLACED)
                                    noteTransition()
                                }

                                false -> {
                                    // The rename ran and the kept copy is gone: this is a rollback that
                                    // finished and stopped before its record was cleared, not a decision
                                    // to offer. A completed restore always has a kept copy.
                                    requireLiveLedger()
                                    syncDirectory(dbFile.parentFile)
                                    deleteDatabaseFiles(tempFile)
                                    journal.clear()
                                    noteTransition()
                                }

                                null -> throw KoshariBackup.BackupException(
                                    "whether the ledger the restore replaced is still there could not be determined, so nothing was changed",
                                )
                            }

                            null -> throw KoshariBackup.BackupException(
                                "whether the ledger was replaced could not be determined, so nothing was changed",
                            )
                        }
                    }
                }

                RestorePhase.REPLACED -> {
                    // A replacement waiting for a decision still needs a live ledger to decide about.
                    requireLiveLedger()
                    deleteDatabaseFiles(tempFile)
                    when (existsOrNull(previousFile)) {
                        // The kept copy is there, so the decision is still the user's to make.
                        true -> Unit
                        false -> {
                            journal.clear()
                            // The handle the restore closed is still closed in this process, so the
                            // shell is told the live file is ready to open.
                            noteTransition()
                        }
                        // An unknown answer is not a missing kept copy: clearing the record on one
                        // would drop the decision, and the next start would delete the kept ledger
                        // as an orphan.
                        null -> throw KoshariBackup.BackupException(
                            "whether the ledger the restore replaced is still there could not be determined, so nothing was changed",
                        )
                    }
                }

                RestorePhase.UNDOING -> {
                    // The side files a rename parked are deleted only after that rename is on the
                    // device: a deletion that outlived the rename would leave the live ledger without
                    // the transactions its log held if a power loss reverted the rename.
                    var parked: List<File> = emptyList()
                    when (existsOrNull(previousFile)) {
                        true -> {
                            // The rename that puts the kept ledger back has not run, so it is
                            // finished here, and only over a copy this app could open: putting an
                            // unreadable file in the live path is worse than leaving the undo
                            // unfinished.
                            if (!keptLedgerProofStands() && !canReadKeptLedger()) {
                                throw KoshariBackup.BackupException(
                                    "the ledger the undo would put back cannot be opened, so nothing was changed",
                                )
                            }
                            // The live ledger's log and shared-memory file belong to the file this
                            // rename replaces, so they cannot be beside it when the kept ledger takes
                            // its place. They are moved aside rather than deleted: a rename that then
                            // fails would leave the live ledger at the live path without the
                            // transactions its log held, and only the move back returns them.
                            // Only the two files at the live path are parked: a log an earlier undo
                            // already moved aside is not at that path, so it cannot be replayed into
                            // the ledger this rename installs, and it may hold the frames the live
                            // ledger is missing.
                            parked = listOf("-wal", "-shm")
                                .mapNotNull { suffix -> moveAside(File(dbFile.path + suffix)) }
                            try {
                                swapFault?.invoke(STEP_UNDO_REPLAY_BEFORE_REPLACE)
                                replace(previousFile, dbFile)
                            } catch (e: Exception) {
                                for (moved in parked) {
                                    moved.renameTo(File(moved.path.removeSuffix(".moving")))
                                }
                                parked = emptyList()
                                throw e
                            }
                        }
                        false -> Unit
                        null -> throw KoshariBackup.BackupException(
                            "whether the ledger the undo would put back is still there could not be determined, so nothing was changed",
                        )
                    }
                    // A missing kept copy means the rename ran; a missing live file as well is not a
                    // finished undo but a lost ledger, and the app must not open an empty one.
                    requireLiveLedger()
                    syncDirectory(dbFile.parentFile)
                    for (moved in parked) moved.delete()
                    // The kept ledger is the live one now and the rename is on the device, so a log an
                    // earlier undo parked beside it is spent: nothing will replay it, and it is not
                    // the live ledger's own log any more.
                    for (suffix in listOf("-wal.moving", "-shm.moving")) {
                        File(dbFile.path + suffix).delete()
                    }
                    deleteDatabaseFiles(tempFile)
                    // The proof was about the copy this restart has just installed and retired.
                    clearKeptProof()
                    journal.clear()
                    // The live file is the ledger the undo put back, and the handle the undo closed is
                    // still closed, so the shell reopens only after this point.
                    noteTransition()
                }

                RestorePhase.MIGRATED -> {
                    // The dump has been imported into the kept copy and the conversion is recorded.
                    // What is left is retiring the dump and recording the decision, in that order:
                    // the dump must be gone before the undo is offered, or the next start converts
                    // the same dump again and offers the same decision twice.
                    val dump = File(context.filesDir, LEGACY_SNAPSHOT_DIR)
                    if (!isUsableLedger(previousFile) || !isUsableLedger(dbFile)) {
                        // The conversion did not survive, so it runs again from the dump, which is
                        // the only other copy of the ledger there is.
                        if (!File(dump, "previous.json").exists()) {
                            throw KoshariBackup.BackupException(
                                "a legacy undo was being converted and neither the converted copy nor the dump it came from is there",
                            )
                        }
                        journal.clear()
                        migrateLegacySnapshot()
                        if (isUsableLedger(dbFile) && !File(dump, "previous.json").exists()) {
                            // The retry rescued the dump into the live ledger, or converted it: either
                            // way the ledger is ready and there is no decision left to record here.
                            noteTransition()
                            return
                        }
                        if (!isUsableLedger(dbFile) || !isUsableLedger(previousFile)) {
                            // The record was cleared so the retry could run, and the retry did not
                            // produce a live ledger. A cleared record has the next start delete the
                            // kept copy as a leftover, and that copy may be the only one there is, so
                            // the record goes back before this fails: the next start converts it again
                            // rather than losing it.
                            if (isUsableLedger(previousFile) || File(dump, "previous.json").exists()) {
                                runCatching { journal.write(RestorePhase.MIGRATED) }
                            }
                            throw KoshariBackup.BackupException(
                                "the legacy undo could not be converted, so the app did not start without it",
                            )
                        }
                        return
                    }
                    dump.deleteRecursively()
                    if (dump.exists()) {
                        throw KoshariBackup.BackupException(
                            "the dump a legacy undo came from could not be removed, so the conversion is unfinished and is retried at the next start",
                        )
                    }
                    syncDirectory(context.filesDir)
                    journal.write(RestorePhase.REPLACED)
                    noteTransition()
                }

                RestorePhase.KEEPING -> {
                    // The kept copy is the only other ledger there is, so it is not deleted until
                    // the live one is known to be there.
                    requireLiveLedger()
                    deleteDatabaseFiles(previousFile)
                    deleteDatabaseFiles(tempFile)
                    if (previousFile.exists()) {
                        // A deletion that failed is surfaced, not swallowed: a record that stays
                        // while no decision is offered would also refuse the next restore, so the
                        // caller is told the recovery is unfinished, and it is retried at the next
                        // start.
                        throw KoshariBackup.BackupException(
                            "the kept ledger could not be deleted, so recovery is unfinished and is retried at the next start",
                        )
                    }
                    // The record is cleared only once every copy of that ledger is gone. Clearing it
                    // over a probe copy that is still there would acknowledge a deletion that did not
                    // happen, and the copy would then have nothing left to retry it.
                    if (!deleteProbeScratch()) {
                        throw KoshariBackup.BackupException(
                            "a copy of the kept ledger could not be deleted, so recovery is unfinished and is retried at the next start",
                        )
                    }
                    journal.clear()
                }

                RestorePhase.RESCUING -> {
                    // The staged file is not deleted up front. A rescue can stop after it wrote and
                    // flushed restore-temp.db but before it installed it, and if the dump is gone by
                    // then the staged ledger is the only copy left: it goes once a live ledger is
                    // there to open, and not before.
                    val dump = File(context.filesDir, LEGACY_SNAPSHOT_DIR)
                    when (existsOrNull(dbFile)) {
                        true -> if (!isUsableLedger(dbFile)) {
                            // Something is at the live path that this app cannot open. The dump is
                            // the only ledger there is, so it stays, and so does the record.
                            throw KoshariBackup.BackupException(
                                "the rescued ledger cannot be opened, so the dump it came from is kept",
                            )
                        } else {
                        // The rescued ledger is in place: the dump it came from is spent, and the
                        // rescue is done. The dump is not an undo waiting for a decision, because
                        // it holds the same ledger that is now live.
                        //
                        // Three things have to be on the device before the record that protects the
                        // dump is cleared: the rescued ledger, the dump's removal, and the record's
                        // own removal. Anything less can leave a dump with no record, which the next
                        // start offers as an undo of the very ledger it became.
                        syncDirectory(dbFile.parentFile)
                        dump.deleteRecursively()
                        if (dump.exists()) {
                            throw KoshariBackup.BackupException(
                                "the dump a rescue came from could not be removed, so the rescue is unfinished and is retried at the next start",
                            )
                        }
                        deleteDatabaseFiles(tempFile)
                        syncDirectory(context.filesDir)
                        journal.clear()
                        noteTransition()
                        }

                        false -> {
                        // The rename never ran, so the dump is still the only ledger there is. A
                        // retry may only start while that dump is there: without it there is no
                        // ledger to rescue, and starting on a fresh one would write over what is
                        // left.
                        if (!File(dump, "previous.json").exists()) {
                            throw KoshariBackup.BackupException(
                                "a rescue was interrupted with neither a live ledger nor the dump it came from, " +
                                    "so the app did not start on an empty one",
                            )
                        }
                        journal.clear()
                        migrateLegacySnapshot()
                        // The retry has to have produced the live ledger: a rescue that reported
                        // success without one would hand the app an empty database to open.
                        requireLiveLedger()
                        deleteDatabaseFiles(tempFile)
                        }

                        null -> throw KoshariBackup.BackupException(
                            "whether the rescued ledger is in place could not be determined, so the dump it came from is kept",
                        )
                    }
                }
            }
    }

    /**
     * Recovery may only forget a record once the live ledger is actually there. The alternative is
     * an app that starts on a database file the first write creates, which writes over the bytes
     * that are left and loses them.
     */
    private fun requireLiveLedger() {
        if (!isUsableLedger(dbFile)) {
            throw KoshariBackup.BackupException(
                "the ledger could not be put back, so the app did not start on an empty one",
            )
        }
    }

    /**
     * Whether [file] is a database this app can open, read without creating or replacing anything.
     *
     * `exists()` answers true for a directory and for a file that is not a database at all, and every
     * caller here deletes the other copy of the ledger on the strength of that answer. The header
     * check is the database's own: a file that does not carry it is not a ledger, and SQLite would
     * not read it as one either.
     */
    /**
     * The document, read with a ceiling and with its first byte checked.
     *
     * A backup of this app is one JSON container of a household's ledger, so it is small. Reading
     * whatever the picker returned straight into memory has no ceiling at all: a wrong pick (a video,
     * a disk image) is then an `OutOfMemoryError` rather than a message, and the caller of a restore
     * is the screen's coroutine, where that is a crash the user cannot read. The first byte is checked
     * too, so a file that is plainly not a container is refused before the rest of it is read
     * (issue 118, item 23).
     *
     * The limit is stated in the refusal, because a limit a person can hit has to say what it is.
     */
    private fun readBackupText(input: InputStream): String {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        var checked = false
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            if (!checked) {
                val first = (0 until read).firstOrNull { !chunk[it].toInt().toChar().isWhitespace() }
                if (first != null && chunk[first] != '{'.code.toByte()) {
                    throw KoshariBackup.BackupException(
                        "this file does not start like a Koshari backup, so it was not read",
                    )
                }
                if (first != null) checked = true
            }
            total += read
            if (total > MAX_BACKUP_BYTES) {
                throw KoshariBackup.BackupException(
                    "this file is larger than a Koshari backup can be ($MAX_BACKUP_MB MB), so it was not read",
                )
            }
            buffer.write(chunk, 0, read)
        }
        return String(buffer.toByteArray(), Charsets.UTF_8)
    }

    private fun isUsableLedger(file: File): Boolean {
        if (!file.isFile || file.length() < 100L) return false
        val header = ByteArray(SQLITE_HEADER.size)
        val read = runCatching { file.inputStream().use { it.read(header) } }.getOrDefault(-1)
        return read == header.size && header.contentEquals(SQLITE_HEADER)
    }

    /**
     * Whether the kept ledger can actually be read, not just whether it starts like a database.
     *
     * [isUsableLedger] reads the first sixteen bytes and the file's length. A copy damaged after it
     * was staged keeps both: the header is the first page, and the length does not change when a
     * page in the middle is destroyed. That copy passed, replaced a readable live ledger, and the
     * undo consumed it before Room found out it could not be opened, which left the user with no
     * ledger at all. Opening it here reads real pages rather than the header. The check runs before
     * any file moves, while the live ledger is still in place, so a refusal costs nothing.
     *
     * Reading it is not enough on its own, which is why [migratesToThisBuild] runs too: a read-only
     * SQLite open does not run Room's migrations, so a copy written by an older version reads clean
     * and this build still refuses to open it.
     */
    private fun canReadKeptLedger(): Boolean {
        if (!isUsableLedger(previousFile)) return false
        if (!quickChecksClean()) return false
        return runCatching { migratesToThisBuild() }.getOrDefault(false)
    }

    /**
     * The SHA-256 of the kept ledger, or null when it cannot be read.
     *
     * Read in chunks and never held whole: this runs to answer whether the file is the one that
     * passed the undo's checks, and it must not be the reason a device with little memory fails.
     */
    private fun keptFingerprint(): String? = runCatching {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        previousFile.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /**
     * Records the fingerprint of a kept ledger that has just passed [canReadKeptLedger].
     *
     * Best effort on purpose: a fingerprint that cannot be written costs the next start the full
     * check it would have run anyway, so it is not a reason to refuse an undo the user asked for.
     */
    private fun recordKeptProof() {
        val fingerprint = keptFingerprint() ?: return
        runCatching { keptProof.writeText("${KoshariDatabase.DB_VERSION}:$fingerprint") }
    }

    /** Proof reuse requires both identical bytes and the same target schema. Old untagged proofs re-probe. */
    private fun keptLedgerProofStands(): Boolean {
        val recorded = runCatching { keptProof.readText().trim() }.getOrNull()
        val prefix = "${KoshariDatabase.DB_VERSION}:"
        if (recorded == null || !recorded.startsWith(prefix)) return false
        val fingerprint = keptFingerprint() ?: return false
        return recorded == "$prefix$fingerprint"
    }

    /** Drops the recorded proof: there is no kept ledger it can be about any more. */
    private fun clearKeptProof() {
        runCatching { keptProof.delete() }
    }

    /**
     * Removes the copies the migration probe leaves behind when a process is killed inside it.
     *
     * The probe deletes its own copy when it returns, and nothing else looked for one: the copy is
     * not the live ledger, not the kept copy and not a staging file, so neither the restart cleanup
     * nor the Keep deletion guarantee covered it, and a named copy of the previous financial ledger
     * could sit in the app's private database directory for good.
     *
     * Answers whether every such copy is gone. A directory that cannot be listed is not "nothing to
     * delete": the copy is one this call cannot see, and a deletion the screen reports has to cover
     * what it cannot see as well. A copy whose delete fails and that is still there is the copy still
     * on the device; the second test is what tells that apart from a race with the probe's own
     * cleanup, where the file is already gone.
     */
    private fun deleteProbeScratch(): Boolean {
        val dir = context.getDatabasePath(PREVIOUS_DB).parentFile ?: return false
        val files = dir.listFiles() ?: return false
        var cleared = true
        files.forEach { file ->
            if (file.name.startsWith(PROBE_SCRATCH_PREFIX)) {
                if (!file.delete() && file.exists()) cleared = false
            }
        }
        return cleared
    }

    /**
     * Whether the kept copy can be opened read-only and reads clean, with nothing moved or changed.
     */
    private fun quickChecksClean(): Boolean {
        return runCatching {
            // Read-only, and not through Room: Room's default corruption handler DELETES a database
            // it finds corrupt and recreates it, so opening the kept copy that way would destroy the
            // ledger on exactly the case this check exists for. A read-only connection cannot
            // create, delete or migrate anything, and the kept copy is one sealed file, so it needs
            // no log recovered into it. quick_check reads every page and answers "ok" or names the
            // damage.
            android.database.sqlite.SQLiteDatabase.openDatabase(
                previousFile.path,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
            ).use { kept ->
                kept.rawQuery("PRAGMA quick_check", null).use { rows ->
                    rows.moveToFirst() && rows.getString(0) == "ok"
                }
            }
        }.getOrDefault(false)
    }

    /**
     * Whether the kept copy migrates to the schema this build needs, proved on a copy of it.
     *
     * The read-only check cannot answer this: SQLite does not run Room's migrations, so a copy
     * written by an older version reads clean while this build would refuse to open it. The undo
     * then consumed that copy and retired the record before a migration was ever attempted, so a
     * migration that failed, a write I/O error for instance, left the user with no ledger at all
     * and nothing to go back to. The migration runs here on a scratch copy of the kept file, through
     * the same opener the app uses, and a row is read afterwards, so a copy that migrates but does
     * not open is refused as well. The kept copy and the live ledger are both untouched, which is
     * what keeps a refusal free.
     */
    private fun migratesToThisBuild(): Boolean {
        val scratchName = "$PROBE_SCRATCH_PREFIX${System.nanoTime()}.db"
        val scratch = context.getDatabasePath(scratchName)
        try {
            swapFault?.invoke(STEP_PROBE_BEFORE_COPY)
            scratch.parentFile?.mkdirs()
            previousFile.copyTo(scratch, overwrite = true)
            // The kept copy is one sealed file, so a log beside it is unexpected; it is copied
            // rather than ignored, because a log that held committed pages would make the probe
            // read a state the undo would not put back.
            val keptLog = File(previousFile.path + "-wal")
            if (keptLog.isFile) keptLog.copyTo(File(scratch.path + "-wal"), overwrite = true)
            // The database handle is closed explicitly, as every other handle in this file is:
            // Room's database is not a Closeable receiver for Kotlin's use here, and the cursor's
            // own use is the one that is.
            val probe = openKoshariDatabase(context, scratchName)
            val opened: Boolean
            try {
                opened = probe.openHelper.writableDatabase
                    .query("SELECT count(*) FROM account")
                    .use { rows -> rows.moveToFirst() }
            } finally {
                probe.close()
            }
            return opened
        } finally {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) File(scratch.path + suffix).delete()
        }
    }

    /**
     * Turns the undo copy of the first F-130 implementation into one this version can offer.
     *
     * That version kept its copy as a JSON dump in `restore-snapshot/previous.json`, and a user who
     * upgrades while a decision is still pending would otherwise have the only copy of the ledger
     * they replaced deleted on the first start. The dump is restored into the kept-copy database
     * here and recorded as a replacement waiting for a decision, so the same undo is offered.
     *
     * The directory is removed only once there is nothing left in it worth keeping: no dump, a
     * record of this version's own, or no live ledger to protect. A dump that cannot be read is
     * left where it is rather than deleted.
     */
    private fun migrateLegacySnapshot() {
        val dir = File(context.filesDir, LEGACY_SNAPSHOT_DIR)
        if (!dir.exists()) return
        val dump = File(dir, "previous.json")
        val ownRecord = try {
            journal.read()
        } catch (e: KoshariBackup.BackupException) {
            // A record that cannot be read is not a state to add to: nothing is migrated over it.
            return
        }
        if (ownRecord == RestorePhase.RESCUING || ownRecord == RestorePhase.MIGRATED) {
            // A rescue or a conversion this version started and did not finish: recovery completes
            // it or runs it again, and the dump is the only ledger until then, so it must not be
            // deleted here.
            return
        }
        if (ownRecord != null) {
            dir.deleteRecursively()
            return
        }
        when (existsOrNull(dump)) {
            true -> Unit
            false -> {
                dir.deleteRecursively()
                return
            }
            // A lookup that failed is not a missing dump: the deletion below would take the only
            // ledger there is.
            null -> throw KoshariBackup.BackupException(
                "whether the dump the first implementation kept is there could not be determined, so nothing was changed",
            )
        }
        val text = runCatching { dump.readText(Charsets.UTF_8) }.getOrNull()

        when (existsOrNull(dbFile)) {
            null -> throw KoshariBackup.BackupException(
                "whether the live ledger is there could not be determined, so nothing was changed",
            )
            true -> Unit
            false -> {
            // The live ledger is gone and the dump is the only ledger there is. It is put back as the
            // live one rather than deleted, because starting on an empty database would be the loss
            // this whole class exists to prevent.
            //
            // It is built in the staging file and moved into place with one rename, so a stop during
            // the import leaves either no live ledger, with the dump still there to try again, or the
            // complete rescued one. Writing straight to the live name would leave an empty database
            // that the next start would mistake for the live ledger.
            if (text == null) {
                throw KoshariBackup.BackupException(
                    "the only copy of the ledger could not be read, so the app did not start on an empty one",
                )
            }
            // The rescue is recorded before any file moves, so a process that stops part way is
            // finished or run again by recovery: without the record, a stop between the rename and
            // the cleanup would have the next start convert the dump into an undo of the very
            // ledger it just became, and choosing that undo would drop what was posted meanwhile.
            journal.write(RestorePhase.RESCUING)
            deleteDatabaseFiles(tempFile)
            val staged = openKoshariDatabase(context, TEMP_DB)
            try {
                KoshariBackup.restore(text, null, staged)
            } catch (e: Exception) {
                // The dump stays where it is, and the app does not start on an empty ledger.
                deleteDatabaseFiles(tempFile)
                throw KoshariBackup.BackupException(
                    "the only copy of the ledger could not be restored, so the app did not start on an empty one",
                    e,
                )
            } finally {
                staged.close()
            }
            seal(TEMP_DB)
            // The dump is retired as soon as the rename is, so the file's contents have to be on the
            // device before the only other copy goes: a rename moves a name, not bytes.
            syncFile(tempFile)
            // A log left beside the live path by the file that is gone would be replayed into the
            // rescued ledger, so it goes before the install, and a log that cannot be removed keeps
            // the record and the dump for the next start.
            removeLiveSideFiles()
            replace(tempFile, dbFile)
            swapFault?.invoke(STEP_AFTER_RESCUE_REPLACE)
            syncDirectory(dbFile.parentFile)
            // The dump is spent and the record goes with it: nothing here is a decision to offer.
            // Both removals have to be durable before the record is cleared, or a power loss can
            // restore the dump with nothing saying a rescue finished.
            dir.deleteRecursively()
            if (dir.exists()) {
                throw KoshariBackup.BackupException(
                    "the dump a rescue came from could not be removed, so the rescue is unfinished and is retried at the next start",
                )
            }
            syncDirectory(context.filesDir)
            journal.clear()
            noteTransition()
            return
            }
        }

        if (text == null) return

        deleteDatabaseFiles(previousFile)
        val kept = openKoshariDatabase(context, PREVIOUS_DB)
        try {
            KoshariBackup.restore(text, null, kept)
        } catch (e: Exception) {
            // The dump stays where it is: a later version may be able to read it, and deleting it
            // is the one thing that cannot be undone.
            deleteDatabaseFiles(previousFile)
            return
        } finally {
            kept.close()
        }
        seal(PREVIOUS_DB)
        // The converted copy and its directory have to be on the device before the dump that is the
        // other copy of the same ledger is retired: a power loss that kept the dump's removal and
        // lost the kept database would leave a record pointing at a copy that is not there, and the
        // next start clears it.
        syncFile(previousFile)
        syncDirectory(previousFile.parentFile)
        // The conversion is recorded before the dump is removed, so a stop between the two is
        // finished by recovery instead of converting the same dump again.
        journal.write(RestorePhase.MIGRATED)
        dir.deleteRecursively()
        if (dir.exists()) {
            throw KoshariBackup.BackupException(
                "the dump a legacy undo came from could not be removed, so the conversion is unfinished and is retried at the next start",
            )
        }
        syncDirectory(context.filesDir)
        journal.write(RestorePhase.REPLACED)
    }

    /**
     * Makes [name] a database that is one complete file.
     *
     * A database that was closed while its write-ahead log still held committed transactions is not
     * safe to move on its own: the log is part of the database. Reopening it is what folds the log
     * back in, because SQLite recovers it on open and checkpoints it on close. The log must then be
     * gone; if it is not, nothing is swapped, because a swap would drop what it holds.
     */
    internal fun seal(name: String) {
        val base = context.getDatabasePath(name)
        if (!base.exists()) return
        val wal = File(base.path + "-wal")
        if (wal.exists()) {
            // Building the database is not enough: Room opens the file lazily, so a database that is
            // only built never makes the connection that recovers the log. Reading through the DAO
            // is what opens it, and closing the last connection checkpoints the log into the file.
            val db = openKoshariDatabase(context, name)
            try {
                db.eventDao().maxSeq()
            } finally {
                db.close()
            }
        }
        if (wal.exists() && wal.length() > 0L) {
            throw KoshariBackup.BackupException(
                "the database could not be written out as one file, so nothing was replaced",
            )
        }
        wal.delete()
        File(base.path + "-shm").delete()
    }

    /**
     * Whether [file] is there, or null when that cannot be determined.
     *
     * `File.exists()` answers false for a lookup that failed as well as for a file that is missing,
     * and every decision in recovery reads a false answer as "the file is gone". The two are
     * separated before any of them runs, and the caller treats an indeterminate answer as a state
     * it must not act on.
     */
    private fun existsOrNull(file: File): Boolean? {
        presenceLookup?.let { probe -> return probe(file) }
        val path = file.toPath()
        return when {
            java.nio.file.Files.exists(path) -> true
            java.nio.file.Files.notExists(path) -> false
            else -> null
        }
    }

    /**
     * Flushes a file's contents, so what a copy or a rename put there is on the device and not only
     * in the page cache. A rename is atomic, not durable: a record that outlives the file it
     * describes is a state recovery reads as finished when it is not.
     */
    private fun syncFile(file: File) {
        if (!file.exists()) return
        try {
            java.nio.channels.FileChannel
                .open(file.toPath(), java.nio.file.StandardOpenOption.READ)
                .use { it.force(true) }
        } catch (e: Exception) {
            throw KoshariBackup.BackupException(
                "the ledger could not be written out to the device, so nothing was replaced", e,
            )
        }
    }

    /** True while an undo copy from the first implementation is still waiting to be converted. */
    private fun legacySnapshotPending(): Boolean =
        File(context.filesDir, LEGACY_SNAPSHOT_DIR).exists()

    /**
     * Moves a file out of the way, so it can be put back if what follows fails.
     *
     * Null means the file was not there. A file that is there and cannot be moved is a failure: an
     * undo that renamed the kept ledger over the live path while the live log stayed behind would
     * leave that log beside a ledger it does not belong to.
     */
    private fun moveAside(file: File): File? {
        // A lookup that failed is not a missing file. Skipping the move on one would leave a log
        // beside a ledger it does not belong to, and the rename that follows would install the kept
        // ledger over a live file still holding what that log has.
        return when (existsOrNull(file)) {
            false -> null
            null -> throw KoshariBackup.BackupException(
                "whether a file that belongs to the live ledger is there could not be determined, " +
                    "so nothing was changed",
            )
            true -> {
                val moved = File(file.path + ".moving")
                if (!file.renameTo(moved)) {
                    throw KoshariBackup.BackupException(
                        "the live write-ahead log could not be moved aside, so nothing was changed",
                    )
                }
                moved
            }
        }
    }

    /** One rename, so the live path always holds either the old ledger or the new one. */
    private fun replace(from: File, to: File) {
        if (!from.exists()) {
            throw KoshariBackup.BackupException("the ledger to put in place is missing")
        }
        to.parentFile?.mkdirs()
        if (!from.renameTo(to)) {
            throw KoshariBackup.BackupException("the ledger could not be moved into place")
        }
    }

    /** The database file and the write-ahead log beside it: the log is part of the database. */
    private fun copyDatabaseFiles(from: File, to: File) {
        if (!from.exists()) return
        to.parentFile?.mkdirs()
        from.copyTo(to, overwrite = true)
        val wal = File(from.path + "-wal")
        // A lookup that failed is not an absent log. The kept copy would be made without the
        // transactions the log held, the swap that follows removes the live log, and the undo would
        // put back a ledger those postings are not in: the copy is not made on a guess.
        val probe = keptLogLookup
        when (if (probe != null) probe(wal) else existsOrNull(wal)) {
            true -> wal.copyTo(File(to.path + "-wal"), overwrite = true)
            false -> Unit
            null -> {
                noteTransition()
                throw KoshariBackup.BackupException(
                    "the write-ahead log could not be checked, so the ledger it belongs to was not kept",
                )
            }
        }
    }

    private fun deleteSideFiles(file: File) {
        for (suffix in listOf("-wal", "-shm")) File(file.path + suffix).delete()
    }

    /**
     * Removes the write-ahead log and shared-memory files of the live path before a different
     * ledger is installed there, and refuses the install when one cannot be removed. A database
     * opened beside a log that belonged to another file is read as that other file with the log's
     * transactions replayed into it, so the install must not happen while the old log is still
     * there. An absent log is fine; one that cannot be removed stops the rename and keeps the
     * record for recovery.
     */
    private fun removeLiveSideFiles() {
        for (suffix in listOf("-wal", "-shm", "-wal.moving", "-shm.moving")) {
            val f = File(dbFile.path + suffix)
            f.delete()
            if (f.exists()) {
                throw KoshariBackup.BackupException(
                    "a file that belongs to the live ledger could not be removed, so the ledger was not replaced",
                )
            }
        }
    }

    private fun deleteDatabaseFiles(file: File) {
        file.delete()
        deleteSideFiles(file)
    }
}
