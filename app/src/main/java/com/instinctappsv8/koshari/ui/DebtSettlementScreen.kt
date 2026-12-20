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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SettleDebt
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.plans.Debt
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.SettlementKind
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SettlementDetail(val debt: Debt, val person: String, val accounts: List<Account>)

/** F-062: one named debt, its recorded settlements, and the form for one actual payment. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DebtSettlementScreen(
    repo: LedgerRepository,
    debtId: String,
    onBack: () -> Unit,
    now: () -> Instant = Instant::now,
) {
    val scope = rememberCoroutineScope()
    val language = LocalConfiguration.current.locales[0].language
    val locale = Locale.forLanguageTag(language)
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, language)
    fun dateLabel(date: LocalDate) = EntryFlow.dateLabel(date, locale, arabicDigits)

    var detail by remember(repo, debtId) { mutableStateOf<SettlementDetail?>(null) }
    var readFailed by remember(repo, debtId) { mutableStateOf(false) }
    var reload by remember(repo, debtId) { mutableStateOf(0) }
    var saving by remember(repo, debtId) { mutableStateOf(false) }
    var saveFailed by remember(repo, debtId) { mutableStateOf(false) }
    // Deliberately not saveable. A draft amount that survived recreation could be recorded a second
    // time after the first write had already reduced the balance, and this screen cannot delete a
    // settlement. Losing the typed amount on a rotation is the smaller cost.
    var amountText by remember(debtId) { mutableStateOf("") }
    var accountId by rememberSaveable(debtId) { mutableStateOf<String?>(null) }
    var dateEpoch by rememberSaveable(debtId) { mutableStateOf(localDate(now()).toEpochDay()) }
    var choosingDate by rememberSaveable(debtId) { mutableStateOf(false) }

    LaunchedEffect(repo, debtId, reload) {
        try {
            detail = withContext(Dispatchers.IO) {
                val debt = repo.loadDebts().single { it.id == debtId }
                val person = debt.personId?.let { id -> repo.loadPeople().firstOrNull { it.id == id }?.name }
                SettlementDetail(debt, person ?: debt.counterparty, TransferFlow.selectableAccounts(repo.readStored()))
            }
            readFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            readFailed = true
        }
    }

    BackHandler { if (!saving) onBack() }
    Column(
        modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.debt_settlement_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(enabled = !saving, onClick = onBack) { Text(stringResource(R.string.detail_close)) }
        }
        if (readFailed) {
            Text(stringResource(R.string.debts_err_storage))
            TextButton(onClick = { reload++ }) { Text(stringResource(R.string.debt_settlement_retry)) }
            return@Column
        }
        val current = detail ?: return@Column
        val debt = current.debt
        val lent = debt.direction == DebtDirection.LENT
        val paymentLabel = if (lent) R.string.debt_settlement_received else R.string.debt_settlement_paid
        Text(current.person, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.debt_settlement_origin,
            stringResource(if (lent) R.string.debt_entry_lent else R.string.debt_entry_borrowed), dateLabel(debt.date)))
        Text(stringResource(R.string.debt_settlement_principal, moneyText(debt.principal)))
        Text(stringResource(R.string.debts_total, moneyText(debt.outstanding)), style = MaterialTheme.typography.titleMedium)
        if (debt.closed) Text(stringResource(R.string.debts_closed))

        HorizontalDivider()
        Text(stringResource(R.string.debt_settlement_history), style = MaterialTheme.typography.titleMedium)
        if (debt.settlements.isEmpty()) Text(stringResource(R.string.debt_settlement_history_empty))
        debt.ordered.asReversed().forEach { entry ->
            val kind = if (entry.kind == SettlementKind.WRITE_OFF) R.string.debt_settlement_written_off else paymentLabel
            Text(stringResource(R.string.debt_settlement_history_line, dateLabel(entry.date), stringResource(kind), moneyText(entry.amount)))
            debt.corrections.firstOrNull { it.settlementId == entry.id }?.let { correction ->
                Text(stringResource(R.string.debt_settlement_corrected, dateLabel(correction.date)),
                    style = MaterialTheme.typography.bodySmall)
            }
        }

        if (debt.closed) return@Column
        HorizontalDivider()
        Text(stringResource(if (lent) R.string.debt_settlement_collect_title else R.string.debt_settlement_repay_title),
            style = MaterialTheme.typography.titleMedium)
        val date = LocalDate.ofEpochDay(dateEpoch)
        val today = localDate(now())
        val dateOk = date >= debt.date && date <= today
        if (choosingDate) {
            val picker = rememberDatePickerState(
                initialSelectedDateMillis = datePickerMillis(date),
                selectableDates = remember(debt.date, today) {
                    object : SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                            dateFromPickerMillis(utcTimeMillis) in debt.date..today
                    }
                },
            )
            DatePickerDialog(
                onDismissRequest = { choosingDate = false },
                confirmButton = {
                    TextButton(onClick = {
                        picker.selectedDateMillis?.let { dateEpoch = dateFromPickerMillis(it).toEpochDay() }
                        choosingDate = false
                    }) { Text(stringResource(R.string.debt_settlement_use_date)) }
                },
                dismissButton = {
                    TextButton(onClick = { choosingDate = false }) { Text(stringResource(R.string.debt_entry_cancel)) }
                },
            ) { DatePicker(state = picker) }
        }
        TextButton(enabled = !saving, onClick = { choosingDate = true }) {
            Text(stringResource(R.string.debt_settlement_date, dateLabel(date)))
        }
        if (!dateOk) Text(stringResource(R.string.debt_settlement_bad_date), color = MaterialTheme.colorScheme.error)
        val amount = DebtEntryFlow.parseAmount(amountText)
        val max = if (dateOk) minOf(debt.outstanding, debt.minOutstandingFrom(date)) else debt.outstanding
        OutlinedTextField(
            value = amountText,
            onValueChange = { amountText = it },
            modifier = Modifier.fillMaxWidth(),
            enabled = !saving,
            label = { Text(stringResource(R.string.debt_entry_amount)) },
            singleLine = true,
            isError = amountText.isNotBlank() && (amount == null || amount.minor <= 0L || amount > max),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        if (amount != null && amount > max) {
            Text(stringResource(R.string.debt_settlement_maximum, moneyText(max)), color = MaterialTheme.colorScheme.error)
        }
        Text(stringResource(if (lent) R.string.debt_settlement_account_to else R.string.debt_settlement_account_from))
        val labels = current.accounts.associate { account ->
            account.id to stringResource(R.string.debt_settlement_account_label, account.name, stringResource(kindLabel(account.kind)))
        }
        val sharedLabels = labels.values.groupingBy { it }.eachCount()
        val selectable = current.accounts.filter { sharedLabels[labels[it.id]] == 1 }
        if (current.accounts.isEmpty()) Text(stringResource(R.string.debt_settlement_no_accounts))
        if (selectable.size < current.accounts.size) Text(stringResource(R.string.debt_settlement_duplicate_accounts))
        selectable.forEach { account ->
            FilterChip(
                selected = account.id == accountId,
                onClick = { accountId = account.id },
                enabled = !saving,
                label = { Text(labels.getValue(account.id)) },
            )
        }
        if (saveFailed) Text(stringResource(R.string.debt_settlement_save_failed), color = MaterialTheme.colorScheme.error)
        Button(
            enabled = !saving && dateOk && amount != null && amount.minor > 0 && amount <= max && selectable.any { it.id == accountId },
            onClick = {
                if (saving) return@Button
                val paid = amount ?: return@Button
                val selected = accountId ?: return@Button
                val createdAt = now()
                saving = true
                saveFailed = false
                scope.launch {
                    try {
                        val updated = withContext(Dispatchers.IO) {
                            require(date <= localDate(createdAt))
                            require(TransferFlow.selectableAccounts(repo.readStored()).any { it.id == selected })
                            SettleDebt(repo)(debtId, paid, selected, date, createdAt)
                        }
                        detail = current.copy(debt = updated)
                        amountText = ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        saveFailed = true
                    } finally {
                        saving = false
                    }
                }
            },
        ) { Text(stringResource(if (lent) R.string.debt_settlement_save_collection else R.string.debt_settlement_save_repayment)) }
    }
}
