package com.instinctappsv8.koshari.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
