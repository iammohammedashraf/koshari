package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate

/**
 * F-001 account list, the read side of it: which accounts are shown, in what order, and what
 * their balance means.
 *
 * Assets and liabilities are listed apart because the same number means opposite things: a bank
 * balance is money the user has, a card balance is money the user owes (P-04 keeps a card's
 * balance at or below zero while anything is owed). A card in credit is a real state, so it is
 * shown as a credit rather than as a negative amount owed.
 *
 * Archived accounts (F-001: archive replaces delete) are out of the list unless the user asks to
 * see them, and they are tagged when shown. Nothing here reads or writes anything else.
 */
data class AccountRow(
    val id: String,
    val name: String,
    val kind: AccountKind,
    /**
     * Assets: the balance. Liabilities: what is owed, positive. D-082: null when the figure for the
     * row cannot be represented, including a liability whose owed amount overflows the negation of
     * the signed minimum. The row stays visible with no number rather than showing a substitute.
     */
    val amount: Money?,
    /** True when a liability holds a credit balance instead of a debt. */
    val inCredit: Boolean,
    val archived: Boolean,
    /**
     * F-006 (D-047): this account's balance is out of every total. The row says so, because a
     * balance that is not in the totals must never look like one that is.
     */
    val excluded: Boolean = false,
)

data class AccountsView(
    val assets: List<AccountRow>,
    val liabilities: List<AccountRow>,
) {
    val isEmpty: Boolean get() = assets.isEmpty() && liabilities.isEmpty()
}

object AccountsViewBuilder {

    /**
     * D-080: a row shows the account's balance as of [today], not the cached all-event balance, so
     * a payment dated later does not move the row before its date. [today] is the app's Cairo date,
     * which the caller reads with `localDate(Instant.now())`; it is a parameter rather than a default
     * so a screen cannot show a figure as of the device's zone by accident.
     */
    fun build(ledger: Ledger, includeArchived: Boolean = false, today: LocalDate): AccountsView {
        val shown = ledger.accounts.values
            .filter { includeArchived || !it.archived }
            .sortedBy { it.name.lowercase() }
        val assets = shown.filter { !it.isLiability }.map { row(ledger, it, today) }
        val liabilities = shown.filter { it.isLiability }.map { row(ledger, it, today) }
        return AccountsView(assets = assets, liabilities = liabilities)
    }

    private fun row(ledger: Ledger, account: Account, today: LocalDate): AccountRow {
        // D-082 contains the row's own negation and nothing else. A liability whose owed amount
        // cannot be represented keeps the row with no number, and it is never replaced by the
        // cache, a clipped value or zero. The balance read itself keeps its existing path: a read
        // that cannot be computed is the screen's read failure, not one row's missing figure.
        val balance = ledger.balanceAsOf(account.id, today)
        val amount: Money? = if (!account.isLiability || balance.minor >= 0) {
            balance
        } else {
            try {
                -balance
            } catch (e: ArithmeticException) {
                null
            }
        }
        val inCredit = account.isLiability && balance.minor > 0
        return AccountRow(
            id = account.id,
            name = account.name,
            kind = account.kind,
            amount = amount,
            inCredit = inCredit,
            archived = account.archived,
            excluded = account.excluded,
        )
    }
}
