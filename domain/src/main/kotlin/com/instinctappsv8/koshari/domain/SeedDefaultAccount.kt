package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.newId

/**
 * D-019 (Director, Entry 006): a fresh install ships generic defaults, not a personal setup.
 *
 * The only pre-created account is one cash account, so a new user can record cash the moment the
 * app opens. Cards, pay-later records and every other account are created by the user; nothing
 * here prepopulates a bank or a personal account.
 *
 * Idempotent: it does nothing once any account exists, so it is safe to call on every launch and
 * cannot resurrect a default the user has archived or renamed.
 */
class SeedDefaultAccount(private val repo: LedgerRepository) {
    operator fun invoke(cashAccountName: String): Account? {
        if (repo.readStored().accounts.isNotEmpty()) return null
        val account = Account(
            id = newId(),
            name = cashAccountName.trim().ifBlank { "Cash" },
            kind = AccountKind.CASH,
        )
        repo.saveAccounts(listOf(account))
        return account
    }
}
