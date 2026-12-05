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
import com.instinctappsv8.koshari.ledger.Ledger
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
 * The category list is the categories that already exist. Creating one from here is deliberately not
 * built yet: that is a decision outside this screen's scope, and a form that invents categories
 * silently would be worse than one that says it needs a category.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryScreen(
    repo: LedgerRepository,
    settingsStore: SettingsStore,
    today: LocalDate = LocalDate.now(),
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
    var saveRequested by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<List<EntryError>>(emptyList()) }

    LaunchedEffect(Unit) {
        ledger = withContext(Dispatchers.IO) { repo.load() }
    }

    val current = ledger
    val accounts: List<Account> = current?.let(EntryFlow::selectableAccounts) ?: emptyList()
    val categories: List<Category> = current?.let { EntryFlow.selectableCategories(it, kind) } ?: emptyList()

    // The first account is the default until the user picks another one, so a ledger with a single
    // cash account needs no choice at all.
    LaunchedEffect(accounts) {
        if (accountId == null || accounts.none { it.id == accountId }) {
            accountId = accounts.firstOrNull()?.id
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

    // The posting runs in an effect rather than straight from the click: the store call is off the
    // main thread, and an effect is what Compose guarantees will finish its work and be waited for.
    LaunchedEffect(saveRequested) {
        if (!saveRequested) return@LaunchedEffect
        val outcome = withContext(Dispatchers.IO) { EntryFlow.submit(repo, form, Instant.now()) }
        when (outcome) {
            is EntryOutcome.Posted -> onSaved()
            is EntryOutcome.Refused -> {
                refused = outcome.errors
                submitting = false
                saveRequested = false
            }
        }
    }

    if (showDatePicker) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let {
                            date = Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate()
                        }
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
                onClick = { kind = EntryKind.EXPENSE },
                label = { Text(stringResource(R.string.entry_kind_expense)) },
            )
            FilterChip(
                selected = kind == EntryKind.INCOME,
                onClick = { kind = EntryKind.INCOME },
                label = { Text(stringResource(R.string.entry_kind_income)) },
            )
        }

        OutlinedTextField(
            value = amountText,
            onValueChange = { amountText = it },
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
                    onClick = { accountId = account.id },
                    label = { Text(account.name) },
                )
            }
        }

        // The categories the entry can use: the ones that already exist, of the kind this entry
        // needs. An opening balance is never a choice, and nothing is created from here.
        Text(stringResource(R.string.entry_category), style = MaterialTheme.typography.bodyMedium)
        if (categories.isEmpty()) {
            Text(
                stringResource(R.string.entry_error_category_missing),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                categories.forEach { category ->
                    FilterChip(
                        selected = category.id == categoryId,
                        onClick = { categoryId = category.id },
                        label = { Text(category.name) },
                    )
                }
            }
        }

        Text(stringResource(R.string.entry_date), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { showDatePicker = true }) {
            Text(EntryFlow.dateLabel(date, locale, arabicDigits))
        }

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.entry_note)) },
            singleLine = true,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !submitting && current != null && errors.isEmpty(),
                onClick = {
                    if (submitting) return@Button
                    submitting = true
                    saveRequested = true
                },
            ) { Text(stringResource(R.string.entry_save)) }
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
    EntryError.NOTE_TOO_LONG -> R.string.entry_error_note_too_long
}
