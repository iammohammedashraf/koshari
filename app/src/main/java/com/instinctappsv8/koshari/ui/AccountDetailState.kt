package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate

/**
 * The account detail's data: a snapshot of the ledger, and the view narrowed from it.
 *
 * This sits outside the composable so the loading rule can be tested without a device: a screen
 * that re-read the ledger on every keystroke looks exactly like one that does not.
 */
class AccountDetailState(
    /**
     * D-078: the latest issued statement's remaining due for this account, or null when none has
     * been issued. Supplied rather than computed here because the issued record and the entered
     * minimum live in the store. Called only when the ledger is re-read, so a search keystroke or a
     * period change costs nothing: it reuses the snapshot and this figure with it.
     *
     * Declared before [load] on purpose: a caller that writes `AccountDetailState { ... }` with a
     * trailing lambda means the ledger, and that only holds while the ledger is the last parameter.
     */
    private val statementDue: (String, LocalDate) -> Money? = { _, _ -> null },
    private val load: () -> Ledger,
) {

    private var snapshot: Ledger? = null
    private var loadedAccountId: String? = null
    private var loadedRefreshKey: Int? = null
    private var loadedStatementDue: Money? = null

    /** The day [loadedStatementDue] was read for: the figure is as-of a date, so the day is part of its identity. */
    private var loadedStatementOn: LocalDate? = null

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
    // One step for each call: the stale check, the snapshot write and the narrowing happen under
    // this monitor, and the narrowing uses the ledger this call loaded rather than the field. Two
    // reads can overlap when the account or the refresh key changes, and the older one is cancelled
    // only at its next suspension point. Without the monitor the older call can write its ledger
    // between the newer call's write and its read, and the newer call then narrows the older
    // ledger and publishes its balances under the newer key.
    @Synchronized
    fun apply(
        accountId: String,
        refreshKey: Int,
        choice: HistoryPeriod,
        filter: RowFilter,
        query: String,
        today: LocalDate,
    ): AccountDetailView? {
        val stale = snapshot == null || accountId != loadedAccountId || refreshKey != loadedRefreshKey
        val ledger = if (stale) {
            load().also {
                snapshot = it
                loadedAccountId = accountId
                loadedRefreshKey = refreshKey
                loads += 1
            }
        } else {
            snapshot
        }
        // D-078: the statement figure is as of a date, so the day is part of what it is cached
        // against. A page left open across midnight re-reads it on the next look; a search or a
        // period change on the same day does not.
        if (stale || loadedStatementOn != today) {
            loadedStatementDue = runCatching { statementDue(accountId, today) }.getOrNull()
            loadedStatementOn = today
        }
        // Returned as well as kept: the caller publishes the view it asked for, not whatever the
        // shared state holds by the time it looks.
        val narrowed = narrow(ledger, accountId, choice, filter, query, today, loadedStatementDue)
        view = narrowed
        return narrowed
    }

    private fun narrow(
        ledger: Ledger?,
        accountId: String,
        choice: HistoryPeriod,
        filter: RowFilter,
        query: String,
        today: LocalDate,
        statementRemainingDue: Money?,
    ): AccountDetailView? {
        if (ledger == null) return null
        return try {
            AccountDetailViewBuilder.build(ledger, accountId, choice, today, filter = filter, query = query)
                // D-078: the statement's remaining due is drawn beside available credit as
                // information. It is passed in rather than computed here because the issued
                // statement and the entered minimum live in the store, not in the ledger.
                .copy(statementRemainingDue = statementRemainingDue)
        } catch (e: IllegalArgumentException) {
            // An account that is not in the ledger is not an empty account. Saying so is better
            // than drawing a blank list that looks like one.
            null
        }
    }
}
