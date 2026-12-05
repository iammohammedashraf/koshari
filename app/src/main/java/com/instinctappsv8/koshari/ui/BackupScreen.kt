package com.instinctappsv8.koshari.ui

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
 * to put the old data back. Nothing is deleted until the user chooses.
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
    onDataReplaced: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var groups by remember { mutableStateOf(KoshariBackup.Group.ALL) }
    var askingPassphrase by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var canUndo by remember { mutableStateOf(service.canUndo()) }

    val createBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val phrase = passphrase.takeIf { it.isNotEmpty() }?.toCharArray()
        busy = true
        scope.launch {
            message = try {
                withContext(Dispatchers.IO) { service.export(db, uri, appVersion, phrase, groups) }
                context.getString(R.string.backup_saved)
            } catch (e: Exception) {
                context.getString(R.string.backup_failed, e.message ?: "")
            }
            passphrase = ""
            busy = false
        }
    }

    val openBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    service.restore(db, uri, passphrase.takeIf { it.isNotEmpty() }?.toCharArray())
                }
                canUndo = service.canUndo()
                onDataReplaced()
                context.getString(R.string.backup_restored)
            } catch (e: Exception) {
                context.getString(R.string.backup_failed, e.message ?: "")
            }
            passphrase = ""
            busy = false
        }
    }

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
            TextButton(onClick = onClose) { Text(stringResource(R.string.backup_close)) }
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

        Button(
            enabled = !busy,
            onClick = { passphrase = ""; askingPassphrase = true },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.backup_save)) }

        Button(
            enabled = !busy,
            onClick = {
                passphrase = ""
                openBackup.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.backup_restore)) }

        if (canUndo) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            message = try {
                                withContext(Dispatchers.IO) { service.undoLastRestore(db) }
                                canUndo = service.canUndo()
                                onDataReplaced()
                                context.getString(R.string.backup_undone)
                            } catch (e: Exception) {
                                context.getString(R.string.backup_failed, e.message ?: "")
                            }
                            busy = false
                        }
                    },
                ) { Text(stringResource(R.string.backup_undo)) }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        service.confirmRestore()
                        canUndo = service.canUndo()
                        message = context.getString(R.string.backup_confirmed)
                    },
                ) { Text(stringResource(R.string.backup_confirm)) }
            }
        }

        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }

    if (askingPassphrase) {
        AlertDialog(
            onDismissRequest = { askingPassphrase = false },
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
                }
            },
            confirmButton = {
                TextButton(
                    enabled = passphrase.isNotEmpty(),
                    onClick = {
                        askingPassphrase = false
                        createBackup.launch("koshari-backup.json")
                    },
                ) { Text(stringResource(R.string.backup_save)) }
            },
            dismissButton = {
                TextButton(onClick = { askingPassphrase = false }) {
                    Text(stringResource(R.string.backup_cancel))
                }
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
