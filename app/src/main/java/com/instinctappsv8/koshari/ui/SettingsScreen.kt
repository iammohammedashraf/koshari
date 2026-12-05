package com.instinctappsv8.koshari.ui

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.settings.Digits
import com.instinctappsv8.koshari.settings.LanguageChoice
import com.instinctappsv8.koshari.settings.SettingsStore
import com.instinctappsv8.koshari.settings.ThemeChoice
import com.instinctappsv8.koshari.settings.WeekStart

/**
 * F-120 and F-124: the settings a user can change.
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
) {
    val settings by settingsStore.settings.collectAsState()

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
            Button(onClick = onClose) { Text(stringResource(R.string.settings_done)) }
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

        // The whole row toggles, not just the switch: a label beside a switch that does nothing when
        // tapped is a control that half-works, and it is the first thing a screen reader lands on.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = settings.hideBalance,
                    onValueChange = { settingsStore.setHideBalance(it) },
                    role = Role.Switch,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_hide_balance), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.settings_hide_balance_help),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = settings.hideBalance, onCheckedChange = null)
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
