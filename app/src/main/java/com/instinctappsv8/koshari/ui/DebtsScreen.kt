package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.DebtSummary
import com.instinctappsv8.koshari.domain.ListDebts
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.Person
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-063: the debts hub, the way the user reads their lending at a glance.
 *
 * Four filters, and the rows under them say who it is with, how much is still owed, and whether it
 * is late. The money is never computed here: [ListDebts] derives the outstanding figure and the
 * overdue flag from the ledger, and [DebtsHub] only decides which rows a filter shows.
 *
 * Loans are their own model (F-064) and are read on their own screen, so the loans filter says how
 * many are recorded and opens that screen rather than showing an empty list that would read as
 * "you have no loans".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DebtsScreen(
    repo: LedgerRepository,
    onClose: () -> Unit,
    onOpenLoans: () -> Unit = {},
) {
    var filter by remember { mutableStateOf(DebtFilter.ALL) }
    // The loaded state is kept whole rather than per filter: the rows for a filter are derived from
    // it, so tapping a filter never shows the previous filter's rows while the next read runs.
    var summaries by remember { mutableStateOf<List<DebtSummary>>(emptyList()) }
    var people by remember { mutableStateOf<List<Person>>(emptyList()) }
    var loans by remember { mutableStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    var storageFailed by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var selectedDebtId by rememberSaveable { mutableStateOf<String?>(null) }
    // Bumped after a write, so the hub re-reads the ledger.
    var version by remember { mutableStateOf(0) }
    // The app's calendar is Cairo, not the device zone: the overdue flag depends on the user's day.
    // It is re-read on every filter tap and after every saved entry, so a hub that is used on the
    // day after it was opened stops showing the day before's Late flag.
    var today by remember { mutableStateOf(localDate(Instant.now())) }
    // A due date is drawn the way the rest of the app draws one: localised, in the user's digits.
    val language = LocalConfiguration.current.locales[0].language
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, language)
    val locale = Locale(language)

    LaunchedEffect(version, today) {
        try {
            val (readDebts, readPeople, loanCount) = withContext(Dispatchers.IO) {
                Triple(
                    ListDebts(repo)(today = today),
                    repo.loadPeople(),
                    repo.loadLoans().size,
                )
            }
            summaries = readDebts
            people = readPeople
            loans = loanCount
            loaded = true
            storageFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            storageFailed = true
        }
    }

    if (adding) {
        DebtEntryScreen(
            repo = repo,
            onSaved = {
                adding = false
                today = localDate(Instant.now())
                version++
            },
            onCancel = { adding = false },
        )
        return
    }

    selectedDebtId?.let { debtId ->
        DebtSettlementScreen(
            repo = repo,
            debtId = debtId,
            onBack = {
                // A payment on the detail screen can change this row. Do not show the old balance
                // while the updated hub snapshot is being read.
                loaded = false
                summaries = emptyList()
                selectedDebtId = null
                today = localDate(Instant.now())
                version++
            },
        )
        return
    }

    val rows = remember(filter, summaries, people) { DebtsHub.rows(filter, summaries, people) }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.debts_title), style = MaterialTheme.typography.headlineSmall)

        // Four labels do not fit on one line at 360dp in Arabic, so they wrap instead of squeezing
        // the last one into a column of single letters.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DebtFilter.entries.forEach { option ->
                FilterChip(
                    selected = option == filter,
                    onClick = {
                        filter = option
                        today = localDate(Instant.now())
                    },
                    label = { Text(stringResource(debtFilterText(option))) },
                )
            }
        }

        if (storageFailed) {
            Text(stringResource(R.string.debts_err_storage), style = MaterialTheme.typography.bodyMedium)
        }

        when {
            filter == DebtFilter.LOANS -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (loans == 0) stringResource(R.string.debts_loans_empty) else stringResource(R.string.debts_loans_waiting, loans),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onOpenLoans) { Text(stringResource(R.string.debts_loans_open)) }
            }
            loaded && rows.isEmpty() -> Text(stringResource(R.string.debts_empty), style = MaterialTheme.typography.bodyMedium)
            else -> {
                DebtsHub.outstanding(rows).forEach { total ->
                    Text(
                        stringResource(R.string.debts_total, moneyText(total)),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                rows.forEach { row ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(row.personName ?: "", style = MaterialTheme.typography.bodyLarge)
                            Text(moneyText(row.summary.outstanding), style = MaterialTheme.typography.bodyLarge)
                        }
                        Text(
                            stringResource(
                                R.string.debt_settlement_origin,
                                stringResource(if (row.summary.debt.direction == DebtDirection.LENT) R.string.debt_entry_lent else R.string.debt_entry_borrowed),
                                EntryFlow.dateLabel(row.summary.debt.date, locale, arabicDigits),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.summary.dueDate?.let { due ->
                                Text(
                                    stringResource(R.string.debts_due, EntryFlow.dateLabel(due, locale, arabicDigits)),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            if (row.summary.overdue) {
                                Text(stringResource(R.string.debts_overdue), style = MaterialTheme.typography.bodyMedium)
                            }
                            if (row.summary.closed) {
                                Text(stringResource(R.string.debts_closed), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        TextButton(
                            enabled = !storageFailed,
                            onClick = { selectedDebtId = row.summary.debt.id },
                        ) { Text(stringResource(R.string.debt_settlement_details)) }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = loaded, onClick = { adding = true }) { Text(stringResource(R.string.debts_add)) }
            TextButton(onClick = onClose) { Text(stringResource(R.string.debts_close)) }
        }
    }
}

/**
 * F-061: record money lent to, or borrowed from, one person.
 *
 * The rules live in [DebtEntryFlow]; this shows them and says why an entry was refused. The form
 * writes nothing until Save, and a refusal leaves the store exactly as it was.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DebtEntryScreen(
    repo: LedgerRepository,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
) {
    val language = LocalConfiguration.current.locales[0].language
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, language)
    val locale = Locale(language)
    val scope = rememberCoroutineScope()

    var people by remember { mutableStateOf<List<Person>>(emptyList()) }
    var accounts by remember { mutableStateOf<List<Account>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var storageFailed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf<List<DebtEntryError>>(emptyList()) }

    // Saveable, so an entry the user has typed is not lost when the activity is recreated (a
    // rotation, a font-size change, the process being stopped in the background).
    var personId by rememberSaveable { mutableStateOf<String?>(null) }
    var personName by rememberSaveable { mutableStateOf("") }
    var direction by rememberSaveable { mutableStateOf(DebtDirection.LENT) }
    var amountText by rememberSaveable { mutableStateOf("") }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    var dueDateEpochDay by rememberSaveable { mutableStateOf<Long?>(null) }
    val dueDate: LocalDate? = dueDateEpochDay?.let { LocalDate.ofEpochDay(it) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            val (peopleNow, accountsNow) = withContext(Dispatchers.IO) {
                repo.loadPeople() to TransferFlow.selectableAccounts(repo.readStored() as Ledger)
            }
            people = peopleNow
            accounts = accountsNow
            // A chosen account survives the load: the id restored after an activity recreation is
            // kept while it still names an account the entry can use, and only then does the first
            // selectable account stand in for a choice nobody has made yet.
            val chosen = accountId
            if (chosen == null || accountsNow.none { it.id == chosen }) {
                accountId = accountsNow.firstOrNull()?.id
            }
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            storageFailed = true
        }
    }

    if (showDatePicker) {
        val picker = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { dueDateEpochDay = dateFromPickerMillis(it).toEpochDay() }
                        showDatePicker = false
                    },
                ) { Text(stringResource(R.string.debt_entry_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text(stringResource(R.string.debt_entry_cancel)) }
            },
        ) { DatePicker(state = picker) }
    }

    Column(
        modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.debt_entry_title), style = MaterialTheme.typography.headlineSmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = direction == DebtDirection.LENT,
                onClick = { direction = DebtDirection.LENT },
                label = { Text(stringResource(R.string.debt_entry_lent)) },
            )
            FilterChip(
                selected = direction == DebtDirection.BORROWED,
                onClick = { direction = DebtDirection.BORROWED },
                label = { Text(stringResource(R.string.debt_entry_borrowed)) },
            )
        }

        OutlinedTextField(
            value = personName,
            onValueChange = { personName = it; personId = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.debt_entry_person)) },
            singleLine = true,
        )
        if (people.isNotEmpty()) {
            Text(stringResource(R.string.debt_entry_known), style = MaterialTheme.typography.bodyMedium)
            val unfiled = stringResource(R.string.people_unfiled)
            // Every person the user has, not the first eight: a list that stops at eight makes the
            // ninth impossible to pick. The row wraps, so length costs a line rather than a person.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                people.forEach { person ->
                    FilterChip(
                        selected = person.id == personId,
                        onClick = { personId = person.id; personName = person.name },
                        label = { Text(personChipLabel(person, people, unfiled)) },
                    )
                }
            }
        }

        OutlinedTextField(
            value = amountText,
            onValueChange = { amountText = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.debt_entry_amount)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )

        Text(stringResource(R.string.debt_entry_account), style = MaterialTheme.typography.bodyMedium)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            accounts.forEach { account ->
                FilterChip(
                    selected = account.id == accountId,
                    onClick = { accountId = account.id },
                    label = { Text(account.name) },
                )
            }
        }

        Text(stringResource(R.string.debt_entry_due), style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { showDatePicker = true }) {
                Text(
                    dueDate?.let { EntryFlow.dateLabel(it, locale, arabicDigits) }
                        ?: stringResource(R.string.debt_entry_no_due),
                )
            }
            if (dueDate != null) {
                TextButton(onClick = { dueDateEpochDay = null }) { Text(stringResource(R.string.debt_entry_clear_due)) }
            }
        }

        errors.forEach { error ->
            Text(stringResource(debtEntryErrorText(error)), style = MaterialTheme.typography.bodyMedium)
        }
        if (storageFailed) {
            Text(stringResource(R.string.debts_err_storage), style = MaterialTheme.typography.bodyMedium)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = loaded && !saving && accounts.isNotEmpty(),
                onClick = {
                    saving = true
                    errors = emptyList()
                    storageFailed = false
                    val form = DebtEntryForm(
                        personId = personId,
                        personName = personName,
                        direction = direction,
                        amountText = amountText,
                        fundingAccountId = accountId,
                        dueDate = dueDate,
                    )
                    scope.launch {
                        val outcome = try {
                            withContext(Dispatchers.IO) {
                                DebtEntryFlow.submit(repo, form, people, localDate(Instant.now()), Instant.now())
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            storageFailed = true
                            saving = false
                            return@launch
                        }
                        when (outcome) {
                            is DebtEntryOutcome.Saved -> onSaved()
                            is DebtEntryOutcome.Refused -> {
                                errors = outcome.errors
                                saving = false
                            }
                        }
                    }
                },
            ) { Text(stringResource(R.string.debt_entry_save)) }
            TextButton(enabled = !saving, onClick = onCancel) { Text(stringResource(R.string.debt_entry_cancel)) }
        }
    }
}

internal fun debtFilterText(filter: DebtFilter): Int = when (filter) {
    DebtFilter.ALL -> R.string.debts_filter_all
    DebtFilter.OWED_TO_ME -> R.string.debts_filter_owed_to_me
    DebtFilter.I_OWE -> R.string.debts_filter_i_owe
    DebtFilter.LOANS -> R.string.debts_filter_loans
}

internal fun debtEntryErrorText(error: DebtEntryError): Int = when (error) {
    DebtEntryError.PERSON_BLANK -> R.string.debt_err_person_blank
    DebtEntryError.PERSON_TOO_LONG -> R.string.debt_err_person_long
    DebtEntryError.PERSON_AMBIGUOUS -> R.string.debt_err_person_ambiguous
    DebtEntryError.AMOUNT_INVALID -> R.string.debt_err_amount
    DebtEntryError.AMOUNT_NOT_POSITIVE -> R.string.debt_err_amount_positive
    DebtEntryError.ACCOUNT_MISSING -> R.string.debt_err_account
    DebtEntryError.REFUSED -> R.string.debt_err_refused
}
