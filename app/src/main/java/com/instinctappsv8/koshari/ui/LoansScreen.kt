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
import androidx.compose.material3.AlertDialog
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import com.instinctappsv8.koshari.ledger.millisUntilNextCairoMidnight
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
import com.instinctappsv8.koshari.domain.PayLoan
import com.instinctappsv8.koshari.domain.PayoffLoan
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.Loan
import com.instinctappsv8.koshari.plans.LoanRow
import com.instinctappsv8.koshari.plans.loanOutstanding
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-064 and F-065, the surface: the loans the user carries, a form that opens one, and a loan's own
 * page with its schedule, a payment and an early payoff.
 *
 * The money is never computed here. [LoansView] only decides what the list shows and in which order,
 * and [loanOutstanding] decides what a loan still owes; a payment and a payoff go through [PayLoan]
 * and [PayoffLoan], which keep every rule about how a payment lands and what a payoff costs.
 */
@Composable
internal fun LoansScreen(
    repo: LedgerRepository,
    onClose: () -> Unit,
    now: () -> Instant = Instant::now,
    // The app's day is Cairo's, and a screen left open across midnight must not date a payment to
    // the day before. Both are parameters so a test can hold the clock still or move it.
    today: () -> LocalDate = { localDate(Instant.now()) },
    waitForNextDay: suspend (Long) -> Unit = { delay(it) },
    // How the new-loan form makes its draft id durable. A test supplies a failing one to prove that
    // a borrowing is not created when its identity cannot be written.
    persistDraft: ((String) -> Boolean)? = null,
) {
    val language = LocalConfiguration.current.locales[0].language
    val locale = Locale.forLanguageTag(language)
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, language)
    fun dateLabel(date: LocalDate) = EntryFlow.dateLabel(date, locale, arabicDigits)

    var ledger by remember(repo) { mutableStateOf<Ledger?>(null) }
    var loans by remember(repo) { mutableStateOf<List<Loan>>(emptyList()) }
    var accounts by remember(repo) { mutableStateOf<List<Account>>(emptyList()) }
    var categories by remember(repo) { mutableStateOf<List<Category>>(emptyList()) }
    var readFailed by remember(repo) { mutableStateOf(false) }
    var boundIds by remember(repo) { mutableStateOf<Set<String>>(emptySet()) }
    // True while the ledger has refused to post interest it knows is owed, so the list says so
    // rather than pretending every row is settled with the books.
    var recognitionPending by remember(repo) { mutableStateOf(false) }
    var version by remember(repo) { mutableStateOf(0) }
    var adding by rememberSaveable { mutableStateOf(false) }
    // The id the loan will be stored under, kept across a recreation so a second save of the same
    // form is refused by the ledger instead of posting a second principal.
    // The draft's id lives in the app's settings file, not only in this composition: a save can
    // commit after the screen that asked for it is gone, so the id has to survive leaving Loans.
    val context = androidx.compose.ui.platform.LocalContext.current
    var draftLoanId by rememberSaveable {
        mutableStateOf(
            com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanDraft(context) ?: "",
        )
    }
    var openLoanId by rememberSaveable { mutableStateOf<String?>(null) }

    var todayDate by remember { mutableStateOf(today()) }

    LaunchedEffect(repo, version) {
        try {
            val loaded = withContext(Dispatchers.IO) {
                val read = repo.readStored()
                Triple(read, repo.loadLoans(), repo.loadCategories())
            }
            ledger = loaded.first
            loans = loaded.second
            accounts = loaded.first.accounts.values.toList()
            categories = loaded.third.values.toList()
            boundIds = withContext(Dispatchers.IO) { LoanFlow.boundAccountIds(repo.loadDebts()) }
            readFailed = false
            // The catch-up is not this screen's any more: `repo.readStored()` recognises the interest that
            // has come due before it hands out a ledger, so every surface that reads a balance sees
            // it (issue 430). What is left here is the report, not the work - a row that has come due
            // and is still not recognised is one the ledger refused to post for, and the person is
            // told its expense is waiting rather than left with a figure that is quietly short.
            recognitionPending = loans.any { loan ->
                !loan.closed && loan.rows.any { row ->
                    !row.interestRecognised && !row.dueDate.isAfter(todayDate) && !row.interestDue.isZero()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            readFailed = true
        }
    }

    val current = ledger
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, waitForNextDay) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                // Only a day that actually turned re-reads: a loop that bumped the version every
                // pass would reload the ledger on every frame and never let the screen settle.
                val nowDay = today()
                if (nowDay != todayDate) {
                    todayDate = nowDay
                    version++
                }
                waitForNextDay(millisUntilNextCairoMidnight(Instant.now()))
            }
        }
    }

    if (readFailed) {
        Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(stringResource(R.string.loan_read_failed))
            TextButton(onClick = { version++ }) { Text(stringResource(R.string.loan_retry)) }
            TextButton(onClick = onClose) { Text(stringResource(R.string.loan_close)) }
        }
        return
    }

    if (current == null) return

    val open = openLoanId?.let { id -> loans.firstOrNull { it.id == id } }

    when {
        adding -> LoanFormScreen(
            accounts = accounts,
            boundIds = boundIds,
            categories = categories,
            dateLabel = ::dateLabel,
            today = todayDate,
            // Cancelling re-reads the list: a save that committed before a recreation reaches the
            // form as a draft whose loan is already stored, so the list it returns to has to be
            // read again rather than shown as it was before the save.
            onCancel = {
                adding = false
                version++
            },
            onSaved = { loan ->
                adding = false
                openLoanId = loan.id
                // Stored under its id, so the attempt is over and the next one starts fresh.
                com.instinctappsv8.koshari.settings.PrefsSettingsStore.setPendingLoanDraft(context, null)
                draftLoanId = ""
                version++
            },
            draftLoanId = draftLoanId,
            onAlreadySaved = { loanId ->
                // The save this form was trying to make had already committed — the composition died
                // between the commit and the callback — so the loan is opened rather than reported
                // as a refusal the user would not understand.
                adding = false
                openLoanId = loanId
                com.instinctappsv8.koshari.settings.PrefsSettingsStore.setPendingLoanDraft(context, null)
                draftLoanId = ""
                version++
            },
            repo = repo,
            now = now,
            persistDraft = persistDraft,
        )

        open != null -> LoanDetailScreen(
            repo = repo,
            ledger = current,
            loan = open,
            accounts = accounts,
            boundIds = boundIds,
            today = todayDate,
            dateLabel = ::dateLabel,
            onBack = {
                openLoanId = null
                version++
            },
            onChanged = { version++ },
            now = now,
        )

        else -> LoansList(
            ledger = current,
            recognitionPending = recognitionPending,
            loans = loans,
            accounts = accounts,
            today = todayDate,
            dateLabel = ::dateLabel,
            onNew = {
                // The id is kept until a loan is stored under it, across leaving the screen too. A
                // cancelled draft may have had its save commit while the screen was gone - the
                // cancel read can run before the write lands - so re-entering the same borrowing
                // keeps the id and the ledger refuses the second principal instead of posting it
                // under a fresh one. A borrowing whose loan is already stored gets a fresh id.
                val kept = com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanDraft(context)
                draftLoanId = if (kept.isNullOrBlank() || loans.any { it.id == kept }) {
                    com.instinctappsv8.koshari.ledger.newId().also {
                        com.instinctappsv8.koshari.settings.PrefsSettingsStore.setPendingLoanDraft(context, it)
                    }
                } else {
                    kept
                }
                adding = true
            },
            onOpen = { openLoanId = it.id },
            onClose = onClose,
        )
    }
}

