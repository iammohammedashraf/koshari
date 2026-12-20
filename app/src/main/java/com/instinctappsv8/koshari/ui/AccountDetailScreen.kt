package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.loadAsOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.DeleteTransaction
import com.instinctappsv8.koshari.domain.GetCardStatement
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.RestoreTrashEntry
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.domain.LinkedItem
import com.instinctappsv8.koshari.domain.ListLinkedItems
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * F-011 account detail: one account's transactions, with the period strip above them.
 *
 * Read-only in this slice. Filters and search are the next piece, and opening a transaction to
 * edit it belongs to F-026 rather than here.
 *
 * The rules are not decided in this file: what a row is, what order they come in and where a period
 * begins and ends are the ledger's, and what a row says is [AccountDetailViewBuilder]. This draws
 * what those produce, in the user's language.
 */
/**
 * The page scroller's test handle, carrying the number of history rows the screen decided to draw.
 *
 * The page is one lazy list, so a row below the fold is in the data before it is in the
 * composition. A test cannot find such a row until it scrolls, and it cannot scroll until the list
 * holds the rows, so it has to be able to tell "not drawn yet" from "drawn with these rows". The
 * count says which state the screen is in, and a screen that drew no rows, or the wrong number of
 * them, changes it.
 */
internal object AccountDetailTags {
    const val historyPrefix = "account-detail-history-list"
    const val historyRowPrefix = "account-detail-history-row"

    fun historyList(rows: Int): String = "$historyPrefix:$rows"

    /**
     * One history row, by its position in the list. Only a history row carries this prefix, so a
     * test that finds a row by it is looking at the row itself and not at a control, the summary
     * or a linked record that happens to draw the same date or figure.
     */
    fun historyRow(index: Int): String = "$historyRowPrefix:$index"

    const val linkedRowPrefix = "account-detail-linked-row"

