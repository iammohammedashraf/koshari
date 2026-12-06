package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Ledger
import java.time.LocalDate

/**
 * The account detail's data: the ledger, and the view narrowed from it.
 *
 * This sits outside the composable so the loading rule can be tested without a device: a screen
 * that re-read the ledger on every keystroke looks exactly like one that does not.
 */
class AccountDetailState(private val load: () -> Ledger) {

    /** The view for the last parameters asked for, or null when the account is not in the ledger. */
    var view: AccountDetailView? = null
        private set

    /** How many times the ledger was read. A test asserts on this; the screen never reads it. */
    var loads: Int = 0
        private set

    /** The view for these parameters. This mirrors the screen as it stands. */
    fun apply(
        accountId: String,
        refreshKey: Int,
        choice: HistoryPeriod,
        filter: RowFilter,
        query: String,
        today: LocalDate,
    ) {
        val ledger = load()
        loads += 1
        view = try {
            AccountDetailViewBuilder.build(ledger, accountId, choice, today, filter = filter, query = query)
        } catch (e: IllegalArgumentException) {
            // An account that is not in the ledger is not an empty account. Saying so is better
            // than drawing a blank list that looks like one.
            null
        }
    }
}
