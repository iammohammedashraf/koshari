package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Ledger
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * F-029: every transaction, across every account, narrowed by the filters above it.
 *
 * Read-only in this slice. Tapping a row opens the account it moved, which is where a transaction is
 * edited (F-026), rather than growing an editor here.
 *
 * The rules are not decided in this file: what a row is, what order they come in and what the figure
 * means are [AllTransactionsViewBuilder]'s. This draws what that produces, in the user's language.
 */

/**
 * The list's test handles.
 *
 * The list tag carries the number of rows the screen decided to draw, so a test can tell "not drawn
 * yet" from "drawn with these rows": the rows live in a lazy list, so a row below the fold is in the
 * data before it is in the composition, and a test cannot find it until it has scrolled.
 */
internal object AllTransactionsTags {
    private const val listPrefix = "all-transactions-list"
    private const val rowPrefix = "all-transactions-row"
    private const val optionPrefix = "all-transactions-option"

    /** The search field, which a test types into. */
    const val SEARCH = "all-transactions-search"

    fun list(rows: Int): String = "$listPrefix:$rows"

    /**
     * One filter option, by the dimension it narrows and the id it stands for.
     *
     * The panel draws its options by name, and a name is not an identity: "Food" is on the panel and
     * on the rows it narrows, so a test that clicks the first node carrying the text can click a row
     * instead of the option and prove nothing.
     */
    fun option(dimension: String, id: String): String = "$optionPrefix:$dimension:$id"

    /** One row, by its position in the list. Only a row carries this prefix. */
    fun row(index: Int): String = "$rowPrefix:$index"
}

/**
 * The screen's data: a snapshot of the ledger, and the list narrowed from it.
 *
 * Outside the composable so the loading rule can be tested without a device. A filter change narrows
 * the snapshot in hand; only a refresh key change reads the ledger again, so typing a filter does not
 * restore the whole trail on every keystroke.
 */
internal class AllTransactionsState(private val load: () -> Ledger) {

    private var snapshot: Ledger? = null
    private var loadedRefreshKey: Int? = null

    /** How many times the ledger was read. A test asserts on this; the screen never reads it. */
    var loads: Int = 0
        private set

    @Synchronized
    fun apply(filter: TransactionFilter, refreshKey: Int): AllTransactionsView {
        val stale = snapshot == null || refreshKey != loadedRefreshKey
        val ledger = if (stale) {
            load().also {
                snapshot = it
                loadedRefreshKey = refreshKey
                loads += 1
            }
        } else {
            checkNotNull(snapshot)
        }
        return AllTransactionsViewBuilder.build(ledger, filter)
    }
}

