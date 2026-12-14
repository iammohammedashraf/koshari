package com.instinctappsv8.koshari.backup

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * F-131: what the target does with the folder, against a fake store.
 *
 * The three claims are the three findings: one document per day rather than a second one, today's
 * file untouched until the new bytes are complete, and a folder that cannot be listed treated as a
 * failure rather than as empty. A provider test would prove the same things through a fake provider;
 * this proves them through the seam the target actually uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DocumentTreeAutoBackupTargetTest {

    /** A folder in memory: name to bytes, with the failures a real one has. */
    private class FakeStore : DocumentStore {
        val documents = linkedMapOf<String, ByteArray>()
        val created = mutableListOf<String>()
        var listingFails = false
        var writeFailsFor: String? = null
        var onWrite: ((String) -> Unit)? = null

        private fun uriOf(name: String) = Uri.parse("content://fake/$name")

        override fun find(name: String): Uri? {
            if (listingFails) throw IOException("the folder could not be listed")
            return if (documents.containsKey(name)) uriOf(name) else null
        }

        override fun create(name: String): Uri {
            created += name
            documents[name] = ByteArray(0)
            return uriOf(name)
        }

        override fun openWrite(uri: Uri): OutputStream {
            val name = uri.lastPathSegment!!
            onWrite?.invoke(name)
            if (name == writeFailsFor) throw IOException("the folder refused the write")
            val buffer = ByteArrayOutputStream()
            return object : OutputStream() {
                override fun write(b: Int) = buffer.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = buffer.write(b, off, len)
                override fun close() {
                    documents[name] = buffer.toByteArray()
                }
            }
        }

        override fun openRead(uri: Uri): InputStream =
            ByteArrayInputStream(documents[uri.lastPathSegment!!] ?: ByteArray(0))

        override fun delete(uri: Uri) {
            documents.remove(uri.lastPathSegment)
        }
    }

    @Test
    fun `a second write the same day reuses the day's document`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)

        target.write("koshari-backup-2026-12-13.json", "first".toByteArray())
        target.write("koshari-backup-2026-12-13.json", "second".toByteArray())

        assertEquals(setOf("koshari-backup-2026-12-13.json"), store.documents.keys)
        assertEquals("second", store.documents["koshari-backup-2026-12-13.json"]!!.toString(Charsets.UTF_8))
        // The day's document is created once and reused; the staging document is created per run and
        // removed after it, which is why it is created twice and is not in the folder at the end.
        assertEquals(1, store.created.count { it == "koshari-backup-2026-12-13.json" })
        assertEquals(2, store.created.count { it == "koshari-backup-2026-12-13.json.part" })
    }

    @Test
    fun `a failed write leaves the day's good backup as it was`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", "good".toByteArray())

        store.writeFailsFor = "koshari-backup-2026-12-13.json.part"
        var failed = false
        try {
            target.write("koshari-backup-2026-12-13.json", "replacement".toByteArray())
        } catch (e: IOException) {
            failed = true
        }

        assertTrue("the failed write must surface as a failure", failed)
        assertEquals("good", store.documents["koshari-backup-2026-12-13.json"]!!.toString(Charsets.UTF_8))
        assertEquals(setOf("koshari-backup-2026-12-13.json"), store.documents.keys)
    }

    @Test
    fun `a folder that cannot be listed fails instead of creating a second document`() {
        val store = FakeStore().apply { listingFails = true }
        val target = DocumentTreeAutoBackupTarget(store)

        var failed = false
        try {
            target.write("koshari-backup-2026-12-13.json", "bytes".toByteArray())
        } catch (e: IOException) {
            failed = true
        }

        assertTrue("an unreadable folder must fail rather than write somewhere else", failed)
        assertTrue("nothing may be created when the folder cannot be read", store.documents.isEmpty())
        assertTrue("nothing may be created when the folder cannot be read", store.created.isEmpty())
    }
}
