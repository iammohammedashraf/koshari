package com.instinctappsv8.koshari.data

import com.instinctappsv8.koshari.ledger.EventKind

/**
 * Fail-closed load error for persisted ledger integrity violations (Director
 * ruling, Step 1). Thrown by LedgerStore.load before the ledger is exposed.
 * Messages carry only random ids, never amounts, labels or dates.
 */
class LedgerIntegrityException(message: String) : RuntimeException(message)

/**
 * Expected-income ownership invariants checked on every load:
 * I1 owner binding -> existing protected event; I2 binding entity -> existing
 * expected_income row; I3 protected INCOME event must be owned, protected
 * reversals must undo an owned confirmation; I4 a confirmed row owns an
 * unreversed INCOME event; I6 one id namespace across loans, plans, expected income.
 */
internal fun verifyExpectedIncomeIntegrity(
    eventRows: List<LedgerEventEntity>,
    expectedRows: List<ExpectedIncomeEntity>,
    ownerRows: List<ProtectedEventOwnerEntity>,
    loanIds: Set<String>,
    instalmentPlanIds: Set<String>,
) {
    val eventsById = eventRows.associateBy { it.id }
    val expectedIds = expectedRows.mapTo(HashSet()) { it.id }
    val ownerByEvent = ownerRows.associate { it.eventId to it.entityId }

    expectedIds.firstOrNull { it in loanIds || it in instalmentPlanIds }?.let {
        throw LedgerIntegrityException("integrity: id $it belongs to more than one record kind")
    }

    val expectedById = expectedRows.associateBy { it.id }
    // How many reversals point at each event, counted once. The loop below asked this per owned
    // event by scanning the whole trail, so the check cost owners times events on every write that
    // runs it; the index is built from one pass and the answer is the same (issue 119, item 28).
    val reversalsByTarget = eventRows
        .asSequence()
        .filter { it.kind == EventKind.REVERSAL.name }
        .mapNotNull { it.reversesEventId }
        .groupingBy { it }
        .eachCount()
    for (owner in ownerRows) {
        val event = eventsById[owner.eventId]
            ?: throw LedgerIntegrityException("integrity: owner binding names missing event ${owner.eventId}")
        if (!event.nonReversible) throw LedgerIntegrityException("integrity: owned event ${owner.eventId} is not protected")
        if (event.kind != EventKind.INCOME.name) {
            throw LedgerIntegrityException("integrity: owned event ${owner.eventId} is not an income confirmation")
        }
        if (owner.entityId !in expectedIds) {
            throw LedgerIntegrityException("integrity: owner of event ${owner.eventId} names unknown entity ${owner.entityId}")
        }
        // The reversed flag and the REVERSAL trail must agree for an owned confirmation.
        val reversals = reversalsByTarget[owner.eventId] ?: 0
        if (event.reversed != (reversals == 1) || reversals > 1) {
            throw LedgerIntegrityException("integrity: reversed flag of confirmation ${owner.eventId} disagrees with its reversal events")
        }
        // I4 converse: an unreversed confirmation must be its owner's active receipt,
        // else the row would show as expected while its income is posted (double post).
        if (!event.reversed && expectedById[owner.entityId]?.receivedEventId != owner.eventId) {
            throw LedgerIntegrityException("integrity: unreversed confirmation ${owner.eventId} is not the active receipt of ${owner.entityId}")
        }
    }

    for (event in eventRows) {
        if (event.nonReversible && event.kind == EventKind.INCOME.name && event.id !in ownerByEvent) {
            throw LedgerIntegrityException("integrity: protected income event ${event.id} has no owner")
        }
        if (event.kind == EventKind.REVERSAL.name) {
            val target = event.reversesEventId
            if (target != null && target in ownerByEvent && !event.nonReversible) {
                throw LedgerIntegrityException("integrity: reversal ${event.id} of an owned confirmation is not protected")
            }
            // A protected reversal is legitimate for other kinds (a reversal is
            // itself non-reversible); only a protected reversal of an INCOME
            // event must undo an owned confirmation.
            val targetKind = target?.let { eventsById[it]?.kind }
            if (event.nonReversible && targetKind == EventKind.INCOME.name && target !in ownerByEvent) {
                throw LedgerIntegrityException("integrity: protected reversal ${event.id} does not reverse an owned confirmation")
            }
        }
    }

    for (row in expectedRows) {
        val receivedId = row.receivedEventId ?: continue
        val event = eventsById[receivedId]
            ?: throw LedgerIntegrityException("integrity: expected income ${row.id} names missing event $receivedId")
        if (event.kind != EventKind.INCOME.name) {
            throw LedgerIntegrityException("integrity: expected income ${row.id} names non-income event $receivedId")
        }
        if (ownerByEvent[receivedId] != row.id) {
            throw LedgerIntegrityException("integrity: expected income ${row.id} does not own its confirmation $receivedId")
        }
        if (event.reversed) {
            throw LedgerIntegrityException("integrity: expected income ${row.id} names an already-reversed confirmation $receivedId")
        }
    }
}

