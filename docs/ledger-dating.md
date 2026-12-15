# How a correction is dated

The ledger keeps two dating conventions for a correction, and they are not the same one. Both are
deliberate, both are in force, and neither is a mistake left in place: this document states each one,
says which correction it belongs to, and says why. The replay tests that pin both are
`core-ledger/src/test/kotlin/com/instinctappsv8/koshari/ledger/DatingConventionsTest.kt` for the ledger
rules, and `TrashUseCasesTest` in `domain/src/test/kotlin/com/instinctappsv8/koshari/domain/UseCasesTest.kt`
for the production deletion path that forwards its own date into them.

The Owner ruled on 15 December 2026 that both conventions stay for 1.0, that each is documented and
pinned by a replay test, and that unifying them is deferred to 1.1. The entry recording that ruling is
D-091 in `decisions.md`.

## 1. An edit: the reversal carries the original's date (D-010)

When an entry is edited, the original is reversed on **its own effective date**, and the replacement is
posted on **its own date**. `Ledger.edit` does exactly this: it calls `reverse(eventId,
original.effectiveDate, ...)` and then posts the replacement with whatever date the replacement
carries (`core-ledger/src/main/kotlin/com/instinctappsv8/koshari/ledger/Ledger.kt`, the `edit`
function).

What that buys: an edit and its reversal stay on the same side of every range boundary. A report for
November that contained the original still nets to zero after the edit, and December does not suddenly
carry a reversal of something it never contained. The pair is invisible to any period except the one
the entry was in, which is what makes a corrected entry read as corrected rather than as a second
event in a later month.

Bulk date changes use the same per-event semantics (D-010).

## 2. A removal: the reversal carries the date of the removal (A-01, rule 10)

When something is removed or corrected as a decision taken now — trashing an entry, correcting a debt
settlement — the reversal is dated **the date the correction is made**, not the date of the thing being
corrected. `DeleteTransaction` and the debt-correction paths pass their own date into
`Ledger.reverse` / `Ledger.reverseGroup`, and `docs/amendments/A-01-debt-corrections.md` rule 10 states
the consequence in its own words: "The reversal is dated the correction date. Reports as of an earlier
date keep showing what was known then: outstanding as of a date counts a settlement until its
correction date."

What that buys: a report read as of an earlier date shows what was known then. A settlement that was
believed on 30 November and corrected on 5 December was real on 30 November; a reversal dated back to
30 November would rewrite a figure somebody already acted on.

## Why they are not one rule

The two conventions answer different questions. An edit says "this entry was always this"; a removal
says "as of today, this is no longer true". D-010 keeps an edit's pair inside the period it belongs to;
A-01 keeps a removal's effect from reaching backwards into a report that has already been read. Applying
either rule to the other case would break the property the other one exists for: dating an edit's
reversal at the edit date would move a correction into a later month and leave the original standing
there, and dating a removal's reversal at the original's date would rewrite history that was already
reported.

## What is deliberately not done

They are **not unified in 1.0**. A single rule was considered and rejected for this version: no
formulation was found that keeps both properties, and choosing one would be a financial-policy choice,
which is the Owner's, not the implementation's. Unification is deferred to 1.1.

The replay tests pin both, so a later change that quietly unifies them fails rather than passing
unnoticed. Each convention was checked the way a test has to be checked: the rule was broken on purpose
and the test was watched failing before it was believed.

- `a removal reverses on the date the removal is taken, not the original date` fails if a removal's
  reversal is dated back to the original's date.
- `an edit reverses on the original date and leaves both periods as they were` moves the replacement
  into the next month, so it fails if an edit's reversal is dated at the replacement's date instead.
- `the two conventions hold side by side in one ledger and are not the same rule` asserts that the two
  reversal dates in one ledger differ. It is the guard: a single rule for both corrections puts them on
  the same day, whichever day that rule chooses, and this test says so.

If 1.1 does unify them, it does so by changing these tests in the same change that changes the
rule, with the decision entry that authorises it.
