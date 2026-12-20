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
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.GetCardStatement
import com.instinctappsv8.koshari.domain.IssueStatement
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SetStatementMinimum
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.CardCycle
import com.instinctappsv8.koshari.plans.CardStatement
import com.instinctappsv8.koshari.plans.CardStatements
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F-003/F-070 card statement view.
 *
 * What the user sees is a read of the ledger for the statement that closed most
 * recently (D-017/DR-003): the due date and the cycle basis come from the frozen
 * issued-statement snapshot when the statement has been issued, and from the card's
 * current cycle when it has not. Nothing on this screen is calculated for the user:
 * the minimum payment is the figure they typed from the issuer's statement
 * (DR-002 option 3, D-016) and is shown exactly as stored.
 *
 * Every store call runs off the main thread: Room refuses main-thread queries, and a
 * screen must never block the frame.
 */
@Composable
fun CardStatementScreen(
    repo: LedgerRepository,
    today: LocalDate = LocalDate.now(),
) {
    val scope = rememberCoroutineScope()
    var cards by remember { mutableStateOf<List<Account>>(emptyList()) }
    var loadedOnce by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var statement by remember { mutableStateOf<CardStatement?>(null) }
    var issued by remember { mutableStateOf(false) }
    var reloads by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    // F-070 settle flow: the panel's own state, held here so a refusal can be shown in place.
    var funding by remember { mutableStateOf<List<Account>>(emptyList()) }
    var settling by remember { mutableStateOf(false) }
    var settleAmount by remember { mutableStateOf("") }
    var settleFromId by remember { mutableStateOf<String?>(null) }
    var settleError by remember { mutableStateOf<SettleError?>(null) }
    var settled by remember { mutableStateOf<Money?>(null) }
    var issueFrom by remember { mutableStateOf<LocalDate?>(null) }

    LaunchedEffect(reloads, selectedId) {
        val loaded = withContext(Dispatchers.IO) {
            val accounts = repo.readStored().accounts.values
                .filter(CardStatements::hasCycle)
                .sortedBy { it.name }
            val ledger = repo.readStored()
            val card = accounts.firstOrNull { it.id == selectedId } ?: accounts.firstOrNull()
            if (card == null) {
                Loaded(accounts, null, null, false, SettleFlow.fundingAccounts(ledger), null)
            } else {
                // D-044: show the most recent statement whose closing date has fully ended.
                val closing = CardCycle.closingBefore(today, card.statementDay!!)
                val issueFrom = closingDayIssueDate(today, card.statementDay!!)
                Loaded(
                    accounts = accounts,
                    selectedId = card.id,
                    statement = GetCardStatement(repo)(card.id, closing, today),
                    issued = repo.loadIssuedStatement(card.id, closing) != null,
                    funding = SettleFlow.fundingAccounts(ledger),
                    issueFrom = issueFrom,
                )
            }
        }
        cards = loaded.accounts
        selectedId = loaded.selectedId
        statement = loaded.statement
        issued = loaded.issued
        funding = loaded.funding
        issueFrom = loaded.issueFrom
        loadedOnce = true
    }

    Column(
        // Same reason as the add-account form: the minimum-entry and settle fields sit in this
        // column, and their Save and Confirm buttons must stay reachable while the keyboard is up.
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.card_statements), style = MaterialTheme.typography.headlineSmall)

        if (loadedOnce && cards.isEmpty()) {
            Text(stringResource(R.string.card_statements_empty), style = MaterialTheme.typography.bodyLarge)
            return@Column
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cards.forEach { card ->
                FilterChip(
                    selected = card.id == selectedId,
                    onClick = {
                        selectedId = card.id
                        message = null
                        settling = false
                        settleError = null
                        settled = null
                    },
                    label = { Text(card.name) },
                )
            }
        }

        val current = statement
        if (current != null) {
            StatementBody(statement = current, issued = issued)

            if (!issued) {
                // D-018: the closing date has passed, so the statement is a draft. It freezes
                // only when the user presses Issue statement; nothing issues it on its own.
                DraftActions(
                    issueFrom = issueFrom,
                    onIssue = {
                        val id = current.accountId
                        val closing = current.closing
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    IssueStatement(repo)(id, closing, today, System.currentTimeMillis())
                                }
                                message = null
                                reloads++
                            } catch (e: IllegalArgumentException) {
                                message = e.message
                            }
                        }
                    },
                )
            }

            HorizontalDivider()

            if (settling) {
                SettlePanel(
                    fundingAccounts = funding,
                    fromAccountId = settleFromId,
                    amountText = settleAmount,
                    remainingDue = current.remainingDue,
                    date = today,
                    error = settleError,
                    onAmountChange = { settleAmount = it; settleError = null },
                    onPickAccount = { settleFromId = it },
                    onConfirm = {
                        val id = current.accountId
                        val from = settleFromId
                        val typed = settleAmount
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                SettleFlow.submit(repo, id, from, typed, today, Instant.now())
                            }
                            when (outcome) {
                                is SettleOutcome.Posted -> {
                                    settling = false
                                    settleError = null
                                    settled = outcome.amount
                                    message = null
                                    reloads++
                                }
                                is SettleOutcome.Refused -> settleError = outcome.error
                            }
                        }
                    },
                    onCancel = { settling = false; settleError = null },
                )
            } else {
                SettleAction(
                    settled = settled,
                    onOpen = {
                        // The statement's remaining due is a figure the app already shows, so it
                        // starts the field. It is editable: the amount is always the user's.
                        settleAmount = if (current.remainingDue.minor > 0) current.remainingDue.format() else ""
                        settleFromId = funding.firstOrNull()?.id
                        settleError = null
                        settling = true
                    },
                )
            }

            HorizontalDivider()

            MinimumPaymentEntry(
                statement = current,
                onSave = { typed ->
                    val id = current.accountId
                    val closing = current.closing
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                SetStatementMinimum(repo)(
                                    id,
                                    closing,
                                    if (typed.isBlank()) null else Money.ofMajor(typed.trim(), Currency.EGP),
                                    System.currentTimeMillis(),
                                )
                            }
                            message = null
                            reloads++
                        } catch (e: IllegalArgumentException) {
                            message = e.message
                        } catch (e: ArithmeticException) {
                            message = e.message
                        }
                    }
                },
            )
        }

        val shown = message
        if (shown != null) {
            Text(shown, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
    }
}

