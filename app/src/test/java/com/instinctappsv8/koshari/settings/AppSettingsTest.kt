package com.instinctappsv8.koshari.settings

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-120 and F-124: the rules that turn a stored setting into behaviour.
 *
 * These are the assertions that stop a setting from being decorative. Each one names a value a user
 * can pick and what the app must then do with it, so a preference that is stored and ignored fails
 * here rather than being noticed by a user who cannot tell whether the switch worked.
 */
class AppSettingsTest {

    @Test
    fun defaults_are_the_ones_a_new_install_gets() {
        val s = AppSettings()
        assertEquals(ThemeChoice.SYSTEM, s.theme)
        assertEquals(LanguageChoice.SYSTEM, s.language)
        assertEquals(Digits.FOLLOW_LANGUAGE, s.digits)
        assertEquals(WeekStart.SATURDAY, s.weekStart)
        assertFalse(s.hideBalance)
        assertFalse(s.onboardingDone)
    }

    @Test
    fun theme_choice_decides_darkness() {
        assertTrue(isDarkTheme(ThemeChoice.SYSTEM, systemDark = true))
        assertFalse(isDarkTheme(ThemeChoice.SYSTEM, systemDark = false))
        assertFalse(isDarkTheme(ThemeChoice.LIGHT, systemDark = true))
        assertTrue(isDarkTheme(ThemeChoice.DARK, systemDark = false))
        assertTrue(isDarkTheme(ThemeChoice.AMOLED, systemDark = false))
    }

    @Test
    fun only_amoled_gets_a_black_background() {
        assertTrue(usesBlackBackground(ThemeChoice.AMOLED))
        assertFalse(usesBlackBackground(ThemeChoice.DARK))
        assertFalse(usesBlackBackground(ThemeChoice.SYSTEM))
        assertFalse(usesBlackBackground(ThemeChoice.LIGHT))
    }

    @Test
    fun digits_follow_the_language_unless_the_user_says_otherwise() {
        assertTrue(usesArabicIndicDigits(Digits.FOLLOW_LANGUAGE, "ar"))
        assertFalse(usesArabicIndicDigits(Digits.FOLLOW_LANGUAGE, "en"))
        // An explicit choice wins over the language in both directions.
        assertTrue(usesArabicIndicDigits(Digits.ARABIC_INDIC, "en"))
        assertFalse(usesArabicIndicDigits(Digits.WESTERN, "ar"))
    }

    @Test
    fun week_start_is_the_first_day_of_the_week_containing_the_date() {
        val saturday = LocalDate.of(2026, 12, 5)
        assertEquals(LocalDate.of(2026, 12, 5), startOfWeek(saturday, WeekStart.SATURDAY))
        assertEquals(LocalDate.of(2026, 11, 29), startOfWeek(saturday, WeekStart.SUNDAY))
        assertEquals(LocalDate.of(2026, 11, 30), startOfWeek(saturday, WeekStart.MONDAY))
        // A date that is already the first day of its week stays put rather than going back a week.
        assertEquals(LocalDate.of(2026, 11, 30), startOfWeek(LocalDate.of(2026, 11, 30), WeekStart.MONDAY))
    }

    @Test
    fun language_choices_carry_the_tag_the_locale_system_needs() {
        assertNull(LanguageChoice.SYSTEM.tag)
        assertEquals("en", LanguageChoice.ENGLISH.tag)
        assertEquals("ar", LanguageChoice.ARABIC.tag)
    }

    @Test
    fun the_next_reminder_is_later_today_when_its_time_has_not_come() {
        val now = LocalDateTime.of(2026, 12, 5, 19, 0)
        assertEquals(LocalDateTime.of(2026, 12, 5, 20, 0), nextReminderAt(now, 20, 0))
    }

    @Test
    fun the_next_reminder_is_tomorrow_when_its_time_has_passed() {
        val now = LocalDateTime.of(2026, 12, 5, 21, 0)
        assertEquals(LocalDateTime.of(2026, 12, 6, 20, 0), nextReminderAt(now, 20, 0))
    }

    @Test
    fun the_next_reminder_is_tomorrow_when_it_is_due_exactly_now() {
        val now = LocalDateTime.of(2026, 12, 5, 20, 0)
        assertEquals(LocalDateTime.of(2026, 12, 6, 20, 0), nextReminderAt(now, 20, 0))
    }
}
