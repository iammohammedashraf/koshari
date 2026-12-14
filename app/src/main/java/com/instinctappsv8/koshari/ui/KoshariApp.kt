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
import com.instinctappsv8.koshari.domain.PurgeExpiredTrash
import com.instinctappsv8.koshari.domain.SeedDefaultAccount
import com.instinctappsv8.koshari.domain.SeedDefaultCategories
import com.instinctappsv8.koshari.settings.SettingsStore
import android.util.Log
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * D-048 (F-026): sweeps the trash at launch, and again whenever the store it reads is replaced.
 *
 * The key is [repo] rather than `Unit` because a restore or an undo installs a different store: the
 * restored ledger arrives with its own trash rows, and a sweep keyed to the composition would let a
 * restored entry that is already past its purge date sit in the store, and in the next export,
 * until the app was started again.
 *
 * Nothing on this path may take the app down: a sweep that cannot finish leaves the entries where
 * they are, and the next start, the next adopted ledger, or the Trash screen sweeps again.
 *
 * It is not swallowed either. [PurgeExpiredTrash] rethrows when an entry is past its window and is
 * still in the store after a failed removal, and the shell hands that to [onFailure] so the reason
 * is recorded instead of the launch path looking the same whether the sweep ran or not. The default
 * is a no-op so a caller that has nowhere to report can still use it.
 */
/**
 * The sweep itself, so the two things it does with a failure can be told apart by a test: an
 * ordinary failure is reported to [onFailure] and the sweep stops there, while a cancellation is
 * rethrown, because the screen or the store going away is the composition ending and not a failed
 * sweep. Inside the composable the difference is invisible to a caller, since a cancelled effect
 * ends either way; here it is an exception that either comes out or does not.
 */
