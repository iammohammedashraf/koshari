package com.instinctappsv8.koshari.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.BackupService
import com.instinctappsv8.koshari.data.KoshariBackup
import com.instinctappsv8.koshari.data.KoshariDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-130: back up and restore, from one screen that says what it will do before it does it.
 *
 * A backup can be complete or selective, in clear or encrypted. The ledger is never optional, so the
 * screen says so rather than offering a choice that would produce a file that cannot be restored.
 *
 * A restore is the one action here that can replace a ledger, so it is deliberately two-step: the
 * file is restored and the previous data is kept, and the screen then offers to keep the new data or
 * to put the old data back. Nothing is deleted until the user chooses, and a second restore is not
 * offered until that choice is made, because it would overwrite the ledger being kept.
 *
 * The passphrase is asked for on the way out, and on the way in only when the file turns out to be
 * encrypted: the container says whether it is, so a clear backup restores without a prompt.
 *
 * The work runs off the main thread, and a failure is reported with the container's own message
 * rather than a generic one, because "wrong passphrase" and "this file is from a newer app" need
 * different answers from the user.
 */
@Composable
fun BackupScreen(
    service: BackupService,
    db: KoshariDatabase,
    appVersion: String,
    onClose: () -> Unit,
    /**
     * How the screen gets the file to restore from. The real screen launches the system document
     * picker; a test hands this a function that answers at once, because a Compose test cannot
     * deliver a picker result, and the path from the picker through the passphrase prompt to the
     * restore had no test at all while the screen owned the launcher (issue 118, items 65 and 66).
     */
    pickRestoreFile: (((Uri?) -> Unit) -> Unit)? = null,
    /**
     * Whether an operation is running, as state the caller holds (issue 371). The screen used to own
     * this, which made every guard that depends on it untestable: no test could hold a restore or an
     * undo open and assert what the controls do while it runs, so the guards could be removed by the
     * next refactor with nothing noticing. A test now passes its own state, holds it, and reads every
     * control's enabled state.
     */
    busyState: MutableState<Boolean> = remember { mutableStateOf(false) },
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var groups by remember { mutableStateOf(KoshariBackup.Group.ALL) }
    var askingPassphrase by remember { mutableStateOf(false) }
    var askingRestorePassphrase by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    var passphrase by remember { mutableStateOf("") }
    // F-130: what the export waiting on the picker is meant to be. The shape is saved state and the
    // passphrase is not, so a recreated screen still knows an encrypted backup was asked for and no
    // longer has the passphrase: the export is refused rather than written in clear.
    val exportShape = rememberExportShape()
    var busy by busyState
    var message by remember { mutableStateOf<String?>(null) }
    // Whether a restore is waiting to be kept or undone is a question for the disk, so the screen
    // starts by assuming there is nothing to undo and asks once, off the main thread.
    var canUndo by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { canUndo = withContext(Dispatchers.IO) { service.canUndo() } }

    /**
     * What the app does after a call that closed the database handle.
     *
     * The handle is closed before the files move, so when the call fails the ledger underneath it
     * can still be part way through a transition. Recovery is run here, in this process, for the
     * same reason the next start runs it: reopening a ledger that the next start would replace
     * loses whatever was written into it. Null means the database is usable again; otherwise this
     * is the reason it is not, and the screen says so instead of reopening.
     */
    suspend fun reopenAfterTransition(): String? = withContext(NonCancellable) {
        if (!service.takeDatabaseClosed()) return@withContext null
        val finished = runCatching {
            withContext(Dispatchers.IO) { service.recoverInterruptedRestore() }
        }
        val failure = finished.exceptionOrNull()
        if (failure != null) return@withContext failure.message ?: ""
        // The handle itself is reopened by the shell, which watches the process-wide count of
        // transitions: that watch is also what survives an activity recreated mid-restore.
        canUndo = withContext(Dispatchers.IO) { service.canUndo() }
        null
    }

    val createBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        // The decision is taken before anything is cleared, and it is the only thing that can start a
        // write: no recorded intent, or an encrypted one without its passphrase, writes nothing.
        onExportPicked(
            uri = uri,
            shape = ExportShape.ofKey(exportShape.value.ifEmpty { null }),
            passphrase = passphrase,
            write = { target, phrase ->
                busy = true
                scope.launch {
                    message = try {
                        withContext(Dispatchers.IO) {
                            service.export(db, target, appVersion, phrase, groups)
                        }
                        context.getString(R.string.backup_saved)
                    } catch (e: Exception) {
                        context.getString(R.string.backup_failed, e.message ?: "")
                    }
                    busy = false
                }
            },
            abort = { messageRes -> message = context.getString(messageRes) },
        )
        exportShape.value = ""
        passphrase = ""
    }

    /**
     * One restore attempt.
     *
     * The service closes the database handle it is given just before it swaps the files, so the app
     * has to reopen it whenever that happened, on the failure path as much as the success one. The
     * reopen runs outside cancellation, because leaving the screen while a restore is in flight must
     * not leave the app holding a closed database.
     */
    fun restoreFrom(uri: Uri, phrase: CharArray?) {
        busy = true
        scope.launch {
            var text: String? = null
            try {
                withContext(Dispatchers.IO) { service.restore(db, uri, phrase) }
                text = context.getString(R.string.backup_restored)
            } catch (e: KoshariBackup.BackupException) {
                if (e.passphraseRequired) {
                    // The file is encrypted and nothing was typed: ask, then try the same file again.
                    pendingRestore = uri
                    askingRestorePassphrase = true
                } else {
                    text = context.getString(R.string.backup_failed, e.message ?: "")
                }
            } catch (e: Exception) {
                text = context.getString(R.string.backup_failed, e.message ?: "")
            } finally {
                val notReopened = reopenAfterTransition()
                if (notReopened != null) text = context.getString(R.string.backup_failed, notReopened)
            }
            message = text
            passphrase = ""
            busy = false
        }
    }

    fun undo() {
        busy = true
        scope.launch {
            var text: String? = null
            try {
                withContext(Dispatchers.IO) { service.undoLastRestore(db) }
                text = context.getString(R.string.backup_undone)
            } catch (e: Exception) {
                text = context.getString(R.string.backup_failed, e.message ?: "")
            } finally {
                val notReopened = reopenAfterTransition()
                if (notReopened != null) text = context.getString(R.string.backup_failed, notReopened)
            }
            message = text
            busy = false
        }
    }

    fun confirm() {
        busy = true
        scope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    service.confirmRestore()
                    canUndo = service.canUndo()
                }
                context.getString(R.string.backup_confirmed)
            } catch (e: Exception) {
                context.getString(R.string.backup_failed, e.message ?: "")
            }
            busy = false
        }
    }

    fun onRestorePicked(uri: Uri?) {
        if (uri == null) return
        passphrase = ""
        restoreFrom(uri, null)
    }

    val openBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> onRestorePicked(uri) }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.backup_title), style = MaterialTheme.typography.headlineSmall)
            // Closing while a restore or an undo is running takes the user away from the only
            // place that will tell them how it ended, so the button follows the same guard as every
            // other control here (issue 118, item 24).
            TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.backup_close)) }
        }

        Text(stringResource(R.string.backup_explain), style = MaterialTheme.typography.bodyMedium)

        Text(stringResource(R.string.backup_groups_title), style = MaterialTheme.typography.titleSmall)
        // The ledger is not a choice, and saying so is the honest version of a screen that otherwise
        // looks like it lets the user leave their transactions out.
        Text(stringResource(R.string.backup_group_ledger), style = MaterialTheme.typography.bodyMedium)
        GroupRow(
            label = stringResource(R.string.backup_group_debts),
            checked = groups.contains(KoshariBackup.Group.DEBTS),
        ) { on -> groups = toggle(groups, KoshariBackup.Group.DEBTS, on) }
        GroupRow(
            label = stringResource(R.string.backup_group_plans),
            checked = groups.contains(KoshariBackup.Group.PLANS),
        ) { on -> groups = toggle(groups, KoshariBackup.Group.PLANS, on) }
        GroupRow(
            label = stringResource(R.string.backup_group_expected),
            checked = groups.contains(KoshariBackup.Group.EXPECTED_INCOME),
        ) { on -> groups = toggle(groups, KoshariBackup.Group.EXPECTED_INCOME, on) }
        GroupRow(
            label = stringResource(R.string.backup_group_trash),
            checked = groups.contains(KoshariBackup.Group.TRASH),
        ) { on -> groups = toggle(groups, KoshariBackup.Group.TRASH, on) }
        GroupRow(
            label = stringResource(R.string.backup_group_statements),
            checked = groups.contains(KoshariBackup.Group.STATEMENTS),
        ) { on -> groups = toggle(groups, KoshariBackup.Group.STATEMENTS, on) }
        // D-049: budgets are a group of their own rather than part of the ledger, so a copy the user
        // asks to leave them out of is a copy that carries no budget, not one that silently drops it.
        GroupRow(
            label = stringResource(R.string.backup_group_budgets),
            checked = groups.contains(KoshariBackup.Group.BUDGETS),
        ) { on -> groups = toggle(groups, KoshariBackup.Group.BUDGETS, on) }

        Button(
            enabled = !busy,
            onClick = { passphrase = ""; askingPassphrase = true },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.backup_save)) }

        Button(
            // A restore replaces the ledger and keeps the one it replaced. A second one would
            // overwrite that kept copy, so the user decides about the first restore before starting
            // another.
            enabled = !busy && !canUndo,
            onClick = {
                val pick = pickRestoreFile
                if (pick != null) {
                    pick { uri -> onRestorePicked(uri) }
                } else {
                    openBackup.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.backup_restore)) }

        if (canUndo) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = { undo() }) {
                    Text(stringResource(R.string.backup_undo))
                }
                TextButton(enabled = !busy, onClick = { confirm() }) {
                    Text(stringResource(R.string.backup_confirm))
                }
            }
        }

        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }

    if (askingPassphrase) {
        AlertDialog(
            onDismissRequest = { askingPassphrase = false; passphrase = "" },
            title = { Text(stringResource(R.string.backup_passphrase_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.backup_passphrase_explain),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.backup_passphrase)) },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    // Encryption is optional in the container, so the screen offers the clear file
                    // too, and says plainly what leaving the passphrase out means.
                    Text(
                        stringResource(R.string.backup_unencrypted_note),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(
                        onClick = {
                            askingPassphrase = false
                            passphrase = ""
                            exportShape.value = ExportShape.CLEAR.key
                            createBackup.launch("koshari-backup.json")
                        },
                    ) { Text(stringResource(R.string.backup_save_unencrypted)) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = passphrase.isNotEmpty(),
                    onClick = {
                        askingPassphrase = false
                        exportShape.value = ExportShape.ENCRYPTED.key
                        createBackup.launch("koshari-backup.json")
                    },
                ) { Text(stringResource(R.string.backup_save)) }
            },
            dismissButton = {
                TextButton(onClick = { askingPassphrase = false; passphrase = "" }) {
                    Text(stringResource(R.string.backup_cancel))
                }
            },
        )
    }

    if (askingRestorePassphrase) {
        AlertDialog(
            onDismissRequest = {
                askingRestorePassphrase = false
                pendingRestore = null
                passphrase = ""
            },
            title = { Text(stringResource(R.string.backup_restore_passphrase_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.backup_restore_passphrase_explain),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.backup_passphrase)) },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = passphrase.isNotEmpty(),
                    onClick = {
                        val uri = pendingRestore
                        askingRestorePassphrase = false
                        pendingRestore = null
                        if (uri != null) restoreFrom(uri, passphrase.toCharArray())
                    },
                ) { Text(stringResource(R.string.backup_restore)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        askingRestorePassphrase = false
                        pendingRestore = null
                        passphrase = ""
                    },
                ) { Text(stringResource(R.string.backup_cancel)) }
            },
        )
    }
}

@Composable
private fun GroupRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onToggle),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun toggle(
    groups: Set<KoshariBackup.Group>,
    group: KoshariBackup.Group,
    on: Boolean,
): Set<KoshariBackup.Group> = if (on) groups + group else groups - group
