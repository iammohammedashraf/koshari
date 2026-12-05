package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.settings.LanguageChoice
import com.instinctappsv8.koshari.settings.SettingsStore
import com.instinctappsv8.koshari.settings.ThemeChoice

/**
 * F-125: the first run.
 *
 * Two choices and one button, because those are the two that cannot be discovered later without the
 * app looking wrong: the language and the theme. Everything else lives in Settings.
 *
 * The button is the only way out, and it writes the flag before it returns, so a user who closes the
 * app mid-onboarding sees it again rather than landing in a half-configured app.
 */
@Composable
fun OnboardingScreen(
    settingsStore: SettingsStore,
    onStart: () -> Unit,
    onLanguageChanged: () -> Unit = {},
) {
    val settings by settingsStore.settings.collectAsState()
    val haptics = rememberHaptics(settings)

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text(stringResource(R.string.onboarding_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.onboarding_intro), style = MaterialTheme.typography.bodyLarge)

        Text(stringResource(R.string.onboarding_language), style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                LanguageChoice.SYSTEM to R.string.language_system,
                LanguageChoice.ENGLISH to R.string.language_english,
                LanguageChoice.ARABIC to R.string.language_arabic,
            ).forEach { (value, label) ->
                FilterChip(
                    selected = settings.language == value,
                    onClick = {
                        settingsStore.setLanguage(value)
                        onLanguageChanged()
                    },
                    label = { Text(stringResource(label)) },
                )
            }
        }

        Text(stringResource(R.string.onboarding_theme), style = MaterialTheme.typography.titleMedium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                ThemeChoice.SYSTEM to R.string.theme_system,
                ThemeChoice.LIGHT to R.string.theme_light,
                ThemeChoice.DARK to R.string.theme_dark,
                ThemeChoice.AMOLED to R.string.theme_amoled,
            ).forEach { (value, label) ->
                FilterChip(
                    selected = settings.theme == value,
                    onClick = { settingsStore.setTheme(value) },
                    label = { Text(stringResource(label)) },
                )
            }
        }

        Button(
            onClick = {
                haptics.confirm()
                settingsStore.finishOnboarding()
                onStart()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.onboarding_start))
        }
    }
}
