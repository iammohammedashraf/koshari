package com.instinctappsv8.koshari.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.ListTrash
import com.instinctappsv8.koshari.domain.PurgeExpiredTrash
import com.instinctappsv8.koshari.domain.PurgeTrashEntry
import com.instinctappsv8.koshari.domain.RestoreTrashEntry
import com.instinctappsv8.koshari.domain.TrashRetention
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.TrashEntry
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.settings.usesArabicIndicDigits
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * D-048 (F-026): the persistent trash, the second of the two recovery routes.
 *
 * The snackbar undo is a shortcut into the same restore this screen calls; neither is the only way
 * back. What is listed is the trash entry, not the ledger: the original events stay in the
 * append-only trail, reversed, and nothing here can touch them. Restoring re-posts the entry's
 * members as one posting, and "delete forever" removes the entry and its event references only.
 *
 * The screen opens by purging what has reached its purge date, which is what makes the 90-day window
 * automatic rather than a chore: an entry that is listed here can still be restored, and the date
 * under it is the last day it can be.
 */
/**
 * The tags a test reads a row by.
 *
 * A row is a column of texts and two buttons, and Compose does not merge it: without a tag the only
 * thing a test can say about a button is that some button exists somewhere on the page, which is not
 * the same claim as the entry it belongs to still being restorable.
 */
internal object TrashTags {
    const val rowPrefix = "trash-row"

    fun row(id: String): String = "$rowPrefix:$id"
}

@Composable
fun TrashScreen(
    repo: LedgerRepository,
    onClose: () -> Unit,
    /** Injected so a test can sit at a chosen moment instead of the wall clock. */
    clock: () -> Instant = { Instant.now() },
) {
    var entries by remember { mutableStateOf<List<TrashEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // A read that failed and a write that failed are different things to tell the user.
    var loadFailed by remember { mutableStateOf(false) }
    var actionFailed by remember { mutableStateOf(false) }
    // The sweep and the read are two answers, so a purge that stops is reported on its own line
    // rather than replacing the list with a read failure it is not.
    var purgeFailed by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(version) {
        // The window is the app's, not the user's: an entry past its purge date is gone before it is
        // shown, so the screen never offers a restore that cannot be honoured. The sweep is run on
        // its own because it can stop on one refused row while the rest of the trash is still there
        // to list: the page's own job is the list, and a sweep that stopped says nothing about
        // whether the list can be read.
        try {
            withContext(Dispatchers.IO) { PurgeExpiredTrash(repo)(clock()) }
            purgeFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            purgeFailed = true
        }
        try {
            entries = withContext(Dispatchers.IO) { ListTrash(repo)() }
            loaded = true
            // A read that answered clears an earlier failure: the entries on screen are real, so
            // the page must stop reporting a read that is no longer the last word.
            loadFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadFailed = true
        }
    }

    fun act(write: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { write() }
                actionFailed = false
                version++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A refused restore leaves the entry where it was, so the list is still true; the
                // screen says the action failed rather than dropping the row.
                actionFailed = true
                version++
            } finally {
                busy = false
            }
        }
    }

    // A date is drawn the way the rest of the app draws one: the user's language and the digits
    // their setting asks for, not a private pattern that ignores both.
    val language = LocalConfiguration.current.locales[0].language
    val locale = Locale(language)
    val arabicDigits = usesArabicIndicDigits(LocalSettings.current.digits, language)

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.trash_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onClose) { Text(stringResource(R.string.trash_close)) }
        }

        Text(stringResource(R.string.trash_explainer), style = MaterialTheme.typography.bodyMedium)

        if (loadFailed) {
            Text(
                stringResource(R.string.trash_load_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (actionFailed) {
            Text(
                stringResource(R.string.trash_action_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (purgeFailed) {
            Text(
                stringResource(R.string.trash_purge_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (loaded && entries.isEmpty() && !loadFailed) {
            Text(stringResource(R.string.trash_empty), style = MaterialTheme.typography.bodyMedium)
        }

        entries.forEach { entry ->
            // Both dates are the app's Cairo dates, through the same helper every other screen uses.
            val deletedOn = localDate(entry.deletedAt)
            val purgeDate = localDate(TrashRetention.purgeAt(entry.deletedAt))
            TrashRow(
                entry = entry,
                deletedOn = EntryFlow.dateLabel(deletedOn, locale, arabicDigits),
                purgeOn = EntryFlow.dateLabel(purgeDate, locale, arabicDigits),
                busy = busy,
                onRestore = {
                    val at = clock()
                    act { RestoreTrashEntry(repo)(entry.id, at) }
                },
                onPurge = { act { PurgeTrashEntry(repo)(entry.id) } },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun TrashRow(
    entry: TrashEntry,
    deletedOn: String,
    purgeOn: String,
    busy: Boolean,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
) {
    Column(
        modifier = Modifier.testTag(TrashTags.row(entry.id)),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        entry.events.forEach { event ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(kindText(event.kind), style = MaterialTheme.typography.bodyLarge)
                Text(
                    moneyText(magnitudeOf(event)),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        Text(
            stringResource(R.string.trash_deleted_on, deletedOn),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            stringResource(R.string.trash_purge_on, purgeOn),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onRestore, enabled = !busy) {
                Text(stringResource(R.string.trash_restore))
            }
            TextButton(onClick = onPurge, enabled = !busy) {
                Text(stringResource(R.string.trash_purge))
            }
        }
    }
}

/**
 * What the entry was, in the user's language.
 *
 * A reversal never reaches the trash (deleting one is refused), so the reversal kind is not offered
 * a label here; it is mapped to the adjustment wording rather than left to a missing string.
 */
@Composable
internal fun kindText(kind: EventKind): String = when (kind) {
    EventKind.OPENING_BALANCE -> stringResource(R.string.trash_kind_opening)
    EventKind.EXPENSE -> stringResource(R.string.trash_kind_expense)
    EventKind.INCOME -> stringResource(R.string.trash_kind_income)
    EventKind.TRANSFER -> stringResource(R.string.trash_kind_transfer)
    EventKind.TRANSFER_FEE -> stringResource(R.string.trash_kind_transfer_fee)
    EventKind.ADJUSTMENT, EventKind.REVERSAL -> stringResource(R.string.trash_kind_adjustment)
}

/**
 * The size of the event, for the row: its largest leg. A transfer's two legs are equal, an expense's
 * two legs are equal and opposite, so the largest magnitude is the amount a person recognises.
 */
internal fun magnitudeOf(event: LedgerEvent): Money {
    val zero = Money.zero(Currency.EGP)
    return event.legs
        .map { leg -> if (leg.amount < zero) -leg.amount else leg.amount }
        .maxByOrNull { it.minor }
        ?: zero
}

/** Kept for callers that need the deleted date as a date rather than a formatted string. */
internal fun deletedDate(entry: TrashEntry, zone: ZoneId): LocalDate =
    entry.deletedAt.atZone(zone).toLocalDate()
