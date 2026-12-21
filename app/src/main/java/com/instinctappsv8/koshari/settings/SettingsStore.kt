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

    /**
     * Held in a field on purpose: `SharedPreferences` does not keep a strong reference to a listener,
     * so one created and registered without being kept can be collected and silently stop firing.
     * The field is what makes an open screen keep receiving what another instance writes.
     */
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        state.value = read()
    }

    init {
        // A store must see what another instance wrote, without waiting to be written to itself. The
        // worker records its outcome from a process that may already have a screen store open, and a
        // screen that only refreshed on its own writes would keep showing an age that no longer exists.
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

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

    /**
     * One setting, written as its own key.
     *
     * Not `write(state.value.copy(...))`. That shape rewrites every key from this instance's cached
     * snapshot, so a store created before the worker recorded a backup would put its stale outcome
     * back on the next change the user made: a theme tapped while the run was in flight would silently
     * drop the record of it, and the screen would keep showing an age that no longer existed. Each
     * setter below touches only its own key and re-reads, so whatever else landed meanwhile survives.
     */
    private fun update(edit: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(edit).apply()
        state.value = read()
    }

    override fun setTheme(value: ThemeChoice) = update { putString(KEY_THEME, value.name) }

    override fun setLanguage(value: LanguageChoice) = update { putString(KEY_LANGUAGE, value.name) }

    override fun setDigits(value: Digits) = update { putString(KEY_DIGITS, value.name) }

    override fun setWeekStart(value: WeekStart) = update { putString(KEY_WEEK_START, value.name) }

    override fun setHideBalance(value: Boolean) = update { putBoolean(KEY_HIDE_BALANCE, value) }

    override fun setLastUsedAccountId(value: String?) = update {
        if (value == null) remove(KEY_LAST_ACCOUNT) else putString(KEY_LAST_ACCOUNT, value)
    }

    override fun setHapticsEnabled(value: Boolean) = update { putBoolean(KEY_HAPTICS_ENABLED, value) }

    override fun setScreenshotProtection(value: Boolean) =
        update { putBoolean(KEY_SCREENSHOT_PROTECTION, value) }

    override fun setReminderEnabled(value: Boolean) = update { putBoolean(KEY_REMINDER_ENABLED, value) }

    /** The time is clamped rather than rejected: a stored 25:00 is a bug, not a user intention. */
    override fun setReminderTime(hour: Int, minute: Int) = update {
        putInt(KEY_REMINDER_HOUR, hour.coerceIn(0, 23))
        putInt(KEY_REMINDER_MINUTE, minute.coerceIn(0, 59))
    }

    override fun setAutoBackupEnabled(value: Boolean) = update { putBoolean(KEY_AUTO_BACKUP_ENABLED, value) }

    override fun setAutoBackupFolder(uri: String?) = update {
        if (uri == null) remove(KEY_AUTO_BACKUP_FOLDER) else putString(KEY_AUTO_BACKUP_FOLDER, uri)
    }

    /** Clamped for the same reason the reminder time is: a stored 25:00 is a bug, not an intention. */
    override fun setAutoBackupTime(hour: Int, minute: Int) = update {
        putInt(KEY_AUTO_BACKUP_HOUR, hour.coerceIn(0, 23))
        putInt(KEY_AUTO_BACKUP_MINUTE, minute.coerceIn(0, 59))
    }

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

    override fun finishOnboarding() = update { putBoolean(KEY_ONBOARDING_DONE, true) }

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
        /**
         * The id of a loan draft that has not been stored yet. A borrowing attempt needs an identity
         * that belongs to the attempt rather than to the screen: a save can commit after the screen
         * that asked for it is gone, so an id kept only in the composition would let the same
         * borrowing be entered again under a fresh id and post its principal twice. Cleared when a
         * loan is stored under it.
         */
        const val KEY_PENDING_LOAN_DRAFT = "pending_loan_draft"
        /**
         * The id of a loan payment that has not landed yet. A payment can commit after the screen
         * that made it is gone, and a retry would then move the money twice; the id is the
         * payment's own identity, so the ledger refuses the second one. Cleared when a payment
         * lands, which is when the next attempt gets an id of its own.
         */
        const val KEY_PENDING_LOAN_PAYMENTS = "pending_loan_payments"

        /** The pending loan draft's id, or null when no draft is waiting to be stored. */
        fun pendingLoanDraft(context: Context, fileName: String = FILE): String? =
            context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
                .getString(KEY_PENDING_LOAN_DRAFT, null)

        /**
         * Records the draft id, or clears it with null once a loan is stored under it.
         *
         * Written with `commit`, not `apply`, and the result is returned rather than dropped: the
         * marker is the borrowing's identity, so a caller that posts under it has to know the id
         * reached the disk. `apply` hands the write to a background flush and says nothing about
         * whether it landed, which is how a borrowing can be entered twice under two ids when the
         * flush is lost. A caller that gets false here must not create the loan: there would be no
         * durable identity to refuse the second principal with.
         */
        fun setPendingLoanDraft(context: Context, id: String?, fileName: String = FILE): Boolean {
            val edit = context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE).edit()
            if (id == null) edit.remove(KEY_PENDING_LOAN_DRAFT) else edit.putString(KEY_PENDING_LOAN_DRAFT, id)
            return edit.commit()
        }

        /**
         * Every unresolved loan payment attempt, by loan id: the payment id and nothing else.
         *
         * The id is the whole of what the screen is entitled to keep. The terms the payment was made
         * for - the amount, the account it came from - belong to the ledger, which wrote them, and a
         * screen that also keeps them is a second authority on whether an attempt landed. That second
         * authority is what issue 427 removes: the screen asks, and shows what it is told.
         *
         * One value cannot hold the ids either: a person can open another loan, leave it, and come
         * back to the first with its attempt still waiting, so the ids are kept per loan.
         */
        fun pendingLoanPayments(
            context: Context,
            fileName: String = FILE,
        ): Map<String, String> {
            val raw = context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
                .getString(KEY_PENDING_LOAN_PAYMENTS, null) ?: return emptyMap()
            return raw.split('\n').mapNotNull { line ->
                val parts = line.split('\t')
                // Records written before this change carried the attempt's terms in fields 3 and 4.
                // The id is all that is read from them now; the terms are the ledger's.
                if (parts.size < 2) return@mapNotNull null
                // The fields are escaped on the way in: an id carrying a tab or a newline would
                // otherwise split the record or end it, and the attempt would be silently dropped.
                java.net.URLDecoder.decode(parts[0], "UTF-8") to
                    java.net.URLDecoder.decode(parts[1], "UTF-8")
            }.toMap()
        }

        /** The unresolved attempt's payment id for [loanId], or null when that loan has none. */
        fun pendingLoanPayment(
            context: Context,
            loanId: String,
            fileName: String = FILE,
        ): String? = pendingLoanPayments(context, fileName)[loanId]

        /**
         * Records an unresolved attempt's id for a loan, and says whether the record reached disk.
         *
         * This write is committed rather than applied. A payment can commit in the ledger a moment
         * after its marker is written, and an applied write is queued: if the process dies in
         * between, the marker may never land, the reopened screen mints a new id for a payment that
         * already exists, and the same payment retyped posts a second time. The caller posts nothing
         * unless this returns true, so the ordering is the caller's to keep and this is how it knows.
         */
        fun putPendingLoanPayment(
            context: Context,
            loanId: String,
            paymentId: String,
            fileName: String = FILE,
        ): Boolean {
            val attempts = pendingLoanPayments(context, fileName) + (loanId to paymentId)
            return writePendingLoanPayments(context, attempts, fileName, durable = true)
        }

        /** Forgets a loan's attempt once it has been reconciled or abandoned. */
        fun removePendingLoanPayment(context: Context, loanId: String, fileName: String = FILE) {
            val attempts = pendingLoanPayments(context, fileName) - loanId
            writePendingLoanPayments(context, attempts, fileName)
        }

        private fun writePendingLoanPayments(
            context: Context,
            attempts: Map<String, String>,
            fileName: String,
            durable: Boolean = false,
        ): Boolean {
            val raw = attempts.entries.joinToString("\n") { (loanId, paymentId) ->
                listOf(
                    // The loan id is a key in this record, so it is escaped like every other field:
                    // an id carrying a tab would otherwise split its own record and drop the attempt.
                    java.net.URLEncoder.encode(loanId, "UTF-8"),
                    java.net.URLEncoder.encode(paymentId, "UTF-8"),
                ).joinToString("\t")
            }
            val edit = context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE).edit()
            if (raw.isEmpty()) edit.remove(KEY_PENDING_LOAN_PAYMENTS) else edit.putString(KEY_PENDING_LOAN_PAYMENTS, raw)
            if (!durable) {
                edit.apply()
                return true
            }
            return edit.commit()
        }

        /** The saved language, readable before the store is built (see SettingsLocales). */
        fun savedLanguage(context: Context, fileName: String = FILE): LanguageChoice {
            val prefs = context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_LANGUAGE, null)
            return LanguageChoice.entries.firstOrNull { it.name == raw } ?: LanguageChoice.SYSTEM
        }
    }
}