    /** One linked record's row, so a test can assert a figure is inside the row that draws it. */
    fun linkedRow(index: Int): String = "$linkedRowPrefix:$index"
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun AccountDetailScreen(
    repo: LedgerRepository,
    accountId: String,
    onClose: () -> Unit = {},
    refreshKey: Int = 0,
) {
    // The strip choice survives recreation, so a rotation does not silently put the user back on
    // this month when they were reading last year.
    var choice by rememberSaveable { mutableStateOf(HistoryPeriod.THIS_MONTH) }
    var filter by rememberSaveable { mutableStateOf(RowFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var view by remember { mutableStateOf<AccountDetailView?>(null) }
    var failed by remember { mutableStateOf(false) }
    // A read that has not answered is not an account with no history: until it answers the page
    // draws its title alone and the handle is not published.
    var loaded by remember { mutableStateOf(false) }
    // Which account and refresh key the linked records in hand belong to, so the read is repeated
    // only when it can have changed.
    var linkedSnapshotKey by remember { mutableStateOf<String?>(null) }
    // The repository the linked records in hand were read from. Issue 197: a restore replaces the
    // active store under a screen that is still open, and the account id and refresh key do not
    // change, so without this the old ledger's debts stayed on screen while the history above them
    // was read from the new one.
    var linkedRepo by remember { mutableStateOf<LedgerRepository?>(null) }
    // The account and refresh key the page on screen belongs to. A key that differs from this one
    // has nothing on screen yet, so the page cannot keep drawing the previous key's rows.
    var publishedKey by remember { mutableStateOf<String?>(null) }
    // F-011's fourth item: the records attached to this account, loaded with the same refresh key
    // as the history so a change made elsewhere is not shown stale here.
    var linked by remember { mutableStateOf<List<LinkedItem>>(emptyList()) }
    // A failed read and an account with nothing attached are different facts and are kept apart:
    // an empty list here would tell the user there is nothing attached when the read never
    // answered. The history path already makes this distinction with `failed`.
    var linkedFailed by remember { mutableStateOf(false) }
    // D-048 (F-026): the snackbar undo is a shortcut into the same restore the Trash screen calls.
    // The entry lives in the trash either way, so losing the snackbar loses the shortcut, not the
    // way back.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val deletedMessage = stringResource(R.string.detail_deleted)
    val undoLabel = stringResource(R.string.detail_undo)
    val deleteFailedMessage = stringResource(R.string.detail_delete_failed)
    val restoreFailedMessage = stringResource(R.string.detail_restore_failed)
    // Bumped after a delete or a restore so the page re-reads what it is showing.
    var trashVersion by remember { mutableStateOf(0) }

    // The ledger is read when the account or the refresh key changes; a period, a filter or a
    // keystroke narrows the snapshot already in hand instead of restoring the whole ledger again.
    // Keyed on the trash version too: AccountDetailState only reloads when the account or the
    // refresh key changes, so a delete that bumped the version would otherwise re-read the same
    // cached ledger and keep drawing the row it just deleted.
    // D-078: the statement figure is read from the latest statement actually issued, never from a
    // calculated one for a cycle that has not been issued, and only when the ledger is re-read.
    val state = remember(repo, refreshKey, trashVersion) {
        AccountDetailState(
            // The boundary read, dated at the moment of the read as the page's own as-of figure
            // already is: the closing balance and the available credit must carry a loan's interest
            // that has come due, or this page disagrees with Accounts about the same account
            // (issue 430).
            load = { repo.loadAsOf(localDate(Instant.now())) },
            statementDue = { id, today ->
                repo.latestIssuedStatement(id)?.let { issued ->
                    GetCardStatement(repo)(id, issued.closing, today).remainingDue
                }
            },
        )
    }

    // Both reads answer into one snapshot, published together. The list is built once, from what
    // the page holds, instead of having its items changed under a measure pass that is already
    // running: that is the state issue 217 failed in. The linked read is only repeated when the
    // account or the refresh key changes, so a keystroke narrows the snapshot without reading
    // again.
    // The repository is a key: a restore swaps it while the account stays selected, and a page that
    // kept reading the old one would show the previous ledger's records under the new ledger's
    // history. Its identity, not its contents, is what the reads are keyed on.
    LaunchedEffect(accountId, choice, filter, query, refreshKey, trashVersion, repo) {
        val snapshotKey = accountId + "#" + refreshKey
        val newKey = publishedKey != snapshotKey || linkedRepo !== repo
        if (newKey) {
            // Nothing on screen may claim to be the key that is being read. A previous account's
            // rows under this account's name is the worst thing this page can say, so the page
            // goes back to its title until the new read answers, and the list is created fresh
            // for the new key rather than having its items changed underneath it.
            loaded = false
            view = null
            failed = false
            linked = emptyList()
            linkedFailed = false
            linkedSnapshotKey = null
            linkedRepo = null
        }
        val rereadLinked = linkedSnapshotKey != snapshotKey || linkedRepo !== repo
        val read = withContext(Dispatchers.IO) {
            runCatching {
                // D-078: available credit is read as of today from the events that are effective by
                // then. "Today" is the app's Cairo date, the same one the reversal below is dated
                // with, so a delete and the figure that follows it cannot land on different days.
                state.apply(accountId, refreshKey, choice, filter, query, localDate(Instant.now()))
            }
        }
        // Caught here rather than left to escape: a storage failure on this read must not take the
        // screen down when the history above it is already reporting the same failure recoverably.
        val items = if (rereadLinked) {
            withContext(Dispatchers.IO) {
                runCatching { ListLinkedItems(repo)(accountId, localDate(Instant.now())) }
            }
        } else {
            null
        }
        // The reads above finish on a storage thread; the page's state is read by the composition,
        // so it is written on the main thread rather than on whichever thread the read ended on.
        // A cancelled effect publishes nothing: the account or refresh key moved on, and this
        // read's answer belongs to a page that is no longer on screen.
        ensureActive()
        withContext(Dispatchers.Main.immediate) {
            if (read.isSuccess) {
                // What this read produced, not what the shared state holds now: a cancelled read
                // for the previous key can still finish and overwrite the state's view.
                view = read.getOrNull()
                failed = view == null
                if (items != null) {
                    linkedFailed = items.isFailure
                    linked = items.getOrDefault(emptyList())
                    linkedSnapshotKey = snapshotKey
                    linkedRepo = repo
                }
                publishedKey = snapshotKey
            } else {
                // The read for this key threw. `state.apply` leaves the previous view in place when
                // it does, so reading `state.view` here would draw the last account's history as
                // if it were this one. The page says it cannot show the account instead.
                view = null
                failed = true
            }
            loaded = true
        }
    }

    // D-048 (F-026): delete is a compensating reversal; the undo is the same restore the Trash
    // screen offers. A refused delete or restore is reported in the snackbar rather than swallowed,
    // and the page re-reads either way so it cannot show a row that is no longer there.
    fun deleteRow(eventId: String) {
        scope.launch {
            val entry = try {
                // One instant, and the app's own Cairo date for it: the reversal has to land on
                // the day the person sees, not on whatever day the device's zone says it is.
                val at = Instant.now()
                withContext(Dispatchers.IO) {
                    DeleteTransaction(repo)(eventId, localDate(at), at)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snackbar.showSnackbar(deleteFailedMessage)
                return@launch
            }
            trashVersion++
            val answer = snackbar.showSnackbar(
                message = deletedMessage,
                actionLabel = undoLabel,
                // Long rather than indefinite: an indefinite bar holds the queue, so a second
                // delete's own Undo and its failure messages would never surface.
                duration = SnackbarDuration.Long,
            )
            if (answer == SnackbarResult.ActionPerformed) {
                try {
                    withContext(Dispatchers.IO) { RestoreTrashEntry(repo)(entry.id, Instant.now()) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    snackbar.showSnackbar(restoreFailedMessage)
                }
                trashVersion++
            }
        }
    }

    val current = view
    val drawnRows = (current?.detailList as? DetailList.Rows)?.rows?.size ?: 0
    val page = Modifier.fillMaxWidth().padding(16.dp)
    // One scroller for the whole page. The linked records sit above the history, and as fixed
    // content they could grow until the history had no height left; as items they scroll away
    // like everything else and the list keeps whatever room the controls leave it.
    // Until the ledger read answers the page draws its title alone, in a plain column rather than
    // in the list. Issue 217: a list that had its items changed, or that was replaced, while a
    // measure pass was running either kept the page it was first built with (so the row the page
    // held was never in the scroller the test scrolled) or crashed inside Compose's measure with
    // an index out of bounds. The list is therefore created once, after the answer, and never
    // changes shape under a measure that is already in flight.
    if (!loaded) {
        Column(modifier = page) { PageTitle(current?.accountName, onClose) }
        return
    }
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        modifier = page.testTag(AccountDetailTags.historyList(drawnRows)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "title") { PageTitle(current?.accountName, onClose) }

        if (failed) {
            item(key = "unavailable") {
                Text(stringResource(R.string.detail_unavailable), style = MaterialTheme.typography.bodyMedium)
            }
            return@LazyColumn
        }

        if (current != null) {
            item(key = "summary") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(stringResource(R.string.detail_closing_balance), style = MaterialTheme.typography.bodyMedium)
                            // D-082: an unrepresentable closing balance says so; it is never rendered as zero.
                            Text(
                                text = current.closingBalance?.let { moneyText(it) }
                                    ?: stringResource(R.string.detail_closing_balance_unavailable),
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.End,
                            )
                        }
                        // D-078: a card's available credit, with the latest statement's remaining
                        // due beside it as information and never as the arithmetic. The note says
                        // which question each figure answers, and that an instalment plan is owed
                        // from the day it posts rather than when its fee is recognised.
                        // D-082: a card with a limit whose available credit cannot be represented says
                        // the figure is unavailable; the row is not dropped and no substitute is shown.
                        if (current.availableCreditUnavailable) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(stringResource(R.string.detail_available_credit), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    stringResource(R.string.detail_available_credit_unavailable),
                                    style = MaterialTheme.typography.bodyLarge,
                                    textAlign = TextAlign.End,
                                )
                            }
                        }
                        current.availableCredit?.let { available ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(stringResource(R.string.detail_available_credit), style = MaterialTheme.typography.bodyMedium)
                                Text(moneyText(available), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.End)
                            }
                            Text(
                                stringResource(R.string.detail_available_credit_note),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        // D-078, D-082: the statement's remaining due answers a different question
                        // from available credit, so on a card that carries a limit it is drawn
                        // whenever the statement has it, even when the available figure cannot be
                        // represented. A card without a limit draws neither, as it did before.
                        if (current.availableCredit != null || current.availableCreditUnavailable) {
                            current.statementRemainingDue?.let { due ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(stringResource(R.string.detail_statement_due), style = MaterialTheme.typography.bodyMedium)
                                    Text(moneyText(due), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.End)
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(stringResource(R.string.detail_net_movement), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                current.netMovement?.let { moneyText(it) }
                                    ?: stringResource(R.string.detail_net_movement_unavailable),
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.End,
                            )
                        }
                    }
                }
            }
        }

        // F-002 (D-046): the debit card is a view of this account, so it is stated on the account it
        // belongs to and never as a second account with a balance of its own.
        current?.debitCard?.let { card ->
            item(key = "debit_card") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.detail_debit_card_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        card.label ?: stringResource(R.string.debit_card_default_label),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    card.last4?.let {
                        Text(
                            stringResource(R.string.detail_debit_card_ending, it),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Text(
                        stringResource(R.string.detail_debit_card_shares),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        // What is attached to this account, above the history: a debt, an instalment plan or a loan
        // is not a transaction, and an account with none of them must not look like one with a
        // quiet month. Only the three kinds the repository can enumerate are listed; the heading
        // says what is shown rather than implying the list is everything.
        if (linkedFailed) {
            item(key = "linked_failed") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.detail_linked_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.detail_linked_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else if (linked.isNotEmpty()) {
            item(key = "linked") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.detail_linked_title), style = MaterialTheme.typography.titleSmall)
                    linked.forEachIndexed { index, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(AccountDetailTags.linkedRow(index)),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            // The label takes what is left after the amount is measured, so a long
                            // counterparty name shortens the name and never the figure.
                            Text(
                                linkedLabel(item),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                moneyText(item.figure),
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        item(key = "periods") {
            // A wrapped row rather than a scrolling one: at phone width the four period chips do not
            // fit on one line, and a row that scrolls silently cuts its last chip in half, which
            // reads as a broken control rather than as something to scroll.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                HistoryPeriod.entries.forEach { option ->
                    FilterChip(
                        selected = option == choice,
                        onClick = { choice = option },
                        label = { Text(stringResource(periodLabel(option))) },
                    )
                }
            }
        }

        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.detail_search_label)) },
            )
        }