/**
 * Debt row invariants checked on load before the ledger-side verification: one id
 * namespace across every record kind (I6), a real tracking account, no account shared
 * by two debts, and a valid snapshot version (a debt with none would accept stale copies).
 */
internal fun verifyDebtIntegrity(
    debtRows: List<DebtEntity>,
    accountIds: Set<String>,
    versions: Map<String, Int>,
    otherIds: List<String>,
) {
    val others = otherIds.toHashSet()
    val seenAccounts = HashSet<String>()
    for (d in debtRows) {
        if (d.id in others) throw LedgerIntegrityException("integrity: id ${d.id} belongs to more than one record kind")
        if (d.trackingAccountId !in accountIds) throw LedgerIntegrityException("integrity: debt ${d.id} names a missing account")
        if (!seenAccounts.add(d.trackingAccountId)) throw LedgerIntegrityException("integrity: debt ${d.id} shares its tracking account")
        if ((versions[d.id] ?: 0) <= 0) throw LedgerIntegrityException("integrity: debt ${d.id} has no valid snapshot version")
    }
}

/**
 * P-18 trash invariants checked on every load, fail closed with id-only
 * messages: T1 every link names an existing trash entry; T2 every link names
 * an existing trail event; T3 a trashed event is reversed exactly once (the
 * flag and the REVERSAL trail agree); T4 one event sits in at most one trash
 * entry. FKs enforce T1/T2 at write time; the load checks keep a hand-edited
 * database from opening.
 */
internal fun verifyTrashIntegrity(
    eventRows: List<LedgerEventEntity>,
    trashRows: List<TrashEntryEntity>,
    linkRows: List<TrashEntryEventEntity>,
) {
    val eventsById = eventRows.associateBy { it.id }
    val trashIds = trashRows.mapTo(HashSet()) { it.id }
    val seenEvents = HashSet<String>()
    for (link in linkRows) {
        if (link.trashId !in trashIds) {
            throw LedgerIntegrityException("integrity: trash link ${link.id} names unknown trash entry ${link.trashId}")
        }
        val event = eventsById[link.eventId]
            ?: throw LedgerIntegrityException("integrity: trash link ${link.id} names missing event ${link.eventId}")
        if (!seenEvents.add(link.eventId)) {
            throw LedgerIntegrityException("integrity: event ${link.eventId} sits in more than one trash entry")
        }
        val reversals = eventRows.count { it.kind == EventKind.REVERSAL.name && it.reversesEventId == link.eventId }
        // Both halves are required: the flag AND the one reversal row that carries it.
        // Checking only that the two agree lets an event that is still active with no
        // reversal row at all (reversed = false, reversals = 0) pass silently.
        if (!event.reversed || reversals != 1) {
            throw LedgerIntegrityException("integrity: trashed event ${link.eventId} is not reversed exactly once")
        }
    }
    // The loop above only sees entries that have links. An entry with no links is
    // corruption too: loadTrash could never rebuild it, and a restore of it would
    // re-post nothing.
    val linkedTrashIds = linkRows.mapTo(HashSet()) { it.trashId }
    for (row in trashRows) {
        if (row.id !in linkedTrashIds) {
            throw LedgerIntegrityException("integrity: trash entry ${row.id} has no event links")
        }
    }
}