internal suspend fun sweepExpiredTrash(repo: LedgerRepository, onFailure: (Throwable) -> Unit) {
    try {
        withContext(Dispatchers.IO) { PurgeExpiredTrash(repo)(Instant.now()) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failed: Throwable) {
        onFailure(failed)
    }
}

@Composable
fun PurgeExpiredTrashOnLaunch(repo: LedgerRepository, onFailure: (Throwable) -> Unit = {}) {
    LaunchedEffect(repo) { sweepExpiredTrash(repo, onFailure) }
}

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
    defaultCategoryNames: (com.instinctappsv8.koshari.domain.DefaultCategory) -> String,
    settingsStore: SettingsStore,
    onLanguageChanged: () -> Unit = {},
    backupService: com.instinctappsv8.koshari.data.BackupService? = null,
    db: com.instinctappsv8.koshari.data.KoshariDatabase? = null,
    appVersion: String = "",
) {
    val settings by settingsStore.settings.collectAsState()
    val haptics = rememberHaptics(settings)
    var tab by remember { mutableStateOf(0) }
    var showSettings by remember { mutableStateOf(false) }
    var showInsights by remember { mutableStateOf(false) }
    var showEntry by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }
    var showBudgets by remember { mutableStateOf(false) }
    // F-040: the category tree, reached from settings for the same reason budgets are.
    var showCategories by remember { mutableStateOf(false) }
    // F-102: the period summary.
    var showSummary by remember { mutableStateOf(false) }
    var showTransfer by remember { mutableStateOf(false) }
    var showReconcile by remember { mutableStateOf(false) }
    var showPeople by remember { mutableStateOf(false) }
    var showDebts by remember { mutableStateOf(false) }
    // F-029: every transaction across every account, opened over the shell like the other forms.
    var showAllTransactions by remember { mutableStateOf(false) }
    var editAccountId by remember { mutableStateOf<String?>(null) }
    // F-011: which account's transactions are open. A separate route from editing, because the
    // account list's tap already means edit and redefining it would change what F-001 taught.
    var detailAccountId by remember { mutableStateOf<String?>(null) }
    // Bumped when a form that wrote something closes, so the account list re-reads the ledger.
    var dataVersion by remember { mutableStateOf(0) }
    var seeded by remember { mutableStateOf(false) }
    var categoriesSeeded by remember { mutableStateOf(false) }

    // D-019: one cash account on a fresh install, nothing else. Off the main thread, once.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { SeedDefaultAccount(repo)(defaultCashAccountName) }
        seeded = true
    }

    // D-048: the 90-day window is a rule about what the app keeps, not only about what the Trash
    // screen draws. Purged at every start as well, so an entry past its window cannot sit in the
    // store, or in a backup of it, for as long as nobody happens to open the trash.
    // A failed launch sweep is the one path where an entry past its window can sit in the store and
    // in the next export, so the reason is logged rather than dropped. The user is not interrupted
    // at start for it: the entries are still listed in the Trash screen, which reports its own
    // failed sweep on the page, and the next start or the next adopted ledger sweeps again.
    PurgeExpiredTrashOnLaunch(repo) { failed ->
        Log.w("KoshariApp", "the launch trash sweep did not finish; expired entries stay in the trash", failed)
    }

    // D-037: the default category set, seeded after onboarding finishes so the names are in the
    // language the user chose there. Seeding before it would fix the names in the language the app
    // happened to start in, and the seed never runs again, so an Arabic first run that began in
    // English would keep English category names for good.
    LaunchedEffect(settings.onboardingDone) {
        if (settings.onboardingDone) {
            withContext(Dispatchers.IO) { SeedDefaultCategories(repo)(defaultCategoryNames) }
            categoriesSeeded = true
        }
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
    // F-022, F-009 and F-001's edit: three forms that write, opened over the shell the same way
    // Settings and Backup are, so D-020's navigation stays exactly as it is.
    if (showTransfer) {
        TransferScreen(
            repo = repo,
            onSaved = { showTransfer = false; dataVersion++ },
            onCancel = { showTransfer = false },
        )
        return
    }

    if (showDebts) {
        DebtsScreen(repo = repo, onClose = { showDebts = false })
        return
    }

    if (showPeople) {
        PeopleScreen(repo = repo, onClose = { showPeople = false })
        return
    }

    if (showReconcile) {
        ReconcileScreen(
            repo = repo,
            onSaved = { showReconcile = false; dataVersion++ },
            onCancel = { showReconcile = false },
        )
        return
    }

    if (showAllTransactions) {
        AllTransactionsScreen(
            repo = repo,
            onClose = { showAllTransactions = false },
            // A row opens the account it moved, which is where a transaction is edited (F-026).
            onOpenAccount = {
                showAllTransactions = false
                detailAccountId = it
            },
            refreshKey = dataVersion,
        )
        return
    }

    val openDetail = detailAccountId
    if (openDetail != null) {
        AccountDetailScreen(
            repo = repo,
            accountId = openDetail,
            onClose = { detailAccountId = null },
            refreshKey = dataVersion,
        )
        return
    }

    val editing = editAccountId
    if (editing != null) {
        EditAccountScreen(
            repo = repo,
            accountId = editing,
            onSaved = { editAccountId = null; dataVersion++ },
            onCancel = { editAccountId = null },
            onViewTransactions = { detailAccountId = editing; editAccountId = null },
        )
        return
    }

    if (showBackup && backupService != null && db != null) {
        BackupScreen(
            service = backupService,
            db = db,
            appVersion = appVersion,
            onClose = { showBackup = false },
        )
        return
    }

    if (showBudgets) {
        BudgetsScreen(repo = repo, onClose = { showBudgets = false })
        return
    }

    if (showCategories) {
        CategoriesScreen(repo = repo, onClose = { showCategories = false })
        return
    }

    if (showSummary) {
        SummaryScreen(repo = repo, onClose = { showSummary = false })
        return
    }

    if (showTrash) {
        TrashScreen(
            repo = repo,
            onClose = { showTrash = false },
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
            onOpenTrash = { showTrash = true },
            onOpenBudgets = { showBudgets = true },
            onOpenCategories = { showCategories = true },
            onOpenSummary = { showSummary = true },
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
            // Both seeds, not just the account one: a form that loads categories once would capture
            // an empty set if it opened while the category seed was still running.
            if (seeded && categoriesSeeded) {
                when (tab) {
                    0 -> AccountsScreen(
                        repo = repo,
                        onOpenSettings = { showSettings = true },
                        onOpenInsights = { showInsights = true },
                        onAddEntry = { showEntry = true },
                        onTransfer = { showTransfer = true },
                        onReconcile = { showReconcile = true },
                        onOpenPeople = { showPeople = true },
                        onOpenDebts = { showDebts = true },
                        onOpenTransactions = { showAllTransactions = true },
                        onEditAccount = { editAccountId = it },
                        refreshKey = dataVersion,
                    )
                    else -> CardStatementScreen(repo)
                }
            }
        }
    }
}
