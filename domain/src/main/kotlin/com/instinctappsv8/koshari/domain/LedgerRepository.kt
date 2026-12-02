package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.Ledger

/**
 * Persistence port for the use cases (docs/03, layer 4). :data's LedgerStore
 * implements it; the use cases never see Room.
 *
 * Atomicity contract: [savePosting] must reject the save when the persisted
 * ledger has moved past [fromSeqExclusive] since [load] (a concurrent write),
 * and must commit the new tail atomically. A use case that fails partway must
 * leave the store untouched.
 */
interface LedgerRepository {
    /** Restores the full ledger: accounts, categories, and every event. */
    fun load(): Ledger

    /**
     * Persists the new events posted since [fromSeqExclusive] (inclusive of
     * seq fromSeqExclusive + 1), plus any reversals, protections and snapshot
     * versions the posting changed.
     */
    fun savePosting(ledger: Ledger, fromSeqExclusive: Int)

    fun saveAccounts(accounts: Collection<Account>, openingEventIds: Map<String, String> = emptyMap())

    fun saveCategories(categories: Collection<Category>)
}
