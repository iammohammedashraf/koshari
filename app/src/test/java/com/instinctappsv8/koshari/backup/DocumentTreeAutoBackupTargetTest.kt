package com.instinctappsv8.koshari.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariBackup
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.data.openKoshariDatabase
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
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
 * The claims are the rules the folder follows now that every run has its own name: a run writes one
 * document and leaves no staging file behind, two runs write two documents, an existing document is
 * never overwritten, a failed write leaves no half-written file where a backup would be read from,
 * and a folder that cannot be listed is a failure rather than an empty folder. A provider test would
 * prove the same things through a fake provider; this proves them through the seam the target uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DocumentTreeAutoBackupTargetTest {

    companion object {
        /** The exported container the fixtures are derived from, built once for the class. */
        private var cached: String? = null
    }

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
     * A container the export actually wrote, from a database with one category in it.
     *
     * These cases ask the real validator, so the fixture has to be something restore would accept:
     * a hand-written payload with one field in it is not a backup, whatever its hash says. The
     * category is named Marker so a case can put a different name in and re-hash.
     */
    private fun exportedContainer(): String = cached ?: build().also { cached = it }

    private fun build(): String {
        // Room refuses a query on the main thread, so the export runs where the worker runs it.
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
        return try {
            worker.submit<String> {
                val db = openKoshariDatabase(ApplicationProvider.getApplicationContext<Context>())
                try {
                    LedgerStore(db).saveCategories(
                        listOf(Category("cat-marker", "Marker", CategoryKind.EXPENSE)),
                    )
                    KoshariBackup.export(
                        db = db,
                        appVersion = "0.1.0-phase1",
                        createdAtUtcMs = 1_766_000_000_000,
                        passphrase = null,
                        groups = KoshariBackup.Group.ALL,
                    )
                } finally {
                    db.close()
                }
            }.get()
        } finally {
            worker.shutdown()
        }
    }

    /**
     * The same container with the category renamed and its hash recomputed for the new payload, so
     * each case has a distinct container that restore would still accept.
     */
    private fun containerOf(marker: String): String {
        val base = exportedContainer()
        val payloadKey = "\"payload\":"
        val payloadStart = base.indexOf(payloadKey) + payloadKey.length
        val payload = base.substring(payloadStart, base.lastIndexOf("}"))
        val renamed = payload.replace("Marker", marker)
        val hashKey = "\"payloadSha256\":\""
        val hashStart = base.indexOf(hashKey) + hashKey.length
        // Everything up to the payload is rebuilt with the new hash, then the new payload closes
        // the container.
        val beforePayload = base.substring(0, hashStart) + sha256(renamed) + base.substring(hashStart + 64, payloadStart)
        return beforePayload + renamed + "}"
    }

    private fun backupOf(marker: String) = containerOf(marker).toByteArray()

    private fun text(bytes: ByteArray?) = bytes?.toString(Charsets.UTF_8)

    private fun failed(block: () -> Unit): Boolean = runCatching(block).isFailure

    @Test
    fun `a run writes one document under its own name and leaves no staging file`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)

        target.write("koshari-backup-2026-12-13-031512.json", backupOf("first"))

        assertEquals(setOf("koshari-backup-2026-12-13-031512.json"), store.documents.keys)
        assertEquals(
            text(backupOf("first")),
            text(store.documents["koshari-backup-2026-12-13-031512.json"]),
        )
        // The staging document is created and removed within the run, which is why it is created
        // once and is not in the folder at the end.
        assertEquals(listOf("koshari-backup-2026-12-13-031512.json.part", "koshari-backup-2026-12-13-031512.json"), store.created)
    }

    @Test
    fun `two runs write two documents and neither is touched`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)

        target.write("koshari-backup-2026-12-13-031512.json", backupOf("first"))
        target.write("koshari-backup-2026-12-13-031600.json", backupOf("second"))

        assertEquals(
            setOf(
                "koshari-backup-2026-12-13-031512.json",
                "koshari-backup-2026-12-13-031600.json",
            ),
            store.documents.keys,
        )
        assertEquals(
            text(backupOf("first")),
            text(store.documents["koshari-backup-2026-12-13-031512.json"]),
        )
        assertEquals(
            text(backupOf("second")),
            text(store.documents["koshari-backup-2026-12-13-031600.json"]),
        )
    }

    @Test
    fun `an existing document is never overwritten`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)
        store.documents["koshari-backup-2026-12-13-031512.json"] = backupOf("already there")

        assertTrue(failed { target.write("koshari-backup-2026-12-13-031512.json", backupOf("new")) })

        assertEquals(
            "a name that is taken must be left exactly as it was",
            text(backupOf("already there")),
            text(store.documents["koshari-backup-2026-12-13-031512.json"]),
        )
        assertEquals(
            "a refused write must not leave a staging file behind",
            setOf("koshari-backup-2026-12-13-031512.json"),
            store.documents.keys,
        )
    }

    @Test
    fun `a failed staging write creates no backup at all`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)

        store.writeFailsFor = "koshari-backup-2026-12-13-031512.json.part"
        assertTrue(failed { target.write("koshari-backup-2026-12-13-031512.json", backupOf("bytes")) })

        assertTrue("a failed write must leave no document at all", store.documents.isEmpty())
    }

    @Test
    fun `a copy that fails part way leaves no half-written backup to be read as one`() {
        val store = FakeStore()
        val target = DocumentTreeAutoBackupTarget(store)

        // The staging write succeeds; the copy into the backup's own name stops after three bytes,
        // which is the state a restore must never find under a backup's name.
        store.partialWriteFailsFor = "koshari-backup-2026-12-13-031512.json"
        assertTrue(failed { target.write("koshari-backup-2026-12-13-031512.json", backupOf("bytes")) })

        assertTrue(
            "a partial file must not be left under a backup's name",
            !store.documents.containsKey("koshari-backup-2026-12-13-031512.json"),
        )
        assertTrue("the staging file must be removed too", store.documents.isEmpty())
    }

    @Test
    fun `a folder that cannot be listed fails instead of creating a document`() {
        val store = FakeStore().apply { listingFails = true }
        val target = DocumentTreeAutoBackupTarget(store)

        assertTrue(failed { target.write("koshari-backup-2026-12-13-031512.json", backupOf("bytes")) })
        assertTrue("nothing may be created when the folder cannot be read", store.documents.isEmpty())
        assertTrue("nothing may be created when the folder cannot be read", store.created.isEmpty())
    }
}
