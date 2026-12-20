package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.loadAsOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.treeDepthFirst
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.domain.canRemoveBudget
import com.instinctappsv8.koshari.domain.BudgetRemoval
import com.instinctappsv8.koshari.domain.RemoveBudget
import com.instinctappsv8.koshari.domain.SetBudget
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.ledger.millisUntilNextCairoMidnight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.BudgetStatus
import com.instinctappsv8.koshari.plans.Budgets
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * D-049 (F-042): the budgets screen, for calendar months only.
 *
 * The period is a calendar month, so there is no cycle to choose here and none is offered: the month
 * at the top is the month being looked at, not a setting. What each budget shows is the month's own
 * arithmetic from core-plans: the limit, what carried in when roll-over is on, the allowance that
 * makes, what has been spent, and what is left, which reads negative when the month is over budget
 * because an overspend is not carried into the next month.
 *
 * The payday-to-payday Outlook and Safe-to-Spend are a separate dated cash timeline (P-16). Nothing
 * on this screen is a cash forecast and the screen does not present one.
 */
@Composable
fun BudgetsScreen(
    repo: LedgerRepository,
    onClose: () -> Unit,
    /** Injected so a test can sit at a chosen month instead of the wall clock. */
    today: () -> LocalDate = { localDate(Instant.now()) },
    /**
     * The keyboard inset the form shrinks for. It is the real IME inset everywhere in the app; a test
     * passes a fixed one because the harness cannot raise a keyboard, and the form has to be shown to
     * shrink for the space the keyboard takes rather than for a box the test already shrank.
     */
    keyboardInsets: WindowInsets = WindowInsets.ime,
    /** Injectable wait so the live Cairo rollover can be exercised without waiting a day. */
    waitForNextDay: suspend (Long) -> Unit = { delay(it) },
) {
    var month by remember { mutableStateOf(YearMonth.from(today())) }
    var statuses by remember { mutableStateOf<List<BudgetDisplayRow>>(emptyList()) }
    var loadedForCurrentMonth by remember { mutableStateOf<YearMonth?>(null) }
    var currentBudgetMonth by remember { mutableStateOf(YearMonth.from(today())) }
    var removable by remember { mutableStateOf<Set<String>>(emptySet()) }
    var categoryNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var expenseCategories by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // The month the figures on screen were read for. It is not the selected month until that read
    // lands: showing December's spend under January, even for a moment or after a failed read, would
    // put another month's money under the month being looked at.
    var loadedMonth by remember { mutableStateOf<YearMonth?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var actionFailed by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    var picked by remember { mutableStateOf<String?>(null) }
    var amountText by remember { mutableStateOf("") }
    // Issue 443: the limit each category already has this month, so a category that is already
    // budgeted can be offered with its figure filled in instead of being hidden from the picker.
    // The set dialog overwrites - SetBudget appends a version - so the only thing missing was a way
    // to reach it without removing the budget first.
    var existingLimits by remember { mutableStateOf<Map<String, com.instinctappsv8.koshari.plans.Budget>>(emptyMap()) }

    var rollover by remember { mutableStateOf(false) }
    // A draft belongs to the month it was typed in. Moving to another month drops it, because the
    // category the person picked may mean something different there - it can have a budget in force
    // in one month and none in the other - and carrying the amount across would save a figure nobody
    // entered for that month (issue 443; the old rule reached the same place by making the category
    // unavailable instead, which also hid the change the person wanted to make).
    LaunchedEffect(month) {
        picked = null
        amountText = ""
        rollover = false
    }

    val scope = rememberCoroutineScope()

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, today, waitForNextDay) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                currentBudgetMonth = YearMonth.from(today())
                waitForNextDay(millisUntilNextCairoMidnight(Instant.now()))
            }
        }
    }

    LaunchedEffect(version, month, currentBudgetMonth) {
        // One month for the whole pass: the read and the month it is filed under must be the same
        // value, or a click on Next between them would publish one month's figures under another.
        val reading = month
        val current = currentBudgetMonth
        val operation = if (reading == current) BudgetRemoval.END else BudgetRemoval.CANCEL_SCHEDULED
        try {
            val read = withContext(Dispatchers.IO) {
                // The boundary read: a loan that came due counts as spent from its due date, so
                // the budget's remaining figure must carry it whether or not the Loans screen was
                // opened (issue 430).
                val ledger = repo.loadAsOf(today())
                // A budget is for an expense category: P-15 counts spending, so a limit on income or
                // on an opening balance would be a limit on something the app never spends from.
                // F-040: offered in the order the user arranged in the category screen.
                val expenses = budgetChoices(ledger.categories.values)
                val histories = repo.loadBudgetHistories()
                val rows = histories.mapNotNull { history ->
                    if (history.inForce(reading) == null) return@mapNotNull null
                    // An old but still active budget can exceed the calculation span. Keep its
                    // action and the other rows even when these particular figures can't be read.
                    val figures = try {
                        Budgets.status(ledger, history, reading)
                    } catch (_: IllegalArgumentException) {
                        null
                    } catch (_: ArithmeticException) {
                        null
                    }
                    BudgetDisplayRow(history.categoryId, figures)
                }
                Triple(rows, expenses, histories)
            }
            loadedMonth = reading
            statuses = read.first
            val histories = read.third.associateBy { it.categoryId }
            loadedForCurrentMonth = current
            // Every expense category is offered in the current month or later, including the ones
            // that already have a budget: changing a limit is a thing the person does on their
            // second visit, and hiding the category left removing the budget as the only way (443).
            expenseCategories = read.second.filter { !reading.isBefore(current) }
            existingLimits = read.third.mapNotNull { history ->
                history.inForce(reading)?.let { history.categoryId to it }
            }.toMap()
            removable = read.third.filter { canRemoveBudget(it, reading, current, operation) }.map { it.categoryId }.toSet()
            categoryNames = read.second.toMap()
            loaded = true
            loadFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadFailed = true
        }
    }

    fun act(write: suspend () -> Unit, onDone: () -> Unit = {}) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { write() }
                // The stored budgets have changed, so what is on screen is not a read of them any
                // more: drop the snapshot before asking for a new one. If that read then fails, the
                // screen shows the failure instead of the row the write just removed, and a second
                // Remove cannot be aimed at a budget that is already gone.
                loadedMonth = null
                loaded = false
                statuses = emptyList()
                // Back on the main thread, and only once the write went through: the form's own
                // state is not written from the thread that does the writing.
                onDone()
                actionFailed = false
                version++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A refused write leaves the stored budgets exactly as they were, so the list on
                // screen is still true; the screen says the action failed rather than pretending.
                actionFailed = true
                version++
            } finally {
                busy = false
            }
        }
    }

    val language = LocalConfiguration.current.locales[0].language
    val locale = Locale(language)
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, language)

    Column(
        modifier = Modifier.fillMaxWidth().windowInsetsPadding(keyboardInsets)
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.budgets_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClose) { Text(stringResource(R.string.budgets_close)) }
        }

        // The month being looked at. A calendar month is the whole period, so moving between them is
        // the only navigation this screen needs.
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // The month cannot be pointed somewhere else while a write is in flight: the write
            // carries the month it was submitted for, and this keeps the screen honest about it.
            TextButton(enabled = !busy, onClick = { month = month.minusMonths(1) }) {
                Text(stringResource(R.string.budgets_month_previous))
            }
            Text(
                text = monthLabel(month, locale, arabicDigits),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(enabled = !busy, onClick = { month = month.plusMonths(1) }) {
                Text(stringResource(R.string.budgets_month_next))
            }
        }

        if (loadFailed) {
            Text(
                text = stringResource(R.string.budgets_load_failed),
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (actionFailed) {
            Text(
                text = stringResource(R.string.budgets_action_failed),
                color = MaterialTheme.colorScheme.error,
            )
        }

        val shown = loadedMonth == month && loadedForCurrentMonth == currentBudgetMonth
        if (shown && loaded && statuses.isEmpty()) {
            Text(text = stringResource(R.string.budgets_empty))
        }

        if (shown) {
            val target = month
            val operation = if (target == currentBudgetMonth) BudgetRemoval.END else BudgetRemoval.CANCEL_SCHEDULED
            statuses.forEach { entry ->
                HorizontalDivider()
                BudgetRow(
                    status = entry.status,
                    categoryName = categoryNames[entry.categoryId] ?: entry.categoryId,
                    busy = busy,
                    removeLabel = if (month == currentBudgetMonth) R.string.budgets_remove else R.string.budgets_cancel_scheduled,
                    onRemove = if (entry.categoryId in removable) {
                        { id -> act(write = { RemoveBudget(repo, today)(id, target, operation) }) }
                    } else null,
                    id = entry.categoryId,
                )
            }
        }

        HorizontalDivider()

        Text(
            text = stringResource(R.string.budgets_add_title),
            style = MaterialTheme.typography.titleSmall,
        )

        // #272: the chips come from the budget list, and after a write the list on screen is not a
        // read of the store any more. Offering a chip while that read has not succeeded would offer
        // a category the write may just have given a budget, and a second save on it would replace
        // the budget rather than create one. So no chip is drawn until a read has succeeded.
        if (shown && loaded && month.isBefore(currentBudgetMonth)) {
            Text(text = stringResource(R.string.budgets_closed_read_only))
        } else if (shown && loaded && expenseCategories.isEmpty()) {
            Text(text = stringResource(R.string.budgets_no_categories))
        } else if (shown && loaded) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                expenseCategories.forEach { (id, name) ->
                    val existing = existingLimits[id]
                    FilterChip(
                        selected = picked == id,
                        enabled = !busy,
                        onClick = {
                            picked = id
                            // A category that already has a limit opens with that limit in the
                            // field, so "change" starts from the figure in force rather than from
                            // an empty box the person has to remember.
                            amountText = existing?.limit?.let { budgetAmountText(it) } ?: ""
                            rollover = existing?.rollover ?: false
                        },
                        label = {
                            Text(
                                if (existing == null) name
                                else stringResource(R.string.budgets_chip_change, name),
                            )
                        },
                    )
                }
            }

            OutlinedTextField(
                value = amountText,
                enabled = !busy,
                onValueChange = { amountText = it },
                label = { Text(stringResource(R.string.budgets_amount_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.budgets_rollover),
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = rollover, enabled = !busy, onCheckedChange = { rollover = it })
            }

            Button(
                enabled = !busy && expenseCategories.any { it.first == picked } && parseBudgetAmount(amountText) != null,
                onClick = {
                    val id = picked ?: return@Button
                    val limit = parseBudgetAmount(amountText) ?: return@Button
                    // Every value the write needs is fixed at the click. The write runs later on
                    // another thread, and reading the screen's state from there would let a change
                    // that landed in between be stored as part of what the user submitted.
                    val submittedRollover = rollover
                    val submittedMonth = month
                    act(
                        write = { SetBudget(repo, today)(id, limit, submittedRollover, submittedMonth) },
                        onDone = {
                            picked = null
                            amountText = ""
                            rollover = false
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        if (picked != null && existingLimits.containsKey(picked)) R.string.budgets_save_change
                        else R.string.budgets_save,
                    ),
                )
            }
        }
    }
}

