package com.instinctappsv8.koshari.settings

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/**
 * The settings a user can change (F-120, F-124), and the pure rules that turn them into behaviour.
 *
 * Every value here is stored, so every value here has to do something: a preference that is kept
 * and never read is the defect this file exists to avoid. The rules are pure functions rather than
 * screen code so they can be tested without a device.
 *
 * The currency is deliberately not a choice. 1.0 is EGP only (P-12), and the screen shows that as a
 * fact rather than as a control the user could set to something the app cannot honour.
 */
enum class ThemeChoice { SYSTEM, LIGHT, DARK, AMOLED }

/**
 * The app's language. SYSTEM follows the device, which is what an Arabic phone will pick anyway;
 * the explicit choices are for a user who wants the app in one language regardless of the phone.
 */
enum class LanguageChoice(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    ARABIC("ar"),
}

/**
 * How digits are drawn. FOLLOW_LANGUAGE keeps the D-026 convention (Arabic shows Arabic-Indic
 * digits, English shows Western ones); the explicit choices exist because a reader of Arabic may
 * still prefer Western digits for money.
 */
enum class Digits { FOLLOW_LANGUAGE, WESTERN, ARABIC_INDIC }

/** The first day of the week, for every surface that draws a week. */
enum class WeekStart(val day: DayOfWeek) {
    SATURDAY(DayOfWeek.SATURDAY),
    SUNDAY(DayOfWeek.SUNDAY),
    MONDAY(DayOfWeek.MONDAY),
}

data class AppSettings(
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val language: LanguageChoice = LanguageChoice.SYSTEM,
    val digits: Digits = Digits.FOLLOW_LANGUAGE,
    /** Egypt starts the week on Saturday, so that is the default rather than the ISO Monday. */
    val weekStart: WeekStart = WeekStart.SATURDAY,
    val hideBalance: Boolean = false,
    /**
     * F-020: the account the last entry posted to. Remembering it is what makes recording several
     * expenses in a row bearable; it is a preference, not a ledger fact, so it lives here and never
     * in the events.
     */
    val lastUsedAccountId: String? = null,
    val onboardingDone: Boolean = false,
    /** Haptics on by default: a tap that answers is the expected feel of a phone app. */
    val hapticsEnabled: Boolean = true,
    /**
     * docs/04-threat-model.md 4.3 (screenshots and recents): screen-recording and recent-apps
     * protection, on for a fresh install.
     *
     * On by default because a ledger on a phone is seen by whoever is standing next to the user, and
     * the recent-apps preview shows the last screen to anyone who picks the phone up. It stays a
     * switch rather than a restriction: a user who wants to screenshot their own spending can.
     */
    val screenshotProtection: Boolean = true,
    /** The daily reminder is off until the user asks for it: an app that notifies uninvited is rude. */
    val reminderEnabled: Boolean = false,
    /**
     * 20:00. Evening is when a day's spending is finished and still memorable, and it is late enough
     * that a morning reminder does not fire while the day is still being written.
     */
    val reminderHour: Int = 20,
    val reminderMinute: Int = 0,
    /**
     * F-131: the scheduled backup is off until the user asks for it, for the same reason the daily
     * reminder is: an app that writes into a folder uninvited is an app you stop trusting.
     */
    val autoBackupEnabled: Boolean = false,
    /**
     * The folder the user chose, as the system picker's tree URI, or null until one is chosen.
     *
     * Stored as the picker returned it rather than as a path: the app never guesses a filesystem
     * location, and the permission that comes with the pick is what lets the write happen later.
     */
    val autoBackupFolderUri: String? = null,
    /** 03:00, while the phone is idle and the day's writing is finished. */
    val autoBackupHour: Int = 3,
    val autoBackupMinute: Int = 0,
    /**
     * When the last scheduled backup was written, in UTC millis; null means never.
     *
     * A recorded fact rather than a preference, kept here because this is the store that is readable
     * before the database opens: the threat model requires the age of the last good backup to be
     * shown, and a number nobody can see is a silent failure.
     */
    val autoBackupLastSuccessUtcMs: Long? = null,
    /** Why the last attempt wrote nothing, by [AutoBackupOutcome.Failure] name, or null. */
    val autoBackupLastFailure: String? = null,
)

/** Whether the dark colour scheme applies, given the choice and what the system currently says. */
fun isDarkTheme(choice: ThemeChoice, systemDark: Boolean): Boolean = when (choice) {
    ThemeChoice.SYSTEM -> systemDark
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK, ThemeChoice.AMOLED -> true
}

/** AMOLED means a true black background, which is the whole reason the option exists. */
fun usesBlackBackground(choice: ThemeChoice): Boolean = choice == ThemeChoice.AMOLED

/** Whether an amount is drawn in Arabic-Indic digits, given the choice and the language on screen. */
fun usesArabicIndicDigits(digits: Digits, language: String): Boolean = when (digits) {
    Digits.FOLLOW_LANGUAGE -> language == "ar"
    Digits.WESTERN -> false
    Digits.ARABIC_INDIC -> true
}

/** The first day of the week that contains [date], under the user's choice. */
fun startOfWeek(date: LocalDate, weekStart: WeekStart): LocalDate =
    date.with(TemporalAdjusters.previousOrSame(weekStart.day))

/**
 * The next time the daily reminder is due, strictly after [now].
 *
 * Strictly after matters: a reminder computed at 20:00:00 for 20:00 must be tomorrow's, not one that
 * fires immediately and then again in a minute. The rule is pure so the schedule can be tested
 * without a scheduler, a clock or a device.
 */
fun nextReminderAt(now: LocalDateTime, hour: Int, minute: Int): LocalDateTime {
    val today = now.toLocalDate().atTime(hour, minute)
    return if (today.isAfter(now)) today else today.plusDays(1)
}
