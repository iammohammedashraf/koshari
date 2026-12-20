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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * F-022: move money between two of the user's own accounts, with an optional fee.
 *
 * The transfer is not income and not expense (P-03): the source goes down by the amount, the
 * destination goes up by it, and a fee is a separate expense posted in the same group so that
 * reversing the transfer reverses the fee with it (P-18). The screen says that in words rather than
 * leaving the user to find out from the totals.
 *
 * The rules that decide whether the form is complete live in [TransferFlow]; this shows what it says.
 * Nothing is posted until Save, the write runs off the main thread, and Save cannot fire twice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferScreen(
    repo: LedgerRepository,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
) {
    // The date is drawn the way the rest of the app draws one: localised, and in the digit set the
    // user chose, so an Arabic screen does not show a mangled ISO string.
    val language = LocalConfiguration.current.locales[0].language
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, language)
    val locale = Locale(language)
    var accounts by remember { mutableStateOf<List<Account>>(emptyList()) }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // The app's calendar is Cairo (core-ledger localDate), not the device zone.
    var date by remember { mutableStateOf(localDate(Instant.now())) }
    var showDatePicker by remember { mutableStateOf(false) }
    var amountText by remember { mutableStateOf("") }
    var fromId by remember { mutableStateOf<String?>(null) }
    var toId by remember { mutableStateOf<String?>(null) }
    var feeText by remember { mutableStateOf("") }
    var feeAccountId by remember { mutableStateOf<String?>(null) }
    var feeCategoryId by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf<List<TransferError>>(emptyList()) }
    var submitting by remember { mutableStateOf(false) }
    var saveRequested by remember { mutableStateOf(false) }
    var storageFailed by remember { mutableStateOf(false) }

    // Item 25: system Back does what Cancel does, and does nothing while a save is in flight.
    // The handler stays ENABLED and swallows the press instead of being disabled: a disabled
    // callback is skipped and the press reaches the host, which closes the screen mid-write.
    BackHandler { if (!submitting) onCancel() }

    LaunchedEffect(Unit) {
        try {
            val ledger = withContext(Dispatchers.IO) { repo.readStored() }
            accounts = TransferFlow.selectableAccounts(ledger)
            categories = TransferFlow.feeCategories(ledger)
            fromId = TransferFlow.defaultFrom(ledger)
            toId = TransferFlow.defaultTo(ledger, fromId)
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The ledger could not be read. Say so rather than leaving a form with no accounts on it.
            storageFailed = true
        }
    }

    LaunchedEffect(saveRequested) {
        if (!saveRequested) return@LaunchedEffect
        val form = TransferForm(
            amountText = amountText,
            fromAccountId = fromId,
            toAccountId = toId,
            feeText = feeText,
            feeAccountId = feeAccountId,
            feeCategoryId = feeCategoryId,
            date = date,
            note = note,
        )
        val outcome = try {
            withContext(Dispatchers.IO) { TransferFlow.submit(repo, form, Instant.now()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The write failed. Nothing was posted, the form keeps what was typed, and the user can
            // try again rather than being sent back with no word about what happened.
            storageFailed = true
            submitting = false
            saveRequested = false
            return@LaunchedEffect
        }
        when (outcome) {
            is TransferOutcome.Posted -> onSaved()
            is TransferOutcome.Refused -> {
                refused = outcome.errors
                submitting = false
                saveRequested = false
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
                        picker.selectedDateMillis?.let { date = dateFromPickerMillis(it) }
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
        modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.transfer_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.transfer_explain), style = MaterialTheme.typography.bodyMedium)

        OutlinedTextField(
            value = amountText,
            onValueChange = { amountText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.entry_amount)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )

        Text(stringResource(R.string.transfer_from), style = MaterialTheme.typography.bodyMedium)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            accounts.forEach { account ->
                FilterChip(
                    selected = account.id == fromId,
                    onClick = { fromId = account.id },
                    label = { Text(account.name) },
                )
            }
        }

        Text(stringResource(R.string.transfer_to), style = MaterialTheme.typography.bodyMedium)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            accounts.filter { it.id != fromId }.forEach { account ->
                FilterChip(
                    selected = account.id == toId,
                    onClick = { toId = account.id },
                    label = { Text(account.name) },
                )
            }
        }

        Text(stringResource(R.string.entry_date), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { showDatePicker = true }) {
            Text(EntryFlow.dateLabel(date, locale, arabicDigits))
        }

        OutlinedTextField(
            value = feeText,
            onValueChange = { feeText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.transfer_fee)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )

        // The fee's own account and category appear only when there is a fee to file: an empty box
        // is a transfer without one, not a form the user has left half-filled.
        if (feeText.isNotBlank()) {
            Text(stringResource(R.string.transfer_fee_account), style = MaterialTheme.typography.bodyMedium)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                accounts.forEach { account ->
                    FilterChip(
                        selected = account.id == feeAccountId,
                        onClick = { feeAccountId = account.id },
                        label = { Text(account.name) },
                    )
                }
            }
            Text(stringResource(R.string.transfer_fee_category), style = MaterialTheme.typography.bodyMedium)
            if (categories.isEmpty()) {
                Text(stringResource(R.string.transfer_fee_category_empty), style = MaterialTheme.typography.bodyMedium)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                categories.forEach { category ->
                    FilterChip(
                        selected = category.id == feeCategoryId,
                        onClick = { feeCategoryId = category.id },
                        label = { Text(category.name) },
                    )
                }
            }
        }

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.entry_note)) },
            singleLine = true,
        )

        if (refused.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                refused.forEach { error ->
                    Text(stringResource(transferErrorText(error)), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (storageFailed) {
            Text(stringResource(R.string.transfer_err_storage), style = MaterialTheme.typography.bodyMedium)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = loaded && !submitting && !storageFailed && accounts.size >= 2,
                onClick = { submitting = true; storageFailed = false; saveRequested = true },
            ) { Text(stringResource(R.string.entry_save)) }
            // Cancel is closed while a save is running: leaving now would abandon a write that is
            // already on its way, and the user would have no way to tell whether it landed.
            TextButton(enabled = !submitting, onClick = onCancel) { Text(stringResource(R.string.settle_cancel)) }
        }

        if (loaded && accounts.size < 2) {
            // A transfer needs two accounts to exist. Saying so is better than a Save button that
            // does nothing, because the fix is on another screen.
            Text(stringResource(R.string.transfer_needs_two), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal fun transferErrorText(error: TransferError): Int = when (error) {
    TransferError.AMOUNT_INVALID -> R.string.transfer_err_amount_invalid
    TransferError.AMOUNT_NOT_POSITIVE -> R.string.transfer_err_amount_positive
    TransferError.FROM_MISSING -> R.string.transfer_err_from_missing
    TransferError.TO_MISSING -> R.string.transfer_err_to_missing
    TransferError.SAME_ACCOUNT -> R.string.transfer_err_same_account
    TransferError.ACCOUNT_ARCHIVED -> R.string.transfer_err_archived
    TransferError.FEE_INVALID -> R.string.transfer_err_fee_invalid
    TransferError.FEE_NOT_POSITIVE -> R.string.transfer_err_fee_positive
    TransferError.FEE_ACCOUNT_MISSING -> R.string.transfer_err_fee_account
    TransferError.FEE_ACCOUNT_ARCHIVED -> R.string.transfer_err_archived
    TransferError.FEE_CATEGORY_MISSING -> R.string.transfer_err_fee_category
    TransferError.NOTE_TOO_LONG -> R.string.transfer_err_note
}
