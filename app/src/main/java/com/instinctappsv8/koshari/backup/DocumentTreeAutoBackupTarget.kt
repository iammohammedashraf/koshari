package com.instinctappsv8.koshari.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.instinctappsv8.koshari.data.KoshariBackup
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * F-131: the folder operations the backup needs, so the target's rules can be tested without a
 * document provider.
 *
 * The rules that matter here are the ones a provider test would take a fake provider to reach: reuse
 * the day's document instead of creating a second one, stage the bytes so a failed write cannot
 * destroy the copy that is already there, and treat a folder that cannot be listed as a failure
 * rather than as an empty folder. Those live in [DocumentTreeAutoBackupTarget] and are tested against
 * a fake of this interface.
 */
interface DocumentStore {
    /** The document with this display name, or null. Throws when the folder cannot be listed. */
    fun find(name: String): Uri?

    /** Creates a document with this display name and returns it. */
    fun create(name: String): Uri

    /** Opens a document for writing, truncating it. */
    fun openWrite(uri: Uri): OutputStream

    /** Opens a document for reading. */
    fun openRead(uri: Uri): InputStream

    /** Removes a document. Best effort: a staging file left behind is untidy, not a lost backup. */
    fun delete(uri: Uri)
}

/** The real store: a document tree the user picked, through the permission the picker granted. */
class ContentResolverDocumentStore(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
) : DocumentStore {

    override fun find(name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        // A listing that cannot be read is not an empty folder: treating it as one creates a second
        // document, which a provider may rename, so the one-file-per-day promise quietly breaks.
        val listing = resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null,
        ) ?: throw IOException("the chosen folder could not be listed, so its contents are unknown")
        listing.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == name) {
                    return DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0))
                }
            }
        }
        return null
    }

    override fun create(name: String): Uri {
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        return DocumentsContract.createDocument(resolver, parent, MIME_TYPE, name)
            ?: throw IOException("the chosen folder did not accept a new backup file")
    }

    override fun openWrite(uri: Uri): OutputStream =
        resolver.openOutputStream(uri, "wt")
            ?: throw IOException("the chosen folder did not open a file for writing")

    override fun openRead(uri: Uri): InputStream =
        resolver.openInputStream(uri)
            ?: throw IOException("the staged backup could not be read back")

    override fun delete(uri: Uri) {
        runCatching { DocumentsContract.deleteDocument(resolver, uri) }
    }

    companion object {
        const val MIME_TYPE = "application/json"
    }
}

/**
 * F-131: the chosen local folder, as the runner needs it.
 *
 * The folder is a document tree the user picked through the system picker, so the app never asks for
 * a broad storage permission and never guesses a path. Writing the same day's file again opens the
 * existing document instead of creating a second one: a provider is free to rename a duplicate
 * ("name (1).json"), and a folder that grows a copy per run is not the one-file-per-day the name
 * promises.
 *
 * The write is staged, and the replacement keeps a copy of what it is about to overwrite. Today's
 * file is touched only once the new bytes are complete, and if the copy into it fails part way, the
 * previous bytes are put back from that copy, so a failure leaves a complete earlier backup rather
 * than a truncated one. The copy is not atomic, because SAF exposes no rename every provider honours,
 * so the rollback is what makes a failed replacement recoverable rather than fatal; closing the last
 * window properly is tracked as issue 298.
 */
class DocumentTreeAutoBackupTarget(
    private val store: DocumentStore,
    /**
     * Whether a document holds a whole backup. The real answer is the container's own payload hash;
     * it is a seam so a test can drive the rules around it without building a container per case.
     */
    private val isComplete: (String) -> Boolean = KoshariBackup::isCompleteContainer,
) : AutoBackupTarget {

    override fun write(fileName: String, bytes: ByteArray) {
        settleLeftoverRollback(fileName)

        val staged = store.find("$fileName$STAGING_SUFFIX") ?: store.create("$fileName$STAGING_SUFFIX")
        try {
            store.openWrite(staged).use {
                it.write(bytes)
                it.flush()
            }
            replaceWith(staged, fileName)
        } finally {
            store.delete(staged)
        }
    }

    /**
     * Copies the finished staging file over today's backup, creating it when this is the first run.
     *
     * The copy into the day's file opens it truncating, so a failure part way through would leave the
     * day's backup partial. The previous bytes are therefore copied aside first, under
     * [ROLLBACK_SUFFIX], and put back when the replacement fails. If putting them back also fails,
     * that copy stays in the folder rather than being deleted with the only complete bytes inside it.
     */
    private fun replaceWith(staged: Uri, fileName: String) {
        val existing = store.find(fileName)
        if (existing == null) {
            copyInto(staged, store.create(fileName))
            return
        }

        val rollback = store.find("$fileName$ROLLBACK_SUFFIX") ?: store.create("$fileName$ROLLBACK_SUFFIX")
        try {
            copyInto(existing, rollback)
        } catch (e: IOException) {
            // A copy that failed part way is not a backup, and leaving it behind would make a later
            // attempt treat it as one.
            runCatching { store.delete(rollback) }
            throw e
        }
        try {
            copyInto(staged, existing)
        } catch (e: IOException) {
            // Put the previous backup back. If that also fails, the copy is left in the folder: it
            // holds the only complete bytes there are, and deleting it with the failure would turn a
            // recoverable folder into a lost backup.
            if (runCatching { copyInto(rollback, existing) }.isSuccess) store.delete(rollback)
            throw e
        }
        store.delete(rollback)
    }

    /**
     * Deals with a rollback copy an earlier attempt left behind.
     *
     * Its presence does not say what it holds. It can be the last complete backup, left because the
     * replacement and the put-back both failed, or it can be a copy whose own creation failed part
     * way, or a copy of the backup before this one, left because deleting it failed after a
     * successful replacement. Putting any of those back over a complete day's file would replace a
     * good backup with an older or a partial one, so it goes back only when it is a complete
     * container and the day's file is not. Either way it is then removed, so it cannot be read as a
     * backup twice.
     */
    private fun settleLeftoverRollback(fileName: String) {
        val leftover = store.find("$fileName$ROLLBACK_SUFFIX") ?: return
        val day = store.find(fileName)
        val dayBytes = day?.let { readAll(it) }
        val leftoverBytes = readAll(leftover)
        if (isCompleteBackup(leftoverBytes) && (dayBytes == null || !isCompleteBackup(dayBytes))) {
            copyInto(leftover, day ?: store.create(fileName))
        }
        runCatching { store.delete(leftover) }
    }

    private fun readAll(uri: Uri): ByteArray = store.openRead(uri).use { it.readBytes() }

    /**
     * A file is a backup when the container says so, not when it merely closes: a write that stopped
     * after a nested object's brace still ends with `}`, and treating that as a backup is how a
     * truncated file gets restored over a good one.
     */
    private fun isCompleteBackup(bytes: ByteArray): Boolean = isComplete(String(bytes, Charsets.UTF_8))

    private fun copyInto(from: Uri, to: Uri) {
        store.openRead(from).use { input ->
            store.openWrite(to).use { destination ->
                input.copyTo(destination)
                destination.flush()
            }
        }
    }

    companion object {
        const val STAGING_SUFFIX = ".part"

        /** Holds the day's previous bytes for the length of a replacement, so a failure can put them back. */
        const val ROLLBACK_SUFFIX = ".previous"
    }
}