@Composable
fun AllTransactionsScreen(
    repo: LedgerRepository,
    onClose: () -> Unit = {},
    onOpenAccount: (String) -> Unit = {},
    refreshKey: Int = 0,
) {
    var filter by remember { mutableStateOf(TransactionFilter()) }
    var showFilters by remember { mutableStateOf(false) }
    var pickingFrom by remember { mutableStateOf(false) }
    var pickingTo by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<AllTransactionsView?>(null) }
    var failed by remember { mutableStateOf(false) }
    // A read that has not answered is not an empty ledger: until it answers the page draws its
    // title alone and no handle is published.
    var loaded by remember { mutableStateOf(false) }

    val state = remember(repo, refreshKey) { AllTransactionsState { repo.readStored() } }

    LaunchedEffect(filter, refreshKey, state) {
        val read = withContext(Dispatchers.IO) { runCatching { state.apply(filter, refreshKey) } }
        // A cancelled read publishes nothing: its answer belongs to a page that is no longer here.
        ensureActive()
        withContext(Dispatchers.Main.immediate) {
            view = read.getOrNull()
            failed = read.isFailure
            loaded = true
        }
    }

    if (pickingFrom) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = filter.from?.let { datePickerMillis(it) })
        DatePickerDialog(
            onDismissRequest = { pickingFrom = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { filter = filter.copy(from = dateFromPickerMillis(it)) }
                        pickingFrom = false
                    },
                ) { Text(stringResource(R.string.all_transactions_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { pickingFrom = false }) { Text(stringResource(R.string.all_transactions_cancel)) }
            },
        ) { DatePicker(state = picker) }
    }

    if (pickingTo) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = filter.to?.let { datePickerMillis(it) })
        DatePickerDialog(
            onDismissRequest = { pickingTo = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { filter = filter.copy(to = dateFromPickerMillis(it)) }
                        pickingTo = false
                    },
                ) { Text(stringResource(R.string.all_transactions_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { pickingTo = false }) { Text(stringResource(R.string.all_transactions_cancel)) }
            },
        ) { DatePicker(state = picker) }
    }

    val current = view
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.all_transactions_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onClose) { Text(stringResource(R.string.detail_close)) }
        }

        // The search sits above the chips rather than inside the panel: finding one transaction is
        // the thing a person opens this screen to do, and a field behind a toggle is a field they
        // have to go looking for.
        OutlinedTextField(
            value = filter.query,
            onValueChange = { filter = filter.copy(query = it) },
            modifier = Modifier.fillMaxWidth().testTag(AllTransactionsTags.SEARCH),
            singleLine = true,
            label = { Text(stringResource(R.string.all_transactions_search)) },
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TransactionTypeFilter.entries.forEach { option ->
                FilterChip(
                    selected = option == filter.type,
                    onClick = { filter = filter.copy(type = option) },
                    label = { Text(stringResource(typeFilterLabel(option))) },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = showFilters,
                onClick = { showFilters = !showFilters },
                label = { Text(stringResource(R.string.all_transactions_filters)) },
            )
            if (filter.isActive) {
                TextButton(onClick = { filter = TransactionFilter() }) {
                    Text(stringResource(R.string.all_transactions_clear))
                }
            }
        }

        if (showFilters && current != null) {
            FilterPanel(
                view = current,
                filter = filter,
                onFilter = { filter = it },
                onPickFrom = { pickingFrom = true },
                onPickTo = { pickingTo = true },
            )
        }

        if (!loaded) {
            // Nothing is claimed about the trail until the read answers.
            return@Column
        }

        if (failed) {
            Text(stringResource(R.string.all_transactions_unavailable), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }

        if (current != null) {
            Text(
                stringResource(R.string.all_transactions_showing, current.rows.size, current.matchingCount),
                style = MaterialTheme.typography.bodySmall,
            )
            if (current.truncated) {
                Text(
                    stringResource(
                        R.string.all_transactions_truncated,
                        current.rows.size,
                        current.matchingCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        val shown = current
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f)
                .testTag(AllTransactionsTags.list(shown?.rows?.size ?: 0)),
        ) {
            if (shown == null || shown.isEmptyLedger) {
                item(key = "empty") {
                    Text(stringResource(R.string.all_transactions_empty), style = MaterialTheme.typography.bodyMedium)
                }
                return@LazyColumn
            }
            if (shown.isNarrowedToNothing) {
                item(key = "no_matches") {
                    Text(stringResource(R.string.detail_no_matches), style = MaterialTheme.typography.bodyMedium)
                }
                return@LazyColumn
            }
            itemsIndexed(shown.rows, key = { _, row -> "row:" + row.eventId }) { index, row ->
                TransactionLine(
                    row = row,
                    modifier = Modifier.testTag(AllTransactionsTags.row(index)),
                    onOpen = { row.accountIds.firstOrNull()?.let(onOpenAccount) },
                )
                HorizontalDivider()
            }
        }
    }
}

/**
 * The four dimensions, drawn together because they are one question: what am I looking at.
 *
 * An empty selection on accounts or categories narrows nothing, and the panel says so rather than
 * leaving a person to guess whether nothing selected means nothing shown.
 */
@Composable
private fun FilterPanel(
    view: AllTransactionsView,
    filter: TransactionFilter,
    onFilter: (TransactionFilter) -> Unit,
    onPickFrom: () -> Unit,
    onPickTo: () -> Unit,
) {
    // A ledger with many accounts or categories makes a panel taller than the screen, and an option
    // a person cannot reach is an option that does not exist. The panel scrolls on its own.
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.verticalScroll(rememberScrollState()),
    ) {
        Text(stringResource(R.string.all_transactions_accounts), style = MaterialTheme.typography.titleSmall)
        if (view.accounts.isEmpty()) {
            Text(stringResource(R.string.all_transactions_no_options), style = MaterialTheme.typography.bodySmall)
        }
        view.accounts.forEach { option ->
            CheckRow(
                tag = AllTransactionsTags.option("account", option.id),
                label = option.name,
                checked = option.id in filter.accountIds,
                onToggle = { onFilter(filter.copy(accountIds = toggle(filter.accountIds, option.id))) },
            )
        }

        Text(stringResource(R.string.all_transactions_categories), style = MaterialTheme.typography.titleSmall)
        if (view.categories.isEmpty()) {
            Text(stringResource(R.string.all_transactions_no_options), style = MaterialTheme.typography.bodySmall)
        }
        view.categories.forEach { option ->
            CheckRow(
                tag = AllTransactionsTags.option("category", option.id),
                label = option.name,
                checked = option.id in filter.categoryIds,
                // A child is drawn under the parent it hangs from, so the tree the ledger holds is
                // the tree the filter shows.
                indented = option.parentId != null,
                onToggle = { onFilter(filter.copy(categoryIds = toggle(filter.categoryIds, option.id))) },
            )
        }

        DateBoundsRow(
            from = filter.from,
            to = filter.to,
            onPickFrom = onPickFrom,
            onPickTo = onPickTo,
        )
        Text(stringResource(R.string.all_transactions_any), style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * The two date bounds, each written in the app's own language.
 *
 * The locale comes from the activity configuration rather than the device default: on API 29 to 32
 * the saved app language is applied to the configuration only, so a device set to English with
 * Arabic chosen in the app would otherwise label a filter bound in English beside rows in Arabic.
 * Outside the panel so the labels can be read without opening a date picker.
 */
@Composable
internal fun DateBoundsRow(
    from: LocalDate?,
    to: LocalDate?,
    onPickFrom: () -> Unit,
    onPickTo: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onPickFrom) {
            Text(
                stringResource(
                    R.string.all_transactions_date_from,
                    from?.let { dateLabel(it, locale) } ?: stringResource(R.string.all_transactions_any_day),
                ),
            )
        }
        TextButton(onClick = onPickTo) {
            Text(
                stringResource(
                    R.string.all_transactions_date_to,
                    to?.let { dateLabel(it, locale) } ?: stringResource(R.string.all_transactions_any_day),
                ),
            )
        }
    }
}

@Composable
private fun CheckRow(
    tag: String,
    label: String,
    checked: Boolean,
    indented: Boolean = false,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .testTag(tag)
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(start = if (indented) 24.dp else 0.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun TransactionLine(row: TransactionRow, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val dateText = remember(locale, row.date) {
        row.date.format(
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag(locale.toLanguageTag())),
        )
    }
    val accountsText = row.accounts.joinToString(separator = " - ")
    val categoryText = when (val category = row.category) {
        is CategorySummary.One -> category.name
        is CategorySummary.Many -> stringResource(R.string.detail_split_categories, category.count)
        CategorySummary.None -> null
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(
                categoryText ?: accountsText,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The accounts are named on every row: the list is across accounts, so which account
            // moved is part of what the row says, not a detail of the account screen.
            if (categoryText != null && accountsText.isNotEmpty()) {
                Text(accountsText, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(dateText, style = MaterialTheme.typography.bodySmall)
            // The fee is part of this transaction and counted under its own category, so it is drawn
            // as its own line rather than folded into the figure above (issue 393, the Owner's ruling
            // of 18 December 2026).
            row.fee?.let { fee ->
                Text(
                    stringResource(R.string.transfer_fee_line, moneyText(fee.amount), fee.categoryName),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            row.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
            maxLines = 1,
        )
    }
}

private fun toggle(ids: Set<String>, id: String): Set<String> =
    if (id in ids) ids - id else ids + id

/** A date as the app's own language writes it: that locale's month name, no zone claimed. */
private fun dateLabel(date: LocalDate, locale: Locale): String =
    date.format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))

internal fun typeFilterLabel(filter: TransactionTypeFilter): Int = when (filter) {
    TransactionTypeFilter.ALL -> R.string.detail_filter_all
    TransactionTypeFilter.SPENDING -> R.string.detail_filter_spending
    TransactionTypeFilter.INCOME -> R.string.detail_filter_income
    TransactionTypeFilter.TRANSFERS -> R.string.detail_filter_transfers
    TransactionTypeFilter.ADJUSTMENTS -> R.string.detail_filter_adjustments
}
