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
    private val cachedBalances = mutableMapOf<String, Money>()

    init {
        accounts.keys.forEach { cachedBalances[it] = Money.zero(Currency.EGP) }
    }

    /** Post a new event. Validates the P-01/P-02/P-12 rules before anything is recorded. */
    fun post(event: LedgerEvent): LedgerEvent {
        // Owned leg snapshot: a caller-held MutableList must not change a stored event.
        val safe = event.copy(legs = event.legs.toList())
        require(safe.id !in eventById) { "duplicate event id ${safe.id}" }
        require(safe.legs.isNotEmpty()) { "an event needs at least one leg" }
        require(safe.kind != EventKind.REVERSAL) { "reversals go through reverse()" }
        validateLegs(safe)
        record(safe)
        return safe
    }

    /**
     * Reverse an active event (P-02). The original stays in the trail; the
     * reversal carries negated legs and links back with reversesEventId.
     * Reversing twice is rejected.
     */
    fun reverse(eventId: String, effectiveDate: LocalDate, createdAt: Instant, note: String? = null): LedgerEvent {
        val original = eventById[eventId] ?: throw IllegalArgumentException("unknown event $eventId")
        require(eventId !in reversedIds) { "event $eventId is already reversed" }
        val reversal = LedgerEvent(
            id = newId(),
            effectiveDate = effectiveDate,
            createdAt = createdAt,
            kind = EventKind.REVERSAL,
            groupId = original.groupId,
            reversesEventId = original.id,
            note = note ?: "Reversal of ${original.id}",
            source = original.source,
            legs = original.legs.map { it.copy(id = newId(), amount = -it.amount) },
        )
        // Only mark the original reversed once the reversal is actually recorded:
        // a failed record must not consume reversal eligibility.
        record(reversal)
        reversedIds += eventId
        return reversal
    }

    /**
     * Reverse every still-active event of one user action in one step (P-03:
     * reversing a transfer reverses its fee; P-18: a group restores together or
     * not at all). If any member is already reversed the whole call is refused
     * and nothing is posted.
     */
    fun reverseGroup(groupId: String, effectiveDate: LocalDate, createdAt: Instant, note: String? = null): List<LedgerEvent> {
        val members = _events.filter { it.groupId == groupId && it.kind != EventKind.REVERSAL }
        require(members.isNotEmpty()) { "no active events in group $groupId" }
        val active = members.filter { it.id !in reversedIds }
        require(active.size == members.size) {
            "group $groupId is partially reversed; refusing a partial reversal"
        }
        return members.map { reverse(it.id, effectiveDate, createdAt, note) }
    }

    /**
     * An edit is a reversal plus a new event (P-02); the original stays visible.
     * The replacement is fully validated BEFORE the original is reversed, so a
     * bad replacement leaves events and balances untouched.
     */
    fun edit(eventId: String, replacement: LedgerEvent, createdAt: Instant): LedgerEvent {
        eventById[eventId] ?: throw IllegalArgumentException("unknown event $eventId")
        require(replacement.id !in eventById) { "duplicate event id ${replacement.id}" }
        require(replacement.legs.isNotEmpty()) { "an event needs at least one leg" }
        require(replacement.kind != EventKind.REVERSAL) { "reversals go through reverse()" }
        validateLegs(replacement)
        reverse(eventId, replacement.effectiveDate, createdAt, note = "Edit of $eventId")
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

    data class IntegrityIssue(val accountId: String, val cached: Money, val rebuilt: Money)

    /** P-02: rebuilt balance versus cached balance for every account. */
    fun integrityCheck(): List<IntegrityIssue> =
        accounts.keys.mapNotNull { id ->
            val cached = balanceOf(id)
            val rebuilt = rebuildBalance(id)
            if (cached != rebuilt) IntegrityIssue(id, cached, rebuilt) else null
        }

    /** Net worth: recognised assets minus recognised liabilities (P-11). At this
     * layer that is the sum of account balances; receivables, Gam3ya, loans and
     * the breakdown land with their own modules. Future commitments never enter. */
    fun netWorth(): Money =
        accounts.keys.fold(Money.zero(Currency.EGP)) { acc, id -> acc + balanceOf(id) }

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

    private fun validateLegs(event: LedgerEvent) {
        for (leg in event.legs) {
            Koshari10.requireEgp(leg.amount)
            leg.accountId?.let { require(it in accounts) { "unknown account $it" } }
            leg.categoryId?.let { require(it in categories) { "unknown category $it" } }
        }
        val sum = event.legs.fold(Money.zero(Currency.EGP)) { acc, leg -> acc + leg.amount }
        require(sum.isZero()) {
            "legs of event ${event.id} must sum to zero, got ${sum.format()} (${event.kind})"
        }
    }

    private fun record(event: LedgerEvent) {
        // Two-phase: every resulting balance is computed (and can throw on overflow)
        // before the event or any balance is recorded, so a failed post is atomic
        // and the same event id can be retried after a rejection.
        val deltas = mutableMapOf<String, Money>()
        for (leg in event.legs) {
            leg.accountId?.let { deltas[it] = (deltas[it] ?: Money.zero(Currency.EGP)) + leg.amount }
        }
        val newBalances = deltas.mapValues { (id, delta) -> cachedBalances.getValue(id) + delta }
        _events += event
        eventById[event.id] = event
        newBalances.forEach { (id, balance) -> cachedBalances[id] = balance }
    }
}
