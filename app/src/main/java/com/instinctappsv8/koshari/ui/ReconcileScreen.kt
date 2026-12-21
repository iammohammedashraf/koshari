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
import com.instinctappsv8.koshari.domain.loadAsOfWithPending
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Money

import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * F-009: reconcile an account against the figure the user actually counted.
 *
 * The screen says what will happen before it happens: the app's figure, the figure typed, and the
 * difference that would be posted as one adjustment with the reason given. When the two figures
 * already agree it says so and posts nothing (P-19), because a zero adjustment is a confirmation,
 * not a transaction.
 *
 * The rules live in [ReconcileFlow]; this shows what they say. The write runs off the main thread.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReconcileScreen(
    repo: LedgerRepository,
    onSaved: () -> Unit,
    onCancel: () -> Unit,
    // D-080: the date this reconciliation is for, defaulting to today's Cairo date. A parameter so a
    // test can reconcile a past day without moving the device clock.
    initialDate: LocalDate = localDate(Instant.now()),
) {
    // The date is drawn the way the rest of the app draws one: localised, and in the digit set the
    // user chose, so an Arabic screen does not show a mangled ISO string.
    val language = LocalConfiguration.current.locales[0].language
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, language)
    val locale = Locale(language)
    var accounts by remember { mutableStateOf<List<Account>>(emptyList()) }
    var categories by remember { mutableStateOf<List<Category>>(emptyList()) }
    // Kept as Money, not text: moneyText reads the locale and the hide-balance setting, so it can
    // only be called while the screen is being composed, not while the ledger is being loaded.
    var balances by remember { mutableStateOf<Map<String, Money>>(emptyMap()) }
    // D-080: which date the balances above were read for. While it is not the date on screen, the
    // figures belong to another day: they are not shown and Save stays disabled, because a balance
    // from one day against an adjustment dated another would post a correction nobody saw.
    var balancesDate by remember { mutableStateOf<LocalDate?>(null) }
    // D-081: the accounts whose as-of figure for this date cannot be represented at all. They stay
    // visible, they show no number, and they cannot be reconciled for this date; the rest of the
    // screen keeps working.
    var unavailable by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loaded by remember { mutableStateOf(false) }
    var accountId by remember { mutableStateOf<String?>(null) }
    var realBalanceText by remember { mutableStateOf("") }
    var categoryId by remember { mutableStateOf<String?>(null) }
    var reason by remember { mutableStateOf("") }
    // The app's calendar is Cairo (core-ledger localDate), not the device zone.
    var date by remember { mutableStateOf(initialDate) }
    var showDatePicker by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<List<ReconcileError>>(emptyList()) }
    var submitting by remember { mutableStateOf(false) }
    var saveRequested by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    // Two failures, kept apart: a read that failed and a write that failed. A date reload answers the
    // first and must not answer the second, or changing the date would hide a save that never landed
    // and re-enable Save without the posting having happened.
    val unavailableText = stringResource(R.string.reconcile_balance_unavailable)
    var loadFailed by remember { mutableStateOf(false) }
    var writeFailed by remember { mutableStateOf(false) }
    // Accounts whose due interest the ledger refused to post. Their figure is short by it, so they
    // cannot be reconciled until it lands: the adjustment would be computed from a balance the app
    // itself knows is incomplete.
    var interestPending by remember { mutableStateOf<Set<String>>(emptySet()) }

    // Item 25: system Back does what Cancel does, and does nothing while a save is in flight.
    // The handler stays ENABLED and swallows the press instead of being disabled: a disabled
    // callback is skipped and the press reaches the host, which closes the screen mid-write.
    BackHandler { if (!submitting) onCancel() }

    // D-080: the balance shown beside each account is read as of the date this reconciliation is
    // for, because that is the figure the adjustment will be computed against. It is keyed on the
    // date so picking another day re-reads the figures rather than showing the ones from the day the
    // screen opened.
    LaunchedEffect(date) {
        try {
            // The same boundary read the submit uses: the figures on screen carry the interest that
            // has come due, exactly as the adjustment will be computed. Reading the raw ledger here
            // showed a balance the save then disagreed with (issue 434).
            val asOf = withContext(Dispatchers.IO) { repo.loadAsOfWithPending(date) }
            val ledger = asOf.ledger
            interestPending = asOf.interestPendingOn
            accounts = ReconcileFlow.selectableAccounts(ledger)
            categories = ReconcileFlow.reasonCategories(ledger)
            // D-081: one account's unrepresentable figure is that account's state, not the
            // screen's. Only the numeric failure is contained here; anything else the read throws
            // is still the screen-level failure it was.
            val figures = accounts.associate { account ->
                account.id to try {
                    ledger.balanceAsOf(account.id, date)
                } catch (e: ArithmeticException) {
                    null
                }
            }
            balances = figures.filterValues { it != null }.mapValues { requireNotNull(it.value) }
            unavailable = figures.filterValues { it == null }.keys
            balancesDate = date
            accountId = accountId ?: accounts.firstOrNull { it.id !in unavailable }?.id
            categoryId = categoryId ?: categories.firstOrNull()?.id
            loaded = true
            // A reload that answers clears the read failure the previous date hit. The write failure
            // is a different state and is left alone.
            loadFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadFailed = true
        }
    }

    LaunchedEffect(saveRequested) {
        if (!saveRequested) return@LaunchedEffect
        val form = ReconcileForm(
            accountId = accountId,
            realBalanceText = realBalanceText,
            reasonCategoryId = categoryId,
            date = date,
            reason = reason,
        )
        val outcome = try {
            withContext(Dispatchers.IO) { ReconcileFlow.submit(repo, form, Instant.now()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nothing was posted; the form keeps what was typed and says the write failed.
            writeFailed = true
            submitting = false
            saveRequested = false
            return@LaunchedEffect
        }
        when (outcome) {
            is ReconcileOutcome.Adjusted -> onSaved()
            // Nothing was posted, so the screen says the figures agreed and lets the user close.
            is ReconcileOutcome.Confirmed -> {
                confirmed = true
                submitting = false
                saveRequested = false
            }
            is ReconcileOutcome.Refused -> {
                refused = outcome.errors
                submitting = false
                saveRequested = false
            }
        }
    }

    // A confirmation describes the figures as they were typed. Change any of them and it now
    // describes something the user is not looking at, so it goes.
    LaunchedEffect(accountId, realBalanceText, categoryId, reason, date) {
        confirmed = false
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
        Text(stringResource(R.string.reconcile_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.reconcile_explain), style = MaterialTheme.typography.bodyMedium)

        Text(stringResource(R.string.reconcile_account), style = MaterialTheme.typography.bodyMedium)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            accounts.forEach { account ->
                FilterChip(
                    selected = account.id == accountId,
                    enabled = !submitting,
                    onClick = { accountId = account.id },
                    label = {
                        val balance = balances[account.id].takeIf { balancesDate == date }
                        Text(
                            when {
                                balancesDate == date && account.id in unavailable ->
                                    account.name + "  " + unavailableText
                                balance == null -> account.name
                                else -> account.name + "  " + moneyText(balance)
                            },
                        )
                    },
                )
            }
        }

        OutlinedTextField(
            value = realBalanceText,
            onValueChange = { realBalanceText = it },
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.reconcile_real_balance)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )

        Text(stringResource(R.string.reconcile_reason_category), style = MaterialTheme.typography.bodyMedium)
        if (categories.isEmpty()) {
            Text(stringResource(R.string.reconcile_category_empty), style = MaterialTheme.typography.bodyMedium)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            categories.forEach { category ->
                FilterChip(
                    selected = category.id == categoryId,
                    enabled = !submitting,
                    onClick = { categoryId = category.id },
                    label = { Text(category.name) },
                )
            }
        }

        OutlinedTextField(
            value = reason,
            onValueChange = { reason = it },
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.reconcile_reason)) },
            singleLine = true,
        )

        Text(stringResource(R.string.entry_date), style = MaterialTheme.typography.bodyMedium)
        // A save in flight belongs to the form it was submitted for: the date, the account, the
        // category, the figure and the reason are all locked until the answer arrives, so a late
        // "the figures agreed" cannot end up beside a different day or a different figure.
        TextButton(enabled = !submitting, onClick = { showDatePicker = true }) {
            Text(EntryFlow.dateLabel(date, locale, arabicDigits))
        }

        if (refused.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                refused.forEach { error ->
                    Text(stringResource(reconcileErrorText(error)), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (confirmed) {
            Text(stringResource(R.string.reconcile_confirmed), style = MaterialTheme.typography.bodyMedium)
        }

        if (loadFailed || writeFailed) {
            Text(stringResource(R.string.reconcile_err_storage), style = MaterialTheme.typography.bodyMedium)
        }

        // D-081: when every account's figure for this date is unrepresentable, the screen says so
        // rather than leaving a disabled Save with no reason beside it.
        if (balancesDate == date && accounts.isNotEmpty() && unavailable.size == accounts.size) {
            Text(
                stringResource(R.string.reconcile_no_account_reconcilable),
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = loaded && !submitting && !loadFailed && balancesDate == date &&
                    accountId?.let { it in balances } == true &&
                    accountId?.let { it in interestPending } != true &&
                    accounts.isNotEmpty() && categories.isNotEmpty(),
                onClick = { submitting = true; confirmed = false; writeFailed = false; saveRequested = true },
            ) { Text(stringResource(R.string.entry_save)) }
            TextButton(enabled = !submitting, onClick = onCancel) { Text(stringResource(R.string.settle_cancel)) }
        }
    }
}

internal fun reconcileErrorText(error: ReconcileError): Int = when (error) {
    ReconcileError.ACCOUNT_MISSING -> R.string.reconcile_err_account
    ReconcileError.ACCOUNT_ARCHIVED -> R.string.reconcile_err_archived
    ReconcileError.BALANCE_INVALID -> R.string.reconcile_err_balance
    ReconcileError.CATEGORY_MISSING -> R.string.reconcile_err_category
    ReconcileError.REASON_BLANK -> R.string.reconcile_err_reason
    ReconcileError.REASON_TOO_LONG -> R.string.reconcile_err_reason_long
    ReconcileError.INTEREST_PENDING -> R.string.reconcile_err_interest_pending
}
