package com.instinctappsv8.koshari.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/**
 * F-131: the chosen local folder, as the runner needs it.
 *
 * The folder is a document tree the user picked through the system picker, so the app never asks for
 * a broad storage permission and never guesses a path. Writing the same day's file again opens the
 * existing document instead of creating a second one: a provider is free to rename a duplicate
 * ("name (1).json"), and a folder that grows a copy per run is not the one-file-per-day the name
 * promises.
 *
 * Thin on purpose. Every decision lives in [AutoBackupRunner]; this class only turns a document tree
 * into a write.
 */
class DocumentTreeAutoBackupTarget(
    private val resolver: ContentResolver,
    private val treeUri: Uri,
) : AutoBackupTarget {

    override fun write(fileName: String, bytes: ByteArray) {
        // Staged first, so today's file is only touched once the new bytes are complete: a write that
        // fails (full storage, permission revoked) must not leave an empty or partial file where a good
        // backup used to be. The replacement below is a copy, because SAF exposes no atomic rename that
        // every provider honours; the window it leaves is a local copy of bytes already on disk rather
        // than a fresh generation, which is the failure the staging exists to remove.
        val staged = existingDocument("$fileName$STAGING_SUFFIX") ?: createDocument("$fileName$STAGING_SUFFIX")
        try {
            val stream = resolver.openOutputStream(staged, "wt")
                ?: throw IOException("the chosen folder did not open a staging file for writing")
            stream.use {
                it.write(bytes)
                it.flush()
            }
            replaceWith(staged, fileName)
        } finally {
            // Best effort: a staging file left behind is untidy, but it is never the backup the app reads.
            runCatching { DocumentsContract.deleteDocument(resolver, staged) }
        }
    }

    /** Copies the finished staging file over today's backup, creating it when this is the first run. */
    private fun replaceWith(staged: Uri, fileName: String) {
        val target = existingDocument(fileName) ?: createDocument(fileName)
        val source = resolver.openInputStream(staged)
            ?: throw IOException("the staged backup could not be read back")
        source.use { input ->
            val output = resolver.openOutputStream(target, "wt")
                ?: throw IOException("the chosen folder did not open the backup file for writing")
            output.use { destination ->
                input.copyTo(destination)
                destination.flush()
            }
        }
    }

    /** The document with this name in the chosen folder, or null when the folder has none. */
    private fun existingDocument(fileName: String): Uri? {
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
                if (cursor.getString(1) == fileName) {
                    return DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0))
                }
            }
        }
        return null
    }

    private fun createDocument(fileName: String): Uri {
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        return DocumentsContract.createDocument(resolver, parent, MIME_TYPE, fileName)
            ?: throw IOException("the chosen folder did not accept a new backup file")
    }

    companion object {
        const val MIME_TYPE = "application/json"
        const val STAGING_SUFFIX = ".part"
    }
}
