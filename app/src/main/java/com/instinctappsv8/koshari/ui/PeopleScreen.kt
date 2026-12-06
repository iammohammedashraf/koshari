package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import com.instinctappsv8.koshari.plans.Person
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-060: the people the user lent to or borrowed from, grouped under the folders they filed them in.
 *
 * A folder is a label on a person, not a table (docs/03-architecture.md 3.3), so the headings here
 * are derived from the people themselves: a folder appears with its first person and goes when its
 * last person leaves. The rules, including the case-insensitive matching that keeps "Family" and
 * "family" under one heading, live in [PeopleFlow]; this screen shows what they say and says why a
 * change was refused.
 *
 * Nothing here touches money. A person is a name and a folder, so every write either lands whole or
 * leaves the store exactly as it was.
 */
@Composable
fun PeopleScreen(
    repo: LedgerRepository,
    onClose: () -> Unit,
) {
    var people by remember { mutableStateOf<List<Person>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // A read that failed and a write that failed are different things to tell the user: one means
    // the list on screen may be out of date, the other means what they just did was not saved.
    var loadFailed by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf<PeopleError?>(null) }
    var saving by remember { mutableStateOf(false) }
    // Bumped after every successful write, so the list re-reads the store.
    var version by remember { mutableStateOf(0) }
    var renaming by remember { mutableStateOf<Person?>(null) }
    var filing by remember { mutableStateOf<Person?>(null) }
    // The dialogs close before the write finishes, so the write is launched rather than awaited.
    val scope = rememberCoroutineScope()

    LaunchedEffect(version) {
        try {
            people = withContext(Dispatchers.IO) { PeopleFlow.everyone(repo) }
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadFailed = true
        }
    }

    // One write path for add, rename and file: the outcome is a person or a reason, never a partial
    // write, so the screen only has to say which.
    suspend fun apply(write: suspend () -> PersonOutcome) {
        val outcome = try {
            withContext(Dispatchers.IO) { write() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            saveFailed = true
            saving = false
            return
        }
        when (outcome) {
            is PersonOutcome.Saved -> {
                refused = null
                saving = false
                version++
            }
            is PersonOutcome.Refused -> {
                refused = outcome.error
                saving = false
            }
        }
    }

    val groups = PeopleFlow.groups(people)

    renaming?.let { person ->
        OneFieldDialog(
            title = stringResource(R.string.people_rename_title),
            label = stringResource(R.string.people_name),
            initial = person.name,
            confirm = stringResource(R.string.people_save),
            onDismiss = { renaming = null },
            onConfirm = { typed ->
                saving = true
                // The dialog closes on the way in, so a refusal is reported on the screen behind it.
                scope.launch { apply { PeopleFlow.rename(repo, person.id, typed) } }
                renaming = null
            },
        )
    }

    filing?.let { person ->
        OneFieldDialog(
            title = stringResource(R.string.people_file_title),
            label = stringResource(R.string.people_folder),
            initial = person.folder.orEmpty(),
            confirm = stringResource(R.string.people_save),
            onDismiss = { filing = null },
            onConfirm = { typed ->
                saving = true
                scope.launch { apply { PeopleFlow.file(repo, person.id, typed) } }
                filing = null
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.people_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.people_explain), style = MaterialTheme.typography.bodyMedium)

        Text(stringResource(R.string.people_add_title), style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.people_name)) },
            singleLine = true,
        )
        OutlinedTextField(
            value = folder,
            onValueChange = { folder = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.people_folder)) },
            singleLine = true,
        )

        refused?.let { error ->
            Text(stringResource(peopleErrorText(error)), style = MaterialTheme.typography.bodyMedium)
        }
        if (loadFailed) {
            Text(stringResource(R.string.people_err_load), style = MaterialTheme.typography.bodyMedium)
        }
        if (saveFailed) {
            Text(stringResource(R.string.people_err_storage), style = MaterialTheme.typography.bodyMedium)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = loaded && !saving,
                onClick = {
                    saving = true
                    saveFailed = false
                    val typedName = name
                    val typedFolder = folder
                    // The fields are cleared only once the write has landed, so a refusal (an
                    // over-long folder, say) leaves what was typed where it was.
                    scope.launch {
                        val before = version
                        apply { PeopleFlow.add(repo, typedName, typedFolder) }
                        // The fields are cleared only when they still hold what was submitted: a
                        // name typed while the write was in flight belongs to the next person and
                        // must not be wiped by this one landing.
                        if (version != before) {
                            if (name == typedName) name = ""
                            if (folder == typedFolder) folder = ""
                        }
                    }
                },
            ) { Text(stringResource(R.string.people_add)) }
            TextButton(enabled = !saving, onClick = onClose) { Text(stringResource(R.string.people_close)) }
        }

        if (loaded && groups.isEmpty()) {
            Text(stringResource(R.string.people_empty), style = MaterialTheme.typography.bodyMedium)
        }

        groups.forEach { group ->
            Text(
                // The unfiled people are a heading too: they are a state, not a missing folder.
                text = group.folder ?: stringResource(R.string.people_unfiled),
                style = MaterialTheme.typography.titleSmall,
            )
            group.people.forEach { person ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(person.name, style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = !saving, onClick = { renaming = person }) {
                            Text(stringResource(R.string.people_rename))
                        }
                        TextButton(enabled = !saving, onClick = { filing = person }) {
                            Text(stringResource(R.string.people_file))
                        }
                    }
                }
            }
        }
    }
}

/** A one-field dialog for the two edits a person allows: a new name, or a folder. */
@Composable
private fun OneFieldDialog(
    title: String,
    label: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(label) },
                singleLine = true,
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.people_cancel)) } },
    )
}

internal fun peopleErrorText(error: PeopleError): Int = when (error) {
    PeopleError.NAME_BLANK -> R.string.people_err_name_blank
    PeopleError.NAME_TOO_LONG -> R.string.people_err_name_long
    PeopleError.FOLDER_TOO_LONG -> R.string.people_err_folder_long
    PeopleError.REFUSED -> R.string.people_err_refused
}