/**
 * D-018: a closed statement stays a draft until the user issues it. The button is the only
 * way a statement is frozen; there is no timer, background job or inferred approval.
 */
@Composable
private fun DraftActions(issueFrom: LocalDate?, onIssue: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.statement_draft_note), style = MaterialTheme.typography.bodyMedium)
        if (issueFrom != null) {
            // D-044: the closing date has not fully ended yet, so this statement cannot be issued
            // today. The screen says when it can be, instead of offering an action that refuses.
            val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
            val dateFormat = remember(locale) { DateTimeFormatter.ofPattern("d MMM yyyy", locale) }
            Text(
                stringResource(
                    R.string.statement_closes_today,
                    dateValue(dateFormat.format(issueFrom)),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Button(onClick = onIssue) { Text(stringResource(R.string.statement_issue_action)) }
        }
    }
}

/**
 * D-044: the first date a statement that closes today can be issued, or null on any other day.
 * The closing date has to have fully ended, so the answer on the closing day is the next day.
 */
internal fun closingDayIssueDate(today: LocalDate, statementDay: Int): LocalDate? =
    if (CardCycle.closingOnOrBefore(today, statementDay) == today) today.plusDays(1) else null

/** One load of the screen's data, produced off the main thread. */
private data class Loaded(
    val accounts: List<Account>,
    val selectedId: String?,
    val statement: CardStatement?,
    val issued: Boolean,
    val funding: List<Account>,
    /** Set when today is the closing date: the first date the statement can be issued. */
    val issueFrom: LocalDate?,
)

