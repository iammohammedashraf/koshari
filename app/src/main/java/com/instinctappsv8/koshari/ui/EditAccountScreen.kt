package com.instinctappsv8.koshari.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    // F-011: the account's transactions. Null when the caller has nowhere to send the user, so the
    // control is absent rather than present and dead.
    onViewTransactions: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf<Account?>(null) }
    var name by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf<List<EditAccountError>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var storageFailed by remember { mutableStateOf(false) }

    // Item 25: system Back does what Cancel does, and does nothing while a save is in flight.
    // The handler stays ENABLED and swallows the press instead of being disabled: a disabled
    // callback is skipped and the press reaches the host, which closes the screen mid-write.
    BackHandler { if (!busy) onCancel() }

    LaunchedEffect(accountId) {
        try {
            val loaded = withContext(Dispatchers.IO) { repo.load().accounts[accountId] }
            account = loaded
            name = loaded?.name ?: ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            storageFailed = true
        }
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

        if (storageFailed) {
            Text(stringResource(R.string.edit_account_err_storage), style = MaterialTheme.typography.bodyMedium)
        }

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
                    // Off the main thread, and the button stays busy until the write returns: a
                    // database that is slow must not freeze the screen, and a write that fails must
                    // come back as something the user can read rather than as a crash.
                    scope.launch {
                        busy = true
                        storageFailed = false
                        try {
                            val errors = withContext(Dispatchers.IO) {
                                EditAccountFlow.rename(repo, accountId, name)
                            }
                            if (errors.isEmpty()) onSaved() else refused = errors
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            storageFailed = true
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.entry_save)) }
            TextButton(onClick = onCancel) { Text(stringResource(R.string.settle_cancel)) }
        }

        if (onViewTransactions != null) {
            TextButton(enabled = !busy, onClick = onViewTransactions) {
                Text(stringResource(R.string.detail_view_transactions))
            }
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
                    scope.launch {
                        busy = true
                        storageFailed = false
                        try {
                            val errors = withContext(Dispatchers.IO) {
                                EditAccountFlow.setArchived(repo, accountId, !current.archived)
                            }
                            if (errors.isEmpty()) {
                                // The archive is committed on its own, so the screen re-reads what
                                // was stored rather than assuming the change it asked for landed.
                                account = withContext(Dispatchers.IO) { repo.load().accounts[accountId] }
                            } else {
                                refused = errors
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // A write that may already have committed: re-read so the screen shows
                            // what is actually stored before offering another attempt.
                            storageFailed = true
                            account = runCatching {
                                withContext(Dispatchers.IO) { repo.load().accounts[accountId] }
                            }.getOrNull() ?: account
                        } finally {
                            busy = false
                        }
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

internal fun editAccountErrorText(error: EditAccountError): Int = when (error) {
    EditAccountError.NAME_BLANK -> R.string.edit_account_err_blank
    EditAccountError.NAME_TOO_LONG -> R.string.edit_account_err_long
    EditAccountError.BOUND_TO_DEBT -> R.string.edit_account_err_bound
}
