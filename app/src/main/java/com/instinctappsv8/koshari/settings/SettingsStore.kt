package com.instinctappsv8.koshari.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where the user's settings live (F-120, F-124, F-125).
 *
 * A settings screen that writes into a store nothing reads is a control that lies, so the store is
 * the single source: the theme, the digits, the hidden balances and the first-run flag all read
 * from here, and every write is persisted before the flow changes.
 *
 * Persistence is SharedPreferences on purpose. The values are six small primitives that must be
 * readable before the first composition and before the database opens (the locale has to be applied
 * in attachBaseContext), and that is the case SharedPreferences exists for. Nothing here holds money
 * or anything that belongs in the ledger.
 */
interface SettingsStore {
    val settings: StateFlow<AppSettings>
    fun setTheme(value: ThemeChoice)
    fun setLanguage(value: LanguageChoice)
    fun setDigits(value: Digits)
    fun setWeekStart(value: WeekStart)
    fun setHideBalance(value: Boolean)
    /** F-020: the account the last entry used, so the next one starts there. */
    fun setLastUsedAccountId(value: String?)
    fun setHapticsEnabled(value: Boolean)
    /** docs/04-threat-model.md 4.3: screenshots, screen recording and the recent-apps preview. */
    fun setScreenshotProtection(value: Boolean)
    fun setReminderEnabled(value: Boolean)
    fun setReminderTime(hour: Int, minute: Int)
    /** F-131: the scheduled backup's switch, folder and time. */
    fun setAutoBackupEnabled(value: Boolean)
    fun setAutoBackupFolder(uri: String?)
    fun setAutoBackupTime(hour: Int, minute: Int)
    /** F-131: a scheduled backup was written. Clears the last failure, because it is no longer the last word. */
    fun recordAutoBackupSuccess(atUtcMs: Long)
    /** F-131: a scheduled attempt wrote nothing, with the reason to show. */
    fun recordAutoBackupFailure(reason: String)
    fun finishOnboarding()
}

