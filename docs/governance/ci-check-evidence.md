# Evidence from a check that summarises other checks

Status: in force. This is a procedure, not a ruling. The ruling is D-060 in `decisions.md`.

A check that summarises, aggregates or gates on results from other checks, jobs, attempts or
workflow runs must have a reproducible negative-control demonstration showing that a failed
constituent result causes the summarising check itself to fail. Until that demonstration exists, a
green result from the summarising check is not counted as evidence that it correctly enforces the
results it summarises.

The reason is that a summarising check is where a defect hides behind green. A job that reports
that its constituents passed reports the same thing when it never read them, when it read the wrong
ones, or when it swallowed a failure. Its own green output does not separate "correctly enforced"
from "did not look", so the demonstration is the only thing that does.

## What counts as the demonstration

- A controlled test or a throwaway environment. Not a change to `main`.
- One constituent result made to fail, named in the record: which job, attempt or workflow run.
- The summarising check observed to fail because of it, with the observation retained: the run
  link, the job log, or the local transcript.
- A passing control for the all-success case, so a check that fails always cannot satisfy the rule.
- No intentional failure of `main`. A demonstration that leaves the default branch red is not a
  demonstration, it is an outage.

## Where it is recorded

On the pull request that introduces or changes the summarising check, and in the change itself
where the check is scripted: the constituent result made to fail, the check that then failed, the
retained evidence and the passing control. A green result claimed before that record exists is not
evidence, and a readiness report may not cite it as though it were.

## What this does not do

It adds no required check and changes no branch protection. It governs what a green result counts
for, not what blocks a merge. It is a general rule and not a finding about any one workflow: the
earlier criticism of the CI loop workflow was withdrawn, and this document neither reopens that
finding nor describes it as an unresolved defect.
