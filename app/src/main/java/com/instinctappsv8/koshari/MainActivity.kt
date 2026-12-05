package com.instinctappsv8.koshari

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.data.BackupService
import com.instinctappsv8.koshari.data.openKoshariDatabase
import com.instinctappsv8.koshari.notifications.KoshariNotifications
import com.instinctappsv8.koshari.reminders.DailyReminderScheduler
import com.instinctappsv8.koshari.reminders.WorkManagerReminderQueue
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import com.instinctappsv8.koshari.settings.SettingsLocales
import com.instinctappsv8.koshari.ui.KoshariApp
import com.instinctappsv8.koshari.ui.LocalSettings
import com.instinctappsv8.koshari.ui.theme.KoshariTheme

/**
 * Phase 1 shell: the account list and the card statements, reached from one navigation bar.
 *
 * The database is opened here with the committed migration chain, so an upgraded install migrates
 * rather than throwing. No INTERNET, no cloud backup: the store is the only data source
 * (docs/04-threat-model.md).
 *
 * Settings are read before the first composition, because the theme, the language and the digit rule
 * all decide what that composition draws. On API 32 and below the language is applied to the
 * resources in attachBaseContext, which is why the store is readable from a context rather than
 * from the database.
 */
class MainActivity : ComponentActivity() {

    /**
     * F-128: the notification permission, asked for when it is the reminder that needs it rather
     * than on first launch. The answer is not stored: the system is the record, and asking again
     * once the user has said no is the system's call, not ours.
     */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(SettingsLocales.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsStore = PrefsSettingsStore(applicationContext)
        KoshariNotifications.createChannels(applicationContext)
        val reminderScheduler = DailyReminderScheduler(WorkManagerReminderQueue(applicationContext))
        setContent {
            // F-130: a restore replaces the database file, so the open handle is part of the state
            // and is opened again when the data underneath it changes.
            val db = remember { mutableStateOf(openKoshariDatabase(applicationContext)) }
            val store = remember(db.value) { LedgerStore(db.value) }
            val backupService = remember { BackupService(applicationContext) }
            val appVersion = remember {
                applicationContext.packageManager
                    .getPackageInfo(applicationContext.packageName, 0).versionName ?: ""
            }
            val settings by settingsStore.settings.collectAsState()
            // F-128: the reminder is re-armed whenever the setting changes and on every start, which
            // is also what puts a queued reminder back after a reboot or a fresh install.
            LaunchedEffect(settings.reminderEnabled, settings.reminderHour, settings.reminderMinute) {
                reminderScheduler.apply(settings)
                if (settings.reminderEnabled &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !KoshariNotifications.canPost(applicationContext)
                ) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            CompositionLocalProvider(LocalSettings provides settings) {
                KoshariTheme(settings = settings) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        KoshariApp(
                            repo = store,
                            defaultCashAccountName = getString(R.string.default_cash_account),
                            settingsStore = settingsStore,
                            onLanguageChanged = {
                                SettingsLocales.apply(applicationContext, settings.language)
                                if (SettingsLocales.needsManualRecreate()) recreate()
                            },
                            backupService = backupService,
                            db = db.value,
                            appVersion = appVersion,
                            onDataReplaced = {
                                // The service closed the handle it was given; the file it left is
                                // the new ledger, so it is opened again rather than reused.
                                db.value = openKoshariDatabase(applicationContext)
                            },
                        )
                    }
                }
            }
        }
    }
}
