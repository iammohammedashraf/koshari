package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * F-001's edit half: rename an account, or archive it and bring it back.
 *
 * Archive is here rather than nowhere: the engine has had it since the account slice, and until this
 * screen there was no action anywhere that used it. Archiving replaces delete, so the screen says
 * that the account and its history stay, and that it leaves the list.
 *
 * What the screen does not offer, deliberately: colour and order. Both are F-001 gaps outside
 * D-025's Slice 1, and a control that looks like it does something is worse than one that is absent.
 */
@Composable
fun EditAccountScreen(
    repo: LedgerRepository,
    accountId: String,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
) {
    var account by remember { mutableStateOf<Account?>(null) }
    var name by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf<List<EditAccountError>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(accountId) {
        val loaded = withContext(Dispatchers.IO) { repo.load().accounts[accountId] }
        account = loaded
        name = loaded?.name ?: ""
    }

    Column(
        modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.edit_account_title), style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.edit_account_name)) },
            singleLine = true,
        )

        if (refused.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                refused.forEach { error ->
                    Text(stringResource(editAccountErrorText(error)), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !busy && account != null,
                onClick = {
                    busy = true
                    val errors = withContextBlocking { EditAccountFlow.rename(repo, accountId, name) }
                    busy = false
                    if (errors.isEmpty()) onSaved() else refused = errors
                },
            ) { Text(stringResource(R.string.entry_save)) }
            TextButton(onClick = onCancel) { Text(stringResource(R.string.settle_cancel)) }
        }

        val current = account
        if (current != null) {
            Text(
                stringResource(
                    if (current.archived) R.string.edit_account_archived_note else R.string.edit_account_archive_note,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(
                enabled = !busy,
                onClick = {
                    busy = true
                    val errors = withContextBlocking { EditAccountFlow.setArchived(repo, accountId, !current.archived) }
                    busy = false
                    if (errors.isEmpty()) {
                        account = withContextBlocking { repo.load().accounts[accountId] }
                    } else {
                        refused = errors
                    }
                },
            ) {
                Text(
                    stringResource(
                        if (current.archived) R.string.edit_account_restore else R.string.edit_account_archive,
                    ),
                )
            }
        }
    }
}

/**
 * The account writes are short and the screen is the only caller, so they run on a worker thread and
 * wait: Room refuses them on the main thread, and a callback-per-tap state machine would be more
 * machinery than two writes need.
 */
private fun <T> withContextBlocking(block: () -> T): T {
    var result: Result<T>? = null
    val worker = Thread { result = runCatching(block) }
    worker.start()
    worker.join()
    return result!!.getOrThrow()
}

internal fun editAccountErrorText(error: EditAccountError): Int = when (error) {
    EditAccountError.NAME_BLANK -> R.string.edit_account_err_blank
    EditAccountError.NAME_TOO_LONG -> R.string.edit_account_err_long
    EditAccountError.BOUND_TO_DEBT -> R.string.edit_account_err_bound
}
