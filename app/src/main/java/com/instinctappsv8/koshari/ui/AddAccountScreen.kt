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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.newId
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-001 create an account: name, kind, opening balance, and for a card or pay-later account the
 * limit and the cycle days. Nothing posts until the user presses Add, and the store call runs off
 * the main thread.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddAccountScreen(
    repo: LedgerRepository,
    // D-080: the opening date is the caller's, and there is no default: a default of the device's
    // date is what dated an opening balance a day ahead of the Cairo day the list reads, and a
    // required parameter cannot be silently omitted.
    today: LocalDate,
    initialKind: AccountKind = AccountKind.BANK,
    onCreated: () -> Unit,
    onCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val openingCategoryName = stringResource(R.string.opening_balance_category)
    var name by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    var opening by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableStateOf("") }
    var statementDay by rememberSaveable { mutableStateOf("") }
    var dueDay by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<AddAccountError?>(null) }
    // A double tap must not create two accounts and two opening postings.
    var submitting by remember { mutableStateOf(false) }
    // The submission's identity, saved with the draft. Recreation mid-write loses the result and
    // resets `submitting`, so the guard cannot be the flag alone: a resubmission carrying the same
    // id is answered with the account the first write already made.
    var submissionId by rememberSaveable { mutableStateOf(newId()) }

    // Cycle days belong to card and pay-later accounts; a limit belongs to a card only (F-003),
    // matching AddAccountFlow so the form never offers a field the logic ignores.
    val carriesCycle = kind == AccountKind.CARD || kind == AccountKind.PAYLATER
    val takesLimit = kind == AccountKind.CARD
    // F-005: the number belongs to a mobile wallet, so only a wallet is asked for one.
    val takesPhone = kind == AccountKind.WALLET

    Column(
        // The keyboard is an overlay on Android 15 and 16 (edge-to-edge is enforced at targetSdk
        // 36), so the form has to shrink for it: without this the Add button and the opening-balance
        // field sit under the keyboard on a short screen, and with the form fitting the viewport
        // there is nothing to scroll them back into view.
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.add_account_title), style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; error = null },
            singleLine = true,
            label = { Text(stringResource(R.string.account_name_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.account_kind_label), style = MaterialTheme.typography.bodyMedium)
        // Six labels do not fit on one line at 360dp in Arabic or at a large font scale, and a Row
        // pushes the last kinds off the screen where they cannot be reached at all. They wrap instead.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                AccountKind.CASH, AccountKind.BANK, AccountKind.WALLET,
                AccountKind.SAVINGS, AccountKind.CARD, AccountKind.PAYLATER,
            ).forEach { option ->
                FilterChip(
                    selected = option == kind,
                    onClick = { kind = option; error = null },
                    label = { Text(stringResource(kindLabel(option))) },
                )
            }
        }
        if (takesPhone) {
            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it; error = null },
                singleLine = true,
                label = { Text(stringResource(R.string.account_phone_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = opening,
            onValueChange = { opening = it; error = null },
            singleLine = true,
            label = { Text(stringResource(R.string.opening_balance_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (takesLimit) {
            OutlinedTextField(
                value = limit,
                onValueChange = { limit = it; error = null },
                singleLine = true,
                label = { Text(stringResource(R.string.credit_limit_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (carriesCycle) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = statementDay,
                    onValueChange = { statementDay = it; error = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.statement_day_label)) },
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = dueDay,
                    onValueChange = { dueDay = it; error = null },
                    singleLine = true,
                    label = { Text(stringResource(R.string.due_day_label)) },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(stringResource(R.string.cycle_help), style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !submitting,
                onClick = {
                    if (submitting) return@Button
                    submitting = true
                    val chosenKind = kind
                    val typedName = name
                    val typedOpening = opening
                    val typedLimit = limit
                    val typedStatement = statementDay
                    val typedDue = dueDay
                    val typedPhone = phone
                    scope.launch {
                        val outcome = withContext(Dispatchers.IO) {
                            AddAccountFlow.submit(
                                repo = repo,
                                name = typedName,
                                kind = chosenKind,
                                openingBalanceText = typedOpening,
                                creditLimitText = typedLimit,
                                statementDayText = typedStatement,
                                dueDayText = typedDue,
                                phoneNumberText = typedPhone,
                                today = today,
                                createdAt = Instant.now(),
                                openingCategoryName = openingCategoryName,
                                accountId = submissionId,
                            )
                        }
                        when (outcome) {
                            is AddAccountOutcome.Created -> onCreated()
                            is AddAccountOutcome.Refused -> {
                                error = outcome.error
                                submitting = false
                            }
                        }
                    }
                },
            ) { Text(stringResource(R.string.account_add)) }
            TextButton(onClick = onCancel, enabled = !submitting) { Text(stringResource(R.string.settle_cancel)) }
        }
        val shown = error?.let(::addAccountErrorText)
        if (shown != null) {
            Text(
                stringResource(shown),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private fun addAccountErrorText(error: AddAccountError): Int = when (error) {
    AddAccountError.NAME_BLANK -> R.string.err_name_blank
    AddAccountError.AMOUNT_INVALID -> R.string.err_amount_invalid
    AddAccountError.LIMIT_INVALID -> R.string.err_limit_invalid
    AddAccountError.DAYS_INVALID -> R.string.err_days_invalid
    AddAccountError.REFUSED -> R.string.err_account_refused
    AddAccountError.ALREADY_SAVED -> R.string.err_account_already_saved
}
