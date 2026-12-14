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

    private fun sha256(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * A real container: the shape the export writes, with its payload hash. The target asks the real
     * validator about these, so the cases below exercise the rule that decides whether a file may be
     * restored, not a stand-in for it.
     */
    private fun containerOf(marker: String): String {
        val payload = """{"marker":"$marker"}"""
        return """{"format":1,"dbVersion":4,"appVersion":"test","createdAtUtcMs":1,""" +
            """"payloadSha256":"${sha256(payload)}","payload":$payload}"""
    }

    private fun backupOf(marker: String) = containerOf(marker).toByteArray()

    /** The same container cut after the payload's closing brace: it still ends with `}`, and is not whole. */
    private fun truncatedOf(marker: String) = containerOf(marker).substringBeforeLast("}").toByteArray()

    private fun text(bytes: ByteArray?) = bytes?.toString(Charsets.UTF_8)

    private fun failed(block: () -> Unit): Boolean = runCatching(block).isFailure

    @Test
    fun `a second write the same day reuses the day's document`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)

        target.write("koshari-backup-2026-12-13.json", backupOf("first"))
        target.write("koshari-backup-2026-12-13.json", backupOf("second"))

        assertEquals(setOf("koshari-backup-2026-12-13.json"), store.documents.keys)
        assertEquals(text(backupOf("second")), text(store.documents["koshari-backup-2026-12-13.json"]))
        // The day's document is created once and reused; the staging document is created per run and
        // removed after it, which is why it is created twice and is not in the folder at the end.
        assertEquals(1, store.created.count { it == "koshari-backup-2026-12-13.json" })
        assertEquals(2, store.created.count { it == "koshari-backup-2026-12-13.json.part" })
    }

    @Test
    fun `a failed staging write leaves the day's good backup as it was`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", backupOf("good"))

        store.writeFailsFor = "koshari-backup-2026-12-13.json.part"
        assertTrue(failed { target.write("koshari-backup-2026-12-13.json", backupOf("replacement")) })

        assertEquals(text(backupOf("good")), text(store.documents["koshari-backup-2026-12-13.json"]))
        assertEquals(setOf("koshari-backup-2026-12-13.json"), store.documents.keys)
    }

    @Test
    fun `a copy that fails part way puts the previous backup back`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", backupOf("good"))

        // The staging write succeeds; the copy into the day's file stops after three bytes, which is
        // the case the finding named: a replacement that leaves a truncated file behind.
        store.partialWriteFailsFor = "koshari-backup-2026-12-13.json"
        assertTrue(failed { target.write("koshari-backup-2026-12-13.json", backupOf("replacement")) })

        assertEquals(
            "the day's backup must be the previous one, whole",
            text(backupOf("good")),
            text(store.documents["koshari-backup-2026-12-13.json"]),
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
        target.write("koshari-backup-2026-12-13.json", backupOf("good"))

        store.partialWriteFailsFor = "koshari-backup-2026-12-13.json"
        store.partialWriteFailuresRemaining = 2
        assertTrue(failed { target.write("koshari-backup-2026-12-13.json", backupOf("replacement")) })

        assertEquals(
            "the copy of the previous backup must survive the failure that could not be undone",
            text(backupOf("good")),
            text(store.documents["koshari-backup-2026-12-13.json.previous"]),
        )
    }

    @Test
    fun `a complete backup survives a second attempt that fails again`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", backupOf("good"))

        store.partialWriteFailsFor = "koshari-backup-2026-12-13.json"
        store.partialWriteFailuresRemaining = 2
        failed { target.write("koshari-backup-2026-12-13.json", backupOf("one")) }

        store.partialWriteFailsFor = "koshari-backup-2026-12-13.json"
        store.partialWriteFailuresRemaining = 1
        failed { target.write("koshari-backup-2026-12-13.json", backupOf("two")) }

        // The second attempt begins by putting the rollback copy back, and that write fails too, so
        // the day's file is still truncated. What must not happen is the copy being taken again from
        // that truncated file: the rollback copy is the only complete backup left.
        assertEquals(
            "the complete backup must still be in the folder after a second failed attempt",
            text(backupOf("good")),
            text(store.documents["koshari-backup-2026-12-13.json.previous"]),
        )
    }

    @Test
    fun `a partial rollback copy is never put back over a complete backup`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", backupOf("good"))

        // A copy of the day's file that stopped after three bytes: it exists because its own creation
        // failed, not because a replacement failed, and it is not a backup of anything.
        store.documents["koshari-backup-2026-12-13.json.previous"] = "{\"n".toByteArray()
        store.writeFailsFor = "koshari-backup-2026-12-13.json.part"
        failed { target.write("koshari-backup-2026-12-13.json", backupOf("replacement")) }

        assertEquals(
            "a partial rollback copy must not replace a complete backup",
            text(backupOf("good")),
            text(store.documents["koshari-backup-2026-12-13.json"]),
        )
    }

    @Test
    fun `a stale rollback copy does not replace a newer backup`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", backupOf("older"))

        // What a failed delete leaves behind after a successful replacement: the backup before the
        // current one. Restoring it would go backwards.
        store.documents["koshari-backup-2026-12-13.json.previous"] = backupOf("older")
        store.documents["koshari-backup-2026-12-13.json"] = backupOf("newer")
        store.writeFailsFor = "koshari-backup-2026-12-13.json.part"
        failed { target.write("koshari-backup-2026-12-13.json", backupOf("replacement")) }

        assertEquals(
            "a stale rollback copy must not replace a newer backup",
            text(backupOf("newer")),
            text(store.documents["koshari-backup-2026-12-13.json"]),
        )
    }

    @Test
    fun `a daily file cut after a nested brace does not lose the complete rollback copy`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        target.write("koshari-backup-2026-12-13.json", backupOf("good"))

        // The day's file is a real container cut after its payload's brace: valid-looking, still
        // ending with `}`, and not a backup. The rollback copy is the complete one.
        store.documents["koshari-backup-2026-12-13.json"] = truncatedOf("truncated")
        store.documents["koshari-backup-2026-12-13.json.previous"] = backupOf("good")

        // The next staging write fails, so nothing replaces either of them.
        store.writeFailsFor = "koshari-backup-2026-12-13.json.part"
        assertTrue(failed { target.write("koshari-backup-2026-12-13.json", backupOf("replacement")) })

        assertEquals(
            "the complete backup must be put back, not deleted in favour of a truncated file",
            text(backupOf("good")),
            text(store.documents["koshari-backup-2026-12-13.json"]),
        )
    }

    @Test
    fun `a container with a changed payload and its original hash is not a backup`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)

        // Valid JSON, valid shape, and the bytes are not what the container says they are.
        val tampered = containerOf("good").replace(""""marker":"good"""", """"marker":"changed"""")
        store.documents["koshari-backup-2026-12-13.json"] = tampered.toByteArray()
        store.documents["koshari-backup-2026-12-13.json.previous"] = backupOf("good")

        store.writeFailsFor = "koshari-backup-2026-12-13.json.part"
        assertTrue(failed { target.write("koshari-backup-2026-12-13.json", backupOf("replacement")) })

        assertEquals(
            "a container whose payload does not match its hash must not stand in for a backup",
            text(backupOf("good")),
            text(store.documents["koshari-backup-2026-12-13.json"]),
        )
    }

    @Test
    fun `a folder that cannot be listed fails instead of creating a second document`() {
        val store = FakeStore().apply { listingFails = true }
        val target = DocumentTreeAutoBackupTarget(store)

        assertTrue(failed { target.write("koshari-backup-2026-12-13.json", backupOf("bytes")) })
        assertTrue("nothing may be created when the folder cannot be read", store.documents.isEmpty())
        assertTrue("nothing may be created when the folder cannot be read", store.created.isEmpty())
    }
}
