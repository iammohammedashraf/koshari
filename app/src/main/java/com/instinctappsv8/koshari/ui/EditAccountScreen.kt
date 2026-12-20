package com.instinctappsv8.koshari.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.DebitCard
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
    // F-002 (D-046): the debit card's own two fields. They are kept beside the name so a save of one
    // never looks like a save of the other.
    var cardLabel by remember { mutableStateOf("") }
    var cardLast4 by remember { mutableStateOf("") }
    var cardSaved by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<List<EditAccountError>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var storageFailed by remember { mutableStateOf(false) }
    // F-006: a write whose outcome could not be read back says so in its own words, because
    // "nothing was changed" would be a claim the screen cannot support.
    var unconfirmed by remember { mutableStateOf(false) }

    // Item 25: system Back does what Cancel does, and does nothing while a save is in flight.
    // The handler stays ENABLED and swallows the press instead of being disabled: a disabled
    // callback is skipped and the press reaches the host, which closes the screen mid-write.
    BackHandler { if (!busy) onCancel() }

    LaunchedEffect(accountId) {
        try {
            val loaded = withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
            account = loaded
            name = loaded?.name ?: ""
            cardLabel = loaded?.debitCard?.label ?: ""
            cardLast4 = loaded?.debitCard?.last4 ?: ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // #274: nothing was written, so "nothing was changed" is not the message for this: the
            // account could not be read, and the screen says what it knows.
            unconfirmed = true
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

        if (unconfirmed) {
            Text(stringResource(R.string.edit_account_err_unconfirmed), style = MaterialTheme.typography.bodyMedium)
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
                    // The fields stay editable while the write is in flight, so what was submitted is
                    // captured here: reconciling against what the field holds later would compare the
                    // write with text the user typed after it.
                    val submitted = name.trim()
                    scope.launch {
                        busy = true
                        storageFailed = false
                        unconfirmed = false
                        try {
                            val errors = withContext(Dispatchers.IO) {
                                EditAccountFlow.rename(repo, accountId, submitted)
                            }
                            if (errors.isEmpty()) onSaved() else refused = errors
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // #274: the rename may have landed before the failure. The stored name
                            // decides what the screen says, and a rename that landed closes the
                            // screen the way a successful one does rather than claiming nothing
                            // changed.
                            val stored = runCatching {
                                withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                            }.getOrNull()
                            if (stored != null) account = stored
                            when (EditAccountFlow.reportAfterFailedWrite(stored?.name, submitted)) {
                                EditAccountWriteReport.SAVED -> onSaved()
                                EditAccountWriteReport.NOT_SAVED -> storageFailed = true
                                EditAccountWriteReport.UNCONFIRMED -> unconfirmed = true
                            }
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

        // F-002 (D-046): a debit card belongs to a bank account as a view of it, so the control sits
        // on the account's own edit screen rather than on a screen of its own. There is nothing else
        // to manage: no balance, no limit and no separate history.
        if (account?.kind == AccountKind.BANK) {
            Text(stringResource(R.string.edit_account_debit_card_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.edit_account_debit_card_note), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = cardLabel,
                onValueChange = { cardLabel = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.edit_account_debit_card_label)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = cardLast4,
                onValueChange = { typed ->
                    // Bounded here as well as validated on save, so the field cannot hold five digits
                    // and then refuse them: a control that accepts a keystroke it will reject is a
                    // trap.
                    if (typed.length <= DebitCard.LAST4_DIGITS) cardLast4 = typed
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.edit_account_debit_card_last4)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    onClick = {
                        // Snapshot before dispatch: the fields stay editable while the write runs.
                        val submittedLabel = cardLabel
                        val submittedLast4 = cardLast4
                        scope.launch {
                            busy = true
                            storageFailed = false
                            unconfirmed = false
                            try {
                                val errors = withContext(Dispatchers.IO) {
                                    EditAccountFlow.setDebitCard(repo, accountId, submittedLabel, submittedLast4)
                                }
                                if (errors.isEmpty()) {
                                    // The card write is committed on its own, so the screen re-reads
                                    // what was stored rather than assuming the change landed.
                                    account = withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                                    cardSaved = true
                                } else {
                                    refused = errors
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // #274: the card may have been stored before the failure, so the
                                // stored card decides the message rather than the exception.
                                val stored = runCatching {
                                    withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                                }.getOrNull()
                                if (stored == null) {
                                    // No read, so nothing can be compared: the card may or may not be
                                    // stored. A card that is absent is not the same answer as a read
                                    // that failed, which is why the account is checked first.
                                    unconfirmed = true
                                } else {
                                    account = stored
                                    val wanted = DebitCard(
                                        label = submittedLabel.trim().ifBlank { null },
                                        last4 = submittedLast4.trim().ifBlank { null },
                                    )
                                    when (EditAccountFlow.reportAfterRead(stored.debitCard, wanted)) {
                                        EditAccountWriteReport.SAVED -> cardSaved = true
                                        EditAccountWriteReport.NOT_SAVED -> storageFailed = true
                                        EditAccountWriteReport.UNCONFIRMED -> unconfirmed = true
                                    }
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.edit_account_debit_card_save)) }
                if (account?.debitCard != null) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                storageFailed = false
                                try {
                                    withContext(Dispatchers.IO) {
                                        EditAccountFlow.removeDebitCard(repo, accountId)
                                    }
                                    account = withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                                    cardLabel = ""
                                    cardLast4 = ""
                                    cardSaved = false
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    // #274: the card may already be gone. The stored state decides,
                                    // and a removal that landed clears the fields as the successful
                                    // path does.
                                    val stored = runCatching {
                                        withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                                    }.getOrNull()
                                    if (stored == null) {
                                        unconfirmed = true
                                    } else {
                                        account = stored
                                        // The whole card is compared, not its optional label: a card
                                        // that is gone and a read that failed both look like a null
                                        // label, and they are different answers.
                                        when (
                                            EditAccountFlow.reportAfterRead(
                                                stored.debitCard,
                                                null as DebitCard?,
                                            )
                                        ) {
                                            EditAccountWriteReport.SAVED -> {
                                                cardLabel = ""
                                                cardLast4 = ""
                                                cardSaved = false
                                            }
                                            EditAccountWriteReport.NOT_SAVED -> storageFailed = true
                                            EditAccountWriteReport.UNCONFIRMED -> unconfirmed = true
                                        }
                                    }
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.edit_account_debit_card_remove)) }
                }
            }
            if (cardSaved) {
                Text(
                    stringResource(R.string.edit_account_debit_card_saved),
                    style = MaterialTheme.typography.bodySmall,
                )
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
                        unconfirmed = false
                        try {
                            val errors = withContext(Dispatchers.IO) {
                                EditAccountFlow.setArchived(repo, accountId, !current.archived)
                            }
                            if (errors.isEmpty()) {
                                // The archive is committed on its own, so the screen re-reads what
                                // was stored rather than assuming the change it asked for landed.
                                account = withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                            } else {
                                refused = errors
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // #274: a write that may already have committed. Re-read so the screen
                            // shows what is stored, and let the stored state decide what it says: an
                            // archive that landed must never be reported as "nothing was changed".
                            val stored = runCatching {
                                withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                            }.getOrNull()
                            if (stored != null) account = stored
                            when (
                                EditAccountFlow.reportAfterFailedWrite(stored?.archived, !current.archived)
                            ) {
                                EditAccountWriteReport.SAVED -> Unit
                                EditAccountWriteReport.NOT_SAVED -> storageFailed = true
                                EditAccountWriteReport.UNCONFIRMED -> unconfirmed = true
                            }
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

            // F-006 (D-047): the balance-inclusion flag, here for the same reason archive is: the
            // engine has had it since the account slice, and until this control there was no way for
            // a user to set it. It changes which totals count this account's balance and nothing
            // else, so the note says that rather than leaving the user to guess.
            Text(
                stringResource(R.string.edit_account_excluded_note),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.edit_account_excluded_label),
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = current.excluded,
                    enabled = !busy,
                    onCheckedChange = { wanted ->
                        scope.launch {
                            busy = true
                            storageFailed = false
                            unconfirmed = false
                            try {
                                val errors = withContext(Dispatchers.IO) {
                                    EditAccountFlow.setExcluded(repo, accountId, wanted)
                                }
                                if (errors.isEmpty()) {
                                    // The flag is committed on its own, so the screen re-reads what
                                    // was stored rather than assuming the change it asked for landed.
                                    account = withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                                } else {
                                    refused = errors
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // A write that may already have committed: re-read so the switch shows
                                // what is actually stored, and let the stored flag decide what the
                                // screen says. A committed write must never be reported as "nothing
                                // was changed", and a re-read that fails cannot report either way.
                                val stored = runCatching {
                                    withContext(Dispatchers.IO) { repo.readStored().accounts[accountId] }
                                }.getOrNull()
                                if (stored != null) account = stored
                                when (EditAccountFlow.reportAfterFailedWrite(stored?.excluded, wanted)) {
                                    EditAccountWriteReport.SAVED -> Unit
                                    EditAccountWriteReport.NOT_SAVED -> storageFailed = true
                                    EditAccountWriteReport.UNCONFIRMED -> unconfirmed = true
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                )
            }
        }
    }
}

internal fun editAccountErrorText(error: EditAccountError): Int = when (error) {
    EditAccountError.NAME_BLANK -> R.string.edit_account_err_blank
    EditAccountError.NAME_TOO_LONG -> R.string.edit_account_err_long
    EditAccountError.BOUND_TO_DEBT -> R.string.edit_account_err_bound
    EditAccountError.CARD_LABEL_TOO_LONG -> R.string.edit_account_err_card_label
    EditAccountError.CARD_LAST4_INVALID -> R.string.edit_account_err_card_last4
}
