package com.instinctappsv8.koshari.backup

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * F-131: the folder as the provider answers for it, with the one answer a fake store cannot give.
 *
 * The finding was that a null cursor was read as "no file found", which creates a second document
 * that a provider may rename, so the one-file-per-day promise breaks while the run reports success.
 * That needs a provider that returns null, which is why this test stands up one rather than going
 * through the [DocumentStore] seam: the seam is what the target is tested through, and this is the
 * one rule that lives below it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ContentResolverDocumentStoreTest {

    private class ProviderThatCannotList : ContentProvider() {
        override fun onCreate() = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    @Test
    fun `a folder that cannot be listed is a failure, not an empty folder`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val authority = "com.instinctappsv8.koshari.test.cannotlist"
        Robolectric.buildContentProvider(ProviderThatCannotList::class.java)
            .create(ProviderInfo().apply { this.authority = authority })

        val store = ContentResolverDocumentStore(
            context.contentResolver,
            DocumentsContract.buildTreeDocumentUri(authority, "root"),
        )

        val thrown = assertThrows(IOException::class.java) {
            store.find("koshari-backup-2026-12-14.json")
        }
        assertTrue(thrown.message.orEmpty().contains("could not be listed"))
    }
}
