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
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.settings.SettingsStore
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import androidx.compose.ui.platform.LocalConfiguration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-020: record an income or an expense, with its date, account, category and an optional note.
 *
 * One form with a switch rather than two screens: both postings take the same fields and differ only
 * in which use case runs, and a user who has just typed an amount should not have to decide which
 * screen they are on first.
 *
 * Nothing is posted until Save, the store call runs off the main thread, and a double tap cannot
 * post twice. The rules that decide whether the form is complete live in [EntryFlow], so the screen
 * only shows what it says.
 *
 * The category list is the categories that already exist, filtered to the kind being recorded. When
 * there are none, or the right one is missing, the form offers to create one inline (D-030): a name
 * and the kind, saved through the same use case the rest of the app uses, after which the form comes
 * back with everything the user typed still there and the new category selected.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryScreen(
    repo: LedgerRepository,
    settingsStore: SettingsStore,
    today: LocalDate = localDate(Instant.now()),
    initialKind: EntryKind = EntryKind.EXPENSE,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val settings by settingsStore.settings.collectAsState()
    val language = LocalConfiguration.current.locales[0].language
    val arabicDigits = usesArabicIndicDigits(settings.digits, language)
    val locale = Locale(language)
    var ledger by remember { mutableStateOf<Ledger?>(null) }
    var kind by remember { mutableStateOf(initialKind) }
    var amountText by remember { mutableStateOf("") }
    var accountId by remember { mutableStateOf<String?>(null) }
    var categoryId by remember { mutableStateOf<String?>(null) }
    var date by remember { mutableStateOf(today) }
    var note by remember { mutableStateOf("") }
    var showDatePicker by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    // The draft that was checked and confirmed, not a flag: the posting effect must submit the
    // entry the user actually saw the warning on. A Boolean here lets the effect read whatever the
    // form holds when it starts, which can be a draft no comparison ever saw.
    var saveRequested by remember { mutableStateOf<EntryForm?>(null) }
    var refused by remember { mutableStateOf<List<EntryError>>(emptyList()) }
    // F-028: a draft that matches an entry already recorded shows what it matches and asks once
    // before saving. It is a warning, not a rule: the second tap posts it, and the ledger would
    // have accepted the first.
    var duplicates by remember { mutableStateOf<List<LedgerEvent>>(emptyList()) }
    // The draft the user confirmed, not a flag: a flag has to be cleared by an effect, and an
    // effect is not ordered with the next tap. Comparing the draft makes an edited form
    // unconfirmed the moment it changes, whatever the effect has or has not run.
    var confirmedFor by remember { mutableStateOf<EntryForm?>(null) }
    // Every edit withdraws the confirmation, including an edit that puts the draft back exactly as
    // it was. The confirmation belongs to the draft the user saw the warning on, not to a value
    // that happens to compare equal again later, so restoring a field must not revive the prompt.
    fun editDraft(change: () -> Unit) {
        change()
        confirmedFor = null
    }
    var creatingCategory by remember { mutableStateOf(false) }
    var createCategoryRequested by remember { mutableStateOf(false) }
    var newCategoryName by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        ledger = withContext(Dispatchers.IO) { repo.readStored() }
    }

    val current = ledger
    val accounts: List<Account> = current?.let(EntryFlow::selectableAccounts) ?: emptyList()
    val categories: List<Category> = current?.let { EntryFlow.selectableCategories(it, kind) } ?: emptyList()

    // F-020: the form starts on the account the last entry used when it can still take a posting,
    // and on the first one that can when it cannot (archived, or gone), so the default is never a
    // dead account.
    LaunchedEffect(accounts, settings.lastUsedAccountId) {
        if (accountId == null || accounts.none { it.id == accountId }) {
            accountId = current?.let { EntryFlow.defaultAccount(it, settings.lastUsedAccountId) }
        }
    }
    // Switching between expense and income changes which categories can be chosen, so a category of
    // the other kind must not stay selected.
    LaunchedEffect(kind, categories) {
        if (categoryId == null || categories.none { it.id == categoryId }) {
            categoryId = categories.firstOrNull()?.id
        }
    }

    val form = EntryForm(
        kind = kind,
        amountText = amountText,
        accountId = accountId,
        categoryId = categoryId,
        date = date,
        note = note,
    )
    val errors = current?.let { EntryFlow.validate(form, it) } ?: emptyList()

    // D-030: the new category is created through the existing use case, then the ledger is re-read
    // so the form sees it. Everything else the user typed stays exactly as it was, and the new
    // category is the one selected.
    LaunchedEffect(createCategoryRequested) {
        if (!createCategoryRequested) return@LaunchedEffect
        val name = newCategoryName
        val kindToCreate = kind
        val created = withContext(Dispatchers.IO) { EntryFlow.createCategory(repo, name, kindToCreate) }
        if (created != null) {
            ledger = withContext(Dispatchers.IO) { repo.readStored() }
            editDraft { categoryId = created.id }
        }
        newCategoryName = ""
        creatingCategory = false
        createCategoryRequested = false
    }

    // The posting runs in an effect rather than straight from the click: the store call is off the
    // main thread, and an effect is what Compose guarantees will finish its work and be waited for.
    LaunchedEffect(saveRequested) {
        val draft = saveRequested ?: return@LaunchedEffect
        val outcome = withContext(Dispatchers.IO) { EntryFlow.submit(repo, draft, Instant.now()) }
        when (outcome) {
            is EntryOutcome.Posted -> {
                draft.accountId?.let { settingsStore.setLastUsedAccountId(it) }
                onSaved()
            }
            is EntryOutcome.Refused -> {
                refused = outcome.errors
                submitting = false
                saveRequested = null
            }
        }
    }

    if (showDatePicker) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = datePickerMillis(date),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { millis -> editDraft { date = dateFromPickerMillis(millis) } }
                        showDatePicker = false
                    },
                ) { Text(stringResource(R.string.entry_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text(stringResource(R.string.settle_cancel)) }
            },
        ) { DatePicker(state = picker) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.entry_title), style = MaterialTheme.typography.headlineSmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = kind == EntryKind.EXPENSE,
                onClick = { editDraft { kind = EntryKind.EXPENSE } },
                label = { Text(stringResource(R.string.entry_kind_expense)) },
            )
            FilterChip(
                selected = kind == EntryKind.INCOME,
                onClick = { editDraft { kind = EntryKind.INCOME } },
                label = { Text(stringResource(R.string.entry_kind_income)) },
            )
        }

        OutlinedTextField(
            value = amountText,
            onValueChange = { value -> editDraft { amountText = value } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.entry_amount)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )

        Text(stringResource(R.string.entry_account), style = MaterialTheme.typography.bodyMedium)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            accounts.forEach { account ->
                FilterChip(
                    selected = account.id == accountId,
                    onClick = { editDraft { accountId = account.id } },
                    label = { Text(account.name) },
                )
            }
        }

        // The categories the entry can use: the ones that already exist, of the kind this entry
        // needs. An opening balance is never a choice.
        Text(stringResource(R.string.entry_category), style = MaterialTheme.typography.bodyMedium)
        if (categories.isEmpty()) {
            // D-030: a fresh install has no categories, so the empty state says what to do rather
            // than leaving a form that cannot be completed.
            Text(
                stringResource(R.string.entry_category_empty),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            categories.forEach { category ->
                FilterChip(
                    selected = category.id == categoryId,
                    onClick = { editDraft { categoryId = category.id } },
                    label = { Text(category.name) },
                )
            }
            // D-030: basic creation from the entry form, and nothing more than a name and a kind.
            if (!creatingCategory) {
                FilterChip(
                    selected = false,
                    onClick = { creatingCategory = true },
                    label = { Text(stringResource(R.string.entry_category_create)) },
                )
            }
        }

        if (creatingCategory) {
            OutlinedTextField(
                value = newCategoryName,
                onValueChange = { newCategoryName = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.entry_category_name)) },
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = newCategoryName.isNotBlank(),
                    onClick = { createCategoryRequested = true },
                ) { Text(stringResource(R.string.entry_category_save)) }
                TextButton(onClick = {
                    creatingCategory = false
                    newCategoryName = ""
                }) { Text(stringResource(R.string.settle_cancel)) }
            }
        }

        Text(stringResource(R.string.entry_date), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { showDatePicker = true }) {
            Text(EntryFlow.dateLabel(date, locale, arabicDigits))
        }

        OutlinedTextField(
            value = note,
            onValueChange = { value -> editDraft { note = value } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.entry_note)) },
            singleLine = true,
        )

        // F-028: what the draft matches, named by date and amount, before anything is written.
        if (duplicates.isNotEmpty() && confirmedFor == form) {
            Text(stringResource(R.string.entry_duplicate_warning))
            duplicates.forEach { event ->
                Text(
                    stringResource(
                        R.string.entry_duplicate_row,
                        EntryFlow.dateLabel(event.effectiveDate, locale, arabicDigits),
                        moneyText(EntryFlow.duplicateAmount(event, form.accountId)),
                    ),
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !submitting && current != null && errors.isEmpty(),
                onClick = {
                    if (submitting) return@Button
                    val loaded = current
                    val confirmed = confirmedFor == form
                    val found = if (loaded == null || confirmed) emptyList() else EntryFlow.possibleDuplicates(loaded, form)
                    if (found.isNotEmpty()) {
                        duplicates = found
                        confirmedFor = form
                        return@Button
                    }
                    submitting = true
                    saveRequested = form
                },
            ) {
                Text(
                    stringResource(
                        if (duplicates.isNotEmpty() && confirmedFor == form) R.string.entry_save_anyway
                        else R.string.entry_save,
                    ),
                )
            }
            TextButton(onClick = onCancel, enabled = !submitting) {
                Text(stringResource(R.string.settle_cancel))
            }
        }

        // The reasons are listed only once the user has tried to save, so a form that has not been
        // filled in yet is not covered in complaints.
        val shown = if (refused.isEmpty()) emptyList() else refused
        shown.forEach { error ->
            Text(
                stringResource(entryErrorText(error)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

fun entryErrorText(error: EntryError): Int = when (error) {
    EntryError.AMOUNT_INVALID -> R.string.entry_error_amount_invalid
    EntryError.AMOUNT_NOT_POSITIVE -> R.string.entry_error_amount_not_positive
    EntryError.ACCOUNT_MISSING -> R.string.entry_error_account_missing
    EntryError.ACCOUNT_ARCHIVED -> R.string.entry_error_account_archived
    EntryError.CATEGORY_MISSING -> R.string.entry_error_category_missing
    EntryError.CATEGORY_WRONG_KIND -> R.string.entry_error_category_wrong_kind
    // F-040: a category with children is a container and holds no entries.
    EntryError.CATEGORY_IS_CONTAINER -> R.string.entry_error_category_is_container
    EntryError.NOTE_TOO_LONG -> R.string.entry_error_note_too_long
}