@Composable
private fun StatementBody(statement: CardStatement, issued: Boolean) {
    // A date with a month name: in Arabic the month is a strong right-to-left run, so the
    // parts are never reordered by the bidi algorithm the way a bare 2027/02/05 can be.
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val dateFormat = remember(locale) { DateTimeFormatter.ofPattern("d MMM yyyy", locale) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.statement_title, dateValue(dateFormat.format(statement.closing))),
                style = MaterialTheme.typography.titleMedium,
            )
            StatementRow(
                stringResource(R.string.statement_period),
                dateValue(dateFormat.format(statement.periodStart) + " – " + dateFormat.format(statement.closing)),
            )
            StatementRow(stringResource(R.string.statement_purchases), moneyText(statement.purchases))
            StatementRow(stringResource(R.string.statement_payments), moneyText(statement.paymentsInPeriod))
            StatementRow(stringResource(R.string.statement_owed_at_closing), moneyText(statement.owedAtClosing))
            StatementRow(stringResource(R.string.statement_paid_since), moneyText(statement.paidSinceClosing))
            StatementRow(stringResource(R.string.statement_remaining_due), moneyText(statement.remainingDue), emphasise = true)
            StatementRow(stringResource(R.string.statement_due_date), dateValue(dateFormat.format(statement.dueDate.date)))
            if (statement.dueDate.fallsOnWeekend) {
                Text(stringResource(R.string.statement_due_weekend_note), style = MaterialTheme.typography.bodySmall)
            }
            if (issued) {
                // D-017: this statement's cycle basis and due date are frozen at issue.
                Text(stringResource(R.string.statement_frozen_note), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun StatementRow(label: String, value: String, emphasise: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        // Dates carry a month name, which keeps its own direction in either locale; amounts
        // start with the Latin "EGP", so both read correctly without forcing a direction.
        Text(
            value,
            style = if (emphasise) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun MinimumPaymentEntry(statement: CardStatement, onSave: (String) -> Unit) {
    var typed by remember(statement.accountId, statement.closing) {
        mutableStateOf(statement.enteredMinimum?.format() ?: "")
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.minimum_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.minimum_help), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            singleLine = true,
            label = { Text(stringResource(R.string.minimum_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { onSave(typed) }) { Text(stringResource(R.string.minimum_save)) }
        val stored = statement.enteredMinimum
        if (stored != null) {
            Text(
                stringResource(R.string.minimum_stored, stored.format()),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * F-070: the way into the settle flow, plus the confirmation of the payment just made.
 */
@Composable
private fun SettleAction(settled: Money?, onOpen: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settle_action))
        }
        if (settled != null) {
            Text(
                stringResource(R.string.settle_done, moneyText(settled)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * F-070 settle card (P-04): the payment is a transfer from one of the user's own accounts to the
 * card. The amount is the user's figure, the account is the user's choice, and the payment posts
 * today. Nothing here decides an amount for the user and nothing posts until they confirm.
 *
 * [error] is shown in place rather than as a dialog, so a refused attempt keeps what the user
 * typed and what they picked on screen.
 */
@Composable
internal fun SettlePanel(
    fundingAccounts: List<Account>,
    fromAccountId: String?,
    amountText: String,
    remainingDue: Money,
    date: LocalDate,
    error: SettleError?,
    onAmountChange: (String) -> Unit,
    onPickAccount: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    val dateFormat = remember(locale) { DateTimeFormatter.ofPattern("d MMM yyyy", locale) }
    val typed = SettleFlow.parseAmount(amountText)
    val from = fundingAccounts.firstOrNull { it.id == fromAccountId }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.settle_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.settle_help), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = amountText,
                onValueChange = onAmountChange,
                singleLine = true,
                label = { Text(stringResource(R.string.settle_amount_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.settle_from_label), style = MaterialTheme.typography.bodyMedium)
            if (fundingAccounts.isEmpty()) {
                Text(stringResource(R.string.settle_no_funding), style = MaterialTheme.typography.bodySmall)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fundingAccounts.forEach { account ->
                        FilterChip(
                            selected = account.id == fromAccountId,
                            onClick = { onPickAccount(account.id) },
                            label = { Text(account.name) },
                        )
                    }
                }
            }
            // The line the user reads before committing: how much, from where, on which day.
            Text(
                stringResource(
                    R.string.settle_summary,
                    typed?.let { moneyText(it) } ?: "\u2014",
                    from?.name ?: "\u2014",
                    dateValue(dateFormat.format(date)),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (typed != null && typed > remainingDue) {
                Text(stringResource(R.string.settle_exceeds_note), style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConfirm) { Text(stringResource(R.string.settle_confirm)) }
                TextButton(onClick = onCancel) { Text(stringResource(R.string.settle_cancel)) }
            }
            // With no funding account the note above already says what to do, so the same words are
            // not repeated as an error.
            val errorText = error?.takeIf { it != SettleError.NO_FUNDING_ACCOUNT }?.let(::settleErrorText)
            if (errorText != null) {
                Text(
                    stringResource(errorText),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** One refusal reason as one string, in the language the screen is showing. */
private fun settleErrorText(error: SettleError): Int = when (error) {
    SettleError.AMOUNT_BLANK -> R.string.settle_err_blank
    SettleError.AMOUNT_INVALID -> R.string.settle_err_invalid
    SettleError.AMOUNT_NOT_POSITIVE -> R.string.settle_err_not_positive
    SettleError.NO_FUNDING_ACCOUNT -> R.string.settle_no_funding
    SettleError.FUNDING_UNAVAILABLE -> R.string.settle_err_funding_unavailable
    SettleError.CARD_UNAVAILABLE -> R.string.settle_err_card_unavailable
    SettleError.ENTRY_REFUSED -> R.string.settle_err_entry_refused
}

/**
 * A date shown in a row. The leading left-to-right mark (U+200E) gives the digits a strong
 * LTR start, so an Arabic layout cannot reorder the parts around the separators
 * ("2027/02/05" must never become "052027/02/").
 */
private fun dateValue(text: String): String = "\u200E" + text
