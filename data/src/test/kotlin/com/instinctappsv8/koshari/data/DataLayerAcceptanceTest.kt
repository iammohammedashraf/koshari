package com.instinctappsv8.koshari.data

import kotlin.test.fail
import org.junit.Ignore
import org.junit.Test

/**
 * Data-layer acceptance tests, Step 0 (Director-approved plan, Telegram 55924059).
 *
 * Every test here is @Ignore'd on purpose and is NOT passing coverage. Each
 * @Ignore reason names three things: CRITERION (what must hold), REASON (why it
 * cannot run yet) and PASSES WHEN (the exact condition for un-ignoring it).
 * A test is un-ignored in the same PR that makes it pass, never before. The
 * body fails loudly if someone removes @Ignore without implementing the step,
 * so an ignored test cannot silently turn into a vacuous green one.
 *
 * T1, T2 and T3 are active in ExpectedIncomePersistenceTest (T1/T2 PR 1b, T3 PR 36); T8 is active in BackupExpectedIncomeTest (PR 1c). T4 is not in this file: it is an active test that already passes
 * (core-plans ProtectedEventBoundAccountTest). T9 (migration) is active in
 * MigrationV3Test as of PR 1a.
 */
class DataLayerAcceptanceTest {

    private fun pending(id: String): Nothing =
        fail("$id is an acceptance test for an unbuilt data-layer step; implement the step before removing @Ignore")

    @Ignore(
        "T5 CRITERION: a Gam3ya start persists bindings, version, protected ids and counters in ONE transaction; a failure part-way leaves nothing persisted; retrying the same save is idempotent (no duplicate events, same balances); " +
            "REASON: Gam3ya state is memory-only today, there is no repository method for it; " +
            "PASSES WHEN: Step 2 adds the transactional save and load, and the test injects a mid-transaction failure then retries. The admin-fee schedule stays an unresolved policy gap and is NOT asserted (Step 2)",
    )
    @Test fun t5_gam3ya_persistence_is_atomic_and_idempotent() { pending("T5") }

    @Ignore(
        "T6 CRITERION: RecurringSeries posted and skipped occurrences are bound to ledger events; reload shows the same progress; a retried post never creates a second payment; instalment and loan plans count skipped-as-paid per the series kind; " +
            "REASON: RecurringSeries posted/skipped sets are not persisted or bound to events; " +
            "PASSES WHEN: Step 3 persists them and the test checks event count and balances after post, reload, retry (Step 3)",
    )
    @Test fun t6_recurring_series_progress_is_bound_to_events_and_never_duplicates() { pending("T6") }

    @Ignore(
        "T7 CRITERION: budgets persist per category and month, the cached spent figure is rebuilt from the ledger on load and equals the recomputed value after edits and reversals; " +
            "REASON: budget rows and the per category/month cache are not persisted; " +
            "PASSES WHEN: Step 3 persists them and the test compares cache to recomputation after post, edit, reverse and reload (Step 3)",
    )
    @Test fun t7_budgets_persist_and_cache_matches_recomputation() { pending("T7") }
}