        item(key = "filters") {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RowFilter.entries.forEach { option ->
                    FilterChip(
                        selected = option == filter,
                        onClick = { filter = option },
                        label = { Text(stringResource(filterLabel(option))) },
                    )
                }
            }
        }

        current?.showingCount?.let { (shown, total) ->
            item(key = "showing") {
                Text(
                    stringResource(R.string.detail_showing_of, shown, total),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        when (val list = current?.detailList) {
            null -> Unit
            DetailList.NoMatches -> item(key = "no_matches") {
                Text(
                    stringResource(R.string.detail_no_matches),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            DetailList.EmptyPeriod -> item(key = "empty") {
                Text(
                    stringResource(R.string.detail_empty),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            // Prefixed, so a stored event id that happens to equal a control key ("title",
            // "summary", "linked", "periods", "search", "filters", ...) cannot collide with it and
            // fail the whole list at draw time.
            is DetailList.Rows -> itemsIndexed(
                list.rows,
                key = { _, row -> "row:" + row.eventId },
            ) { index, row ->
                HistoryLine(
                    row,
                    modifier = Modifier.testTag(AccountDetailTags.historyRow(index)),
                    // A reversal is not deletable and a row that is already reversed has been
                    // deleted, so neither offers the action that would only be refused.
                    onDelete = if (row.isReversal || row.reversed) null else ({ deleteRow(row.eventId) }),
                )
                HorizontalDivider()
            }
        }
    }
        SnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun PageTitle(name: String?, onClose: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name ?: "", style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = onClose) { Text(stringResource(R.string.detail_close)) }
    }
}

@Composable
private fun HistoryLine(row: HistoryRow, modifier: Modifier = Modifier, onDelete: (() -> Unit)? = null) {
    val locale = LocalConfiguration.current.locales[0]
    val dateText = remember(locale, row.date) {
        row.date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag(locale.toLanguageTag())))
    }
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(counterpartText(row.counterpart), style = MaterialTheme.typography.bodyLarge)
            Text(dateText, style = MaterialTheme.typography.bodySmall)
            row.fee?.let { fee ->
                Text(
                    stringResource(R.string.transfer_fee_line, moneyText(fee.amount), fee.categoryName),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            row.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (row.reversed) {
                Text(stringResource(R.string.detail_reversed), style = MaterialTheme.typography.bodySmall)
            }
            if (row.isReversal) {
                Text(stringResource(R.string.detail_reversal), style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(
            moneyText(row.amount),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.End,
        )
        if (onDelete != null) {
            TextButton(onClick = onDelete) { Text(stringResource(R.string.detail_delete)) }
        }
    }
}

@Composable
private fun counterpartText(counterpart: Counterpart): String = when (counterpart) {
    is Counterpart.Category -> counterpart.name
    is Counterpart.Account -> counterpart.name
    is Counterpart.Split -> stringResource(R.string.detail_split_categories, counterpart.count)
    Counterpart.None -> stringResource(R.string.detail_adjustment)
}

internal fun filterLabel(filter: RowFilter): Int = when (filter) {
    RowFilter.ALL -> R.string.detail_filter_all
    RowFilter.SPENDING -> R.string.detail_filter_spending
    RowFilter.INCOME -> R.string.detail_filter_income
    RowFilter.TRANSFERS -> R.string.detail_filter_transfers
    RowFilter.ADJUSTMENTS -> R.string.detail_filter_adjustments
}

internal fun periodLabel(choice: HistoryPeriod): Int = when (choice) {
    HistoryPeriod.THIS_MONTH -> R.string.detail_period_this_month
    HistoryPeriod.LAST_MONTH -> R.string.detail_period_last_month
    HistoryPeriod.THIS_YEAR -> R.string.detail_period_this_year
    HistoryPeriod.ALL -> R.string.detail_period_all
}

/** What a linked record is called, in the user's language. The figure is drawn beside it. */
@Composable
private fun linkedLabel(item: LinkedItem): String = when (item) {
    is LinkedItem.DebtItem -> stringResource(R.string.detail_linked_debt, item.debt.counterparty)
    is LinkedItem.InstalmentPlanItem -> stringResource(R.string.detail_linked_instalment)
    is LinkedItem.LoanItem -> stringResource(R.string.detail_linked_loan)
}
