package com.instinctappsv8.koshari.ui

import android.app.TimePickerDialog
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.settings.Digits
import com.instinctappsv8.koshari.settings.LanguageChoice
import com.instinctappsv8.koshari.settings.SettingsStore
import com.instinctappsv8.koshari.settings.ThemeChoice
import com.instinctappsv8.koshari.settings.WeekStart
import java.util.Locale

/**
 * F-120, F-124 and F-128: the settings a user can change.
 *
 * Every control here writes to the store the rest of the app reads, so nothing on this screen is
 * decorative. The currency is shown as a fact, not a control: 1.0 is EGP only (P-12), and a picker
 * with one real choice would misrepresent what the app can do.
 *
 * A language change cannot take effect inside the running composition, because the resources have
 * already been resolved, so it is handed back to the activity to apply and recreate.
 */
@Composable
fun SettingsScreen(
    settingsStore: SettingsStore,
    onClose: () -> Unit,
    onLanguageChanged: () -> Unit = {},
    onOpenBackup: (() -> Unit)? = null,
    onOpenTrash: (() -> Unit)? = null,
    onOpenBudgets: (() -> Unit)? = null,
    /** F-040: the category tree, reached from settings so no new tab is added. */
    onOpenCategories: (() -> Unit)? = null,
    /** F-102: the period summary. */
    onOpenSummary: (() -> Unit)? = null,
    /** F-131: the scheduled backup, reached from here so no new destination is added. */
    onOpenAutoBackup: (() -> Unit)? = null,
) {
    val settings by settingsStore.settings.collectAsState()
    val haptics = rememberHaptics(settings)
    val context = LocalContext.current

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onClose) { Text(stringResource(R.string.settings_done)) }
        }

        // F-130: the backup screen is reached from here rather than from the bar, so the two
        // destinations D-020 keeps are unchanged.
        if (onOpenBackup != null) {
            Button(onClick = onOpenBackup, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.backup_open))
            }
        }

        // D-048 (F-026): the persistent trash, the route that survives after the snackbar undo has
        // gone. Reached from settings so no new tab is added.
        if (onOpenTrash != null) {
            Button(onClick = onOpenTrash, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.trash_open))
            }
        }

        // D-049 (F-042): budgets, reached from settings for the same reason the trash is, so no
        // third destination is added to the temporary navigation D-020 keeps.
        if (onOpenBudgets != null) {
            Button(onClick = onOpenBudgets, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.budgets_open))
            }
        }

        // F-040: categories, beside budgets, because a budget is set on a category and the user
        // who is about to set one may need to create it first.
        if (onOpenCategories != null) {
            Button(onClick = onOpenCategories, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.categories_open))
            }
        }

        // F-131: the scheduled backup. The manual backup above is what the person does; this is
        // what happens when they do not, and the age it shows is the only evidence it works.
        if (onOpenAutoBackup != null) {
            Button(onClick = onOpenAutoBackup, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.auto_backup_open))
            }
        }

        // F-102: the summary, beside the two that feed it.
        if (onOpenSummary != null) {
            Button(onClick = onOpenSummary, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.summary_open))
            }
        }

        ChoiceRow(
            title = stringResource(R.string.settings_theme),
            options = listOf(
                ThemeChoice.SYSTEM to R.string.theme_system,
                ThemeChoice.LIGHT to R.string.theme_light,
                ThemeChoice.DARK to R.string.theme_dark,
                ThemeChoice.AMOLED to R.string.theme_amoled,
            ),
            selected = settings.theme,
            onSelect = { settingsStore.setTheme(it) },
        )

        ChoiceRow(
            title = stringResource(R.string.settings_language),
            options = listOf(
                LanguageChoice.SYSTEM to R.string.language_system,
                LanguageChoice.ENGLISH to R.string.language_english,
                LanguageChoice.ARABIC to R.string.language_arabic,
            ),
            selected = settings.language,
            onSelect = {
                settingsStore.setLanguage(it)
                onLanguageChanged()
            },
        )

        ChoiceRow(
            title = stringResource(R.string.settings_digits),
            options = listOf(
                Digits.FOLLOW_LANGUAGE to R.string.digits_follow_language,
                Digits.WESTERN to R.string.digits_western,
                Digits.ARABIC_INDIC to R.string.digits_arabic_indic,
            ),
            selected = settings.digits,
            onSelect = { settingsStore.setDigits(it) },
        )

        ChoiceRow(
            title = stringResource(R.string.settings_week_start),
            options = listOf(
                WeekStart.SATURDAY to R.string.week_saturday,
                WeekStart.SUNDAY to R.string.week_sunday,
                WeekStart.MONDAY to R.string.week_monday,
            ),
            selected = settings.weekStart,
            onSelect = { settingsStore.setWeekStart(it) },
        )

        HorizontalDivider()

        ToggleRow(
            title = stringResource(R.string.settings_hide_balance),
            help = stringResource(R.string.settings_hide_balance_help),
            checked = settings.hideBalance,
            onCheckedChange = {
                settingsStore.setHideBalance(it)
                haptics.tap()
            },
        )

        HorizontalDivider()

        ToggleRow(
            title = stringResource(R.string.settings_haptics),
            help = stringResource(R.string.settings_haptics_help),
            checked = settings.hapticsEnabled,
            onCheckedChange = {
                // The switch is felt as it moves: a haptics setting that cannot be felt while being
                // switched on is asking the user to take it on trust.
                settingsStore.setHapticsEnabled(it)
                if (it) haptics.tap()
            },
        )

        HorizontalDivider()

        ToggleRow(
            title = stringResource(R.string.settings_screenshot_protection),
            help = stringResource(R.string.settings_screenshot_protection_help),
            checked = settings.screenshotProtection,
            onCheckedChange = {
                settingsStore.setScreenshotProtection(it)
                haptics.tap()
            },
        )

        HorizontalDivider()

        ToggleRow(
            title = stringResource(R.string.settings_reminder),
            help = stringResource(R.string.settings_reminder_help),
            checked = settings.reminderEnabled,
            onCheckedChange = {
                settingsStore.setReminderEnabled(it)
                haptics.tap()
            },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.settings_reminder_time), style = MaterialTheme.typography.titleMedium)
            // The platform picker on purpose: it is the dialog the user's own phone uses for a time,
            // in their language and their 12- or 24-hour convention, and it needs no state of ours.
            Button(
                onClick = {
                    TimePickerDialog(
                        context,
                        { _, hour, minute -> settingsStore.setReminderTime(hour, minute) },
                        settings.reminderHour,
                        settings.reminderMinute,
                        true,
                    ).show()
                },
            ) {
                Text(reminderTimeLabel(settings.reminderHour, settings.reminderMinute))
            }
        }

        HorizontalDivider()

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.settings_currency), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.settings_currency_value), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun <T> ChoiceRow(
    title: String,
    options: List<Pair<T, Int>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
    }
}

/** The reminder time as the screen shows it. Digits stay Western: this is a clock, not money. */
internal fun reminderTimeLabel(hour: Int, minute: Int): String =
    String.format(Locale.US, "%02d:%02d", hour, minute)

/**
 * A labelled switch whose whole row is the control. A label beside a switch that does nothing when
 * tapped is a control that half-works, and the row is the first thing a screen reader lands on.
 */
@Composable
private fun ToggleRow(
    title: String,
    help: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, onValueChange = onCheckedChange, role = Role.Switch),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(help, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
