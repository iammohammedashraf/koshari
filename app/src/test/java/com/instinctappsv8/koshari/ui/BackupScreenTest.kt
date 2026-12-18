package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.BackupService
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.openKoshariDatabase
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * F-130's screen: what it offers, what it refuses to imply, and what it looks like in both languages.
 *
 * The screen cannot be allowed to suggest that the ledger is optional, so the render is the check
 * for that as much as the assertions are: the sentence about the ledger sits above the choices.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun db(): KoshariDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    private fun show(onClose: () -> Unit = {}) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    BackupScreen(
                        service = BackupService(ctx),
                        db = db(),
                        appVersion = "0.1.0-phase1",
                        onClose = onClose,
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.backup_save)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * The service does blocking database and file work, and the screen calls it off the main thread;
     * Room refuses that work on the test's main thread, so each case runs there too.
     */
    private fun <T> io(block: () -> T): T {
        var outcome: Result<T>? = null
        val worker = Thread { outcome = runCatching(block) }
        worker.start()
        worker.join()
        return outcome!!.getOrThrow()
    }

    private fun capture(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = File("build/reports/screenshots/$name.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(out.length() > 0) { "screenshot $name was not written" }
    }

    @Test
    fun `the ledger is stated as included and the optional groups can be turned off`() {
        show()
        rule.onNodeWithText(ctx.getString(R.string.backup_group_ledger)).assertIsDisplayed()
        val debts = ctx.getString(R.string.backup_group_debts)
        rule.onNodeWithText(debts).performScrollTo().assertIsOn().performClick().assertIsOff()
        rule.onNodeWithText(debts).performClick().assertIsOn()
    }

    /**
     * 294 gap 1: the read that decides this happens off the main thread, so "no Undo row" on its own
     * passes while the read is still pending and would pass even if the screen then offered an undo
     * with nothing to restore. The row is asserted both ways here, and the second assertion can only
     * be reached after the first has proved the read completed.
     */
    /**
     * Issue 371: the guard that matters on this screen is that nothing which starts or continues an
     * operation can be pressed while one is running, Close included. It shipped without a test
     * because the screen owned its own busy state, so no test could hold it. Now one can, and this
     * is that test: held, every one of those controls is disabled; released, they come back.
     */
    @Test
    fun `every control that starts an operation is disabled while the screen is busy`() {
        val busy = mutableStateOf(true)
        rule.setContent {
            MaterialTheme {
                Surface {
                    BackupScreen(
                        service = BackupService(ctx),
                        db = db(),
                        appVersion = "0.1.0-phase1",
                        onClose = {},
                        busyState = busy,
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.backup_save)).fetchSemanticsNodes().isNotEmpty()
        }

        for (label in listOf(R.string.backup_close, R.string.backup_save, R.string.backup_restore)) {
            rule.onNodeWithText(ctx.getString(label)).assertIsNotEnabled()
        }

        busy.value = false
        rule.waitForIdle()

        for (label in listOf(R.string.backup_close, R.string.backup_save, R.string.backup_restore)) {
            rule.onNodeWithText(ctx.getString(label)).assertIsEnabled()
        }
    }

    @Test
    fun `undo is offered only when there is a restore to undo`() {
        val service = BackupService(ctx)
        val source = openKoshariDatabase(ctx)
        val backup = java.io.ByteArrayOutputStream()
        io { service.exportTo(source, backup, appVersion = "0.1.0-phase1") }
        source.close()
        io {
            service.restoreFrom(
                openKoshariDatabase(ctx),
                java.io.ByteArrayInputStream(backup.toByteArray()),
                null,
            )
        }

        val undo = ctx.getString(R.string.backup_undo)
        try {
            show()
            // Offered while the restore is still a decision, which is what says the screen has read
            // the record rather than not yet asked.
            rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
                rule.onAllNodesWithText(undo).fetchSemanticsNodes().isNotEmpty()
            }

            rule.onNodeWithText(undo).performScrollTo().performClick()

            // And gone once there is nothing left to undo, which the same read has to see.
            rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
                rule.onAllNodesWithText(undo).fetchSemanticsNodes().isEmpty()
            }
        } finally {
            io { runCatching { service.confirmRestore() } }
        }
    }

    @Test
    fun `the save dialog offers a clear backup and says what leaving the passphrase out means`() {
        show()
        // The screen scrolls, and the save button sits below the group rows, so the click has to
        // scroll it into view first: a click on a node outside the viewport lands nowhere.
        rule.onNodeWithText(ctx.getString(R.string.backup_save)).performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.backup_save_unencrypted))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.backup_save_unencrypted)).assertIsDisplayed()
        rule.onNodeWithText(ctx.getString(R.string.backup_unencrypted_note)).assertIsDisplayed()
    }

    @Test
    fun `restore is not offered again while a restore is waiting to be kept or undone`() {
        val service = BackupService(ctx)
        // A real restore, so the screen reads the record the service writes rather than a file this
        // test invented: the point of the record is that a file on its own is not a pending decision.
        val source = openKoshariDatabase(ctx)
        val backup = java.io.ByteArrayOutputStream()
        io { service.exportTo(source, backup, appVersion = "0.1.0-phase1") }
        source.close()
        io {
            service.restoreFrom(
                openKoshariDatabase(ctx),
                java.io.ByteArrayInputStream(backup.toByteArray()),
                null,
            )
        }
        try {
            show()
            // The decision is read from the disk after the first frame, so the undo row is what says
            // the screen has caught up.
            rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
                rule.onAllNodesWithText(ctx.getString(R.string.backup_undo))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText(ctx.getString(R.string.backup_restore)).assertIsNotEnabled()
        } finally {
            io { runCatching { service.confirmRestore() } }
        }
    }

    /**
     * Issue 118, item 65: the path from the picker through the passphrase prompt to the restore had
     * no test, because the screen launched the system picker itself and a Compose test cannot deliver
     * its result. The screen now takes the picker as a parameter, and this walks the whole path with
     * a real encrypted file: the prompt appears because the container says it is encrypted, and the
     * restore finishes once the passphrase is typed.
     */
    @Test
    fun `the picked file is restored once its passphrase is typed`() {
        val service = BackupService(ctx)
        val source = openKoshariDatabase(ctx)
        val backup = java.io.ByteArrayOutputStream()
        io { service.exportTo(source, backup, appVersion = "0.1.0-phase1", passphrase = "correct horse".toCharArray()) }
        source.close()
        val file = File(ctx.cacheDir, "encrypted-backup.json").apply { writeBytes(backup.toByteArray()) }

        rule.setContent {
            MaterialTheme {
                Surface {
                    BackupScreen(
                        service = service,
                        db = db(),
                        appVersion = "0.1.0-phase1",
                        onClose = {},
                        pickRestoreFile = { answer -> answer(Uri.fromFile(file)) },
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.backup_save)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.backup_restore)).performScrollTo().performClick()

        // The container says it is encrypted, so nothing is restored until the passphrase is typed.
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.backup_restore_passphrase_title))
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(ctx.getString(R.string.backup_passphrase))
            .performTextInput("correct horse")
        rule.onAllNodesWithText(ctx.getString(R.string.backup_restore)).onLast().performClick()
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText(ctx.getString(R.string.backup_restored))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a picker result that arrives after recreation refuses to write a clear file`() {
        val tester = StateRestorationTester(rule)
        var shape: String? = null
        // What the screen holds for a passphrase: only in memory, so recreation takes it away.
        var passphrase = "correct horse"
        tester.setContent {
            val saved = rememberExportShape()
            LaunchedEffect(Unit) {
                if (saved.value.isEmpty()) {
                    saved.value = ExportShape.ENCRYPTED.key
                    passphrase = "correct horse"
                }
            }
            shape = saved.value
        }
        rule.waitForIdle()
        org.junit.Assert.assertEquals(ExportShape.ENCRYPTED.key, shape)

        passphrase = ""
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        org.junit.Assert.assertEquals(
            "the shape of the export is not a secret, so it survives recreation",
            ExportShape.ENCRYPTED.key,
            shape,
        )
        // The screen's own handler, not the decision on its own: this is the path a picker result
        // takes, so a write that skipped the decision would show up here.
        var written: CharArray? = null
        var aborted: Int? = null
        onExportPicked(
            uri = android.net.Uri.parse("content://documents/backup.json"),
            shape = ExportShape.ofKey(shape),
            passphrase = passphrase,
            write = { _, phrase -> written = phrase },
            abort = { aborted = it },
        )
        org.junit.Assert.assertNull(
            "an encrypted export with no passphrase writes nothing",
            written,
        )
        org.junit.Assert.assertEquals(R.string.backup_passphrase_lost, aborted)
    }

    @Test
    fun `the picker result the screen handles writes a clear file the user asked for`() {
        var written = false
        var phrase: CharArray? = charArrayOf('x')
        var aborted: Int? = null
        onExportPicked(
            uri = android.net.Uri.parse("content://documents/backup.json"),
            shape = ExportShape.CLEAR,
            passphrase = "",
            write = { _, p ->
                written = true
                phrase = p
            },
            abort = { aborted = it },
        )
        org.junit.Assert.assertTrue("a clear export the user asked for is written", written)
        org.junit.Assert.assertNull("a clear backup carries no passphrase", phrase)
        org.junit.Assert.assertNull(aborted)
    }

    @Test
    @Config(qualifiers = "en-rGB-w360dp-h780dp-xxhdpi")
    fun backup_screen_english() {
        show()
        capture("backup-en")
    }

    @Test
    @Config(qualifiers = "ar-rEG-w360dp-h780dp-xxhdpi")
    fun backup_screen_arabic() {
        show()
        capture("backup-ar")
    }
}
