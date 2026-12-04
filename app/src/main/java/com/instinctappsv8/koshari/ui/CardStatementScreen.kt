package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.GetCardStatement
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SetStatementMinimum
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.CardCycle
import com.instinctappsv8.koshari.plans.CardStatement
import com.instinctappsv8.koshari.plans.CardStatements
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * F-003/F-070 card statement view.
 *
 * What the user sees is a read of the ledger for the statement that closed most
 * recently (D-017/DR-003): the due date and the cycle basis come from the frozen
 * issued-statement snapshot when the statement has been issued, and from the card's
 * current cycle when it has not. Nothing on this screen is calculated for the user:
 * the minimum payment is the figure they typed from the issuer's statement
 * (DR-002 option 3, D-016) and is shown exactly as stored.
 */
@Composable
fun CardStatementScreen(
    repo: LedgerRepository,
    today: LocalDate = LocalDate.now(),
) {
    val cards = remember { repo.load().accounts.values.filter(CardStatements::hasCycle).sortedBy { it.name } }
    var selectedId by remember { mutableStateOf(cards.firstOrNull()?.id) }
    var reloads by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.card_statements), style = MaterialTheme.typography.headlineSmall)

        if (cards.isEmpty()) {
            Text(stringResource(R.string.card_statements_empty), style = MaterialTheme.typography.bodyLarge)
            return@Column
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cards.forEach { card ->
                FilterChip(
                    selected = card.id == selectedId,
                    onClick = { selectedId = card.id; message = null },
                    label = { Text(card.name) },
                )
            }
        }

        val card = cards.firstOrNull { it.id == selectedId } ?: cards.first()
        val closing = CardCycle.statementClosingFor(today, card.statementDay!!)
        // reloads is read so the whole block recomputes after the user saves a figure.
        val statement = remember(card.id, closing, reloads) {
            GetCardStatement(repo)(card.id, closing, today)
        }
        val issued = remember(card.id, closing, reloads) { repo.loadIssuedStatement(card.id, closing) }

        StatementBody(statement = statement, issued = issued != null)

        HorizontalDivider()

        MinimumPaymentEntry(
            statement = statement,
            onSave = { typed ->
                try {
                    SetStatementMinimum(repo)(
                        card.id,
                        closing,
                        if (typed.isBlank()) null else Money.ofMajor(typed.trim(), Currency.EGP),
                        System.currentTimeMillis(),
                    )
                    message = null
                    reloads++
                } catch (e: IllegalArgumentException) {
                    message = e.message
                } catch (e: ArithmeticException) {
                    message = e.message
                }
            },
        )

        message?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun StatementBody(statement: CardStatement, issued: Boolean) {
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.statement_title, dateFormat.format(statement.closing)),
                style = MaterialTheme.typography.titleMedium,
            )
            StatementRow(
                stringResource(R.string.statement_period),
                dateFormat.format(statement.periodStart) + " – " + dateFormat.format(statement.closing),
            )
            StatementRow(stringResource(R.string.statement_purchases), egp(statement.purchases))
            StatementRow(stringResource(R.string.statement_payments), egp(statement.paymentsInPeriod))
            StatementRow(stringResource(R.string.statement_owed_at_closing), egp(statement.owedAtClosing))
            StatementRow(stringResource(R.string.statement_paid_since), egp(statement.paidSinceClosing))
            StatementRow(stringResource(R.string.statement_remaining_due), egp(statement.remainingDue), emphasise = true)
            StatementRow(stringResource(R.string.statement_due_date), dateFormat.format(statement.dueDate.date))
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

/** EGP with the currency's own decimals; the raw numeric string comes from Money.format(). */
private fun egp(money: Money): String = "EGP " + money.format()
