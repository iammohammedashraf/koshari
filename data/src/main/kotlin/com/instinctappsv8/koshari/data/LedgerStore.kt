package com.instinctappsv8.koshari.data

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.Ledger

/**
 * The data layer's bridge to core-ledger (docs/03 3.2, layer 3). A posting
 * writes its events + legs + version bump in one Room transaction; a load
 * replays the trail through [Ledger.restore], which recomputes balances from
 * the legs and re-arms every guard (reversal, protection, staleness).
 *
 * Synchronous on purpose: threading belongs to the domain layer (docs/03 3.2,
 * layer 4), which will call this off the main thread.
 */
class LedgerStore(private val db: KoshariDatabase) {

    /**
     * Persist freshly posted events. [events] are the LedgerEvent rows in
     * trail order (new postings only); the caller updates accounts/categories
     * with [saveAccounts]/[saveCategories] when those change. Everything here
     * runs inside a single transaction, so a failed save leaves the database
     * exactly as it was.
     */
    fun savePosting(ledger: Ledger, fromSeqExclusive: Int) {
        val events = ledger.events
        val reversed = ledger.persistedReversedEventIds
        val nonReversible = ledger.persistedProtectedEventIds
        val rows = events.mapIndexed { index, event ->
            // Event flags persist on the event row; seq comes from the trail position.
            event.toEntities(seq = index, reversed = event.id in reversed,
                nonReversible = event.id in nonReversible)
        }
        val newRows = rows.filter { it.first.seq >= fromSeqExclusive }
        db.runInTransaction {
            db.eventDao().insertPosting(
                newRows.map { it.first },
                newRows.flatMap { it.second },
                // Flags of earlier rows can change when a reversal posts.
                flags = rows.map { it.first },
            )
            db.versionDao().upsertAll(
                ledger.persistedSnapshotVersions.map { (id, v) -> EntityVersionEntity(id, v) },
            )
        }
    }

    fun saveAccounts(accounts: Collection<Account>, openingEventIds: Map<String, String> = emptyMap()) {
        db.accountDao().upsertAll(accounts.map { it.toEntity(openingEventIds[it.id]) })
    }

    fun saveCategories(categories: Collection<Category>) {
        db.categoryDao().upsertAll(categories.map { it.toEntity() })
    }

    /** Rebuild the full ledger from the trail. Balances are derived, never stored. */
    fun load(): Ledger {
        val accounts = db.accountDao().all().map { it.toModel() }.associateBy { it.id }
        val categories = db.categoryDao().all().map { it.toModel() }.associateBy { it.id }
        val legsByEvent = db.eventDao().allLegs().groupBy { it.eventId }
        val eventRows = db.eventDao().allEvents()
        val events = eventRows.map { row -> row.toModel(legsByEvent[row.id] ?: emptyList()) }
        return Ledger.restore(
            accounts = accounts,
            categories = categories,
            events = events,
            reversedEventIds = eventRows.filter { it.reversed }.map { it.id }.toSet(),
            protectedEventIds = eventRows.filter { it.nonReversible }.map { it.id }.toSet(),
            snapshotVersions = db.versionDao().all().associate { it.entityId to it.version },
        )
    }
}
