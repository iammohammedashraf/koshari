package com.instinctappsv8.koshari.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.BackupService
import com.instinctappsv8.koshari.data.KoshariDatabase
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
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithText(ctx.getString(R.string.backup_save)).fetchSemanticsNodes().isNotEmpty()
        }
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

    @Test
    fun `undo is offered only when there is a restore to undo`() {
        show()
        val undo = ctx.getString(R.string.backup_undo)
        org.junit.Assert.assertEquals(0, rule.onAllNodesWithText(undo).fetchSemanticsNodes().size)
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