private data class BudgetDisplayRow(val categoryId: String, val status: BudgetStatus?)

/** One budget's month, including an action when its figures cannot be drawn. */
@Composable
private fun BudgetRow(
    status: BudgetStatus?,
    categoryName: String,
    busy: Boolean,
    removeLabel: Int,
    onRemove: ((String) -> Unit)?,
    id: String,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text = categoryName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (onRemove != null) TextButton(enabled = !busy, onClick = { onRemove(id) }) {
                Text(stringResource(removeLabel))
            }
        }
        if (status == null) {
            Text(text = stringResource(R.string.budgets_figures_unavailable), color = MaterialTheme.colorScheme.error)
            return@Column
        }
        Text(text = stringResource(R.string.budgets_limit, moneyText(status.limit)))
        // The carried amount is only worth a line when there is one: a zero carry is not a fact the
        // user needs to read every month.
        if (status.carried.minor != 0L) {
            Text(text = stringResource(R.string.budgets_carried, moneyText(status.carried)))
        }
        Text(text = stringResource(R.string.budgets_allowance, moneyText(status.allowance)))
        Text(text = stringResource(R.string.budgets_spent, moneyText(status.spent)))
        if (status.remaining.minor < 0L) {
            Text(
                text = stringResource(R.string.budgets_over, moneyText(-status.remaining)),
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            Text(text = stringResource(R.string.budgets_remaining, moneyText(status.remaining)))
        }
    }
}

