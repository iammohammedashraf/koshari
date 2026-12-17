package com.instinctappsv8.koshari.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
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
        // A listing that cannot be read is not an empty folder: treating it as one would let a run
        // write a document under a name that is already taken, which the provider may then rename.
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
 * a broad storage permission and never guesses a path. Every run writes its own document, named with
 * the date and the time it ran, and no document that already exists is ever opened for writing: a
 * backup that overwrites the one before it loses the earlier one silently, and a provider is free to
 * rename a duplicate ("name (1).json"), which breaks the name the run reported. The folder therefore
 * gains one file per run; how many of them are kept is a separate question, and not this class's.
 *
 * A name that is already taken is a failure rather than a replacement. The bytes are staged in a
 * `.part` document first, so a write that stops part way never leaves a truncated file under a
 * backup's name: if the copy into that name fails, the partial document is removed. Nothing is
 * written over, so there is nothing to put back and no rollback copy to leave behind.
 */
class DocumentTreeAutoBackupTarget(
    private val store: DocumentStore,
) : AutoBackupTarget {

    override fun write(fileName: String, bytes: ByteArray) {
        if (store.find(fileName) != null) {
            throw IOException(
                "the folder already holds a document named $fileName, and a scheduled backup never overwrites one",
            )
        }

        val staged = store.find("$fileName$STAGING_SUFFIX") ?: store.create("$fileName$STAGING_SUFFIX")
        var created: Uri? = null
        try {
            store.openWrite(staged).use {
                it.write(bytes)
                it.flush()
            }
            created = store.create(fileName)
            copyInto(staged, created)
        } catch (e: Exception) {
            // A document that never took the whole backup is not a backup, and its name is the
            // run's own, so nothing else refers to it: remove it rather than leave it to be read as
            // one. The failure still reaches the caller, which reports it.
            created?.let { runCatching { store.delete(it) } }
            throw e
        } finally {
            store.delete(staged)
        }
    }

    private fun copyInto(from: Uri, to: Uri) {
        store.openRead(from).use { input ->
            store.openWrite(to).use { destination ->
                input.copyTo(destination)
                destination.flush()
            }
        }
    }

    companion object {
        /** Written before the backup's own name exists, so a failed write leaves no truncated backup. */
        const val STAGING_SUFFIX = ".part"
    }
}
