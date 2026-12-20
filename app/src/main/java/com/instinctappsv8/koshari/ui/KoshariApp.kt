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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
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
/**
 * The screens the shell can open over the main tabs, by name. Names rather than indices, because a
 * saved route survives a rebuild of this file and a reordered list would silently reopen a different
 * screen.
 */
internal object Routes {
    const val SETTINGS = "settings"
    const val INSIGHTS = "insights"
    const val ENTRY = "entry"
    const val BACKUP = "backup"
    const val TRASH = "trash"
    const val BUDGETS = "budgets"
    const val AUTO_BACKUP = "auto-backup"
    const val CATEGORIES = "categories"
    const val SUMMARY = "summary"
    const val TRANSFER = "transfer"
    const val RECONCILE = "reconcile"
    const val PEOPLE = "people"
    const val DEBTS = "debts"
    const val LOANS = "loans"
    const val ALL_TRANSACTIONS = "all-transactions"
}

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
    // Issue 306: every route used to be a plain `remember` flag, so a configuration change dropped
    // the person back to the shell and lost the screen they were on. The routes are one saveable
    // stack now. The last entry is what is drawn, opening pushes and closing pops, which is the
    // order the `if` blocks below already produced by returning early: a screen opened over another
    // (settings, then the summary it opens) comes back when the one above it closes.
    var tab by rememberSaveable { mutableStateOf(0) }
    // A saveable list rather than a saveable `List` value: the state list keeps its own identity
    // across a restore, so a screen's close callback cannot write into a copy that the composition
    // has already replaced.
    val routes = rememberSaveable(
        saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() }),
    ) { mutableStateListOf<String>() }
    fun open(route: String) {
        // A route already on the stack is not pushed twice. The flags this replaces were idempotent,
        // and two taps that land in one frame would otherwise leave an entry that a single close
        // cannot remove, so the screen would stay open after Done.
        if (route !in routes) routes.add(route)
    }

    fun close(route: String) {
        routes.remove(route)
    }

    val showSettings = Routes.SETTINGS in routes
    val showInsights = Routes.INSIGHTS in routes
    val showEntry = Routes.ENTRY in routes
    val showBackup = Routes.BACKUP in routes
    val showTrash = Routes.TRASH in routes
    val showBudgets = Routes.BUDGETS in routes
    val showAutoBackup = Routes.AUTO_BACKUP in routes
    val showCategories = Routes.CATEGORIES in routes
    val showSummary = Routes.SUMMARY in routes
    val showTransfer = Routes.TRANSFER in routes
    val showReconcile = Routes.RECONCILE in routes
    val showPeople = Routes.PEOPLE in routes
    val showDebts = Routes.DEBTS in routes
    val showLoans = Routes.LOANS in routes
    val showAllTransactions = Routes.ALL_TRANSACTIONS in routes

    var editAccountId by rememberSaveable { mutableStateOf<String?>(null) }
    // F-011: which account's transactions are open. A separate route from editing, because the
    // account list's tap already means edit and redefining it would change what F-001 taught.
    var detailAccountId by rememberSaveable { mutableStateOf<String?>(null) }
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
            // The flag is set whether the seed succeeded or failed (issue 302). It gates the entry
            // form, and a gate that stays shut when the seed throws would leave a button that does
            // nothing for the rest of the process. A failed seed leaves the form open against
            // whatever categories the ledger holds, which is what it did before the gate existed.
            try {
                withContext(Dispatchers.IO) { SeedDefaultCategories(repo)(defaultCategoryNames) }
            } finally {
                categoriesSeeded = true
            }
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
        InsightsScreen(repo = repo, onClose = { close(Routes.INSIGHTS) })
        return
    }

    // The entry form is the screen that loads categories, and it loads them once, so it opens only
    // after the category seed has landed (issue 302). The account list no longer waits for them.
    if (showEntry && categoriesSeeded) {
        EntryScreen(
            repo = repo,
            settingsStore = settingsStore,
            onSaved = { close(Routes.ENTRY) },
            onCancel = { close(Routes.ENTRY) },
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
            onSaved = { close(Routes.TRANSFER); dataVersion++ },
            onCancel = { close(Routes.TRANSFER) },
        )
        return
    }

    if (showLoans) {
        LoansScreen(repo = repo, onClose = { close(Routes.LOANS) })
        return
    }

    if (showDebts) {
        DebtsScreen(
            repo = repo,
            onClose = { close(Routes.DEBTS) },
            onOpenLoans = { open(Routes.LOANS) },
        )
        return
    }

    if (showPeople) {
        PeopleScreen(repo = repo, onClose = { close(Routes.PEOPLE) })
        return
    }

    if (showReconcile) {
        ReconcileScreen(
            repo = repo,
            onSaved = { close(Routes.RECONCILE); dataVersion++ },
            onCancel = { close(Routes.RECONCILE) },
        )
        return
    }

    if (showAllTransactions) {
        AllTransactionsScreen(
            repo = repo,
            onClose = { close(Routes.ALL_TRANSACTIONS) },
            // A row opens the account it moved, which is where a transaction is edited (F-026).
            onOpenAccount = {
                close(Routes.ALL_TRANSACTIONS)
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
            onClose = { close(Routes.BACKUP) },
        )
        return
    }

    if (showAutoBackup) {
        AutoBackupScreen(settingsStore = settingsStore, onClose = { close(Routes.AUTO_BACKUP) })
        return
    }

    if (showBudgets) {
        BudgetsScreen(repo = repo, onClose = { close(Routes.BUDGETS) })
        return
    }

    if (showCategories) {
        CategoriesScreen(repo = repo, onClose = { close(Routes.CATEGORIES) })
        return
    }

    if (showSummary) {
        SummaryScreen(repo = repo, onClose = { close(Routes.SUMMARY) })
        return
    }

    if (showTrash) {
        TrashScreen(
            repo = repo,
            onClose = { close(Routes.TRASH) },
        )
        return
    }

    if (showSettings) {
        SettingsScreen(
            settingsStore = settingsStore,
            onClose = { close(Routes.SETTINGS) },
            onLanguageChanged = onLanguageChanged,
            onOpenBackup = if (backupService != null && db != null) {
                { open(Routes.BACKUP) }
            } else {
                null
            },
            onOpenTrash = { open(Routes.TRASH) },
            onOpenBudgets = { open(Routes.BUDGETS) },
            onOpenAutoBackup = { open(Routes.AUTO_BACKUP) },
            onOpenCategories = { open(Routes.CATEGORIES) },
            onOpenSummary = { open(Routes.SUMMARY) },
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
            // The account list waits only on the account seed (issue 302). It does not need the
            // categories, and waiting for them held a blank screen over the first run until the
            // category seed landed after onboarding: the list draws as soon as the app has an
            // account. The screens that do need categories keep their gate below.
            if (seeded) {
                when (tab) {
                    0 -> AccountsScreen(
                        repo = repo,
                        onOpenSettings = { open(Routes.SETTINGS) },
                        onOpenInsights = { open(Routes.INSIGHTS) },
                        onAddEntry = { open(Routes.ENTRY) },
                        onTransfer = { open(Routes.TRANSFER) },
                        onReconcile = { open(Routes.RECONCILE) },
                        onOpenPeople = { open(Routes.PEOPLE) },
                        onOpenDebts = { open(Routes.DEBTS) },
                        onOpenTransactions = { open(Routes.ALL_TRANSACTIONS) },
                        onEditAccount = { editAccountId = it },
                        refreshKey = dataVersion,
                    )
                    else -> CardStatementScreen(repo)
                }
            }
        }
    }
}