/**
 * A budget amount as typed: both digit sets accepted, normalised, and refused when it is not a
 * positive amount. The parsing is the app's own, so an Arabic keyboard types the same number as an
 * English one (Director Entry 013).
 */
/** A stored limit as the field takes it: plain major units, Western digits, no symbol. */
fun budgetAmountText(money: Money): String =
    java.lang.String.format(java.util.Locale.ROOT, "%d.%02d", money.minor / 100, money.minor % 100)

fun parseBudgetAmount(text: String): Money? {
    val money = AddAccountFlow.parseAmount(text) ?: return null
    return if (money.minor > 0L) money else null
}

/**
 * The categories a budget can be set on, in the order the user arranged them.
 *
 * A budget is for an expense category: P-15 counts spending, so a limit on income or on an opening
 * balance would be a limit on something the app never spends from.
 *
 * The traversal runs before the filter. Sorting the flat list by `sortOrder` put a child ahead of
 * its parent and mixed one parent's children into another's, because `sortOrder` is local to
 * siblings (issue 304, finding 4915993817). An eligible child of an ineligible parent keeps its
 * place for the same reason: the filter runs after the walk.
 */
internal fun budgetChoices(categories: Collection<Category>): List<Pair<String, String>> =
    categories.treeDepthFirst()
        .filter { it.kind == CategoryKind.EXPENSE && it.countsAsSpending }
        .map { it.id to it.name }