@Composable
private fun LoansList(
    ledger: Ledger,
    recognitionPending: Boolean,
    loans: List<Loan>,
    accounts: List<Account>,
    today: LocalDate,
    dateLabel: (LocalDate) -> String,
    onNew: () -> Unit,
    onOpen: (Loan) -> Unit,
    onClose: () -> Unit,
) {
    val rows = remember(ledger, loans, accounts, today) { LoansView.rows(ledger, loans, accounts, today) }
    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.loan_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onClose) { Text(stringResource(R.string.loan_close)) }
        }
        LoansView.outstanding(rows).forEach { total ->
            Text(stringResource(R.string.loan_total, moneyText(total)),
                style = MaterialTheme.typography.titleMedium)
        }
        Button(onClick = onNew) { Text(stringResource(R.string.loan_new)) }
        if (recognitionPending) Text(stringResource(R.string.loan_recognition_pending))
        if (rows.isEmpty()) Text(stringResource(R.string.loan_empty))
        rows.forEach { row ->
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onOpen(row.loan) }) {
                    Text(row.accountName.ifBlank { stringResource(R.string.loan_title) })
                }
                Text(stringResource(R.string.loan_principal, moneyText(row.loan.principal)))
                Text(stringResource(R.string.loan_outstanding, moneyText(row.outstanding)))
                if (row.loan.closed) {
                    Text(stringResource(R.string.loan_closed))
                } else {
                    val next = row.next
                    if (next == null) Text(stringResource(R.string.loan_no_next))
                    else Text(stringResource(R.string.loan_next_due, dateLabel(next.dueDate),
                        moneyText(next.principalDue - next.paidPrincipal + (next.interestDue - next.paidInterest) + (next.feesDue - next.paidFees))))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun LoanFormScreen(
    repo: LedgerRepository,
    accounts: List<Account>,
    boundIds: Set<String>,
    draftLoanId: String,
    onAlreadySaved: (String) -> Unit,
    categories: List<Category>,
    dateLabel: (LocalDate) -> String,
    today: LocalDate,
    onCancel: () -> Unit,
    onSaved: (Loan) -> Unit,
    now: () -> Instant,
    /**
     * Makes the draft id durable, and says whether it landed. Creation waits on the answer: a
     * borrowing posted under an id that never reached the disk has no identity to refuse a second
     * principal with, which is the duplicate this whole marker exists to prevent. Injectable so a
     * test can make the write fail and see that nothing is created.
     */
    persistDraft: ((String) -> Boolean)? = null,
) {
    val scope = rememberCoroutineScope()
    // The marker's write, as the screen performs it. A caller may supply its own, so a test can make
    // the write fail and see that no borrowing is created under an id that never reached the disk.
    val context = androidx.compose.ui.platform.LocalContext.current
    val persist = persistDraft ?: { id: String ->
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.setPendingLoanDraft(context, id)
    }
    var form by rememberSaveable(stateSaver = LoanFormSaver) {
        // A loan is usually entered on the day the money arrived, with the first row a month out;
        // both stay editable.
        mutableStateOf(LoanForm(date = today, firstDueDate = today.plusMonths(1)))
    }
    var errors by remember { mutableStateOf<List<LoanError>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var choosingFirstDue by remember { mutableStateOf(false) }
    var choosingDate by remember { mutableStateOf(false) }

    val loanAccounts = remember(accounts, boundIds) { LoanFlow.loanAccounts(accounts, boundIds) }
    val fundingAccounts = remember(accounts, boundIds) { LoanFlow.fundingAccounts(accounts, boundIds) }
    val interestCategories = remember(categories) { LoanFlow.interestCategories(categories) }

    fun errorText(error: LoanError): Int = when (error) {
        LoanError.LOAN_ACCOUNT_MISSING -> R.string.loan_err_loan_account
        LoanError.LOAN_ACCOUNT_NOT_LIABILITY -> R.string.loan_err_loan_account_kind
        LoanError.FUNDING_MISSING -> R.string.loan_err_funding
        LoanError.FUNDING_IS_LIABILITY -> R.string.loan_err_funding_kind
        LoanError.FUNDING_SAME_AS_LOAN -> R.string.loan_err_funding_same
        LoanError.CATEGORY_MISSING -> R.string.loan_err_category
        LoanError.CATEGORY_IS_CONTAINER -> R.string.loan_err_category_container
        LoanError.CATEGORY_NOT_SPENDING -> R.string.loan_err_category_not_spending
        LoanError.PRINCIPAL_INVALID -> R.string.loan_err_principal
        LoanError.PRINCIPAL_NOT_POSITIVE -> R.string.loan_err_principal_positive
        LoanError.RATE_INVALID -> R.string.loan_err_rate
        LoanError.RATE_NEGATIVE -> R.string.loan_err_rate_negative
        LoanError.YEARS_INVALID -> R.string.loan_err_years
        LoanError.YEARS_NOT_POSITIVE -> R.string.loan_err_years_positive
        LoanError.FIXED_INVALID -> R.string.loan_err_fixed
        LoanError.FIXED_NEGATIVE -> R.string.loan_err_fixed_negative
        LoanError.COUNT_INVALID -> R.string.loan_err_count
        LoanError.FIRST_DUE_MISSING -> R.string.loan_err_first_due
        LoanError.FIRST_DUE_BEFORE_DATE -> R.string.loan_err_first_due_before
        LoanError.REFUSED -> R.string.loan_err_refused
    }

    Column(modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.loan_new), style = MaterialTheme.typography.headlineSmall)
            TextButton(enabled = !saving, onClick = onCancel) { Text(stringResource(R.string.loan_close)) }
        }
        Text(stringResource(R.string.loan_loan_account), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            loanAccounts.forEach { account ->
                FilterChip(selected = account.id == form.loanAccountId, enabled = !saving,
                    onClick = { form = form.copy(loanAccountId = account.id) },
                    label = { Text(account.name) })
            }
        }
        Text(stringResource(R.string.loan_funding_account), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fundingAccounts.forEach { account ->
                FilterChip(selected = account.id == form.fundingAccountId, enabled = !saving,
                    onClick = { form = form.copy(fundingAccountId = account.id) },
                    label = { Text(account.name) })
            }
        }
        Text(stringResource(R.string.loan_interest_category), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            interestCategories.forEach { category ->
                FilterChip(selected = category.id == form.interestCategoryId, enabled = !saving,
                    onClick = { form = form.copy(interestCategoryId = category.id) },
                    label = { Text(category.name) })
            }
        }
        OutlinedTextField(value = form.principalText, enabled = !saving,
            onValueChange = { form = form.copy(principalText = it) },
            label = { Text(stringResource(R.string.loan_principal_field)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = form.mode == LoanInterestMode.PERCENT, enabled = !saving,
                onClick = { form = form.copy(mode = LoanInterestMode.PERCENT) },
                label = { Text(stringResource(R.string.loan_mode_percent)) })
            FilterChip(selected = form.mode == LoanInterestMode.FIXED, enabled = !saving,
                onClick = { form = form.copy(mode = LoanInterestMode.FIXED) },
                label = { Text(stringResource(R.string.loan_mode_fixed)) })
        }
        if (form.mode == LoanInterestMode.PERCENT) {
            OutlinedTextField(value = form.rateText, enabled = !saving,
                onValueChange = { form = form.copy(rateText = it) },
                label = { Text(stringResource(R.string.loan_rate)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            OutlinedTextField(value = form.yearsText, enabled = !saving,
                onValueChange = { form = form.copy(yearsText = it) },
                label = { Text(stringResource(R.string.loan_years)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
        } else {
            OutlinedTextField(value = form.fixedText, enabled = !saving,
                onValueChange = { form = form.copy(fixedText = it) },
                label = { Text(stringResource(R.string.loan_fixed)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
        }
        Text(stringResource(R.string.loan_timing), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                InterestTiming.SPREAD_EVENLY to R.string.loan_timing_spread,
                InterestTiming.ALL_FIRST to R.string.loan_timing_first,
                InterestTiming.ALL_LAST to R.string.loan_timing_last,
            ).forEach { (timing, label) ->
                FilterChip(selected = form.timing == timing, enabled = !saving,
                    onClick = { form = form.copy(timing = timing) },
                    label = { Text(stringResource(label)) })
            }
        }
        OutlinedTextField(value = form.countText, enabled = !saving,
            onValueChange = { form = form.copy(countText = it) },
            label = { Text(stringResource(R.string.loan_count)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        TextButton(enabled = !saving, onClick = { choosingFirstDue = true }) {
            Text(stringResource(R.string.loan_first_due, dateLabel(form.firstDueDate ?: form.date)))
        }
        TextButton(enabled = !saving, onClick = { choosingDate = true }) {
            Text(stringResource(R.string.loan_date, dateLabel(form.date)))
        }
        if (errors.isNotEmpty()) {
            errors.forEach { Text(stringResource(errorText(it)), color = MaterialTheme.colorScheme.error) }
        }
        if (saveFailed) Text(stringResource(R.string.loan_save_failed), color = MaterialTheme.colorScheme.error)
        Button(enabled = !saving, onClick = {
            val found = LoanFlow.validate(form, accounts, categories)
            errors = found
            if (found.isNotEmpty()) return@Button
            saving = true
            saveFailed = false
            scope.launch {
                try {
                    // The id is made durable before anything is posted, and creation waits on the
                    // answer: a loan entered under a marker that did not land could be entered again
                    // under a fresh id, and its principal would post twice (issue 447).
                    val durable = withContext(Dispatchers.IO) { persist(draftLoanId) }
                    if (!durable) {
                        saveFailed = true
                        return@launch
                    }
                    val result = withContext(Dispatchers.IO) {
                        LoanFlow.create(repo, form, now(), draftLoanId)
                    }
                    val loan = result.getOrNull()
                    if (loan == null) {
                        val landed = withContext(Dispatchers.IO) { repo.loadLoans().any { it.id == draftLoanId } }
                        if (landed) onAlreadySaved(draftLoanId) else errors = listOf(LoanError.REFUSED)
                    } else {
                        onSaved(loan)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    saveFailed = true
                } finally {
                    saving = false
                }
            }
        }) { Text(stringResource(R.string.loan_save)) }
    }

    if (choosingFirstDue) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = (form.firstDueDate ?: form.date).toEpochDay() * 86_400_000L)
        DatePickerDialog(onDismissRequest = { choosingFirstDue = false }, confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { millis ->
                    form = form.copy(firstDueDate = LocalDate.ofEpochDay(millis / 86_400_000L))
                }
                choosingFirstDue = false
            }) { Text(stringResource(R.string.loan_save)) }
        }, dismissButton = {
            TextButton(onClick = { choosingFirstDue = false }) { Text(stringResource(R.string.loan_payoff_no)) }
        }) { DatePicker(state = picker) }
    }
    if (choosingDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = form.date.toEpochDay() * 86_400_000L)
        DatePickerDialog(onDismissRequest = { choosingDate = false }, confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { millis ->
                    form = form.copy(date = LocalDate.ofEpochDay(millis / 86_400_000L))
                }
                choosingDate = false
            }) { Text(stringResource(R.string.loan_save)) }
        }, dismissButton = {
            TextButton(onClick = { choosingDate = false }) { Text(stringResource(R.string.loan_payoff_no)) }
        }) { DatePicker(state = picker) }
    }
}

@Composable
private fun LoanDetailScreen(
    repo: LedgerRepository,
    ledger: Ledger,
    loan: Loan,
    accounts: List<Account>,
    boundIds: Set<String>,
    today: LocalDate,
    dateLabel: (LocalDate) -> String,
    onBack: () -> Unit,
    onChanged: () -> Unit,
    now: () -> Instant,
) {
    val scope = rememberCoroutineScope()
    val outstanding = remember(ledger, loan, today) { ledger.loanOutstanding(loan, today) }
    // Every row paid is a discharged obligation: closing it posts nothing, and the quote field is
    // only for a closing charge the lender actually made.
    val fullyPaid = remember(loan) { !loan.closed && loan.rows.all { it.complete } }
    val fundingAccounts = remember(accounts, boundIds) { LoanFlow.fundingAccounts(accounts, boundIds) }
    var amountText by remember(loan.id) { mutableStateOf("") }
    var fundingAccountId by rememberSaveable(loan.id) { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var confirmingPayoff by remember { mutableStateOf(false) }
    // This loan's payment attempt, as one id and nothing else. The amount and the account a payment
    // was made for belong to the ledger, which wrote them: a screen that also kept them was a second
    // authority on whether the attempt landed, and that shared ownership is what issue 427 removes.
    val context = androidx.compose.ui.platform.LocalContext.current
    // A new id, written durably before it is used, so a payment that commits while this screen is
    // gone is still recognised as the same payment rather than posted a second time.
    fun freshAttempt(): String {
        val id = com.instinctappsv8.koshari.ledger.newId()
        com.instinctappsv8.koshari.settings.PrefsSettingsStore.putPendingLoanPayment(context, loan.id, id)
        return id
    }
    var attemptId by remember(loan.id) {
        mutableStateOf(
            com.instinctappsv8.koshari.settings.PrefsSettingsStore.pendingLoanPayment(context, loan.id)
                ?: freshAttempt(),
        )
    }
    // A payment that was submitted and never acknowledged, because the process died between the
    // commit and this screen hearing about it, is settled against the ledger when the loan is opened
    // again: the person is told their payment is recorded rather than left to guess or pay twice.
    // Reconciling is not a new payment, so the limit that governs a new one does not apply to it.
    var settled by remember(loan.id) { mutableStateOf(false) }
    // True while the attempt is being settled. The form stays closed until the ledger has answered:
    // the answer is what the screen draws, so there is nothing to draw while it is out.
    var reconciling by remember(loan.id) { mutableStateOf(true) }
    // The ledger did not answer, so nothing is known about the attempt. The form stays closed until
    // it does, rather than letting a payment be made over an attempt nobody has settled.
    var reconcileFailed by remember(loan.id) { mutableStateOf(false) }
    // Every control that moves money or changes the attempt waits on the same two flags, so the
    // payment, the payoff and the funding chips cannot disagree about whether the form is open.
    val formOpen = !saving && !reconciling && !reconcileFailed
    var reconcileRound by remember(loan.id) { mutableStateOf(0) }
    LaunchedEffect(loan.id, reconcileRound) {
        reconciling = true
        try {
            val outcome = withContext(Dispatchers.IO) {
                com.instinctappsv8.koshari.domain.ReconcileLoanPayment(repo)(loan.id, attemptId)
            }
            when (outcome) {
                // The payment is in the ledger, so this attempt is finished: the loan is re-read to
                // show the payment as made, and the next payment gets an id of its own.
                is com.instinctappsv8.koshari.domain.LoanPaymentReconciliation.Recorded -> {
                    settled = true
                    onChanged()
                    attemptId = freshAttempt()
                }

                // The id is held by a different payment, so this attempt can never settle under it.
                // It moves to a new id rather than leaving the loan unpayable.
                is com.instinctappsv8.koshari.domain.LoanPaymentReconciliation.IdTakenByAnotherPayment ->
                    attemptId = freshAttempt()

                // Nothing is recorded under it. The attempt keeps its id rather than being
                // abandoned: a payment that commits after this check is still recognised on the next
                // ask, so it is acknowledged instead of being swallowed by a later one.
                is com.instinctappsv8.koshari.domain.LoanPaymentReconciliation.NotRecorded -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            reconcileFailed = true
        } finally {
            reconciling = false
        }
    }
    // P-07: the lender's payoff quote is the user's figure, not the schedule's. It starts at what
    // the loan still owes, which is the usual answer, and stays editable.
    var payoffText by remember(loan.id) { mutableStateOf("") }
    val amount = LoanFlow.parseAmount(amountText)

    Column(modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.loan_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(enabled = !saving, onClick = onBack) { Text(stringResource(R.string.loan_back)) }
        }
        Text(stringResource(R.string.loan_principal, moneyText(loan.principal)))
        Text(stringResource(R.string.loan_outstanding, moneyText(outstanding)),
            style = MaterialTheme.typography.titleMedium)
        if (loan.closed) Text(stringResource(R.string.loan_closed))
        Text(stringResource(R.string.loan_schedule), style = MaterialTheme.typography.titleSmall)
        loan.rows.forEach { row ->
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.loan_row_due, dateLabel(row.dueDate)))
                Text(stringResource(R.string.loan_row_amounts, moneyText(row.principalDue), moneyText(row.interestDue)))
                if (row.complete) {
                    Text(stringResource(R.string.loan_row_complete))
                } else if (!(row.paidPrincipal.isZero() && row.paidInterest.isZero() && row.paidFees.isZero())) {
                    Text(stringResource(R.string.loan_row_paid,
                        moneyText(row.paidPrincipal + row.paidInterest + row.paidFees),
                        moneyText(row.principalDue + row.interestDue + row.feesDue)))
                }
            }
        }
        if (!loan.closed) {
            OutlinedTextField(value = amountText, enabled = !saving,
                onValueChange = { amountText = it },
                label = { Text(stringResource(R.string.loan_pay_amount)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            Text(stringResource(R.string.loan_pay_max, moneyText(outstanding)))
            Text(stringResource(R.string.loan_pay_from), style = MaterialTheme.typography.titleSmall)
            if (fundingAccounts.isEmpty()) Text(stringResource(R.string.loan_pay_no_accounts))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fundingAccounts.forEach { account ->
                    FilterChip(selected = account.id == fundingAccountId,
                        enabled = formOpen,
                        onClick = { fundingAccountId = account.id },
                        label = { Text(account.name) })
                }
            }
            if (failed) Text(stringResource(R.string.loan_pay_failed), color = MaterialTheme.colorScheme.error)
            if (settled) Text(stringResource(R.string.loan_pay_recorded))
            if (reconcileFailed) {
                Text(stringResource(R.string.loan_pay_reconcile_failed), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = {
                    reconcileFailed = false
                    reconciling = true
                    reconcileRound++
                }) { Text(stringResource(R.string.loan_pay_reconcile_retry)) }
            }
            Button(
                enabled = formOpen && amount != null && amount.minor > 0L && amount <= outstanding &&
                    fundingAccounts.any { it.id == fundingAccountId },
                onClick = {
                    val paid = amount ?: return@Button
                    val from = fundingAccountId ?: return@Button
                    val paymentId = attemptId
                    saving = true
                    failed = false
                    scope.launch {
                        try {
                            // The attempt's id is made durable before anything is posted. A payment
                            // that commits without a marker on disk can be retyped after a restart
                            // and posted a second time, because the ledger only knows the old id.
                            val persisted = withContext(Dispatchers.IO) {
                                com.instinctappsv8.koshari.settings.PrefsSettingsStore
                                    .putPendingLoanPayment(context, loan.id, paymentId)
                            }
                            if (!persisted) {
                                failed = true
                                return@launch
                            }
                            val result = withContext(Dispatchers.IO) {
                                LoanFlow.pay(repo, loan.id, paid, from, today, now(), paymentId)
                            }
                            if (result.isFailure) throw result.exceptionOrNull()!!
                            amountText = ""
                            // The payment is recorded, so this attempt is finished and the next one
                            // gets its own id.
                            attemptId = freshAttempt()
                            onChanged()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: com.instinctappsv8.koshari.domain.PaymentIdTakenByAnotherPayment) {
                            // The ledger holds that id for a different payment, so nothing could land
                            // under this attempt. That other payment is still money that moved on this
                            // loan, though, and it is settled before the attempt moves: rotating first
                            // would leave a payment the ledger recorded with nothing on screen
                            // acknowledging it, which is the unacknowledged money this issue is about.
                            val occupied = withContext(Dispatchers.IO) {
                                runCatching {
                                    com.instinctappsv8.koshari.domain.ReconcileLoanPayment(repo)(
                                        loan.id,
                                        paymentId,
                                    )
                                }.getOrNull()
                            }
                            if (occupied is com.instinctappsv8.koshari.domain.LoanPaymentReconciliation.Recorded) {
                                settled = true
                                onChanged()
                            }
                            // Only then does the attempt move to an id of its own, so the person is not
                            // left on a dead id with a failure they cannot get past by trying again.
                            attemptId = freshAttempt()
                            failed = true
                            reconcileRound++
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.loan_pay_save)) }
            if (fullyPaid) Text(stringResource(R.string.loan_close_paid))
            OutlinedTextField(value = payoffText, enabled = !saving,
                onValueChange = { payoffText = it },
                label = { Text(stringResource(R.string.loan_payoff_amount)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
            val charge = LoanFlow.parseAmount(payoffText)?.minor ?: 0L
            // A quote is a figure the lender gave: either a positive amount, or exactly zero when
            // the schedule is already paid and the loan closes at no charge. A negative figure is
            // not a quote, and a zero one on a loan that still owes would forgive what is owed.
            val typedQuote = LoanFlow.parseAmount(payoffText)
            val quoteUsable = typedQuote != null && charge >= 0L && (charge > 0L || fullyPaid)
            TextButton(
                // A payoff is a second writer on the same loan, so it waits for the same reasons the
                // payment button does: an attempt still being settled, or one whose check failed, is
                // an attempt whose terms the payoff could change underneath.
                enabled = formOpen && !loan.closed && quoteUsable &&
                    (charge == 0L || fundingAccounts.any { it.id == fundingAccountId }),
                onClick = { confirmingPayoff = true },
            ) { Text(stringResource(if (fullyPaid) R.string.loan_close_loan else R.string.loan_payoff)) }
        }
    }

    if (confirmingPayoff) {
        val from = fundingAccountId
        val accountName = fundingAccounts.firstOrNull { it.id == from }?.name.orEmpty()
        val quote = LoanFlow.parseAmount(payoffText) ?: Money.zero(loan.principal.currency)
        val noCharge = quote.minor == 0L
        AlertDialog(
            onDismissRequest = { confirmingPayoff = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (noCharge) Text(stringResource(R.string.loan_close_ask))
                    else {
                        Text(stringResource(R.string.loan_payoff_ask, moneyText(quote)))
                        Text(stringResource(R.string.loan_payoff_from, accountName))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = formOpen && (noCharge || from != null),
                    onClick = {
                        val paid = quote
                        // A zero close posts nothing and moves no money, so it has no account to
                        // come from; the loan's own account is passed only because the call needs
                        // one, and the ledger does not read it on that path. A charge does need an
                        // account, and the confirm button is disabled without one.
                        val source = if (noCharge) (from ?: loan.loanAccountId) else (from ?: return@TextButton)
                        confirmingPayoff = false
                        saving = true
                        failed = false
                        scope.launch {
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    LoanFlow.payoff(repo, loan.id, paid, source, today, now())
                                }
                                if (result.isFailure) throw result.exceptionOrNull()!!
                                payoffText = ""
                                onChanged()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.loan_payoff_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingPayoff = false }) { Text(stringResource(R.string.loan_payoff_no)) }
            },
        )
    }
}

/**
 * The form keeps the choices a rotation would be annoying to redo — the accounts, the category, the
 * timing and the dates — and deliberately does not keep the figures. A restored loan is a loan that
 * could be saved twice: the create commits before the screen can react, so a composition that dies
 * in between comes back with a draft whose Save would post the same principal a second time. The
 * figures are retyped instead.
 */
private val LoanFormSaver = androidx.compose.runtime.saveable.Saver<LoanForm, List<Any?>>(
    save = { form ->
        listOf(
            form.loanAccountId, form.fundingAccountId, form.interestCategoryId,
            form.mode.name, form.timing.name,
            form.firstDueDate?.toEpochDay(), form.date.toEpochDay(),
        )
    },
    restore = { saved ->
        LoanForm(
            loanAccountId = saved[0] as String?,
            fundingAccountId = saved[1] as String?,
            interestCategoryId = saved[2] as String?,
            principalText = "",
            mode = LoanInterestMode.valueOf(saved[3] as String),
            rateText = "",
            yearsText = "",
            fixedText = "",
            timing = InterestTiming.valueOf(saved[4] as String),
            countText = "",
            firstDueDate = (saved[5] as Long?)?.let { LocalDate.ofEpochDay(it) },
            date = LocalDate.ofEpochDay(saved[6] as Long),
        )
    },
)
