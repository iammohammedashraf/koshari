# Merge hold: the approval has to be written down before the merge

On 7 December 2026 four pull requests were merged that should have stopped at the Owner. The rule
that stopped them existed, but it lived in a conversation, and a compaction of the working context
carried the work forward without it. A rule that only exists in a conversation is not a rule; it is a
memory, and memory is exactly what failed.

This is the written form. It is in the repository so that every run reads it from the tree rather
than from anyone's recollection, and it is enforced by a check rather than by good intentions.

## The rule

A pull request may be merged only when the register at [merge-hold-register.md](merge-hold-register.md)
contains an entry naming **that pull request number and that exact head SHA**. Two things follow, and
both are deliberate:

- An entry for an earlier head approves that earlier head only. Any push after approval makes the
  approval stale, and the pull request needs a new entry. The approval and the thing approved are the
  same object, so they cannot drift apart.
- An entry for a different pull request does not help. There is no wildcard, no short SHA, no "latest",
  and nothing that reads as approval without naming the head.

## The check

`ci/merge-hold-check.py` reads the register from the pull request's own head and exits 0 only when an
entry names that pull request and that head. It exits 1 with a refusal naming both, and exits 2 on a
fault: a missing register, an unreadable one, an entry whose head is not a full 40-character commit id,
or a register that is not an append of the base version. Every non-zero exit blocks the merge, so a
fault is never read as approval.

The workflow `.github/workflows/merge-hold.yml` runs it as the job `hold-approval` on every pull
request open, push, reopen and edit. **Nothing is enforced until `hold-approval` is a required status
check on `main`.** Adding a required check is a branch-protection change, which is the Owner's, not
this document's, and this document does not assume it has happened.

## The one exemption, and why it is not a hole

The register update cannot carry its own entry. An entry must name the head it approves, and writing
the entry changes the head, so the entry could never name the commit that contains it. A pull request
that changes **nothing but the register**, and only by appending to it, is therefore exempt: the entry
it adds is the approval act.

The exemption is narrow on purpose and is reported in full on every run: a pull request that changes
the register and anything else is not exempt and needs an entry naming its own head. The append-only
rule is checked against the base branch on every run, so an approval cannot be laundered by rewriting
or deleting the entry that stood in the way.

## What this control does, and what it does not do

It is worth being exact about this, because the exemption above is a forge path. A pull request that
only appends to the register merges without an approval entry, so anything able to open and merge that
pull request can write its own entry and then merge the head that entry names. The work runs inside one
human identity, so no check in this repository can tell his approval from an assertion that claims to
be one. Nothing here closes that, and a check that pretended to would be lying.

What it does do, and what it is for:

- **An accidental merge after a context loss becomes impossible.** This is the failure that happened.
  The rule lived in a conversation, a compaction dropped it, and four pull requests went through. A
  required check that reads the repository cannot be forgotten the way a conversation can.
- **A deliberate merge becomes a named, dated, append-only row that a person can audit.** Writing it
  is a separate, visible act, it names the head, and it cannot be edited or removed afterwards.

What it does not do:

- **It does not prove the Owner approved anything.** It proves a row exists that says so. Whether the
  approval behind a row was his to give is a question for the row's provenance, which names the
  message, decision or comment it rests on, and for the person reading it.
- It does not replace the verdict gate or the independent review, and it does not decide whether an
  approval was properly given. It answers one question only: does a written approval naming this exact
  head exist.
