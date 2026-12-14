package com.instinctappsv8.koshari.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-120, F-124, F-125: a setting that is written has to be there after a restart.
 *
 * The store is the only place these values live, so a write that is not persisted is a setting the
 * user sets once and loses. Each case here writes through the interface and reads through a brand
 * new instance, which is what the next launch of the app does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class SettingsStoreTest {

    private fun newFile() = "test-" + UUID.randomUUID()

    private fun store(file: String): PrefsSettingsStore =
        PrefsSettingsStore(ApplicationProvider.getApplicationContext<Context>(), file)

    @Test
    fun a_fresh_install_starts_on_the_defaults() {
        val s = store(newFile()).settings.value
        assertEquals(ThemeChoice.SYSTEM, s.theme)
        assertEquals(LanguageChoice.SYSTEM, s.language)
        assertEquals(Digits.FOLLOW_LANGUAGE, s.digits)
        assertEquals(WeekStart.SATURDAY, s.weekStart)
        assertFalse(s.hideBalance)
        assertFalse(s.onboardingDone)
    }

    @Test
    fun screenshot_protection_is_on_for_a_fresh_install_and_survives_a_restart() {
        val file = newFile()
        assertTrue(
            "a fresh install protects the screen",
            store(file).settings.value.screenshotProtection,
        )
        store(file).setScreenshotProtection(false)
        assertFalse(
            "turning it off has to survive the next launch, or the switch lies",
            store(file).settings.value.screenshotProtection,
        )
        store(file).setScreenshotProtection(true)
        assertTrue(store(file).settings.value.screenshotProtection)
    }

    @Test
    fun every_setting_survives_a_restart() {
        val file = newFile()
        val first = store(file)
        first.setTheme(ThemeChoice.AMOLED)
        first.setLanguage(LanguageChoice.ARABIC)
        first.setDigits(Digits.WESTERN)
        first.setWeekStart(WeekStart.MONDAY)
        first.setHideBalance(true)
        first.finishOnboarding()

        val second = store(file).settings.value
        assertEquals(ThemeChoice.AMOLED, second.theme)
        assertEquals(LanguageChoice.ARABIC, second.language)
        assertEquals(Digits.WESTERN, second.digits)
        assertEquals(WeekStart.MONDAY, second.weekStart)
        assertTrue(second.hideBalance)
        assertTrue(second.onboardingDone)
    }

    @Test
    fun the_flow_the_screen_reads_changes_with_the_write() {
        val s = store(newFile())
        assertFalse(s.settings.value.hideBalance)
        s.setHideBalance(true)
        assertTrue(s.settings.value.hideBalance)
    }

    @Test
    fun a_stored_value_that_is_not_a_choice_falls_back_to_the_default() {
        val file = newFile()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences(file, Context.MODE_PRIVATE).edit()
            .putString(PrefsSettingsStore.KEY_THEME, "NOT_A_THEME")
            .commit()
        assertEquals(ThemeChoice.SYSTEM, store(file).settings.value.theme)
    }

    @Test
    fun the_saved_language_is_readable_without_building_the_store() {
        val file = newFile()
        store(file).setLanguage(LanguageChoice.ENGLISH)
        assertEquals(
            LanguageChoice.ENGLISH,
            PrefsSettingsStore.savedLanguage(ApplicationProvider.getApplicationContext(), file),
        )
    }

    @Test
    fun a_fresh_install_has_haptics_on_and_the_reminder_off_at_eight_in_the_evening() {
        val s = store(newFile()).settings.value
        assertTrue("haptics default to on", s.hapticsEnabled)
        assertFalse("an app that notifies uninvited is rude", s.reminderEnabled)
        assertEquals(20, s.reminderHour)
        assertEquals(0, s.reminderMinute)
    }

    @Test
    fun haptics_and_the_reminder_survive_a_restart() {
        val file = newFile()
        val first = store(file)
        first.setHapticsEnabled(false)
        first.setReminderEnabled(true)
        first.setReminderTime(7, 30)

        val second = store(file).settings.value
        assertFalse(second.hapticsEnabled)
        assertTrue(second.reminderEnabled)
        assertEquals(7, second.reminderHour)
        assertEquals(30, second.reminderMinute)
    }

    @Test
    fun a_reminder_time_outside_a_day_is_clamped_rather_than_stored() {
        val file = newFile()
        val first = store(file)
        first.setReminderTime(25, 61)
        val saved = store(file).settings.value
        assertEquals(23, saved.reminderHour)
        assertEquals(59, saved.reminderMinute)
    }
    /**
     * F-131: the scheduled backup's switch, folder, time and the record of the last attempt survive a
     * restart. The folder is the one value here the app cannot re-derive: the picker's tree URI is the
     * only handle it has on where to write, and losing it would leave the switch on with nowhere to go.
     */
    @Test
    fun `the scheduled backup settings survive a restart, including a never-backed-up state`() {
        val file = newFile()
        val first = store(file)
        assertFalse(first.settings.value.autoBackupEnabled)
        assertNull(first.settings.value.autoBackupFolderUri)
        assertNull(first.settings.value.autoBackupLastSuccessUtcMs)

        first.setAutoBackupEnabled(true)
        first.setAutoBackupFolder("content://com.android.providers.downloads.documents/tree/primary%3AKoshari")
        first.setAutoBackupTime(4, 15)
        first.recordAutoBackupSuccess(1_766_000_000_000)
        first.recordAutoBackupFailure("WRITE_FAILED")

        val second = store(file)
        val settings = second.settings.value
        assertTrue(settings.autoBackupEnabled)
        assertEquals(
            "content://com.android.providers.downloads.documents/tree/primary%3AKoshari",
            settings.autoBackupFolderUri,
        )
        assertEquals(4, settings.autoBackupHour)
        assertEquals(15, settings.autoBackupMinute)
        assertEquals(1_766_000_000_000, settings.autoBackupLastSuccessUtcMs)
        assertEquals("WRITE_FAILED", settings.autoBackupLastFailure)

        // A success is the last word: the failure it clears is not shown again.
        second.recordAutoBackupSuccess(1_766_000_100_000)
        val third = store(file)
        assertEquals(1_766_000_100_000, third.settings.value.autoBackupLastSuccessUtcMs)
        assertNull(third.settings.value.autoBackupLastFailure)
    }

    /**
     * 4905796873: recording an outcome must not put a stale snapshot back over a setting the user
     * changed while the backup ran. The worker holds its own store instance, so this is two instances:
     * one that changed the theme, and one that was built before that change and then records a result.
     */
    @Test
    fun `recording a backup outcome does not revert a setting changed meanwhile`() {
        val file = newFile()
        val worker = store(file)
        val screen = store(file)

        screen.setTheme(ThemeChoice.DARK)
        worker.recordAutoBackupSuccess(1_766_000_000_000)

        assertEquals(ThemeChoice.DARK, store(file).settings.value.theme)
        assertEquals(1_766_000_000_000, store(file).settings.value.autoBackupLastSuccessUtcMs)
    }

    /**
     * The other order: the run records its outcome first, and the user changes a setting afterwards
     * through a screen that was built before the run. The screen's write must touch its own key only,
     * or it puts its cached snapshot back over the record and the screen shows an age that no longer
     * exists. The screen also has to see the record once it re-reads, which is what it does after
     * every write.
     */
    @Test
    fun `a setting changed after a recorded outcome keeps the outcome`() {
        val file = newFile()
        val screen = store(file)
        val worker = store(file)

        worker.recordAutoBackupSuccess(1_766_000_000_000)

        assertEquals(
            "an open screen must see the outcome without being written to itself",
            1_766_000_000_000,
            screen.settings.value.autoBackupLastSuccessUtcMs,
        )

        screen.setTheme(ThemeChoice.DARK)

        assertEquals(ThemeChoice.DARK, screen.settings.value.theme)
        assertEquals(
            "the screen must see the outcome the worker recorded before it wrote",
            1_766_000_000_000,
            screen.settings.value.autoBackupLastSuccessUtcMs,
        )
        assertEquals(
            "a fresh store must still have the outcome after the screen's write",
            1_766_000_000_000,
            store(file).settings.value.autoBackupLastSuccessUtcMs,
        )
    }

    /**
     * The listener is held by the store, not by the preferences object, which does not keep a strong
     * reference to it. A listener created and registered without being kept can be collected and stop
     * firing, which looks exactly like working code until the screen goes quiet. This case collects
     * garbage before the worker writes, so a listener that was not held would already be gone.
     */
    @Test
    fun `an open screen still sees the outcome after garbage collection`() {
        val file = newFile()
        val screen = store(file)
        val worker = store(file)

        repeat(3) {
            System.gc()
            Thread.sleep(20)
        }

        worker.recordAutoBackupSuccess(1_766_000_000_000)

        assertEquals(
            1_766_000_000_000,
            screen.settings.value.autoBackupLastSuccessUtcMs,
        )
    }

}
