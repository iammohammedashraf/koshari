package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * F-001 account list.
 *
 * Read-only in this slice: the accounts, their balances, and which of them are archived. Adding
 * an account, recording a transaction and editing one come next; nothing on this screen writes.
 *
 * The ledger read happens off the main thread (Room refuses main-thread queries).
 */
@Composable
fun AccountsScreen(
    repo: LedgerRepository,
    onOpenSettings: () -> Unit = {},
    onOpenInsights: () -> Unit = {},
    onAddEntry: () -> Unit = {},
    onTransfer: () -> Unit = {},
    onReconcile: () -> Unit = {},
    onOpenPeople: () -> Unit = {},
    onOpenDebts: () -> Unit = {},
    onOpenTransactions: () -> Unit = {},
    onEditAccount: (String) -> Unit = {},
    refreshKey: Int = 0,
) {
    var view by remember { mutableStateOf<AccountsView?>(null) }
    var showArchived by remember { mutableStateOf(false) }
    // Item 35: the route survives recreation, so an open form is still open after a rotation.
    var adding by rememberSaveable { mutableStateOf(false) }
    var reloads by remember { mutableStateOf(0) }

    // refreshKey moves when a form that wrote something closes, so the list shows what was written
    // without the user having to leave the tab and come back.
    LaunchedEffect(showArchived, reloads, refreshKey) {
        view = withContext(Dispatchers.IO) {
            // D-080: the rows read as of today, and "today" is the app's Cairo date rather than the
            // device's, the same date the statement and available-credit reads use.
            AccountsViewBuilder.build(
                repo.load(),
                includeArchived = showArchived,
                today = localDate(Instant.now()),
            )
        }
    }

    if (adding) {
        AddAccountScreen(
            repo = repo,
            onCreated = { adding = false; reloads++ },
            onCancel = { adding = false },
        )
        return
    }

    val current = view
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.accounts_title), style = MaterialTheme.typography.headlineSmall)
            // Settings opens over the shell rather than as a third destination: D-020 keeps the
            // temporary navigation until F-127 replaces it.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenInsights) { Text(stringResource(R.string.insights_open)) }
                TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.settings_open)) }
            }
        }

        if (current != null && current.isEmpty && !showArchived) {
            Text(stringResource(R.string.accounts_empty), style = MaterialTheme.typography.bodyLarge)
        }

        // Five actions no longer fit a narrow screen at a large font size, and a chip that falls off
        // the edge is one the user cannot press. The row scrolls instead.
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = showArchived,
                onClick = { showArchived = !showArchived },
                label = { Text(stringResource(R.string.accounts_show_archived)) },
            )
            FilterChip(
                selected = false,
                onClick = { adding = true },
                label = { Text(stringResource(R.string.add_account_action)) },
            )
            // F-020's entry form opens over the shell, the same way Settings and Insights do, so
            // D-020's two-item navigation stays exactly as it is until F-127 replaces it.
            FilterChip(
                selected = false,
                onClick = onAddEntry,
                label = { Text(stringResource(R.string.entry_add_action)) },
            )
            // F-022 and F-009: the two other things a user does with an account, next to adding one.
            FilterChip(
                selected = false,
                onClick = onTransfer,
                label = { Text(stringResource(R.string.transfer_action)) },
            )
            FilterChip(
                selected = false,
                onClick = onReconcile,
                label = { Text(stringResource(R.string.reconcile_action)) },
            )
            // F-060: the people the user lent to or borrowed from. It opens over the shell like the
            // other forms, so D-020's two-item navigation stays exactly as it is.
            FilterChip(
                selected = false,
                onClick = onOpenPeople,
                label = { Text(stringResource(R.string.people_open)) },
            )
            // F-029: every transaction across every account. It opens over the shell rather than as a
            // third destination, so D-020's two-item navigation stays exactly as it is.
            FilterChip(
                selected = false,
                onClick = onOpenTransactions,
                label = { Text(stringResource(R.string.all_transactions_title)) },
            )
            // F-063: the debts hub, opened over the shell like the other forms.
            FilterChip(
                selected = false,
                onClick = onOpenDebts,
                label = { Text(stringResource(R.string.debts_open)) },
            )
        }

        if (current != null) {
            if (current.assets.isNotEmpty()) {
                Section(stringResource(R.string.accounts_assets), current.assets, onEditAccount)
            }
            if (current.liabilities.isNotEmpty()) {
                Section(stringResource(R.string.accounts_liabilities), current.liabilities, onEditAccount)
            }
        }
    }
}

@Composable
private fun Section(title: String, rows: List<AccountRow>, onEditAccount: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column {
                rows.forEachIndexed { index, row ->
                    if (index > 0) HorizontalDivider()
                    AccountLine(row, onEditAccount)
                }
            }
        }
    }
}

@Composable
private fun AccountLine(row: AccountRow, onEditAccount: (String) -> Unit) {
    Row(
        // Tapping the account is how it is edited: rename, archive, restore. It is the only thing a
        // tap on a row does, so it cannot be mistaken for opening a statement.
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEditAccount(row.id) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.name, style = MaterialTheme.typography.bodyLarge)
            val kind = stringResource(kindLabel(row.kind))
            // F-006 (D-047): an excluded account says so on its own row. The tag sits with the kind
            // rather than beside the amount, so it reads as a property of the account and not as a
            // note about the balance.
            // The whole line is a resource with the kind as its argument, so a translator controls
            // the separator and the order rather than inheriting a " - " built here.
            val status = when {
                row.archived && row.excluded -> R.string.accounts_status_archived_excluded
                row.archived -> R.string.accounts_status_archived
                row.excluded -> R.string.accounts_status_excluded
                else -> R.string.accounts_status
            }
            Text(stringResource(status, kind), style = MaterialTheme.typography.bodySmall)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // moneyText carries the currency word and isolates the digits, so both locales read right.
            Text(moneyText(row.amount), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.End)
            if (row.kind == AccountKind.CARD || row.kind == AccountKind.PAYLATER) {
                Text(
                    stringResource(if (row.inCredit) R.string.accounts_credit else R.string.accounts_owed),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

internal fun kindLabel(kind: AccountKind): Int = when (kind) {
    AccountKind.CASH -> R.string.kind_cash
    AccountKind.BANK -> R.string.kind_bank
    AccountKind.WALLET -> R.string.kind_wallet
    AccountKind.SAVINGS -> R.string.kind_savings
    AccountKind.DEPOSIT -> R.string.kind_deposit
    AccountKind.CARD -> R.string.kind_card
    AccountKind.PAYLATER -> R.string.kind_paylater
}

