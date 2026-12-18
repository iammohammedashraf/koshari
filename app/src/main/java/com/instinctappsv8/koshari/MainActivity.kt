package com.instinctappsv8.koshari

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.util.Log
import android.os.Looper
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.data.BackupService
import com.instinctappsv8.koshari.data.openKoshariDatabase
import com.instinctappsv8.koshari.domain.SeedDefaultAccount
import com.instinctappsv8.koshari.notifications.KoshariNotifications
import com.instinctappsv8.koshari.reminders.DailyReminderScheduler
import com.instinctappsv8.koshari.ui.DefaultCategoryNames
import com.instinctappsv8.koshari.reminders.WorkManagerReminderQueue
import com.instinctappsv8.koshari.settings.PrefsSettingsStore
import com.instinctappsv8.koshari.settings.ScreenshotProtection
import com.instinctappsv8.koshari.settings.SettingsLocales
import com.instinctappsv8.koshari.ui.KoshariApp
import com.instinctappsv8.koshari.ui.LocalSettings
import com.instinctappsv8.koshari.ui.SystemBarSurface
import com.instinctappsv8.koshari.ui.theme.KoshariTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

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
/**
 * How long the default account seed may hold the first frame. Two seconds is far longer than the
 * seed needs — one small read and, on a fresh install, one insert — and short enough that a wedged
 * database cannot leave the app on a blank screen.
 */
private const val SEED_TIMEOUT_MILLIS = 2_000L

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
        // F-130: a restore or undo that a killed process left part way through is finished here,
        // before anything opens the database, so the app never starts on a half-replaced or missing
        // ledger. It throws rather than letting the app open an empty one if the state cannot be
        // reconciled, because an empty ledger written over the bytes that are left loses them.
        // The work runs on a worker thread because a legacy import inside it does database work
        // Room refuses on the main thread; the main thread waits for it, because nothing may open
        // the database before the ledger is reconciled.
        //
        // Known and deferred (issue #115, recorded 2026-12-06): that wait still blocks onCreate, so
        // a slow legacy import delays the first frame and, on very slow storage, could reach an ANR.
        // It is a responsiveness gap, not a data-loss one: the ledger is reconciled before anything
        // opens it. The fix is a startup state that composes a recovering screen and opens the
        // database only once recovery has finished, which needs its own strings in both locales.
        var recoveryFailure: Throwable? = null
        val recovery = Thread {
            try {
                BackupService(applicationContext).recoverInterruptedRestore()
            } catch (t: Throwable) {
                recoveryFailure = t
            }
        }
        recovery.start()
        recovery.join()
        recoveryFailure?.let { throw it }
        val settingsStore = PrefsSettingsStore(applicationContext)
        // F-131: applied before the first composition, not only from the effect inside it. The
        // effect covers a later change; this covers the first frame, so there is no moment where the
        // window is drawn without the flag while the store has not emitted yet.
        ScreenshotProtection.applyTo(window, settingsStore.settings.value.screenshotProtection)
        KoshariNotifications.createChannels(applicationContext)
        val reminderScheduler = DailyReminderScheduler(WorkManagerReminderQueue(applicationContext))
        setContent {
            // F-130: a restore replaces the database file, so the open handle is part of the state
            // and is opened again when the data underneath it changes.
            val db = remember {
                val opened = openKoshariDatabase(applicationContext)
                // Issue 302: the default account is created before the shell composes, so the first
                // screen a person sees already has it. It used to run in a coroutine started by the
                // first composition, which meant the shell could draw before the account existed and
                // the benchmark journey raced it: the frame-timing lane failed twice waiting 20
                // seconds for an account the app had not written yet, while the same journey passed
                // minutes later on the same device once the seed had landed.
                //
                // The cost is one small read per launch and one insert on a fresh install, paid
                // before the first frame rather than inside the composition that draws the list.
                runCatching {
                    runBlocking(Dispatchers.IO) {
                        withTimeout(SEED_TIMEOUT_MILLIS) {
                            SeedDefaultAccount(LedgerStore(opened))(getString(R.string.default_cash_account))
                        }
                    }
                }.onFailure { failed ->
                    // Bounded on purpose. A seed that throws or outruns its bound must not take the
                    // launch with it: the shell seeds again on its own first composition, which is
                    // idempotent, so a failure here degrades to exactly the behaviour this change
                    // replaces — the account appears a moment later — rather than to a blank screen
                    // or a crash.
                    Log.w("MainActivity", "the default account seed did not finish before the first frame", failed)
                }
                mutableStateOf(opened)
            }
            // F-130: a restore or an undo replaces the file under this handle, and it can finish after
            // the composition that started it is gone: an activity recreated during a restore gets a
            // composition whose handle was opened on the ledger that was just replaced. The count is
            // process-wide, so the composition that survives the recreation reopens instead.
            DisposableEffect(Unit) {
                val main = Handler(Looper.getMainLooper())
                var openedAt = BackupService.transitions
                val listener: (Long) -> Unit = { count ->
                    // The transition runs on a background thread; the handle is swapped on the main
                    // one, so the app never draws through a database it is closing.
                    main.post {
                        if (count != openedAt) {
                            val replaced = db.value
                            db.value = openKoshariDatabase(applicationContext)
                            openedAt = count
                            // The old handle is closed after the new one is open, so the app never
                            // holds a closed database while it draws.
                            BackupService.closeQuietly(replaced)
                        }
                    }
                }
                BackupService.addTransitionListener(listener)
                onDispose { BackupService.removeTransitionListener(listener) }
            }
            val store = remember(db.value) { LedgerStore(db.value) }
            val backupService = remember { BackupService(applicationContext) }
            val appVersion = remember {
                applicationContext.packageManager
                    .getPackageInfo(applicationContext.packageName, 0).versionName ?: ""
            }
            val settings by settingsStore.settings.collectAsState()
            // F-131: one switch, one flag. FLAG_SECURE is what the platform offers for screenshots,
            // screen recording and the recent-apps preview together, so the three are one control
            // rather than three mechanisms that could disagree. It is applied here rather than in a
            // screen because it belongs to the window, and it is re-applied whenever the setting
            // changes so turning it off takes effect without a restart.
            LaunchedEffect(settings.screenshotProtection) {
                ScreenshotProtection.applyTo(window, settings.screenshotProtection)
            }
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
                    // Issue 121 item 53: the surface keeps every screen, shell and route alike,
                    // inside the system bars. See SystemBarSurface.
                    SystemBarSurface {
                        KoshariApp(
                            repo = store,
                            defaultCashAccountName = getString(R.string.default_cash_account),
                            defaultCategoryNames = DefaultCategoryNames.resolver(this@MainActivity),
                            settingsStore = settingsStore,
                            onLanguageChanged = {
                                SettingsLocales.apply(applicationContext, settings.language)
                                if (SettingsLocales.needsManualRecreate()) recreate()
                            },
                            backupService = backupService,
                            db = db.value,
                            appVersion = appVersion,
                        )
                    }
                }
            }
        }
    }
}
