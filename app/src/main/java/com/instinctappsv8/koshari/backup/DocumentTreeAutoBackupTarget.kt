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
        val uri = existingDocument(fileName) ?: createDocument(fileName)
        val stream = resolver.openOutputStream(uri, "wt")
            ?: throw IOException("the chosen folder did not open the backup file for writing")
        stream.use {
            it.write(bytes)
            it.flush()
        }
    }

    /** The document with this name in the chosen folder, or null when the folder has none. */
    private fun existingDocument(fileName: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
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
    }
}