class PrefsSettingsStore(
    context: Context,
    fileName: String = FILE,
) : SettingsStore {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    override val settings: StateFlow<AppSettings> = state.asStateFlow()

    private fun read(): AppSettings = AppSettings(
        theme = enumOf(prefs.getString(KEY_THEME, null), ThemeChoice.SYSTEM),
        language = enumOf(prefs.getString(KEY_LANGUAGE, null), LanguageChoice.SYSTEM),
        digits = enumOf(prefs.getString(KEY_DIGITS, null), Digits.FOLLOW_LANGUAGE),
        weekStart = enumOf(prefs.getString(KEY_WEEK_START, null), WeekStart.SATURDAY),
        hideBalance = prefs.getBoolean(KEY_HIDE_BALANCE, false),
        lastUsedAccountId = prefs.getString(KEY_LAST_ACCOUNT, null),
        onboardingDone = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
        hapticsEnabled = prefs.getBoolean(KEY_HAPTICS_ENABLED, true),
        screenshotProtection = prefs.getBoolean(KEY_SCREENSHOT_PROTECTION, true),
        reminderEnabled = prefs.getBoolean(KEY_REMINDER_ENABLED, false),
        reminderHour = prefs.getInt(KEY_REMINDER_HOUR, 20),
        reminderMinute = prefs.getInt(KEY_REMINDER_MINUTE, 0),
        autoBackupEnabled = prefs.getBoolean(KEY_AUTO_BACKUP_ENABLED, false),
        autoBackupFolderUri = prefs.getString(KEY_AUTO_BACKUP_FOLDER, null),
        autoBackupHour = prefs.getInt(KEY_AUTO_BACKUP_HOUR, 3),
        autoBackupMinute = prefs.getInt(KEY_AUTO_BACKUP_MINUTE, 0),
        autoBackupLastSuccessUtcMs =
            if (prefs.contains(KEY_AUTO_BACKUP_LAST_SUCCESS)) prefs.getLong(KEY_AUTO_BACKUP_LAST_SUCCESS, 0) else null,
        autoBackupLastFailure = prefs.getString(KEY_AUTO_BACKUP_LAST_FAILURE, null),
    )

    private inline fun <reified T : Enum<T>> enumOf(raw: String?, fallback: T): T =
        raw?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: fallback

    private fun write(next: AppSettings) {
        val editor = prefs.edit()
            .putString(KEY_THEME, next.theme.name)
            .putString(KEY_LANGUAGE, next.language.name)
            .putString(KEY_DIGITS, next.digits.name)
            .putString(KEY_WEEK_START, next.weekStart.name)
            .putBoolean(KEY_HIDE_BALANCE, next.hideBalance)
            .putString(KEY_LAST_ACCOUNT, next.lastUsedAccountId)
            .putBoolean(KEY_ONBOARDING_DONE, next.onboardingDone)
            .putBoolean(KEY_HAPTICS_ENABLED, next.hapticsEnabled)
            .putBoolean(KEY_SCREENSHOT_PROTECTION, next.screenshotProtection)
            .putBoolean(KEY_REMINDER_ENABLED, next.reminderEnabled)
            .putInt(KEY_REMINDER_HOUR, next.reminderHour)
            .putInt(KEY_REMINDER_MINUTE, next.reminderMinute)
            .putBoolean(KEY_AUTO_BACKUP_ENABLED, next.autoBackupEnabled)
            .putString(KEY_AUTO_BACKUP_FOLDER, next.autoBackupFolderUri)
            .putInt(KEY_AUTO_BACKUP_HOUR, next.autoBackupHour)
            .putInt(KEY_AUTO_BACKUP_MINUTE, next.autoBackupMinute)
            .putString(KEY_AUTO_BACKUP_LAST_FAILURE, next.autoBackupLastFailure)
        // A null success means "never", which a long cannot say, so the key is removed rather than
        // written as a zero that would read as a backup from 1970.
        if (next.autoBackupLastSuccessUtcMs == null) {
            editor.remove(KEY_AUTO_BACKUP_LAST_SUCCESS)
        } else {
            editor.putLong(KEY_AUTO_BACKUP_LAST_SUCCESS, next.autoBackupLastSuccessUtcMs)
        }
        editor.apply()
        state.value = next
    }

    override fun setTheme(value: ThemeChoice) = write(state.value.copy(theme = value))
    override fun setLanguage(value: LanguageChoice) = write(state.value.copy(language = value))
    override fun setDigits(value: Digits) = write(state.value.copy(digits = value))
    override fun setWeekStart(value: WeekStart) = write(state.value.copy(weekStart = value))
    override fun setHideBalance(value: Boolean) = write(state.value.copy(hideBalance = value))
    override fun setLastUsedAccountId(value: String?) = write(state.value.copy(lastUsedAccountId = value))
    override fun setHapticsEnabled(value: Boolean) = write(state.value.copy(hapticsEnabled = value))
    override fun setScreenshotProtection(value: Boolean) =
        write(state.value.copy(screenshotProtection = value))
    override fun setReminderEnabled(value: Boolean) = write(state.value.copy(reminderEnabled = value))

    /** The time is clamped rather than rejected: a stored 25:00 is a bug, not a user intention. */
    override fun setReminderTime(hour: Int, minute: Int) = write(
        state.value.copy(
            reminderHour = hour.coerceIn(0, 23),
            reminderMinute = minute.coerceIn(0, 59),
        ),
    )

    override fun setAutoBackupEnabled(value: Boolean) = write(state.value.copy(autoBackupEnabled = value))

    override fun setAutoBackupFolder(uri: String?) = write(state.value.copy(autoBackupFolderUri = uri))

    /** Clamped for the same reason the reminder time is: a stored 25:00 is a bug, not an intention. */
    override fun setAutoBackupTime(hour: Int, minute: Int) = write(
        state.value.copy(
            autoBackupHour = hour.coerceIn(0, 23),
            autoBackupMinute = minute.coerceIn(0, 59),
        ),
    )

    /**
     * F-131: the outcome keys only, written straight to the file.
     *
     * The worker records its result off the main thread while the user may be changing a setting, and
     * `write(state.value.copy(...))` would put this instance's cached snapshot back over that change:
     * a theme or language chosen during the run would silently revert. Only the two outcome keys are
     * written here, and the state is re-read so it reflects whatever else landed meanwhile.
     */
    override fun recordAutoBackupSuccess(atUtcMs: Long) {
        prefs.edit()
            .putLong(KEY_AUTO_BACKUP_LAST_SUCCESS, atUtcMs)
            .remove(KEY_AUTO_BACKUP_LAST_FAILURE)
            .apply()
        state.value = read()
    }

    override fun recordAutoBackupFailure(reason: String) {
        prefs.edit().putString(KEY_AUTO_BACKUP_LAST_FAILURE, reason).apply()
        state.value = read()
    }

    override fun finishOnboarding() = write(state.value.copy(onboardingDone = true))

    companion object {
        const val FILE = "koshari_settings"
        const val KEY_THEME = "theme"
        const val KEY_LANGUAGE = "language"
        const val KEY_DIGITS = "digits"
        const val KEY_WEEK_START = "week_start"
        const val KEY_HIDE_BALANCE = "hide_balance"
        const val KEY_LAST_ACCOUNT = "last_account"
        const val KEY_ONBOARDING_DONE = "onboarding_done"
        const val KEY_HAPTICS_ENABLED = "haptics_enabled"
        const val KEY_SCREENSHOT_PROTECTION = "screenshot_protection"
        const val KEY_REMINDER_ENABLED = "reminder_enabled"
        const val KEY_REMINDER_HOUR = "reminder_hour"
        const val KEY_REMINDER_MINUTE = "reminder_minute"
        const val KEY_AUTO_BACKUP_ENABLED = "auto_backup_enabled"
        const val KEY_AUTO_BACKUP_FOLDER = "auto_backup_folder"
        const val KEY_AUTO_BACKUP_HOUR = "auto_backup_hour"
        const val KEY_AUTO_BACKUP_MINUTE = "auto_backup_minute"
        const val KEY_AUTO_BACKUP_LAST_SUCCESS = "auto_backup_last_success"
        const val KEY_AUTO_BACKUP_LAST_FAILURE = "auto_backup_last_failure"

        /** The saved language, readable before the store is built (see SettingsLocales). */
        fun savedLanguage(context: Context, fileName: String = FILE): LanguageChoice {
            val prefs = context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_LANGUAGE, null)
            return LanguageChoice.entries.firstOrNull { it.name == raw } ?: LanguageChoice.SYSTEM
        }
    }
}
