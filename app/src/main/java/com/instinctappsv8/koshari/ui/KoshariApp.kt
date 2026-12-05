package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SeedDefaultAccount
import com.instinctappsv8.koshari.settings.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The Phase 1 shell: two destinations so far, the account list and the card statements. The full
 * customisable navigation of F-127 comes later; this exists so a second real screen can be reached
 * without inventing navigation the pack has not specified yet.
 *
 * Two gates sit in front of it. A first run shows the onboarding (F-125) until the user finishes it,
 * and Settings (F-120, F-124) opens over the shell rather than as a third destination, so the
 * temporary navigation D-020 keeps stays exactly as it is.
 */
@Composable
fun KoshariApp(
    repo: LedgerRepository,
    defaultCashAccountName: String,
    settingsStore: SettingsStore,
    onLanguageChanged: () -> Unit = {},
    backupService: com.instinctappsv8.koshari.data.BackupService? = null,
    db: com.instinctappsv8.koshari.data.KoshariDatabase? = null,
    appVersion: String = "",
    onDataReplaced: () -> Unit = {},
) {
    val settings by settingsStore.settings.collectAsState()
    val haptics = rememberHaptics(settings)
    var tab by remember { mutableStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var showInsights by remember { mutableStateOf(false) }
    var showEntry by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    var seeded by remember { mutableStateOf(false) }

    // D-019: one cash account on a fresh install, nothing else. Off the main thread, once.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { SeedDefaultAccount(repo)(defaultCashAccountName) }
        seeded = true
    }

    if (!settings.onboardingDone) {
        OnboardingScreen(
            settingsStore = settingsStore,
            onStart = {},
            onLanguageChanged = onLanguageChanged,
        )
        return
    }

    // Insights opens over the shell for the same reason Settings does: D-020 keeps the two
    // destinations until F-127 replaces the navigation, so a report is reached from the account
    // list rather than becoming a third tab.
    if (showInsights) {
        InsightsScreen(repo = repo, onClose = { showInsights = false })
        return
    }

    if (showEntry) {
        EntryScreen(
            repo = repo,
            settingsStore = settingsStore,
            onSaved = { showEntry = false },
            onCancel = { showEntry = false },
        )
        return
    }

    // F-130: backup opens over the shell, the way Settings and Insights do, so the two-item
    // navigation D-020 keeps stays exactly as it is.
    if (showBackup && backupService != null && db != null) {
        BackupScreen(
            service = backupService,
            db = db,
            appVersion = appVersion,
            onClose = { showBackup = false },
            onDataReplaced = onDataReplaced,
        )
        return
    }

    if (showSettings) {
        SettingsScreen(
            settingsStore = settingsStore,
            onClose = { showSettings = false },
            onLanguageChanged = onLanguageChanged,
            onOpenBackup = if (backupService != null && db != null) {
                { showBackup = true }
            } else {
                null
            },
        )
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = {
                        tab = 0
                        haptics.tap()
                    },
                    icon = {},
                    label = { Text(stringResource(R.string.nav_accounts)) },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = {
                        tab = 1
                        haptics.tap()
                    },
                    icon = {},
                    label = { Text(stringResource(R.string.nav_statements)) },
                )
            }
        },
    ) { inner ->
        Box(modifier = Modifier.fillMaxSize().padding(inner)) {
            if (seeded) {
                when (tab) {
                    0 -> AccountsScreen(
                        repo = repo,
                        onOpenSettings = { showSettings = true },
                        onOpenInsights = { showInsights = true },
                        onAddEntry = { showEntry = true },
                    )
                    else -> CardStatementScreen(repo)
                }
            }
        }
    }
}
