package com.instinctappsv8.koshari.data

import android.content.Context
import android.net.Uri
import java.io.InputStream
import java.io.OutputStream
import java.io.File

/**
 * F-130: the app's side of backup and restore, which is where the files are.
 *
 * The container format and every rule about what a file may contain live in [KoshariBackup]; this
 * class only moves bytes: it writes a backup to a document the user picked, restores one into a
 * temporary database first, and only then puts that database in place of the live one.
 *
 * Three promises it keeps, because a restore is the one action in the app that can lose a ledger:
 * a restore that fails leaves the live database exactly as it was, the database that was replaced is
 * kept until the user either confirms or undoes it, and the live database is never left missing or
 * half-written. Undo is therefore not a second restore: it puts the kept file back.
 *
 * The caller's handle is closed by [restoreFrom] and [undoLastRestore] before the files are swapped,
 * so the caller reopens the database afterwards. That is true on the failure path as well, which is
 * what [takeDatabaseClosed] is for: it says whether this call closed the handle, whether or not the
 * swap then went through.
 */
class BackupService(private val context: Context) {

    companion object {
        /** The Room database file, and the two files WAL mode may leave beside it. */
        const val DB_NAME = "koshari.db"
        private const val SNAPSHOT_DIR = "restore-snapshot"
        private const val SNAPSHOT_FILE = "previous.json"
        private const val TEMP_DB = "restore-temp.db"
    }

    private val dbFile: File get() = context.getDatabasePath(DB_NAME)
    private val snapshotDir: File get() = File(context.filesDir, SNAPSHOT_DIR)
    private val snapshotFile: File get() = File(snapshotDir, SNAPSHOT_FILE)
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

    /** True when a restore has replaced a database and the replaced one is still kept. */
    fun canUndo(): Boolean = snapshotFile.exists()

    /**
     * Writes a backup of [db] to [uri].
     *
     * [groups] is the user's selection; [KoshariBackup.Group.ALL] writes a complete backup, which is
     * the only shape an older app can read.
     */
    fun export(
        db: KoshariDatabase,
        uri: Uri,
        appVersion: String,
        passphrase: CharArray? = null,
        groups: Set<KoshariBackup.Group> = KoshariBackup.Group.ALL,
    ) {
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw KoshariBackup.BackupException("the chosen file could not be opened for writing")
        stream.use { exportTo(db, it, appVersion, passphrase, groups) }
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
     * The file is restored into a temporary database first, so a file that is unreadable, newer than
     * the app, the wrong passphrase, tampered with, or inconsistent is rejected while the live
     * database is still untouched. Only a temporary database that passed the container's own
     * validation and integrity check replaces the live one, and the live one is copied aside first.
     *
     * [db] must be the live database: it is closed here, and the caller reopens it afterwards.
     */
    fun restore(db: KoshariDatabase, uri: Uri, passphrase: CharArray?) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw KoshariBackup.BackupException("the chosen file could not be read")
        input.use { restoreFrom(db, it, passphrase) }
    }

    /** The same restore, from any stream. */
    fun restoreFrom(db: KoshariDatabase, input: InputStream, passphrase: CharArray?) {
        // One kept ledger at a time. A second restore would delete the copy the first one keeps
        // before the user has decided about it, and the ledger that copy holds would be gone.
        if (snapshotFile.exists()) {
            throw KoshariBackup.BackupException(
                "there is a restore waiting for you to keep or undo it: decide on that one first",
            )
        }
        val text = String(input.readBytes(), Charsets.UTF_8)

        deleteDatabaseFiles(tempFile)
        val temp = openKoshariDatabase(context, TEMP_DB)
        try {
            KoshariBackup.restore(text, passphrase, temp)
        } catch (e: Exception) {
            deleteDatabaseFiles(tempFile)
            throw e
        } finally {
            temp.close()
        }

        // The replaced database is kept until the user undoes the restore. It is kept as a backup
        // container rather than as copied database files: the container is the format this app
        // already validates on the way back in, so undo cannot put back a half-written file.
        val previous = KoshariBackup.export(
            db = db,
            appVersion = "",
            createdAtUtcMs = System.currentTimeMillis(),
            passphrase = null,
        )
        db.close()
        databaseClosed = true
        try {
            snapshotDir.deleteRecursively()
            snapshotDir.mkdirs()
            snapshotFile.writeText(previous, Charsets.UTF_8)
            swapIn(tempFile, fallback = previous)
        } finally {
            deleteDatabaseFiles(tempFile)
        }
    }

    /**
     * Puts the database that [restore] replaced back in place, and forgets the snapshot.
     *
     * [db] must be the live database: it is closed here, and the caller reopens it afterwards.
     */
    fun undoLastRestore(db: KoshariDatabase) {
        if (!snapshotFile.exists()) throw KoshariBackup.BackupException("there is no restore to undo")
        val previous = snapshotFile.readText(Charsets.UTF_8)
        // What the live database holds now, so a swap that fails leaves that ledger in place rather
        // than leaving the app with none.
        val current = KoshariBackup.export(
            db = db,
            appVersion = "",
            createdAtUtcMs = System.currentTimeMillis(),
            passphrase = null,
        )
        deleteDatabaseFiles(tempFile)
        val temp = openKoshariDatabase(context, TEMP_DB)
        try {
            KoshariBackup.restore(previous, null, temp)
        } catch (e: Exception) {
            deleteDatabaseFiles(tempFile)
            throw e
        } finally {
            temp.close()
        }
        db.close()
        databaseClosed = true
        try {
            swapIn(tempFile, fallback = current)
            // Only now that the ledger is in place is the kept copy forgotten.
            snapshotDir.deleteRecursively()
        } finally {
            deleteDatabaseFiles(tempFile)
        }
    }

    /** Drops the kept database without putting it back: the user accepted what was restored. */
    fun confirmRestore() {
        snapshotDir.deleteRecursively()
    }

    /**
     * Puts [from] in place of the live database.
     *
     * The live files are deleted before the copy, so a failure here would leave the app with no
     * ledger at all. [fallback] is a container of what was in place a moment ago: when the copy
     * fails it is restored into a fresh live database, so a failed swap still leaves a working
     * ledger behind instead of an empty device.
     */
    private fun swapIn(from: File, fallback: String) {
        try {
            deleteDatabaseFiles(dbFile)
            copyDatabaseFiles(from, dbFile)
        } catch (e: Exception) {
            deleteDatabaseFiles(dbFile)
            val recovered = openKoshariDatabase(context, DB_NAME)
            try {
                KoshariBackup.restore(fallback, null, recovered)
            } catch (inner: Exception) {
                throw KoshariBackup.BackupException(
                    "the ledger could not be put in place, and the one it replaced could not be " +
                        "put back automatically",
                    e,
                )
            } finally {
                recovered.close()
            }
            throw KoshariBackup.BackupException(
                "the ledger could not be put in place; the one it replaced was put back",
                e,
            )
        }
    }

    private fun copyDatabaseFiles(from: File, to: File) {
        if (!from.exists()) return
        to.parentFile?.mkdirs()
        from.copyTo(to, overwrite = true)
        for (suffix in listOf("-wal", "-shm")) {
            val side = File(from.path + suffix)
            if (side.exists()) side.copyTo(File(to.path + suffix), overwrite = true)
        }
    }

    private fun deleteDatabaseFiles(file: File) {
        file.delete()
        for (suffix in listOf("-wal", "-shm")) File(file.path + suffix).delete()
    }
}
