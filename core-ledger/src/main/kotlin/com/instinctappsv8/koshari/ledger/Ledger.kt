package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Koshari10
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/**
 * The single source of truth (P-02): an append-only list of posted events.
 * Account balances are a cache derived from events and rebuildable at any time;
 * [integrityCheck] compares the cache against a rebuild.
 *
 * In-memory reference implementation of the posting rules. The data layer
 * (Room) persists the same events and legs; every multi-record change there
 * runs in one database transaction.
 *
 * Threading (S-5, B6): this reference model is single-threaded, and the
 * guarantee is the caller's to keep. Nothing inside the class locks, and the
 * two halves of a write are separate calls by design: a caller validates
 * against the state it holds and then publishes what it computed, and another
 * thread posting in between would have its event overwritten or its validation
 * invalidated. So one owner per instance, and every use of an instance -
 * validation, posting and saving - happens on the thread that owns it.
 *
 * Concurrency safety arrives with the Room data layer, where every
 * multi-record change runs inside one database transaction. That transaction
 * serializes the *database*, not this object: an instance restored before the
 * transaction does not see what the transaction wrote, so the rule above still
 * holds for anyone holding a `Ledger`.
 */
class Ledger(
    accounts: Map<String, Account>,
    categories: Map<String, Category>,
) {
    // Owned snapshots: a caller-held MutableMap must not change membership after
    // construction, or balances and validation would diverge mid-posting.
    val accounts: Map<String, Account> = accounts.toMap()
    val categories: Map<String, Category> = categories.toMap()

    private val _events = mutableListOf<LedgerEvent>()
    val events: List<LedgerEvent> get() = _events.toList()

    private val eventById = mutableMapOf<String, LedgerEvent>()
    private val reversedIds = mutableSetOf<String>()
    private val nonReversibleEventIds = mutableSetOf<String>()
    private val cachedBalances = mutableMapOf<String, Money>()

    /**
     * Monotonic per-entity row-state version each plan/loan returned from a
     * posting call. Plan and loan objects are value snapshots: a caller that
     * pays with an older snapshot would double-post, so posting calls require
     * the snapshot to be the latest one this ledger handed out. The version
     * is a ledger-owned counter, never a content hash: two states with equal
     * content (or a hash collision) still get distinct versions, and the
     * counter maps directly onto a persisted version column in the data layer.
     */
    private val entitySnapshotVersions = mutableMapOf<String, Int>()
    /** Last ledger-issued row state per entity (version-neutral), to reject forged copies. */
    private val entityStates = mutableMapOf<String, IssuedState>()

    /**
     * Entity bindings: which account an issued entity (a debt) owns, and a
     * fingerprint of its immutable terms. A posting call checks the caller's
     * object against the binding, so a forged object cannot point at another
     * account or invent terms. The data layer persists and restores these.
     */
    private val entityFingerprints = mutableMapOf<String, String>()
    private val entityBoundAt = mutableMapOf<String, Int>()
    private val accountOwners = mutableMapOf<String, String>()

    fun isAccountBound(accountId: String): Boolean = accountId in accountOwners

    private var boundPostingAllowed = false

    /** Only the audited debt operations (same module) may post on a debt's tracking account. */
    internal fun <T> allowBoundPosting(block: () -> T): T {
        val before = boundPostingAllowed
        boundPostingAllowed = true
        try { return block() } finally { boundPostingAllowed = before }
    }

    internal fun bindEntityAccount(entityId: String, accountId: String, fingerprint: String) {
        require(entityId.isNotBlank() && fingerprint.isNotBlank()) { "entity id and fingerprint are required" }
        require(entityId !in entityFingerprints) { "entity $entityId is already bound" }
        require(entityId !in entitySnapshotVersions) { "id $entityId already belongs to another ledger record" }
        require(accountId !in accountOwners) { "account $accountId already belongs to another debt" }
        require(accountId in accounts) { "unknown account $accountId" }
        entityFingerprints[entityId] = fingerprint
        accountOwners[accountId] = entityId
        entityBoundAt[entityId] = _events.size
    }

    /** Event-trail position at which each entity was bound; the data layer persists it (debt.bound_at_seq). */
    @LedgerInternalApi
    val persistedEntityBoundAt: Map<String, Int> get() = entityBoundAt.toMap()

    /**
     * Trusted restore of one debt's ledger-side state (data layer only, right after
     * [restoreWithIssuedStates]). Brings back exactly what [bindEntityAccount],
     * [registerChildEvent] and a correction left in memory: the account binding with
     * its fingerprint and trail position, the registered child events with their
     * meta, and the corrected-child set. Every claim is re-checked against the
     * restored trail with the same rules as the live path, so a tampered row fails
     * closed instead of being believed. Nothing here posts an event.
     */
    @LedgerInternalApi
    fun restoreEntityBinding(
        entityId: String,
        accountId: String,
        fingerprint: String,
        boundAtSeq: Int,
        children: List<Triple<String, String, String>>, // childId, eventId, meta
        correctedChildIds: Set<String>,
    ) {
        require(boundAtSeq in 0.._events.size) { "restore: bound position of $entityId is outside the trail" }
        require(entityId !in entityFingerprints) { "restore: entity $entityId is already bound" }
        require(accountId !in accountOwners) { "restore: account $accountId already belongs to another debt" }
        require(accountId in accounts) { "restore: unknown account $accountId" }
        require(entityId.isNotBlank() && fingerprint.isNotBlank()) { "restore: entity id and fingerprint are required" }
        entityFingerprints[entityId] = fingerprint
        accountOwners[accountId] = entityId
        entityBoundAt[entityId] = boundAtSeq
        for ((childId, eventId, meta) in children) registerChildEvent(entityId, childId, eventId, meta)
        require(correctedChildIds.all { it in children.map { c -> c.first } }) { "restore: corrected child that is not registered" }
        correctedChildIds.forEach { correctedChildren += entityId to it }
    }

    fun requireEntityBinding(entityId: String, accountId: String, fingerprint: String) {
        require(entityFingerprints[entityId] == fingerprint && accountOwners[accountId] == entityId) {
            "$entityId was not issued by this ledger with these terms"
        }
    }

    val persistedEntityBindings: Map<String, Pair<String, String>>
        get() = accountOwners.entries.associate { (acc, ent) -> ent to (acc to entityFingerprints.getValue(ent)) }

    /** Persisted views for the data layer: copies, so a caller cannot mutate state. */
    val persistedReversedEventIds: Set<String> get() = reversedIds.toSet()
    val persistedProtectedEventIds: Set<String> get() = nonReversibleEventIds.toSet()
    val persistedSnapshotVersions: Map<String, Int> get() = entitySnapshotVersions.toMap()
    /** Issued row states (version-neutral); the data layer persists and restores these with the versions. */
    @LedgerInternalApi
    val persistedEntityStates: Map<String, IssuedState> get() = entityStates.toMap()

    /** Reject a stale plan/loan snapshot before any posting happens. */
    fun requireCurrentSnapshot(entityId: String, version: Int) {
        val recorded = entitySnapshotVersions[entityId]
        require(recorded == null || recorded == version) {
            "stale snapshot for $entityId: reload the latest state before posting"
        }
    }

    /**
     * Stricter check for entities whose row state the ledger issued
     * ([issueSnapshot]): the entity must have been issued by THIS ledger, the
     * version must be current, and [state] (the caller's copy, version-neutral)
     * must equal what the ledger issued. Unknown ids, restored entities with no
     * persisted state and edited copies all fail closed.
     */
    @LedgerInternalApi
    fun requireIssuedSnapshot(entityId: String, version: Int, state: Any) {
        val recorded = entitySnapshotVersions[entityId]
        require(recorded != null && recorded == version) {
            "stale or unknown snapshot for $entityId: reload the latest state before posting"
        }
        require(entityStates[entityId] == IssuedState(version, state)) {
            "row state for $entityId does not match what the ledger issued; reload it"
        }
    }

    /**
     * Advance the entity's row-state version and return the new value; the
     * posting call copies it into the snapshot it returns. Versions start at
     * 1: a freshly built plan/loan carries the default 0 until its first
     * posting call hands it back.
     */
    fun nextSnapshotVersion(entityId: String): Int {
        val next = (entitySnapshotVersions[entityId] ?: 0) + 1
        entitySnapshotVersions[entityId] = next
        return next
    }

    /**
     * The state and version this ledger last issued for [entityId], or null when it issued none.
     *
     * Every posting call refuses a stale copy, which is what stops a double post; but a caller that
     * loses the object it was handed - a screen rebuilt after a configuration change, a process that
     * died between the post and the save - had no way back to a state that would be accepted, so its
     * only options were to give up or to start the record again. This is the way back: the version
     * to put on the copy and the version-neutral state to put in it (issue 119, item 10).
     */
    fun reissueSnapshot(entityId: String): IssuedState? = entityStates[entityId]

    /** Advance the version AND record the exact version-neutral row state issued with it. */
    @LedgerInternalApi
    fun issueSnapshot(entityId: String, state: Any): Int {
        val next = nextSnapshotVersion(entityId)
        entityStates[entityId] = IssuedState(next, state)
        return next
    }

    init {
        accounts.keys.forEach { cachedBalances[it] = Money.zero(Currency.EGP) }
    }

    /** Post a new event. Validates the P-01/P-02/P-12 rules before anything is recorded. */
    fun post(event: LedgerEvent): LedgerEvent = postAll(listOf(event)).single()

    /**
     * Post several events as one atomic unit (P-18): every event is validated
     * and every resulting balance is computed before ANY event is recorded, so
     * a failure (overflow, bad legs, duplicate id) leaves the ledger unchanged.
     */
    fun postAll(events: List<LedgerEvent>): List<LedgerEvent> {
        require(events.isNotEmpty()) { "nothing to post" }
        // Owned leg snapshots: a caller-held MutableList must not change a stored event.
        val safe = events.map { it.copy(legs = java.util.Collections.unmodifiableList(it.legs.toList())) }
        require(safe.map { it.id }.distinct().size == safe.size) { "duplicate event id within the group" }
        for (event in safe) {
            require(event.id !in eventById) { "duplicate event id ${event.id}" }
            require(event.legs.isNotEmpty()) { "an event needs at least one leg" }
            require(event.kind != EventKind.REVERSAL) { "reversals go through reverse()" }
            // Only a REVERSAL carries a target; a link on an ordinary posting
            // would persist but then fail Ledger.restore's consistency check.
            require(event.reversesEventId == null) {
                "only a REVERSAL carries reversesEventId; reversals go through reverse()"
            }
            validateLegs(event)
            requireNoArchivedAccount(event)
        }
        recordAll(safe)
        return safe
    }

    /**
     * Mark an event as non-reversible. Plan and loan payments register here:
     * reversing them would restore the account balance while their schedule
     * rows keep the payment, drifting the rows from the ledger. A mistaken
     * payment is corrected with a new explicit entry instead.
     */
    fun protectFromReversal(eventId: String) {
        require(eventId in eventById) { "unknown event $eventId" }
        nonReversibleEventIds += eventId
    }

    /**
     * Reverse an active event (P-02). The original stays in the trail; the
     * reversal carries negated legs and links back with reversesEventId.
     * Reversing twice is rejected.
     */
    fun reverse(eventId: String, effectiveDate: LocalDate, createdAt: Instant, note: String? = null): LedgerEvent =
        reverseEvent(eventId, effectiveDate, createdAt, note, allowProtected = false)

    /**
     * Child events of an issued entity (a debt's settlements and write-offs):
     * the ledger, not the caller's object, decides which event belongs to which
     * child. Only these events can be reversed through [correctChildEvent]; a
     * protected event outside this registry (a loan principal, a plan payment)
     * can never be reversed by a correction.
     */
    private val childEvents = mutableMapOf<Pair<String, String>, Pair<String, String>>()
    private val correctedChildren = mutableSetOf<Pair<String, String>>()
    private val confirmations = mutableMapOf<Pair<String, String>, String>()

    /**
     * Register the event a debt's settlement posted. Only an event posted AFTER
     * the entity was bound, touching its bound account, and not a reversal can
     * be registered: a loan principal, a plan payment or a reversal cannot.
     * [meta] (kind, amount, date) is compared on every later posting.
     */
    internal fun registerChildEvent(entityId: String, childId: String, eventId: String, meta: String) {
        require(entityId in entityFingerprints) { "entity $entityId is not bound" }
        val index = _events.indexOfFirst { it.id == eventId }
        require(index >= 0 && eventId in nonReversibleEventIds) { "unknown or unprotected event $eventId" }
        val event = _events[index]
        require(index >= entityBoundAt.getValue(entityId)) { "event $eventId predates the entity" }
        require(event.kind != EventKind.REVERSAL) { "a reversal cannot be a child event" }
        val account = accountOwners.entries.first { it.value == entityId }.key
        require(event.legs.any { it.accountId == account }) { "event $eventId does not touch the entity's account" }
        // The ledger checks the claimed amount and date against the event itself (DeepSeek17r4), never the caller's word.
        val parts = meta.split("|")
        require(parts.size == 3) { "settlement meta must be kind|amount|date" }
        val movedOnAccount = event.legs.filter { it.accountId == account }.sumOf { it.amount.minor }
        require(parts[1].toLongOrNull() == kotlin.math.abs(movedOnAccount)) {
            "settlement amount does not match what the event moved on the account"
        }
        require(parts[2] == event.effectiveDate.toString()) { "settlement date does not match the event's date" }
        require(childId.isNotBlank() && (entityId to childId) !in childEvents) { "child $childId is already registered" }
        require(childEvents.values.none { it.first == eventId }) { "event $eventId already belongs to a child" }
        childEvents[entityId to childId] = eventId to meta
    }

    fun childEventId(entityId: String, childId: String): String? = childEvents[entityId to childId]?.first

    fun childMeta(entityId: String, childId: String): String? = childEvents[entityId to childId]?.second

    fun childIds(entityId: String): Set<String> = childEvents.keys.filter { it.first == entityId }.map { it.second }.toSet()

    fun isChildCorrected(entityId: String, childId: String): Boolean = (entityId to childId) in correctedChildren

    /** Record what the user was shown; a correction needs this exact token (latest preview wins). */
    internal fun issueConfirmation(entityId: String, childId: String, token: String) {
        require(childId.isNotBlank() && token.isNotBlank()) { "confirmation needs a child and a token" }
        confirmations[entityId to childId] = token
    }

    /**
     * Audited correction of one registered child event (A-01). Needs the token
     * from [issueConfirmation]; reverses the event (the original stays, the
     * reversal is protected) and marks the child corrected. The owning record
     * must record the correction in the same step.
     */
    internal fun correctChildEvent(
        entityId: String,
        childId: String,
        effectiveDate: LocalDate,
        createdAt: Instant,
        note: String,
        confirmationToken: String,
    ): LedgerEvent {
        val key = entityId to childId
        val eventId = requireNotNull(childEvents[key]?.first) { "no registered event for $childId" }
        require(key !in correctedChildren) { "$childId is already corrected" }
        require(confirmations[key] == confirmationToken) { "the correction was not confirmed as shown" }
        require(effectiveDate >= eventById.getValue(eventId).effectiveDate) {
            "a correction cannot be dated before the event it corrects"
        }
        val reversal = allowBoundPosting { reverseEvent(eventId, effectiveDate, createdAt, note, allowProtected = true) }
        nonReversibleEventIds += reversal.id
        correctedChildren += key
        confirmations.remove(key)
        return reversal
    }

    /** Which entity protected which event through [protectFromReversalFor]. */
    private val protectedEventOwners = mutableMapOf<String, String>()

    /**
     * Protect an event and record the entity that owns its lifecycle. Only the
     * owner can later reverse it through [reverseProtectedEvent]; events
     * protected with plain [protectFromReversal] (loan principal, plan
     * payments) have no owner and can never pass that check.
     */
    @LedgerInternalApi
    fun protectFromReversalFor(entityId: String, eventId: String) {
        // Ownership is fixed at first protection: an event already protected by
        // another lifecycle (a loan payment, a plan payment) must never gain an
        // owner, or that owner could reverse it outside its record's correction
        // path. Freshly posted events are never protected yet.
        require(eventId !in nonReversibleEventIds) { "event $eventId is already protected" }
        protectFromReversal(eventId)
        protectedEventOwners[eventId] = entityId
    }

    /** Persisted view for the data layer: copy, so a caller cannot mutate state. */
    @LedgerInternalApi
    val persistedProtectedEventOwners: Map<String, String> get() = protectedEventOwners.toMap()

    /**
     * Bound reversal of a protected event, for plan code that owns the event's
     * lifecycle (unconfirming expected income): the public [reverse] refuses
     * protected events, so this is the only way the owning record undoes its own
     * event, in the same step it updates its row state. The reversal is itself
     * protected. An event owned by another entity (or by no entity) is rejected,
     * so this capability cannot touch loan, plan or debt events.
     */
    @LedgerInternalApi
    fun reverseProtectedEvent(entityId: String, eventId: String, effectiveDate: LocalDate, createdAt: Instant, note: String?): LedgerEvent {
        require(protectedEventOwners[eventId] == entityId) { "event $eventId is not owned by $entityId" }
        // Same guard as correctChildEvent: undoing income before the income's
        // own date would drag an earlier month's report negative.
        require(effectiveDate >= eventById.getValue(eventId).effectiveDate) {
            "an unconfirm cannot be dated before the event it undoes"
        }
        val reversal = allowBoundPosting { reverseEvent(eventId, effectiveDate, createdAt, note, allowProtected = true) }
        nonReversibleEventIds += reversal.id
        return reversal
    }

    val persistedChildEvents: Map<Pair<String, String>, Pair<String, String>> get() = childEvents.toMap()
    val persistedCorrectedChildren: Set<Pair<String, String>> get() = correctedChildren.toSet()

    private fun reverseEvent(
        eventId: String,
        effectiveDate: LocalDate,
        createdAt: Instant,
        note: String?,
        allowProtected: Boolean,
    ): LedgerEvent {
        val original = eventById[eventId] ?: throw IllegalArgumentException("unknown event $eventId")
        require(allowProtected || eventId !in nonReversibleEventIds) {
            "event $eventId cannot be reversed; post a correcting entry instead"
        }
        require(eventId !in reversedIds) { "event $eventId is already reversed" }
        // A reversal cannot itself be reversed; undoing one would silently
        // resurrect the original amounts outside the audit trail's meaning.
        require(original.kind != EventKind.REVERSAL) {
            "event $eventId is a reversal and cannot itself be reversed"
        }
        val reversal = buildReversal(original, effectiveDate, createdAt, note)
        // Only mark the original reversed once the reversal is actually recorded:
        // a failed record must not consume reversal eligibility.
        recordAll(listOf(reversal))
        reversedIds += eventId
        return reversal
    }

    // Leg negation (e.g. a Long.MIN_VALUE amount) throws HERE, while the
    // reversal is being built, so a failed build never touches the trail.
    private fun buildReversal(
        original: LedgerEvent,
        effectiveDate: LocalDate,
        createdAt: Instant,
        note: String?,
    ): LedgerEvent = LedgerEvent(
        id = newId(),
        effectiveDate = effectiveDate,
        createdAt = createdAt,
        kind = EventKind.REVERSAL,
        groupId = original.groupId,
        reversesEventId = original.id,
        note = note ?: "Reversal of ${original.id}",
        source = original.source,
        legs = java.util.Collections.unmodifiableList(
            original.legs.map { it.copy(id = newId(), amount = -it.amount) },
        ),
    )

    /**
     * Reverse every still-active event of one user action in one step (P-03:
     * reversing a transfer reverses its fee; P-18: a group restores together or
     * not at all). If any member is already reversed the whole call is refused
     * and nothing is posted.
     */
    fun reverseGroup(groupId: String, effectiveDate: LocalDate, createdAt: Instant, note: String? = null): List<LedgerEvent> {
        val members = _events.filter { it.groupId == groupId && it.kind != EventKind.REVERSAL }
        require(members.isNotEmpty()) { "no active events in group $groupId" }
        require(members.none { it.id in nonReversibleEventIds }) {
            "group $groupId contains a protected payment event; refusing the reversal"
        }
        val active = members.filter { it.id !in reversedIds }
        require(active.size == members.size) {
            "group $groupId is partially reversed; refusing a partial reversal"
        }
        // Build every reversal and validate every resulting balance BEFORE
        // committing any member (P-18): a failure mid-group leaves the whole
        // group unchanged and still reversible.
        val reversals = members.map { buildReversal(it, effectiveDate, createdAt, note) }
        recordAll(reversals)
        reversedIds += members.map { it.id }
        return reversals
    }

    /**
     * An edit is a reversal plus a new event (P-02); the original stays visible. The original is
     * reversed on its OWN effective date and the replacement is posted on its own date (P-11:
     * as-of history stays right when the date moves earlier or later).
     * The replacement is fully validated BEFORE the original is reversed, so a
     * bad replacement leaves events and balances untouched.
     */
    fun edit(eventId: String, replacement: LedgerEvent, createdAt: Instant): LedgerEvent {
        val original = eventById[eventId] ?: throw IllegalArgumentException("unknown event $eventId")
        require(eventId !in nonReversibleEventIds) {
            "event $eventId cannot be reversed; post a correcting entry instead"
        }
        require(replacement.id !in eventById) { "duplicate event id ${replacement.id}" }
        require(replacement.legs.isNotEmpty()) { "an event needs at least one leg" }
        require(replacement.kind != EventKind.REVERSAL) { "reversals go through reverse()" }
        require(replacement.reversesEventId == null) {
            "only a REVERSAL carries reversesEventId; reversals go through reverse()"
        }
        validateLegs(replacement)
        requireNoArchivedAccount(replacement)
        // A replacement on a debt-bound account would be refused at post time, AFTER the original was
        // reversed: refuse it up front so a rejected edit leaves the original active (CodeRabbit17).
        require(boundPostingAllowed || replacement.legs.none { it.accountId != null && it.accountId in accountOwners }) {
            "a debt's tracking account can only be changed through the debt operations"
        }
        // Validate the COMPLETE edit before committing either event: reversal
        // legs plus replacement legs against the current balances. A rejected
        // replacement leaves the original active.
        val projected = cachedBalances.toMutableMap()
        fun apply(legs: List<LedgerLeg>) {
            val deltas = mutableMapOf<String, Money>()
            for (leg in legs) leg.accountId?.let { deltas[it] = (deltas[it] ?: Money.zero(Currency.EGP)) + leg.amount }
            deltas.forEach { (id, delta) -> projected[id] = projected.getValue(id) + delta }
        }
        apply(original.legs.map { it.copy(amount = -it.amount) })
        apply(replacement.legs)
        reverse(eventId, original.effectiveDate, createdAt, note = "Edit of $eventId")
        return post(replacement)
    }

    /** Cached balance (P-02: a cache, rebuildable from events at any time). */
    fun balanceOf(accountId: String): Money =
        cachedBalances[accountId] ?: throw IllegalArgumentException("unknown account $accountId")

    /** Rebuilt from the event list alone; the derivation the integrity check trusts. */
    fun rebuildBalance(accountId: String): Money {
        if (accountId !in accounts) throw IllegalArgumentException("unknown account $accountId")
        // Aggregate per event first, matching record()'s accumulation boundaries:
        // an event whose legs net to zero for this account must rebuild cleanly
        // even at a numeric limit.
        return _events.fold(Money.zero(Currency.EGP)) { acc, event ->
            val delta = event.legs
                .filter { it.accountId == accountId }
                .fold(Money.zero(Currency.EGP)) { d, leg -> d + leg.amount }
            acc + delta
        }
    }

    /**
     * D-078: balance as of a date, for a read that must not count what has not happened yet.
     *
     * The same per-event fold as [rebuildBalance], counting only events whose effective date is on or
     * before [asOf]. It is a read and not a rule: the cached balance, the posting rules and
     * [SettleCard]'s treatment of a future-dated payment are untouched, so a screen can show a figure
     * "as of today" without changing what the ledger holds or how it balances.
     */
    fun balanceAsOf(accountId: String, asOf: LocalDate): Money {
        if (accountId !in accounts) throw IllegalArgumentException("unknown account $accountId")
        return _events.fold(Money.zero(Currency.EGP)) { acc, event ->
            if (event.effectiveDate.isAfter(asOf)) return@fold acc
            val delta = event.legs
                .filter { it.accountId == accountId }
                .fold(Money.zero(Currency.EGP)) { d, leg -> d + leg.amount }
            acc + delta
        }
    }

    data class IntegrityIssue(val accountId: String, val cached: Money, val rebuilt: Money)

    /** P-02: rebuilt balance versus cached balance for every account. */
    fun integrityCheck(): List<IntegrityIssue> =
        accounts.keys.mapNotNull { id ->
            val cached = balanceOf(id)
            val rebuilt = rebuildBalance(id)
            if (cached != rebuilt) IntegrityIssue(id, cached, rebuilt) else null
        }

    /**
     * F-006 (D-047): the accounts whose balance counts in a total.
     *
     * One set, read by every aggregate, so an account can never be counted in one total while being
     * silently omitted from another. An archived account still counts (P-11); an excluded one does
     * not, and that is the only thing the flag changes.
     */
    fun accountsCountedInTotals(): Set<String> =
        accounts.values.filter { !it.excluded }.map { it.id }.toSet()

    /** Net worth: recognised assets minus recognised liabilities (P-11). At this
     * layer that is the sum of account balances; receivables, Gam3ya, loans and
     * the breakdown land with their own modules. Future commitments never enter.
     *
     * F-006 (D-047): an account excluded from totals is out of this sum. The flag moves no event, so
     * what was spent from that account still counts as spending; only its balance stops counting
     * here. */
    fun netWorth(): Money =
        accountsCountedInTotals().fold(Money.zero(Currency.EGP)) { acc, id -> acc + balanceOf(id) }

    /**
     * F-006 (D-047): the cash the payday-to-payday plan and the Safe-to-Spend starting balance begin
     * from: the balance of every account counted in the totals that is not a liability.
     *
     * A credit limit is not a balance and never enters, and an excluded account is out here for the
     * same reason it is out of net worth, so the two totals cannot disagree about which accounts
     * they cover.
     *
     * A debt's tracking account is out as well, whether it holds a receivable or a payable: P-08
     * separates cash from money owed to or by the user, and a lent amount sitting in a receivable
     * account is not cash the plan can spend. The ledger does not hold debts, so the caller names
     * those accounts in [notCash] and this total leaves them out.
     */
    fun liquidCash(notCash: Set<String> = emptySet()): Money =
        accountsCountedInTotals().fold(Money.zero(Currency.EGP)) { acc, id ->
            val account = accounts.getValue(id)
            if (account.isLiability || id in notCash) acc else acc + balanceOf(id)
        }

    /** Spending by category: expense-category legs that count as spending (P-15, P-20). */
    fun spendingByCategory(): Map<String, Money> {
        val out = mutableMapOf<String, Money>()
        for (event in _events) {
            for (leg in event.legs) {
                val catId = leg.categoryId ?: continue
                val category = categories.getValue(catId)
                if (category.kind == CategoryKind.EXPENSE && category.countsAsSpending) {
                    out[catId] = (out[catId] ?: Money.zero(Currency.EGP)) + leg.amount
                }
            }
        }
        return out
    }

    /** Total spending across all spending categories (P-20). */
    fun totalSpending(): Money =
        spendingByCategory().values.fold(Money.zero(Currency.EGP)) { a, b -> a + b }

    /** F-001: new postings (and edit replacements) may not touch an archived account. */
    private fun requireNoArchivedAccount(event: LedgerEvent) {
        for (leg in event.legs) {
            val id = leg.accountId ?: continue
            require(!accounts.getValue(id).archived) { "account ${accounts.getValue(id).name} is archived" }
        }
    }

    private fun validateLegs(event: LedgerEvent) {
        // P-15/P-20 (BUG-4): a misposted event must not silently vanish from
        // spending or income reports, so a categorized leg's category kind must
        // match the event kind. REVERSAL is exempt: it mirrors the original
        // event's legs, which were validated when the original was posted.
        val allowedKinds: Set<CategoryKind>? = when (event.kind) {
            EventKind.OPENING_BALANCE -> setOf(CategoryKind.OPENING_BALANCE)
            EventKind.EXPENSE -> setOf(CategoryKind.EXPENSE)
            EventKind.INCOME -> setOf(CategoryKind.INCOME)
            EventKind.TRANSFER_FEE -> setOf(CategoryKind.EXPENSE)
            // A reconciliation may point at a real expense category or the
            // dedicated adjustment category; never income or opening balance.
            EventKind.ADJUSTMENT -> setOf(CategoryKind.ADJUSTMENT, CategoryKind.EXPENSE)
            EventKind.TRANSFER, EventKind.REVERSAL -> null
        }
        for (leg in event.legs) {
            Koshari10.requireEgp(leg.amount)
            leg.accountId?.let { require(it in accounts) { "unknown account $it" } }
            // P-04: a card or pay-later account holds a liability, and the ledger stores what is owed
            // as a negative balance. The account form asks for what is owed and the use case negates
            // it before posting, so an opening balance that would leave a liability positive is the
            // sign the ledger must never carry, whatever path built the event. Enforced here, at the
            // posting boundary, rather than only in the helper, so no caller can route around it. A
            // card that is genuinely in credit is reached by paying it, not by opening it.
            if (event.kind == EventKind.OPENING_BALANCE) {
                leg.accountId?.let { id ->
                    val account = accounts.getValue(id)
                    require(!account.isLiability || leg.amount.minor <= 0) {
                        "${account.name} is a card or pay-later account: an opening balance is what " +
                            "is owed, posted as a negative balance, got ${leg.amount.format()}"
                    }
                }
            }
            leg.categoryId?.let { catId ->
                require(catId in categories) { "unknown category $catId" }
                if (allowedKinds != null) {
                    require(categories.getValue(catId).kind in allowedKinds) {
                        "category $catId (${categories.getValue(catId).kind}) is incompatible with ${event.kind}"
                    }
                }
            }
            // A transfer is neither income nor expense (P-03): a categorized transfer leg would
            // move balances while hiding from every report. The one exception is the transfer's own
            // fee, which is a categorized leg inside the transfer event by the Owner's ruling of
            // 18 December 2026 — one transaction, with the fee in the additional-fees category it
            // names. It is checked once, below, so a transfer can carry exactly one such leg and
            // never a second category hiding in the same event.
        }
        if (event.kind == EventKind.TRANSFER) {
            val categorized = event.legs.filter { it.categoryId != null }
            require(categorized.size <= 1) {
                "a transfer carries at most one categorized leg, its fee; got ${categorized.size}"
            }
            // A transfer moves value between accounts, so it has at least two account legs. Without
            // this, dropping the old no-category rule would let a one-legged "transfer" through as
            // long as its other leg was a category, which is not a transfer at all but an expense
            // wearing a transfer's kind.
            val accountLegs = event.legs.count { it.accountId != null }
            require(accountLegs >= 2) {
                "a transfer moves between accounts, so it has at least two account legs, got $accountLegs"
            }
            categorized.firstOrNull()?.let { feeLeg ->
                require(categories.getValue(feeLeg.categoryId!!).kind == CategoryKind.EXPENSE) {
                    "a transfer's fee must be an expense category, got " +
                        "${categories.getValue(feeLeg.categoryId).kind}"
                }
            }
        }
        val sum = event.legs.fold(Money.zero(Currency.EGP)) { acc, leg -> acc + leg.amount }
        require(sum.isZero()) {
            "legs of event ${event.id} must sum to zero, got ${sum.format()} (${event.kind})"
        }
    }

    private fun record(event: LedgerEvent) = recordAll(listOf(event))

    /**
     * Record pre-validated events atomically: the cumulative balance of every
     * event is computed (and can throw on overflow) before the first event or
     * balance is committed, so a rejected group leaves the ledger unchanged and
     * the same ids can be retried.
     */
    private fun recordAll(events: List<LedgerEvent>) {
        require(boundPostingAllowed || events.none { e -> e.legs.any { it.accountId != null && it.accountId in accountOwners } }) {
            "a debt's tracking account can only be changed through the debt operations"
        }
        val deltasPerEvent = events.map { event ->
            val deltas = mutableMapOf<String, Money>()
            for (leg in event.legs) {
                leg.accountId?.let { deltas[it] = (deltas[it] ?: Money.zero(Currency.EGP)) + leg.amount }
            }
            deltas
        }
        // Cumulative validation across the whole batch before any commit.
        val projected = cachedBalances.toMutableMap()
        for (deltas in deltasPerEvent) {
            deltas.forEach { (id, delta) -> projected[id] = projected.getValue(id) + delta }
        }
        for (event in events) {
            _events += event
            eventById[event.id] = event
        }
        projected.forEach { (id, balance) -> cachedBalances[id] = balance }
    }

    companion object {
        /**
         * Trusted restore from the data layer (docs/03 3.2: the data layer
         * persists what the ledger posts). Events arrive exactly as posted,
         * including REVERSAL events (which [postAll] refuses), so this path
         * reconstructs state directly instead of replaying postings: balances
         * are recomputed from the legs with the same per-event aggregation as
         * [rebuildBalance], and the reversal/protection/snapshot state comes
         * back with them. The result passes [integrityCheck] by construction
         * (the cache is derived, not stored); persistence bugs surface as
         * wrong balances or broken guard behaviour, which the round-trip
         * tests cover.
         */
        fun restore(
            accounts: Map<String, Account>,
            categories: Map<String, Category>,
            events: List<LedgerEvent>,
            reversedEventIds: Set<String>,
            protectedEventIds: Set<String>,
            snapshotVersions: Map<String, Int>,
        ): Ledger = restoreInternal(accounts, categories, events, reversedEventIds, protectedEventIds,
            snapshotVersions, emptyMap(), emptyMap())

        /** Trusted restore that also brings back the issued row states (data layer only). */
        @LedgerInternalApi
        fun restoreWithIssuedStates(
            accounts: Map<String, Account>,
            categories: Map<String, Category>,
            events: List<LedgerEvent>,
            reversedEventIds: Set<String>,
            protectedEventIds: Set<String>,
            snapshotVersions: Map<String, Int>,
            entityStates: Map<String, IssuedState>,
            // Required, never defaulted: silently dropping the owners would
            // strand every restored confirmation event (unconfirm fails with
            // "not owned"), so every caller must state the map it means.
            protectedEventOwners: Map<String, String>,
        ): Ledger = restoreInternal(accounts, categories, events, reversedEventIds, protectedEventIds,
            snapshotVersions, entityStates, protectedEventOwners)

        private fun restoreInternal(
            accounts: Map<String, Account>,
            categories: Map<String, Category>,
            events: List<LedgerEvent>,
            reversedEventIds: Set<String>,
            protectedEventIds: Set<String>,
            snapshotVersions: Map<String, Int>,
            entityStates: Map<String, IssuedState>,
            protectedEventOwners: Map<String, String>,
        ): Ledger {
            val ledger = Ledger(accounts, categories)
            for (event in events) {
                require(event.id !in ledger.eventById) { "duplicate event id ${event.id} in restore" }
                require(event.legs.isNotEmpty()) { "restore: event ${event.id} has no legs" }
                // Same immutability as postAll: a restored event's legs must not
                // be mutable through a cast, or balances and guards drift.
                val safe = event.copy(legs = java.util.Collections.unmodifiableList(event.legs.toList()))
                // Re-validate every posting invariant against the trusted load
                // (P-12 EGP, known account/category, zero-sum legs). validateLegs
                // exempts REVERSAL from the category-kind rule, matching postAll.
                ledger.validateLegs(safe)
                // Reversal linkage is bidirectional: only a REVERSAL carries a
                // target, and every REVERSAL carries one.
                require((safe.kind == EventKind.REVERSAL) == (safe.reversesEventId != null)) {
                    "restore: ${safe.id} kind ${safe.kind} inconsistent with reversesEventId ${safe.reversesEventId}"
                }
                ledger._events += safe
                ledger.eventById[safe.id] = safe
                // Aggregate per event before touching balances, as recordAll
                // does: a +1/-1 pair on one account nets to zero and must not
                // overflow a balance sitting at Long.MAX_VALUE.
                val deltas = mutableMapOf<String, Money>()
                for (leg in safe.legs) {
                    leg.accountId?.let { deltas[it] = (deltas[it] ?: Money.zero(Currency.EGP)) + leg.amount }
                }
                deltas.forEach { (accountId, delta) ->
                    ledger.cachedBalances[accountId] =
                        ledger.cachedBalances.getValue(accountId) + delta
                }
            }
            // Reversal bookkeeping must be exactly the set of reversal targets:
            // a missing flag would allow a double reversal after an app restart,
            // and a stray flag would block reversing an event never reversed.
            require(reversedEventIds == ledger._events.mapNotNull { it.reversesEventId }.toSet()) {
                "restore: reversed flags do not match the reversal events in the trail"
            }
            // A reversal must also target a real event: the equality above
            // alone would accept a REVERSAL aimed at an id nobody posted.
            require(reversedEventIds.all { it in ledger.eventById }) {
                "restore: reversal targets an event that is not in the trail"
            }
            require(protectedEventIds.all { it in ledger.eventById }) { "restore: protected id with no event" }
            ledger.reversedIds += reversedEventIds
            ledger.nonReversibleEventIds += protectedEventIds
            ledger.entitySnapshotVersions.putAll(snapshotVersions)
            require(entityStates.all { (id, st) -> snapshotVersions[id] == st.version }) {
                "restore: issued state does not match the persisted version"
            }
            ledger.entityStates.putAll(entityStates)
            // Protected-event owners come back too: without them a restored
            // confirmation event has no owner and can never be unconfirmed.
            // Every owned event must be protected, and owners are restored
            // before the ledger is exposed to callers.
            require(protectedEventOwners.keys.all { it in protectedEventIds }) {
                "restore: protected-event owner for an event that is not protected"
            }
            ledger.protectedEventOwners.putAll(protectedEventOwners)
            return ledger
        }
    }
}

/** The row state the ledger issued at [version] (state is version-neutral). */
data class IssuedState(val version: Int, val state: Any)
