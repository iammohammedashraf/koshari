package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Ledger
import java.time.LocalDate

/**
 * The account detail's data: a snapshot of the ledger, and the view narrowed from it.
 *
 * This sits outside the composable so the loading rule can be tested without a device: a screen
 * that re-read the ledger on every keystroke looks exactly like one that does not.
 */
class AccountDetailState(private val load: () -> Ledger) {

    private var snapshot: Ledger? = null
    private var loadedAccountId: String? = null
    private var loadedRefreshKey: Int? = null

    /** The view for the last parameters asked for, or null when the account is not in the ledger. */
    var view: AccountDetailView? = null
        private set

    /** How many times the ledger was read. A test asserts on this; the screen never reads it. */
    var loads: Int = 0
        private set

    /**
     * The view for these parameters, reading the ledger only when the snapshot cannot answer.
     *
     * [refreshKey] is the caller's way of saying the data behind the ledger changed; [accountId]
     * changes what is asked of it. Neither the period, nor the filter, nor the search does: those
     * narrow a snapshot that is already loaded.
     */
    fun apply(
        accountId: String,
        refreshKey: Int,
        choice: HistoryPeriod,
        filter: RowFilter,
        query: String,
        today: LocalDate,
    ): AccountDetailView? {
        val stale = snapshot == null || accountId != loadedAccountId || refreshKey != loadedRefreshKey
        if (stale) {
            snapshot = load()
            loadedAccountId = accountId
            loadedRefreshKey = refreshKey
            loads += 1
        }
        // Returned as well as kept: the caller publishes the view it asked for, not whatever the
        // shared state holds by the time it looks. Two reads can overlap when the account or the
        // refresh key changes, and the older one is cancelled only at its next suspension point,
        // so it can still finish and overwrite `view` after the newer read has written its own.
        val narrowed = narrow(accountId, choice, filter, query, today)
        view = narrowed
        return narrowed
    }

    private fun narrow(
        accountId: String,
        choice: HistoryPeriod,
        filter: RowFilter,
        query: String,
        today: LocalDate,
    ): AccountDetailView? {
        val ledger = snapshot ?: return null
        return try {
            AccountDetailViewBuilder.build(ledger, accountId, choice, today, filter = filter, query = query)
        } catch (e: IllegalArgumentException) {
            // An account that is not in the ledger is not an empty account. Saying so is better
            // than drawing a blank list that looks like one.
            null
        }
    }
}
