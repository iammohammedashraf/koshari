package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.plans.recogniseLoanInterest
import java.time.LocalDate
import java.util.concurrent.CancellationException

/**
 * The ledger a financial snapshot is built from: the stored ledger, with the interest that has
 * come due on every open loan recognised first, and re-read so the snapshot carries it.
 *
 * A loan's interest is an expense from the row's due date whether or not money moves, and
 * whether or not anyone opens the Loans screen. Recognising it in that screen's composition is
 * what made the account balances and the spending report short by it until someone happened to
 * open Loans (issue 430), so the catch-up lives at the read the snapshots are built from rather
 * than in each screen that builds one.
 *
 * [today] is the app's Cairo date and is required rather than defaulted: this read can write,
 * and a write behind an implicit clock is one a caller cannot reason about. The rule is the
 * schedule's - a row is caught up when its due date has arrived, and the expense is posted dated
 * the row's due date, not the day of the read. Nothing is recognised for a closed loan, for a
 * row already recognised, or for a row with no interest.
 *
 * A repository that does not carry plans has nothing to catch up and answers with the ledger it
 * has. The catch-up reads through [LedgerRepository.readStored] so it cannot recurse into itself.
 *
 * This is an extension rather than a member so that it always resolves against the receiver's own
 * [LedgerRepository.readStored] and [LedgerRepository.loadLoans]. A member with a default body is
 * forwarded to the delegate by Kotlin's `by` delegation, which would silently bypass a decorator
 * that overrides the raw read - a failure a test injects, for instance.
 */
fun LedgerRepository.loadAsOf(today: LocalDate): Ledger = loadAsOfWithPending(today).ledger

/**
 * The same read as [loadAsOf], and what it could not catch up on.
 *
 * The catch-up posts what it can and swallows what the ledger refuses, because one loan must not take
 * the whole read down with it. Swallowing it silently is the other half of the problem: a screen that
 * builds a figure from this ledger has no way to know that a row the figure should carry is still
 * unposted, so it shows a balance as though the books agreed and lets the person reconcile against
 * it (issue 434). [interestPendingOn] names the accounts whose interest is still waiting, and a caller
 * that is about to change a balance refuses for those rather than adjusting a figure that is short by
 * the very expense it is missing.
 */
data class AsOfLedger(
    val ledger: Ledger,
    /** Accounts whose due interest the ledger refused to post during this read. */
    val interestPendingOn: Set<String> = emptySet(),
)

fun LedgerRepository.loadAsOfWithPending(today: LocalDate): AsOfLedger {
    var ledger = readStored()
    val pending = mutableSetOf<String>()
    val openLoans = try {
        loadLoans()
    } catch (_: UnsupportedOperationException) {
        emptyList()
    }
    var caughtUp = false
    for (loan in openLoans) {
        // Defence in depth, not the guard that does the work (issue 433). A loan closed through the
        // public path has already had every row's interest recognised - a close is refused while a
        // row's interest was paid but never posted - so the per-row check below skips it anyway.
        // This branch earns its place on a state the public path cannot currently produce (a
        // restored or hand-edited ledger): without it, the catch-up would throw and catch one
        // exception per row instead of skipping the loan. The refusal that actually stops a closed
        // loan being recognised lives in `recogniseLoanInterest`, and it is what this read swallows.
        if (loan.closed) continue
        var current = loan
        for (row in loan.rows) {
            if (row.interestRecognised || row.dueDate.isAfter(today) || row.interestDue.isZero()) continue
            // One loan the ledger will not accept a posting for must not take the whole read
            // down with it: its row keeps counting as owed in loanOutstanding, so the figures
            // stay right while its expense waits.
            // The watermark is taken before the recognition: recognising mutates the ledger in
            // memory, so asking for its size afterwards would hand the store a mark one ahead of
            // what is persisted and the save would be refused as stale.
            val watermark = ledger.events.size - 1
            val updated = try {
                ledger.recogniseLoanInterest(current, row.id, java.time.Instant.now())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pending += current.loanAccountId
                continue
            }
            try {
                savePostingWithLoan(ledger, watermark, updated, expectedVersion = current.snapshotVersion)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The save rolled back in the database, but recognising mutated the ledger in
                // memory: it carries an expense that was never stored, and its event count would
                // hand the next loan a watermark one ahead of what is persisted, refusing that
                // loan's save too. The committed state is what the rest of this read must work
                // from, so the rejected copy is dropped rather than kept.
                ledger = readStored()
                pending += current.loanAccountId
                continue
            }
            current = updated
            caughtUp = true
        }
    }
    return AsOfLedger(if (caughtUp) readStored() else ledger, pending)
}
