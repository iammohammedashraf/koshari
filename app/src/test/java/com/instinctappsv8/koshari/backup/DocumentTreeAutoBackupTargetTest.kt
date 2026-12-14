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
        /** Fails after this many bytes reach [partialWriteFailsFor], leaving it truncated as a real one would. */
        var partialWriteFailsFor: String? = null
        var partialWriteFailuresRemaining = 1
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
            val failsPartWay = name == partialWriteFailsFor
            return object : OutputStream() {
                private var written = 0
                override fun write(b: Int) {
                    if (failsPartWay && written >= 3) {
                        // The document is left holding what got through before the folder stopped
                        // taking bytes, which is the truncated state the finding is about. It fails
                        // once: the point is a replacement that failed, not a folder that is gone.
                        documents[name] = buffer.toByteArray()
                        partialWriteFailuresRemaining--
                        if (partialWriteFailuresRemaining <= 0) partialWriteFailsFor = null
                        throw IOException("the folder stopped taking bytes")
                    }
                    buffer.write(b)
                    written++
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    for (i in off until off + len) write(b[i].toInt())
                }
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
    fun `a copy that fails part way puts the previous backup back`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", "good".toByteArray())

        // The staging write succeeds; the copy into the day's file stops after three bytes, which is
        // the case the finding named: a replacement that leaves a truncated file behind.
        store.partialWriteFailsFor = "koshari-backup-2026-12-13.json"
        var failed = false
        try {
            target.write("koshari-backup-2026-12-13.json", "replacement".toByteArray())
        } catch (e: IOException) {
            failed = true
        }

        assertTrue("a partial replacement must surface as a failure", failed)
        assertEquals(
            "the day's backup must be the previous one, whole",
            "good",
            store.documents["koshari-backup-2026-12-13.json"]!!.toString(Charsets.UTF_8),
        )
        assertEquals(
            "nothing but the day's backup may be left behind",
            setOf("koshari-backup-2026-12-13.json"),
            store.documents.keys,
        )
    }

    @Test
    fun `when the previous backup cannot be put back, the copy of it stays in the folder`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", "good".toByteArray())

        // Both the replacement and the rollback fail, which is the folder going away mid-write
        // rather than a single bad copy.
        store.partialWriteFailsFor = "koshari-backup-2026-12-13.json"
        store.partialWriteFailuresRemaining = 2
        var failed = false
        try {
            target.write("koshari-backup-2026-12-13.json", "replacement".toByteArray())
        } catch (e: IOException) {
            failed = true
        }

        assertTrue("a replacement that cannot be undone must surface as a failure", failed)
        assertEquals(
            "the copy of the previous backup must survive the failure that could not be undone",
            "good",
            store.documents["koshari-backup-2026-12-13.json.previous"]!!.toString(Charsets.UTF_8),
        )
    }

    @Test
    fun `a complete backup survives a second attempt that fails again`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", "good".toByteArray())

        // The first attempt fails both ways, which leaves the complete backup only in the rollback
        // copy and a truncated file under the day's name.
        store.partialWriteFailsFor = "koshari-backup-2026-12-13.json"
        store.partialWriteFailuresRemaining = 2
        runCatching { target.write("koshari-backup-2026-12-13.json", "replacement-one".toByteArray()) }

        // The second attempt fails too. It must not take its rollback copy from the truncated file,
        // which would overwrite the only complete backup there is.
        store.partialWriteFailsFor = "koshari-backup-2026-12-13.json"
        store.partialWriteFailuresRemaining = 1
        runCatching { target.write("koshari-backup-2026-12-13.json", "replacement-two".toByteArray()) }

        // The second attempt begins by putting the rollback copy back, and that write fails too, so
        // the day's file is still truncated. What must not happen is the copy being taken again from
        // that truncated file: the rollback copy is the only complete backup left.
        assertEquals(
            "the complete backup must still be in the folder after a second failed attempt",
            "good",
            store.documents["koshari-backup-2026-12-13.json.previous"]!!.toString(Charsets.UTF_8),
        )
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
