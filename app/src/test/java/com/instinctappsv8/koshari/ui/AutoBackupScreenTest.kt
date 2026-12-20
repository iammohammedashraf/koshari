package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.Digits
import com.instinctappsv8.koshari.settings.LanguageChoice
import com.instinctappsv8.koshari.settings.SettingsStore
import com.instinctappsv8.koshari.settings.ThemeChoice
import com.instinctappsv8.koshari.settings.WeekStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-131 at the surface. The engine was built and tested with no way to turn it on; what this screen
 * has to get right is that the three states which look alike - never run, failed, and the folder's
 * permission gone - read differently, and that the age of the last good backup is on screen when
 * there is one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-rUS-w360dp-h780dp-xhdpi")
class AutoBackupScreenTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val now = 1_000_000_000L
    private val day = 86_400_000L

    private class FakeStore(initial: AppSettings) : SettingsStore {
        private val state = MutableStateFlow(initial)
        override val settings: StateFlow<AppSettings> = state
        var enabled: Boolean? = null
        override fun setAutoBackupEnabled(value: Boolean) { enabled = value }
        override fun setAutoBackupFolder(uri: String?) = Unit
        override fun setTheme(value: ThemeChoice) = Unit
        override fun setLanguage(value: LanguageChoice) = Unit
        override fun setDigits(value: Digits) = Unit
        override fun setWeekStart(value: WeekStart) = Unit
        override fun setHideBalance(value: Boolean) = Unit
        override fun setLastUsedAccountId(value: String?) = Unit
        override fun setHapticsEnabled(value: Boolean) = Unit
        override fun setScreenshotProtection(value: Boolean) = Unit
        override fun setReminderEnabled(value: Boolean) = Unit
        override fun setReminderTime(hour: Int, minute: Int) = Unit
        override fun setAutoBackupTime(hour: Int, minute: Int) = Unit
        override fun recordAutoBackupSuccess(atUtcMs: Long) = Unit
        override fun recordAutoBackupFailure(reason: String) = Unit
        override fun finishOnboarding() = Unit
    }

    private fun settings(
        enabled: Boolean = true,
        folder: String? = "content://tree/primary%3AKoshari",
        lastSuccess: Long? = null,
        lastFailure: String? = null,
    ) = AppSettings(
        autoBackupEnabled = enabled,
        autoBackupFolderUri = folder,
        autoBackupLastSuccessUtcMs = lastSuccess,
        autoBackupLastFailure = lastFailure,
    )

    private fun render(
        settings: AppSettings,
        folderHeld: Boolean,
        store: SettingsStore = FakeStore(settings),
        reschedule: (AppSettings) -> Unit = {},
    ) {
        rule.setContent {
            MaterialTheme {
                Surface {
                    AutoBackupScreen(
                        settingsStore = store,
                        onClose = {},
                        folderHeld = { folderHeld },
                        reschedule = reschedule,
                        nowUtcMs = { now },
                    )
                }
            }
        }
    }

    private fun shown(text: String) =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `off says off and does not claim a backup exists`() {
        render(settings(enabled = false, lastSuccess = now - day), folderHeld = true)
        assertTrue(shown(ctx.getString(R.string.auto_backup_status_off)))
    }

    @Test
    fun `never run says so, and claims nothing`() {
        render(settings(), folderHeld = true)
        assertTrue(shown(ctx.getString(R.string.auto_backup_status_never_ran)))
        // Nothing that reads like a backup exists: no age line, no failure.
        assertTrue(!shown(ctx.getString(R.string.auto_backup_status_wrote, ctx.getString(R.string.auto_backup_age_days, 1))))
    }

    @Test
    fun `a failure names the reason rather than looking like never-run`() {
        render(settings(lastFailure = "WRITE_FAILED"), folderHeld = true)
        assertTrue(shown(ctx.getString(R.string.auto_backup_status_failed)))
        assertTrue(shown(ctx.getString(R.string.auto_backup_detail_failed, "WRITE_FAILED")))
        assertTrue(!shown(ctx.getString(R.string.auto_backup_status_never_ran)))
    }

    @Test
    fun `a revoked folder is named as the cause, with what to do about it`() {
        render(settings(lastSuccess = now - 2 * day), folderHeld = false)
        assertTrue(shown(ctx.getString(R.string.auto_backup_status_folder_gone)))
        assertTrue(shown(ctx.getString(R.string.auto_backup_detail_folder_gone)))
    }

    @Test
    fun `a good backup shows its age`() {
        render(settings(lastSuccess = now - 2 * day), folderHeld = true)
        assertTrue(shown(ctx.getString(R.string.auto_backup_status_wrote, ctx.getString(R.string.auto_backup_age_days, 2))))
    }

    @Test
    fun `the switch writes through to the store and re-arms the schedule`() {
        val store = FakeStore(settings(enabled = false))
        val asked = mutableListOf<AppSettings>()
        render(settings(enabled = false), folderHeld = true, store = store, reschedule = { asked += it })
        // The switch is the toggle, not the label beside it.
        rule.onAllNodes(androidx.compose.ui.test.isToggleable())[0].performClick()
        assertEquals(true, store.enabled)
        // Turning it on has to queue the run: a switch that only writes a flag would leave the
        // feature on and nothing scheduled until the next app start.
        assertEquals(1, asked.size)
        assertEquals(true, asked.single().autoBackupEnabled)
    }
}
